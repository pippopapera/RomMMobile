package com.rommmobile.app.feature.downloads

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

/** Unchanged covers primary, opaque providers and historical rows lacking a root. */
internal sealed interface FolderDocument {
    data object Unchanged : FolderDocument
    data object Clipboard : FolderDocument
    data class Removable(val id: String) : FolderDocument
}

internal data class FolderTarget(val directory: String, val document: FolderDocument)

private val cardUuid = Regex("[0-9a-fA-F]{4}-[0-9a-fA-F]{4}|[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
private val escapedSeparator = Regex("%(?:2[eEfF]|5[cC]|00|25)")

internal fun possibleRemovablePath(path: String): Boolean =
    path.startsWith("/storage/") && cardUuid.matches(path.removePrefix("/storage/").substringBefore('/'))

private fun safePath(value: String): Boolean {
    if (value.any { it.isISOControl() || it == '\\' || it == ':' } || escapedSeparator.containsMatchIn(value)) return false
    if (value.toByteArray().decodeToString() != value) return false
    return value.split('/').none { it.isEmpty() || it == "." || it == ".." }
}

/** Only the final directory recorded by the download is eligible. Values are
 * unencoded here. The Android caller encodes the ID exactly once.
 * The display name of an opaque SAF root is never a source of volume identity. */
internal fun folderDocument(
    result: String, recordedRoot: String?, relative: String, fileName: String, extracted: Boolean,
    verify: (uuid: String, mount: String, directory: String) -> Boolean,
): FolderTarget {
    if (recordedRoot == null || !possibleRemovablePath(result)) return FolderTarget(result, FolderDocument.Unchanged)
    val uuid = result.removePrefix("/storage/").substringBefore('/')
    val mount = "/storage/" + uuid
    if (!recordedRoot.startsWith('/') || !safePath(recordedRoot.drop(1)) ||
        (recordedRoot != mount && !recordedRoot.startsWith(mount + "/")) ||
        (relative.isNotEmpty() && !safePath(relative)) || !safePath(fileName) || '/' in fileName
    ) return FolderTarget(result, FolderDocument.Clipboard)
    val intended = if (relative.isEmpty()) recordedRoot else recordedRoot + "/" + relative
    val expected = if (extracted) intended else intended + "/" + fileName
    if (intended == mount || result != expected) return FolderTarget(result, FolderDocument.Clipboard)
    // The destination is known even if the card is offline. Only grant access after a live check.
    val verified = try {
        verify(uuid, mount, intended)
    } catch (_: Exception) {
        false
    }
    if (!verified) return FolderTarget(intended, FolderDocument.Clipboard)
    return FolderTarget(intended, FolderDocument.Removable(uuid + ":" + intended.removePrefix(mount + "/")))
}

// Reject every symbolic component, not only an alias resolving outside the root.
// The checks are deliberately performed only on a user-initiated folder open.
internal fun exactFolderPath(result: Path, directory: Path, mount: Path): Boolean {
    if (!directory.isAbsolute || directory == mount || !directory.startsWith(mount)) return false
    if (result != directory && result.parent != directory) return false
    if (result.normalize() != result || directory.normalize() != directory) return false
    var segment: Path? = result
    while (segment != null) {
        val attrs = Files.readAttributes(segment, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (segment == result && result != directory) {
            if (!attrs.isRegularFile) return false
        } else if (!attrs.isDirectory) return false
        if (segment == mount) break
        segment = segment.parent
    }
    return File(result.toString()).canonicalFile.toPath() == result
}
