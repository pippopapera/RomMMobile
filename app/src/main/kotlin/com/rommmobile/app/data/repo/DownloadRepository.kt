package com.rommmobile.app.data.repo

import com.rommmobile.app.core.network.ServerStore
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.util.FileLogger
import com.rommmobile.app.data.db.DownloadDao
import com.rommmobile.app.data.db.DownloadEntity
import com.rommmobile.app.data.db.DownloadKind
import com.rommmobile.app.data.db.DownloadState
import com.rommmobile.app.data.mapping.MappingRepository
import com.rommmobile.app.data.mapping.Resolution
import com.rommmobile.app.data.prefs.SettingsStore
import com.rommmobile.app.feature.downloads.engine.DownloadEngine
import com.rommmobile.app.feature.downloads.engine.DownloadProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

sealed interface EnqueueResult {
    data class Enqueued(val id: Long, val relDir: String) : EnqueueResult
    data object AlreadyQueued : EnqueueResult
    data object AlreadyPresent : EnqueueResult
    data class ConfirmReplacement(val rom: Rom, val target: RomReplacement) : EnqueueResult
    data object CheckLocalFiles : EnqueueResult
    data object MissingName : EnqueueResult
    data object NameTaken : EnqueueResult
    data class NeedsFolder(val platform: Platform, val resolution: Resolution) : EnqueueResult
    data object NoRoot : EnqueueResult
    data object NotConfigured : EnqueueResult
}

@Singleton
class DownloadRepository @Inject constructor(
    private val dao: DownloadDao,
    private val engine: DownloadEngine,
    private val mapping: MappingRepository,
    private val settings: SettingsStore,
    private val serverStore: ServerStore,
    private val localLibrary: LocalLibraryRepository,
    private val platforms: PlatformRepository,
    private val roms: RomRepository,
    private val log: FileLogger,
) {
    val progress: StateFlow<Map<Long, DownloadProgress>> get() = engine.progress
    fun observeAll(): Flow<List<DownloadEntity>> = dao.observeAll()
    fun observeOpen(): Flow<List<DownloadEntity>> = dao.observeOpen()
    fun observeOpenForRom(romId: Int): Flow<List<DownloadEntity>> = dao.observeOpenForRom(romId)
    suspend fun recent(limit: Int) = dao.recent(limit)


    /**
     * The "press download, done" path. Returns [EnqueueResult.NeedsFolder] only when the
     * platform has no folder yet, which the UI resolves with a single confirmation.
     */
    suspend fun enqueueRom(rom: Rom, approved: RomReplacement? = null): EnqueueResult {
        serverStore.config.value.activeUrl ?: return EnqueueResult.NotConfigured
        // Paged lists omit files. Fetch details only for the item being downloaded.
        val source = if (!rom.hasMultipleFiles && rom.files.isEmpty()) roms.detail(rom.id).getOrNull() ?: rom else rom
        return engine.queueLock.withLock {
            try {
                enqueueResolved(source, approved)
            } catch (_: SecurityException) {
                EnqueueResult.NoRoot
            } catch (_: java.io.IOException) {
                EnqueueResult.NoRoot
            }
        }
    }

    private suspend fun enqueueResolved(rom: Rom, approved: RomReplacement?): EnqueueResult {
        if (dao.observeOpenForRom(rom.id).first().isNotEmpty()) return EnqueueResult.AlreadyQueued
        val platform = platforms.byId(rom.platformId) ?: Platform(rom.platformId, rom.platformSlug, rom.platformSlug, rom.platformName, 0, 0, 0)
        val relDir = when (val res = mapping.resolve(platform)) {
            is Resolution.Resolved -> res.mapping.relDir
            Resolution.NoRoot -> return EnqueueResult.NoRoot
            else -> return EnqueueResult.NeedsFolder(platform, res)
        }
        val s = settings.snapshot()
        val requested = rom.downloadFileName(s.preserveRomNames) ?: return EnqueueResult.MissingName
        val folderPerGame = rom.hasMultipleFiles && rom.platformSlug in s.folderPerGameSlugs
        val targetRelDir = if (folderPerGame) "$relDir/${sanitizeFolder(rom.fsNameNoExt)}" else relDir
        val ext = requested.substringAfterLast('.', "").lowercase()
        val extract = when {
            rom.hasMultipleFiles -> true // server-made zip with the .m3u: must be unpacked to be playable
            ext != "zip" && ext != "7z" -> false
            // An arcade zip IS the romset: MAME/FBNeo load it as one file and unpacking breaks
            // the game. The user's per-platform override still wins over this default.
            rom.platformSlug in NEVER_EXTRACT_SLUGS -> s.extractOverrides[rom.platformSlug] ?: false
            ext == "zip" -> s.extractOverrides[rom.platformSlug] ?: s.autoExtractZip
            ext == "7z" -> s.extractOverrides[rom.platformSlug] ?: s.autoExtract7z
            else -> false
        }
        val gateway = mapping.gateway() ?: return EnqueueResult.NoRoot
        val installed = localLibrary.installation(gateway, rom.platformSlug, rom.nameKey, targetRelDir, requested, extract)
        val other = rom.downloadFileName(!s.preserveRomNames)
        val fileName = when (installed) {
            Installation.Ambiguous -> return EnqueueResult.CheckLocalFiles
            Installation.Absent -> {
                if (approved != null) return EnqueueResult.CheckLocalFiles
                // A manual copy or a database rebuild may have lost the source key.
                // Never infer ownership from a title shared by several variants.
                if (!extract && other != null && other != requested &&
                    withContext(Dispatchers.IO) { gateway.exists(targetRelDir, other) }
                ) {
                    val indexed = localLibrary.indexedFile(rom.platformSlug, other)
                    if (indexed?.downloadedByApp != true || indexed.relPath != path(targetRelDir, other) ||
                        indexed.nameKey == Rom.nameKeyOf(other))
                        return EnqueueResult.CheckLocalFiles
                }
                requested
            }
            is Installation.Present -> {
                // A legacy index key alone may match a sibling revision such as v1.1.zip.
                if (!extract && installed.replacement.names.single() !in listOf(requested, other))
                    return EnqueueResult.CheckLocalFiles
                if (approved != installed.replacement) return EnqueueResult.ConfirmReplacement(rom, installed.replacement)
                if (extract) requested else approved.names.single()
            }
        }
        if (dao.hasOpenTarget(targetRelDir, fileName)) return EnqueueResult.NameTaken
        if (!extract && approved == null && withContext(Dispatchers.IO) { gateway.exists(targetRelDir, fileName) })
            return EnqueueResult.NameTaken
        // A completed queue row can outlive a file deleted from the device.
        dao.byRomAndName(rom.id, fileName)?.let { dao.delete(it.id) }
        // Relative on purpose: the host is resolved when the download actually runs, so a queue
        // built on the LAN still works after the app falls back to the remote address.
        val url = "api/roms/${rom.id}/content/" + java.net.URLEncoder.encode(rom.fsName, "UTF-8").replace("+", "%20")

        val now = System.currentTimeMillis()
        // Two fast presses race on the (romId, fileName) unique index: treat the loser as
        // "already queued" instead of crashing the caller.
        val id = try {
            dao.insert(
            DownloadEntity(
                kind = DownloadKind.ROM,
                romId = rom.id,
                sourceNameKey = rom.nameKey,
                replacementJson = approved?.let { Json.encodeToString(it) },
                title = rom.name,
                platformSlug = rom.platformSlug,
                platformName = rom.platformName,
                fileName = fileName,
                url = url,
                targetRelDir = targetRelDir,
                extract = extract,
                totalBytes = rom.sizeBytes,
                downloadedBytes = 0,
                state = DownloadState.PENDING,
                error = null,
                attempt = 0,
                priority = 0,
                notBefore = 0,
                md5 = rom.md5.takeIf { !rom.hasMultipleFiles },
                sha1 = rom.sha1.takeIf { !rom.hasMultipleFiles },
                crc = rom.crc.takeIf { !rom.hasMultipleFiles },
                coverSmallPath = rom.coverSmall,
                resultPath = null,
                createdAt = now,
                updatedAt = now,
                completedAt = null,
            )
            )
        } catch (e: android.database.sqlite.SQLiteConstraintException) {
            return EnqueueResult.AlreadyQueued
        }
        log.i("Download", "enqueued ${rom.fsName} -> $targetRelDir (extract=$extract)")
        engine.kick()
        return EnqueueResult.Enqueued(id, targetRelDir)
    }

    /** BIOS files go to RetroArch/system (configurable), never into platform folders. */
    suspend fun enqueueFirmware(firmwareId: Int, fileName: String, sizeBytes: Long, md5: String?, sha1: String?, crc: String?, platformName: String): EnqueueResult {
        serverStore.config.value.activeUrl ?: return EnqueueResult.NotConfigured
        val s = settings.snapshot()
        val root = s.storageRoot as? StorageRoot.Direct ?: return EnqueueResult.NoRoot
        val biosDir = s.biosPath?.takeIf { it.isNotBlank() } ?: (root.path.substringBeforeLast('/') + "/RetroArch/system")
        dao.byRomAndName(-firmwareId, fileName)?.let { if (!it.state.isTerminal) return EnqueueResult.AlreadyQueued else dao.delete(it.id) }
        if (java.io.File(biosDir, fileName).exists()) return EnqueueResult.AlreadyPresent
        val url = "api/firmware/$firmwareId/content/" + java.net.URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
        val now = System.currentTimeMillis()
        val id = dao.insert(
            DownloadEntity(
                kind = DownloadKind.FIRMWARE, romId = -firmwareId, title = fileName, platformSlug = "bios", platformName = platformName,
                fileName = fileName, url = url, targetRelDir = "abs:$biosDir/$fileName", extract = false, totalBytes = sizeBytes,
                downloadedBytes = 0, state = DownloadState.PENDING, error = null, attempt = 0, priority = 1, notBefore = 0,
                md5 = md5, sha1 = sha1, crc = crc, coverSmallPath = null, resultPath = null, createdAt = now, updatedAt = now, completedAt = null,
            )
        )
        engine.kick()
        return EnqueueResult.Enqueued(id, biosDir)
    }

    fun pause(id: Long) = engine.pause(id)
    fun resume(id: Long) = engine.resume(id)
    fun cancel(id: Long) = engine.cancel(id)
    fun retry(id: Long) = engine.retry(id)
    fun remove(id: Long) = engine.remove(id)
    fun pauseAll() = engine.pauseAll()
    fun resumeAll() = engine.resumeAll()
    fun clearFinished() = engine.clearFinished()

    suspend fun hasOpen(): Boolean = dao.countOpen() > 0

    private companion object {
        /** Systems whose emulators read the archive itself; extracting it destroys the game. */
        val NEVER_EXTRACT_SLUGS = setOf(
            "arcade", "mame", "fbneo", "neogeoaes", "neogeomvs", "neo-geo", "neogeo",
            "cps1", "cps2", "cps3", "daphne", "naomi", "atomiswave", "model2", "model3",
        )
    }

    private fun sanitizeFolder(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trimEnd('.').ifEmpty { "game" }
}
