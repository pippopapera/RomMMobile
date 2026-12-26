package com.rommmobile.app.feature.downloads.engine

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.FileGateway
import java.io.File
import java.io.IOException
import java.io.FileOutputStream

private const val RESERVE = 32L * 1024 * 1024

/** The current part either supplies the prefix or is about to be truncated by a full response. */
internal fun hasCacheSpace(free: Long, total: Long, partBytes: Long): Boolean =
    free < 0 || total <= 0 || free - RESERVE >= total - partBytes

/** Only ordinary direct ROMs can rename the part. SAF and BIOS always stage a new copy. */
internal fun FileGateway.canRenamePart(
    part: File, relDir: String, firmware: Boolean,
    device: (File) -> Long = { Os.stat(it.absolutePath).st_dev },
): Boolean {
    if (firmware || this !is DirectFileGateway) return false
    val parent = part.parentFile ?: return false
    val target = generateSequence(File(displayPath(relDir))) { it.parentFile }.firstOrNull { it.exists() }
        ?: return false
    return runCatching { device(parent) == device(target) }.getOrDefault(false)
}

/** Staging needs the complete payload on the destination, even after a one-byte resume. */
internal fun hasPublicationSpace(free: Long, total: Long, extract: Boolean, rename: Boolean): Boolean {
    if (free < 0 || total <= 0 || (!extract && rename)) return true
    val needed = total * if (extract) 2.5 else 1.05
    return free - RESERVE >= needed.toLong()
}

/** Android wraps errno in IOException. A document provider may return just its description. */
internal fun Throwable.isNoSpace(): Boolean = generateSequence(this) { it.cause }.take(8).any {
    when (it) {
        is ErrnoException -> it.errno == OsConstants.ENOSPC
        is IOException -> it.message?.let { text ->
            text.contains("ENOSPC") || text.contains("No space left on device", ignoreCase = true)
        } == true
        else -> false
    }
}

/** Neither proves that the archive is broken. The verified part can be extracted again without a transfer. */
internal fun Throwable.leavesArchiveUsable(): Boolean = this is OutOfMemoryError || isNoSpace()

internal class InvalidPartLength : IOException("range_reset")

/** The cache can be evicted during the HTTP round trip, even after the prefix was hashed. */
internal fun FileOutputStream.checkResumeOffset(expected: Long) {
    if (channel.size() != expected) throw InvalidPartLength()
}

internal fun File.checkPartLength(expected: Long) {
    if (expected <= 0 || length() != expected) throw InvalidPartLength()
}
