package com.rommmobile.app.core.storage

import android.content.Context
import java.io.File
import java.io.OutputStream

data class FileInfo(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
)

/**
 * Single abstraction over `java.io.File` (All files access) and the Storage Access Framework.
 * Every path is relative to the chosen storage root (`""` = the root itself, `"psx/Game"` nested).
 * All methods block: call them on Dispatchers.IO.
 */
interface FileGateway {
    val root: StorageRoot

    fun exists(relDir: String, name: String): Boolean
    fun list(relDir: String): List<FileInfo>
    /** Discovery must distinguish an empty folder from one removed since listing its parent. */
    fun listExisting(relDir: String): List<FileInfo>?
    /** Exact, unfiltered contents for an app-owned directory. A missing or
     * unverifiable item must never be treated as permission to remove it. */
    fun ownedFolderContents(relDir: String): List<FileInfo>?
    /** Hidden entries are excluded from normal library scans. */
    fun stagingEntries(relDir: String): List<FileInfo> = emptyList()
    fun listDirs(relDir: String): List<String> = list(relDir).filter { it.isDirectory }.map { it.name }
    fun ensureDir(relDir: String): Boolean
    /** A pre-existing path must never be treated as our temporary work. */
    fun createStaging(parent: String, name: String): StagingDirectory?
    fun openOutput(relDir: String, name: String): OutputStream
    /** Moves a private temp file into place. Verified by size afterwards, never trusted blindly. */
    fun moveIn(src: File, relDir: String, name: String): Boolean
    fun delete(relDir: String, name: String): Boolean
    /** Refuse an indexed removal if the current entry no longer matches the scan. */
    fun deleteIndexed(relDir: String, name: String, isDirectory: Boolean, sizeBytes: Long, modified: Long? = null): Boolean
    /** Moves an entry between two directories under the same root (rename when possible). */
    fun moveWithin(fromRelDir: String, name: String, toRelDir: String): Boolean
    fun sizeOf(relDir: String, name: String): Long
    fun freeSpaceBytes(): Long
    fun displayPath(relDir: String): String
    fun isWritable(): Boolean
}

class StagingDirectory(val isCurrent: () -> Boolean, private val discard: () -> Unit) {
    fun cleanup() { runCatching { if (isCurrent()) discard() } }
}

internal fun validIndexedPath(relDir: String, name: String): Boolean {
    fun segment(s: String) = s.isNotBlank() && s != "." && s != ".." && '/' !in s && '\\' !in s
    return segment(name) && (relDir.isEmpty() || relDir.split('/').all(::segment))
}

object FileGatewayFactory {
    fun create(context: Context, root: StorageRoot): FileGateway = when (root) {
        is StorageRoot.Direct -> DirectFileGateway(root)
        is StorageRoot.Saf -> SafFileGateway(context, root)
    }
}

/** Names are compared case-insensitively and without spaces, dashes and underscores. */
fun normalizeFolderName(name: String): String = buildString(name.length) {
    for (c in name) {
        if (c == ' ' || c == '-' || c == '_' || c == '.') continue
        append(c.lowercaseChar())
    }
}
