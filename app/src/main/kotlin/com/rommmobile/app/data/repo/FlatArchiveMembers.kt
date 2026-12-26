package com.rommmobile.app.data.repo

import com.rommmobile.app.core.storage.FileInfo
import java.util.UUID
import kotlinx.serialization.Serializable

// Only extensions never used as ROMs: e.g. md (Mega Drive), dat and bin are games.
private val sidecarExtensions = setOf(
    "txt", "xml", "json", "ini", "cfg", "nfo", "html",
    "png", "jpg", "jpeg", "webp", "bmp", "mp4", "webm",
    "sav", "srm", "state", "st0", "st1", "ss0", "rtc", "eep", "mcr", "mcd", "vmp",
    "ips", "bps", "ups", "xdelta", "log", "bak", "tmp", "part", "rommpart",
)

internal fun isSidecar(name: String): Boolean =
    name.startsWith(".") || name.substringAfterLast('.', "").lowercase() in sidecarExtensions

internal fun isArchiveNote(name: String): Boolean =
    !name.startsWith(".") && (name.endsWith(".txt", true) || name.endsWith(".nfo", true))

/** Private evidence of one publication. A shared title alone cannot link a note to a game. */
@Serializable
internal data class FlatArchive(val id: String, val size: Int)

internal fun flatArchive(
    published: Set<String>, current: List<FileInfo>, key: String?,
): FlatArchive? {
    if (key.isNullOrBlank() || published.none(::isArchiveNote) || published.all(::isSidecar)) return null
    if (published.any { isSidecar(it) && !isArchiveNote(it) }) return null
    if (current.size != published.size || current.any { it.isDirectory || it.lastModified <= 0L }) return null
    if (current.map { it.name }.toSet() != published || published.distinctBy { it.lowercase() }.size != published.size) return null
    return FlatArchive(UUID.randomUUID().toString(), published.size)
}
