package com.rommmobile.app.data.repo

import com.rommmobile.app.data.db.LocalFileEntity
import kotlinx.serialization.Serializable

/** The destination approved in the dialog, also persisted for paused downloads. */
@Serializable
data class RomReplacement(
    val root: String,
    val dir: String,
    val names: List<String>,
    val extract: Boolean,
) {
    val displayPath: String get() = if (names.size == 1) path(dir, names.single()) else dir
}

internal fun path(dir: String, name: String) = if (dir.isEmpty()) name else "$dir/$name"

internal sealed interface Installation {
    data object Absent : Installation
    data object Ambiguous : Installation
    data class Present(val replacement: RomReplacement) : Installation
}

/**
 * Rows already match platform and source key, including revision and region tags.
 * A short title is never evidence that two releases are the same game.
 */
internal fun installationFor(
    root: String,
    dir: String,
    fileName: String,
    extract: Boolean,
    installed: List<LocalFileEntity>,
): Installation {
    if (installed.isEmpty()) return Installation.Absent
    // A folder-per-game scan indexes the parent folder alone. Do not treat it as a
    // single playable file or allow an unrelated folder to be replaced.
    val entries = installed.filterNot { extract && it.isDirectory && it.relPath == dir }
    if (entries.isEmpty() || entries.any { it.isDirectory || it.relPath != path(dir, it.fileName) }) return Installation.Ambiguous
    if (!extract) {
        val existing = entries.singleOrNull() ?: return Installation.Ambiguous
        if (!existing.fileName.substringAfterLast('.', "")
                .equals(fileName.substringAfterLast('.', ""), ignoreCase = true)) return Installation.Ambiguous
    } else if (entries.any { it.fileName.endsWith(".zip", true) || it.fileName.endsWith(".7z", true) }) {
        // Extraction was enabled after installing an intact archive.
        return Installation.Ambiguous
    }
    return Installation.Present(RomReplacement(root, dir, entries.map { it.fileName }.sorted(), extract))
}

/** A different target or a newly discovered installation requires a fresh decision. */
internal fun Installation.permits(approved: RomReplacement?, fileName: String): Boolean = when (this) {
    Installation.Absent -> approved == null
    Installation.Ambiguous -> false
    is Installation.Present -> approved == replacement && (approved.extract || approved.names.single() == fileName)
}
