package com.rommmobile.app.feature.downloads.engine

import android.content.Context
import android.os.StatFs
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.FileGateway
import com.rommmobile.app.core.network.ServerStore
import com.rommmobile.app.core.network.UrlNormalizer
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.util.FileLogger
import com.rommmobile.app.data.db.DownloadDao
import com.rommmobile.app.data.db.DownloadEntity
import com.rommmobile.app.data.db.DownloadKind
import com.rommmobile.app.data.db.DownloadState
import com.rommmobile.app.data.db.ReplacementTicket
import com.rommmobile.app.data.mapping.MappingRepository
import com.rommmobile.app.data.repo.LocalLibraryRepository
import com.rommmobile.app.data.repo.Rom
import com.rommmobile.app.data.repo.RomDownloadContext
import com.rommmobile.app.data.repo.RomReplacement
import com.rommmobile.app.data.repo.isFirmwareFileName
import com.rommmobile.app.data.repo.permits
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.FileAlreadyExistsException
import java.security.MessageDigest
import java.util.zip.CRC32
import kotlin.coroutines.coroutineContext

/** Only relative ROM destinations can be looked up through the local game library. */
internal val DownloadEntity.isLocalGame: Boolean
    get() = kind == DownloadKind.ROM && !targetRelDir.startsWith("abs:")

internal fun firmwareDestinationConflict(entity: DownloadEntity, gateway: FileGateway): TaskOutcome.Failed? {
    if (gateway !is DirectFileGateway || !entity.targetRelDir.startsWith("abs:") || !isFirmwareFileName(entity.fileName))
        return TaskOutcome.Failed("no_root", retryable = false)
    return if (gateway.exists("", entity.fileName)) TaskOutcome.Failed("name_taken", retryable = false) else null
}

/**
 * One download from first byte to a file the frontend can see:
 * DOWNLOADING (.part in private cache, HTTP Range resume, streaming hash)
 * -> VERIFYING (md5/sha1/crc when the server knows them)
 * -> EXTRACTING (zip / 7z, staged) or MOVING (verified copy)
 * -> COMPLETED (local index updated).
 */
class DownloadTask(
    private val context: Context,
    private val client: OkHttpClient,
    private val serverStore: ServerStore,
    private val dao: DownloadDao,
    private val mapping: MappingRepository,
    private val localLibrary: LocalLibraryRepository,
    private val log: FileLogger,
    private val publish: (DownloadProgress) -> Unit,
) {
    /**
     * Why the engine asked this task to stop. The coroutine is deliberately NOT cancelled:
     * `withContext` rethrows the cancellation even when the body catches it and returns a
     * value, so the outcome would never reach the database. Instead the HTTP call is aborted
     * and the loops below unwind normally, leaving the DB writes on a live coroutine.
     */
    @Volatile private var stopReason: DownloadState? = null

    @Volatile private var call: Call? = null

    /** Abort this task; [run] returns the matching outcome instead of throwing. */
    fun requestStop(reason: DownloadState) {
        stopReason = reason
        runCatching { call?.cancel() }
    }

    private fun stopOutcome(part: File, reason: DownloadState): TaskOutcome = when (reason) {
        DownloadState.PAUSED -> TaskOutcome.Paused
        DownloadState.PENDING -> TaskOutcome.Interrupted
        DownloadState.CANCELLED -> { part.delete(); TaskOutcome.Cancelled }
        else -> TaskOutcome.Deferred
    }

    suspend fun run(initial: DownloadEntity): TaskOutcome = withContext(Dispatchers.IO) {
        var entity = initial
        val part = partFile(entity.id)
        var writingPart = false
        try {
            stopReason?.let { return@withContext stopOutcome(part, it) }
            val gateway = gatewayFor(entity) ?: return@withContext TaskOutcome.Failed("no_root", retryable = false)
            destinationConflict(entity, gateway)?.let { return@withContext it }
            stopReason?.let { return@withContext stopOutcome(part, it) }
            dao.setState(entity.id, DownloadState.DOWNLOADING)
            publish(DownloadProgress(entity.id, entity.downloadedBytes, entity.totalBytes, 0, DownloadState.DOWNLOADING))

            // ---- resume bookkeeping ----
            var existing = if (part.exists()) part.length() else 0L
            if (existing > 0 && entity.downloadedBytes == 0L) { part.delete(); existing = 0 }

            val hasher = Hasher.forEntity(entity)
            if (existing > 0 && hasher != null) {
                val taskContext = coroutineContext
                hasher.feedFile(part) {
                    taskContext.ensureActive()
                    stopReason != null
                }
                stopReason?.let { return@withContext stopOutcome(part, it) }
            }

            // ---- request ----
            // Queue entries store a relative path; the host is whichever endpoint is active now.
            val absoluteUrl = if (entity.url.startsWith("http", ignoreCase = true)) entity.url else {
                val base = serverStore.config.value.activeUrl ?: return@withContext TaskOutcome.Failed("no_server", retryable = true)
                UrlNormalizer.join(base, entity.url)
            }
            val reqBuilder = Request.Builder().url(absoluteUrl).get()
            val validator = ResumeValidator(part, absoluteUrl, hasher != null)
            existing = validator.configure(reqBuilder, existing)
            val c = client.newCall(reqBuilder.build()).also { call = it }
            stopReason?.let { return@withContext stopOutcome(part, it) }
            val response = c.execute()
            response.use { r ->
                val body = r.body
                stopReason?.let { return@withContext stopOutcome(part, it) }
                checkContentType(r.code, r.header("Content-Type"), entity.kind, entity.fileName)
                // Never append encoded bytes to an earlier transparently decoded response.
                val tag = r.header("ETag").takeIf {
                    val encoding = r.networkResponse?.header("Content-Encoding") ?: r.header("Content-Encoding")
                    encoding == null || encoding.equals("identity", ignoreCase = true)
                }
                val range = if (!validator.matches(r.code, tag, r.header("Content-Encoding"))) ResumeRange.Reset else when (r.code) {
                    200, 206, 416 -> resumeRange(r.code, existing, r.header("Content-Range"), body.contentLength())
                    401, 403 -> return@withContext TaskOutcome.Failed("http_${r.code}", retryable = false)
                    404 -> return@withContext TaskOutcome.Failed("http_404", retryable = false)
                    in 500..599 -> return@withContext TaskOutcome.Failed("http_${r.code}", retryable = true)
                    else -> return@withContext TaskOutcome.Failed("http_${r.code}", retryable = false)
                }
                when (range) {
                    ResumeRange.Complete -> {
                        dao.setProgress(entity.id, existing, existing)
                        return@withContext finish(entity.copy(totalBytes = existing, downloadedBytes = existing), part, gateway, hasher)
                    }
                    ResumeRange.Reset -> {
                        part.delete()
                        dao.setProgress(entity.id, 0, entity.totalBytes)
                        return@withContext TaskOutcome.Failed("range_reset", retryable = true)
                    }
                    is ResumeRange.Transfer -> if (!range.append) { existing = 0; hasher?.reset() }
                }
                // `total` is only trustworthy when the server states it. RomM streams the
                // on-the-fly zip of a multi-file game without Content-Length, and the ROM's
                // fs_size_bytes is the size of the folder, not of the archive: treating it as
                // the expected size would reject every complete multi-disc download.
                val declaredTotal = range.total
                val total = declaredTotal ?: entity.totalBytes
                if (range.append) part.checkPartLength(existing)
                // The queue already has the destination name, including the correct extension.
                // Content-Disposition may contain only a display title, even on a resumed request.
                if (total > 0) dao.setProgress(entity.id, existing, total)
                entity = entity.copy(totalBytes = total)

                // ---- disk space ----
                // Two volumes matter: the destination, and the internal cache where the .part
                // is written (they are different devices whenever the ROM folder is on SD).
                if (total > 0) {
                    val cacheFree = runCatching { StatFs(context.cacheDir.absolutePath).availableBytes }.getOrDefault(-1L)
                    if (!hasCacheSpace(cacheFree, total, part.length()) || !canPublish(entity, part, gateway, total)) {
                        // A full response already superseded this prefix. No retry can reuse it.
                        if (!range.append) part.delete()
                        return@withContext TaskOutcome.Failed("no_space", retryable = false)
                    }
                }

                // ---- stream ----
                val speed = SpeedMeter()
                var downloaded = existing
                var lastPublish = 0L
                var lastPersist = 0L
                stopReason?.let { return@withContext stopOutcome(part, it) }
                writingPart = true
                FileOutputStream(part, range.append).use { out ->
                    if (range.append) out.checkResumeOffset(existing) else validator.replace(tag)
                    body.byteStream().use { input ->
                        val buf = ByteArray(1 shl 18)
                        while (true) {
                            coroutineContext.ensureActive()
                            stopReason?.let { reason ->
                                out.flush()
                                dao.setProgress(entity.id, downloaded, total)
                                return@withContext stopOutcome(part, reason)
                            }
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            hasher?.update(buf, n)
                            downloaded += n
                            val now = System.nanoTime()
                            if (now - lastPublish > 250_000_000L) {
                                lastPublish = now
                                publish(DownloadProgress(entity.id, downloaded, total, speed.sample(downloaded), DownloadState.DOWNLOADING))
                            }
                            if (now - lastPersist > 1_500_000_000L) {
                                lastPersist = now
                                dao.setProgress(entity.id, downloaded, total)
                            }
                        }
                        out.fd.sync()
                    }
                }
                writingPart = false
                // Only a server-declared size can prove truncation.
                if (downloaded == 0L || (declaredTotal != null && downloaded != declaredTotal)) {
                    if (downloaded == 0L) part.delete() else part.checkPartLength(downloaded)
                    dao.setProgress(entity.id, downloaded, total)
                    return@withContext TaskOutcome.Failed("truncated", retryable = true)
                }
                dao.setProgress(entity.id, downloaded, downloaded)
                entity = entity.copy(downloadedBytes = downloaded, totalBytes = downloaded)
            }
            stopReason?.let { return@withContext stopOutcome(part, it) }
            finish(entity, part, gateway, hasher)
        } catch (_: InvalidPartLength) {
            part.delete()
            dao.setProgress(entity.id, 0, entity.totalBytes)
            TaskOutcome.Failed("range_reset", retryable = true)
        } catch (bad: InvalidDownload) {
            part.delete()
            dao.setProgress(entity.id, 0, entity.totalBytes)
            TaskOutcome.Failed(bad.code, retryable = false)
        } catch (c: CancellationException) {
            // The whole scope is going away (process shutdown): keep the .part, let the
            // engine requeue this item at the next start. Never swallow this.
            call?.cancel()
            throw c
        } catch (t: Throwable) {
            call?.cancel()
            // An abort we asked for surfaces as a socket error: report the intended outcome.
            stopReason?.let { return@withContext stopOutcome(part, it) }
            if (t.isNoSpace()) {
                if (writingPart) {
                    // Free the cache if the write itself failed. A complete, verified
                    // part on a different volume remains usable after freeing space.
                    part.delete()
                    dao.setProgress(entity.id, 0, entity.totalBytes)
                }
                return@withContext TaskOutcome.Failed("no_space", retryable = false)
            }
            log.w("Download", "task ${entity.id} failed: ${t.javaClass.simpleName}: ${t.message}")
            when (t) {
                is UnknownHostException, is SocketTimeoutException, is SocketException, is InterruptedIOException -> TaskOutcome.Deferred
                is IOException -> TaskOutcome.Failed(t.message ?: "io", retryable = true)
                else -> TaskOutcome.Failed(t.message ?: t.javaClass.simpleName, retryable = false)
            }
        } finally {
            if (!part.exists()) part.resumeTag.delete()
        }
    }

    // Both initial and resumed requests must still match the installation the user approved.
    private suspend fun destinationConflict(entity: DownloadEntity, gateway: FileGateway): TaskOutcome.Failed? {
        if (entity.kind == DownloadKind.FIRMWARE) return firmwareDestinationConflict(entity, gateway)
        if (!entity.isLocalGame) return TaskOutcome.Failed("library_changed", retryable = false)
        // Legacy ROM rows predate the source key. Still check their saved destination.
        val key = entity.sourceNameKey ?: Rom.nameKeyOf(entity.fileName)
        val approved = entity.replacementJson?.let { Json.decodeFromString<RomReplacement>(it) }
        val extract = entity.extract && (Extractor.isZip(entity.fileName) || Extractor.is7z(entity.fileName))
        val dir = entity.targetRelDir
        val queued = entity.romContextJson?.let { Json.decodeFromString<RomDownloadContext>(it) }
        if (queued != null && !queued.matches(serverStore.config.value.baseUrl, gateway.root.serialize()))
            return TaskOutcome.Failed("library_changed", retryable = false)
        val installed = localLibrary.installation(gateway, entity.platformSlug, key, dir, entity.fileName, extract,
            ticket = approved?.let { ReplacementTicket(entity.romId, entity.createdAt) })
        if (!installed.permits(approved, entity.fileName)) return TaskOutcome.Failed("duplicate_rom", retryable = false)
        if (!extract && approved == null && gateway.exists(dir, entity.fileName)) return TaskOutcome.Failed("name_taken", retryable = false)
        if (!extract && approved == null && queued != null &&
            localLibrary.hasUnidentifiedCopy(gateway, entity.platformSlug, key, dir, queued.alternates)
        ) return TaskOutcome.Failed("duplicate_rom", retryable = false)
        return null
    }

    private fun canPublish(entity: DownloadEntity, part: File, gateway: FileGateway, total: Long): Boolean {
        val firmware = entity.kind == DownloadKind.FIRMWARE
        val extract = !firmware && entity.extract && (Extractor.isZip(entity.fileName) || Extractor.is7z(entity.fileName))
        val rename = !extract && gateway.canRenamePart(part, entity.targetRelDir, firmware)
        return hasPublicationSpace(gateway.freeSpaceBytes(), total, extract, rename)
    }

    private suspend fun finish(entity: DownloadEntity, part: File, gateway: FileGateway, hasher: Hasher?): TaskOutcome {
        stopReason?.let { return stopOutcome(part, it) }
        // ---- verify ----
        // Also covers 416 at EOF, where no output stream was opened.
        part.checkPartLength(entity.downloadedBytes)
        checkDownloadedFile(part, entity.kind, entity.fileName)
        if (hasher != null) {
            dao.setState(entity.id, DownloadState.VERIFYING)
            publish(DownloadProgress(entity.id, entity.totalBytes, entity.totalBytes, 0, DownloadState.VERIFYING))
            if (!hasher.matches()) {
                part.delete()
                dao.setProgress(entity.id, 0, entity.totalBytes)
                return TaskOutcome.Failed("hash_mismatch", retryable = true)
            }
        }
        val firmware = entity.kind == DownloadKind.FIRMWARE
        val extract = !firmware && entity.extract && (Extractor.isZip(entity.fileName) || Extractor.is7z(entity.fileName))
        // An archive can publish this same file, despite the queue containing two different
        // download names. Reserve it only after networking and verification have finished.
        if (!firmware && !extract) {
            return withRomPublication(entity.targetRelDir, listOf(entity.fileName),
                { stopReason?.let { return stopOutcome(part, it) } }) {
                stopReason?.let { return stopOutcome(part, it) }
                publishVerified(entity, part, gateway, firmware, extract)
            }
        }
        return publishVerified(entity, part, gateway, firmware, extract)
    }

    private suspend fun publishVerified(
        entity: DownloadEntity, part: File, gateway: FileGateway, firmware: Boolean, extract: Boolean,
    ): TaskOutcome {
        destinationConflict(entity, gateway)?.let { return it }
        // Other downloads may have consumed the space since the first check.
        if (!canPublish(entity, part, gateway, entity.downloadedBytes))
            return TaskOutcome.Failed("no_space", retryable = false)
        // Firmware targets carry an absolute file path ("abs:/…/RetroArch/system/bios.bin");
        // gatewayFor() already rooted the gateway at its directory, so nothing is relative here.
        val relDir = if (entity.targetRelDir.startsWith("abs:")) "" else entity.targetRelDir
        val newFolder = extract && '/' in relDir && try {
            !gateway.exists(relDir.substringBeforeLast('/'), relDir.substringAfterLast('/'))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { false }
        if (!gateway.ensureDir(relDir)) return TaskOutcome.Failed("cannot_create_dir", retryable = false)
        val resultPath: String
        if (extract) {
            dao.setState(entity.id, DownloadState.EXTRACTING)
            val size = entity.downloadedBytes
            part.checkPartLength(size)
            val approved = entity.replacementJson?.let { Json.decodeFromString<RomReplacement>(it) }
            val key = entity.sourceNameKey ?: Rom.nameKeyOf(entity.fileName)
            val parent = if (approved == null) relDir else
                localLibrary.stagingParentForReplacement(gateway, entity.platformSlug, key, relDir)
                    ?: return TaskOutcome.Failed("duplicate_rom", retryable = false)
            val extractor = Extractor(gateway, approved?.names, parent) { move ->
                if (approved == null) move()
                else localLibrary.publishReplacement(gateway, entity.platformSlug, key, entity.fileName, approved,
                    ReplacementTicket(entity.romId, entity.createdAt), parent, move) ?: throw Extractor.Conflict()
            }
            // Never reopen an old working directory after a restart. Numeric names remain
            // compatible with the existing cleanup of abandoned staging directories.
            val staging = ".romm-${java.util.UUID.randomUUID().mostSignificantBits and Long.MAX_VALUE}.tmp"
            val onProgress: (Long) -> Unit = { consumed ->
                publish(DownloadProgress(entity.id, consumed.coerceAtMost(size), size, 0, DownloadState.EXTRACTING))
            }
            val abort: () -> Boolean = { stopReason != null }
            val res = try {
                if (Extractor.isZip(entity.fileName)) extractor.extractZip(part, relDir, staging, abort, onProgress)
                else extractor.extract7z(part, relDir, staging, abort, onProgress)
            } catch (a: Extractor.Aborted) {
                return stopOutcome(part, stopReason ?: DownloadState.CANCELLED)
            } catch (bad: InvalidDownload) {
                throw bad
            } catch (_: Extractor.Conflict) {
                part.delete()
                dao.setProgress(entity.id, 0, entity.totalBytes)
                return TaskOutcome.Failed("duplicate_rom", retryable = false)
            } catch (t: Throwable) {
                if (t.leavesArchiveUsable()) throw t
                // A broken archive stays broken: keeping the .part would make every retry resume
                // at EOF, get a 416 and extract the same corrupt bytes forever.
                part.delete()
                dao.setProgress(entity.id, 0, entity.totalBytes)
                throw t
            }
            part.delete()
            resultPath = gateway.displayPath(relDir)
            if (approved == null) localLibrary.registerDownloaded(gateway, entity.platformSlug, relDir, res.topLevelNames,
                entity.sourceNameKey, newFolder = newFolder)
        } else {
            dao.setState(entity.id, DownloadState.MOVING)
            publish(DownloadProgress(entity.id, entity.totalBytes, entity.totalBytes, 0, DownloadState.MOVING))
            val expected = entity.downloadedBytes
            stopReason?.let { return stopOutcome(part, it) }
            part.checkPartLength(expected)
            val moved = if (firmware) {
                try {
                    (gateway as DirectFileGateway).moveFirmwareIn(part, entity.fileName)
                } catch (_: FileAlreadyExistsException) {
                    return TaskOutcome.Failed("name_taken", retryable = false)
                }
            } else gateway.moveIn(part, relDir, entity.fileName)
            if (!moved) return TaskOutcome.Failed("move_failed", retryable = true)
            val actual = gateway.sizeOf(relDir, entity.fileName)
            if (actual != expected) {
                if (!firmware) gateway.delete(relDir, entity.fileName)
                return TaskOutcome.Failed("move_size_mismatch", retryable = true)
            }
            resultPath = gateway.displayPath(relDir) + "/" + entity.fileName
            if (entity.isLocalGame) {
                localLibrary.registerDownloaded(gateway, entity.platformSlug, relDir, listOf(entity.fileName),
                    entity.sourceNameKey, singleFileSize = actual)
            }
        }
        dao.complete(entity.id, resultPath)
        publish(DownloadProgress(entity.id, entity.totalBytes, entity.totalBytes, 0, DownloadState.COMPLETED))
        log.i("Download", "completed ${entity.fileName} -> $resultPath")
        return TaskOutcome.Completed
    }

    private suspend fun gatewayFor(entity: DownloadEntity): FileGateway? {
        if (entity.targetRelDir.startsWith("abs:")) {
            // Firmware target outside the ROM root (RetroArch/system): plain path only.
            return DirectFileGateway(StorageRoot.Direct(entity.targetRelDir.removePrefix("abs:").substringBeforeLast('/')))
        }
        return mapping.gateway()
    }

    private fun partFile(id: Long): File = File(context.cacheDir, "downloads").apply { mkdirs() }.let { File(it, "$id.part") }

    /** Streaming md5 / sha1 / crc32 verifier; re-fed from disk on resume. */
    private class Hasher private constructor(private val algo: String, private val expected: String) {
        private var digest: MessageDigest? = if (algo == "crc") null else MessageDigest.getInstance(algo)
        private var crc: CRC32? = if (algo == "crc") CRC32() else null

        fun update(buf: ByteArray, n: Int) { digest?.update(buf, 0, n); crc?.update(buf, 0, n) }
        fun reset() { digest?.reset(); crc?.reset() }
        fun feedFile(f: File, stop: () -> Boolean) {
            f.inputStream().use { input ->
                val buffer = ByteArray(1 shl 18)
                while (!stop()) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    update(buffer, read)
                }
            }
        }
        fun matches(): Boolean {
            val actual = digest?.digest()?.joinToString("") { "%02x".format(it) } ?: "%08x".format(crc!!.value)
            return actual.equals(expected.trim(), ignoreCase = true)
        }

        companion object {
            /**
             * Only plain files are verified. RomM hashes the CONTENT of an archive (so its
             * md5/sha1/crc match the No-Intro/Redump entry of the ROM inside), not the archive
             * bytes we receive, and multi-file games are zipped on the fly with no hash at all.
             * Hashing those would reject every good download.
             */
            fun forEntity(e: DownloadEntity): Hasher? {
                val name = e.fileName.lowercase()
                val isArchive = name.endsWith(".zip") || name.endsWith(".7z") || name.endsWith(".rar")
                if (isArchive) return null
                return when {
                    !e.md5.isNullOrBlank() -> Hasher("MD5", e.md5)
                    !e.sha1.isNullOrBlank() -> Hasher("SHA-1", e.sha1)
                    !e.crc.isNullOrBlank() -> Hasher("crc", e.crc)
                    else -> null
                }
            }
        }
    }

    /** Average of the last 5 one-second samples, like romm-mobile but without the 3 s UI lag. */
    private class SpeedMeter {
        private val samples = LongArray(5)
        private var idx = 0
        private var lastBytes = -1L
        private var lastAt = 0L
        private var value = 0L
        fun sample(bytes: Long): Long {
            val now = System.nanoTime()
            if (lastBytes < 0) { lastBytes = bytes; lastAt = now; return 0 }
            val dt = now - lastAt
            if (dt < 1_000_000_000L) return value
            val rate = ((bytes - lastBytes) * 1_000_000_000L) / dt
            samples[idx % samples.size] = rate; idx++
            lastBytes = bytes; lastAt = now
            val n = minOf(idx, samples.size)
            value = samples.take(n).sum() / n
            return value
        }
    }
}
