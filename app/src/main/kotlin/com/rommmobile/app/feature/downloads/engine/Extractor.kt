package com.rommmobile.app.feature.downloads.engine

import com.rommmobile.app.core.storage.FileGateway
import com.rommmobile.app.core.storage.StagingDirectory
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

/**
 * Streams archive members straight into the destination gateway. Nothing is buffered in
 * memory (romm-mobile crashed on large zips exactly because it did) and nested folders
 * are preserved. Entries are written under a hidden staging folder first and moved into
 * place only when every member succeeded, so a frontend scanning mid-way sees nothing.
 */
class Extractor(
    private val gateway: FileGateway,
    private val approvedNames: List<String>? = null,
    private val stagingParent: String? = null,
    private val publish: suspend (suspend () -> Result) -> Result = { move -> move() },
) {

    data class Result(val topLevelNames: List<String>, val bytesWritten: Long)

    /** Raised when [abort] asks the extraction to stop; the staging folder is removed first. */
    class Aborted : java.io.IOException("extraction aborted")
    class Conflict : java.io.IOException("archive destinations changed")

    private suspend fun staged(
        dir: String, name: String, action: suspend (String, StagingDirectory) -> Result,
    ): Result {
        val parent = stagingParent ?: dir
        if (parent != dir && (approvedNames == null || '/' !in dir || dir.substringBeforeLast('/') != parent))
            throw Conflict()
        val lease = gateway.createStaging(parent, name) ?: throw IOException("cannot reserve staging directory")
        try {
            return action(joinRel(parent, name), lease)
        } finally {
            lease.cleanup()
        }
    }

    /** [onProgress] receives bytes consumed from the archive file (0..archive.length()). */
    suspend fun extractZip(archive: File, relDir: String, stagingName: String, abort: () -> Boolean, onProgress: (Long) -> Unit): Result {
        return staged(relDir, stagingName) { staging, lease ->
            val counting = CountingInputStream(BufferedInputStream(FileInputStream(archive), 1 shl 18))
            val top = LinkedHashSet<String>()
            var written = 0L
            ZipInputStream(counting).use { zip ->
                val buffer = ByteArray(1 shl 18)
                while (true) {
                    coroutineContext.ensureActive()
                    if (abort()) throw Aborted()
                    val entry = zip.nextEntry ?: break
                    val name = archiveMemberName(entry.name) ?: continue
                    if (entry.isDirectory) { gateway.ensureDir(joinRel(staging, name)); top += name.substringBefore('/'); continue }
                    top += name.substringBefore('/')
                    written += writeMember(staging, name, buffer, zip::read, abort) { onProgress(counting.count) }
                    zip.closeEntry()
                }
            }
            finish(relDir, staging, top.toList(), written, lease, abort)
        }
    }

    suspend fun extract7z(archive: File, relDir: String, stagingName: String, abort: () -> Boolean, onProgress: (Long) -> Unit): Result {
        return staged(relDir, stagingName) { staging, lease ->
            val top = LinkedHashSet<String>()
            var written = 0L
            SevenZFile.builder().setFile(archive).get().use { sz ->
                val buffer = ByteArray(1 shl 18)
                while (true) {
                    coroutineContext.ensureActive()
                    if (abort()) throw Aborted()
                    val entry = sz.nextEntry ?: break
                    val name = archiveMemberName(entry.name) ?: continue
                    if (entry.isDirectory) { gateway.ensureDir(joinRel(staging, name)); top += name.substringBefore('/'); continue }
                    top += name.substringBefore('/')
                    // nextEntry already positioned the sequential reader, including inside a solid block.
                    // Solid 7z archives give no per-byte position: report uncompressed bytes written so far.
                    written += writeMember(staging, name, buffer, sz::read, abort) { onProgress(written) }
                }
            }
            finish(relDir, staging, top.toList(), written, lease, abort)
        }
    }

    private suspend inline fun writeMember(
        staging: String,
        name: String,
        buffer: ByteArray,
        read: (ByteArray) -> Int,
        abort: () -> Boolean,
        tick: () -> Unit,
    ): Long {
        val parent = name.substringBeforeLast('/', "")
        val file = name.substringAfterLast('/')
        val dir = joinRel(staging, parent)
        if (parent.isNotEmpty()) gateway.ensureDir(dir)
        var total = 0L
        gateway.openOutput(dir, file).use { out ->
            var lastTick = 0L
            while (true) {
                val n = read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                total += n
                if (total - lastTick > (1L shl 20)) {
                    lastTick = total
                    coroutineContext.ensureActive()
                    if (abort()) throw Aborted()
                    tick()
                }
            }
            out.flush()
        }
        return total
    }

    /**
     * Roll back newly created files on failure. During a replacement, successfully
     * moved files are the only remaining copies and must not be deleted.
     */
    private suspend fun finish(
        relDir: String, staging: String, top: List<String>, written: Long, lease: StagingDirectory, abort: () -> Boolean,
    ): Result {
        if (top.isEmpty() || written == 0L) throw InvalidDownload("invalid_archive")
        // Check the whole set before moving any member, including multi-disc playlists.
        if (approvedNames != null) {
            if (top.sorted() != approvedNames || gateway.list(staging).any { it.isDirectory }) throw Conflict()
            if (gateway.list(relDir).any { it.isDirectory && it.name in top }) throw Conflict()
        }
        val replacing = approvedNames != null
        return withRomPublication(relDir, top, { if (abort()) throw Aborted() }) {
            publish {
                coroutineContext.ensureActive()
                if (abort()) throw Aborted()
                if (!lease.isCurrent()) throw Conflict()
                // Recheck the whole set after waiting, including single-member archives.
                if (top.any { gateway.exists(relDir, it) != replacing }) throw Conflict()
                moveMembers(staging, relDir, top, replacing)
                Result(top, written)
            }
        }
    }

    private fun moveMembers(staging: String, relDir: String, top: List<String>, replacing: Boolean) {
        val moved = ArrayList<String>(top.size)
        try {
            for (name in top) {
                // Another download may have published a member while earlier files were moving.
                if (top.size > 1 && gateway.exists(relDir, name) != replacing) throw Conflict()
                if (!gateway.moveWithin(staging, name, relDir)) throw IOException("cannot move $name into place")
                moved += name
            }
        } catch (t: Throwable) {
            if (!replacing) moved.forEach { runCatching { gateway.delete(relDir, it) } }
            throw t
        }
    }

    private fun joinRel(a: String, b: String): String = when {
        a.isEmpty() -> b
        b.isEmpty() -> a
        else -> "$a/$b"
    }

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        @Volatile var count = 0L
        override fun read(): Int = super.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }
        override fun skip(n: Long): Long = super.skip(n).also { count += it }
    }

    companion object {
        fun isZip(name: String) = name.endsWith(".zip", ignoreCase = true)
        fun is7z(name: String) = name.endsWith(".7z", ignoreCase = true)
    }
}
