package com.rommmobile.app.core.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

internal data class SafChild(val docId: String, val name: String, val isDir: Boolean, val size: Long, val modified: Long)

internal fun List<SafChild>.indexedChild(name: String, isDirectory: Boolean, sizeBytes: Long, modified: Long? = null): SafChild? =
    singleOrNull { it.name == name }?.takeIf {
        it.isDir == isDirectory && (isDirectory || it.size == sizeBytes) &&
            (modified == null || it.modified == modified)
    }

/** Keep the old document recoverable until the provider has published the verified copy. */
internal fun publishSafFile(
    temporary: String, target: String, expected: Long, original: SafChild?,
    find: (String) -> SafChild?,
    rename: (SafChild, String) -> String?,
    remove: (SafChild) -> Unit,
): Boolean {
    val staged = find(temporary) ?: return false
    if (staged.isDir || staged.size != expected) return false
    if (find(target) != original || original?.isDir == true || original?.docId == staged.docId) return false

    fun transfer(source: SafChild, name: String): Boolean {
        if (find(name) != null) return false
        val newId = runCatching { rename(source, name) }.getOrNull() ?: return false
        val actual = find(name) ?: return false
        return actual.docId == newId && actual.name == name && !actual.isDir &&
            actual.size == source.size && find(source.name) == null
    }

    if (original == null) return transfer(staged, target)
    val backupName = "$temporary.bak"
    if (find(backupName) != null) return false
    var published = false
    try {
        if (!transfer(original, backupName)) return false
        published = transfer(staged, target)
        return published
    } finally {
        // A provider can fail even after renaming. Never delete the only known good copy.
        // If restoration is refused or the target is occupied, leave the .bak recoverable.
        runCatching {
            val backup = find(backupName)
            if (backup != null && !backup.isDir && backup.size == original.size) {
                if (published) remove(backup) else transfer(backup, original.name)
            }
        }
    }
}

/** relDir -> document id, filled lazily; invalidated when directories are removed or moved. */
internal class SafDirectories(
    private val rootDocId: String,
    private val children: (String) -> List<SafChild>,
    private val create: (parentId: String, name: String) -> String?,
) {
    private val ids = HashMap<String, String>()

    fun find(relDir: String, create: Boolean): String? {
        if (relDir.isEmpty()) return rootDocId
        ids[relDir]?.let { return it }
        val parentId = find(relDir.substringBeforeLast('/', ""), create) ?: return null
        val name = relDir.substringAfterLast('/')
        val existing = children(parentId).firstOrNull { it.isDir && it.name.equals(name, ignoreCase = true) }
        val id = existing?.docId ?: (if (create) create(parentId, name) else null) ?: return null
        ids[relDir] = id
        return id
    }

    /**
     * An id can outlive its folder, and some providers answer it with an empty listing. Only the
     * parent knows whether this name still exists, so ask it again: one listing per path segment.
     */
    fun current(relDir: String): String? {
        if (relDir.isEmpty()) return rootDocId
        val known = ids.remove(relDir)
        val id = if (current(relDir.substringBeforeLast('/', "")) == null) null else find(relDir, create = false)
        if (known != null && known != id) ids.keys.removeAll { it.startsWith("$relDir/") }
        return id
    }

    fun remember(relDir: String, id: String) { ids[relDir] = id }

    fun forget(relDir: String) { ids.keys.removeAll { it == relDir || it.startsWith("$relDir/") } }
}

/**
 * Storage Access Framework implementation on top of DocumentsContract (no DocumentFile:
 * it re-queries the provider for every property and is painfully slow on big folders).
 *
 * Lessons from romm-mobile: `moveDocument` throws spurious errors even when it works and
 * cross-provider moves are unsupported, so files are streamed in and verified by size.
 */
class SafFileGateway(private val context: Context, override val root: StorageRoot.Saf) : FileGateway {

    private val resolver = context.contentResolver
    private val treeUri: Uri = Uri.parse(root.treeUri)
    private val rootDocId: String = DocumentsContract.getTreeDocumentId(treeUri)

    private val directories = SafDirectories(rootDocId, { children(it) }) { parentId, name ->
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
        DocumentsContract.createDocument(resolver, parentUri, DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?.let { DocumentsContract.getDocumentId(it) }
    }

    private fun children(docId: String, requireMetadata: Boolean = false): List<SafChild> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val out = ArrayList<SafChild>()
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val cursor = resolver.query(uri, projection, null, null, null)
            ?: throw java.io.IOException("Cannot read document directory")
        cursor.use { c ->
            if (c.extras.getBoolean(DocumentsContract.EXTRA_LOADING) ||
                c.extras.containsKey(DocumentsContract.EXTRA_ERROR)
            ) throw java.io.IOException("Incomplete document directory")
            while (c.moveToNext()) {
                if (requireMetadata && (c.isNull(0) || c.isNull(1) || c.isNull(2) ||
                        c.isNull(3) || c.isNull(4))
                ) throw java.io.IOException("Incomplete document metadata")
                val name = c.getString(1) ?: continue
                val mime = c.getString(2)
                out += SafChild(
                    docId = c.getString(0),
                    name = name,
                    isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                    size = if (c.isNull(3)) 0 else c.getLong(3),
                    modified = if (c.isNull(4)) 0 else c.getLong(4),
                )
            }
        }
        return out
    }

    private fun dirDocId(relDir: String, create: Boolean): String? = directories.find(relDir, create)

    private fun childByName(relDir: String, name: String): SafChild? {
        val id = dirDocId(relDir, create = false) ?: return null
        val entries = children(id)
        return entries.firstOrNull { it.name == name } ?: entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }

    override fun exists(relDir: String, name: String): Boolean = childByName(relDir, name) != null

    override fun list(relDir: String): List<FileInfo> = visible(dirDocId(relDir, create = false)).orEmpty()

    override fun listExisting(relDir: String): List<FileInfo>? = visible(directories.current(relDir))

    private fun visible(id: String?): List<FileInfo>? = id?.let { dir ->
        children(dir).filterNot { it.name.startsWith(".") }.map { FileInfo(it.name, it.isDir, it.size, it.modified) }
    }

    override fun ownedFolderContents(relDir: String): List<FileInfo>? {
        // Use the exact same directory resolution as deleteIndexed. Do not
        // use the case-insensitive lookup or a cached id for a replaced folder.
        var id = rootDocId
        for (folder in relDir.split('/')) {
            id = children(id).indexedChild(folder, true, 0)?.docId ?: return null
        }
        return children(id, requireMetadata = true).map { FileInfo(it.name, it.isDir, it.size, it.modified) }
    }

    override fun stagingEntries(relDir: String): List<FileInfo> {
        val id = dirDocId(relDir, create = false) ?: return emptyList()
        return children(id).filter { it.name.startsWith(".romm-") }.map { FileInfo(it.name, it.isDir, it.size, it.modified) }
    }

    override fun ensureDir(relDir: String): Boolean = dirDocId(relDir, create = true) != null

    override fun createStaging(parent: String, name: String): StagingDirectory? {
        if (!validIndexedPath(parent, name)) return null
        val parentId = dirDocId(parent, create = false) ?: return null
        if (children(parentId).any { it.name.equals(name, ignoreCase = true) }) return null
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
        val made = DocumentsContract.createDocument(resolver, uri, DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: return null
        val id = DocumentsContract.getDocumentId(made)
        fun current() = children(parentId).indexedChild(name, true, 0)?.takeIf { it.docId == id }
        val child = current() ?: return null
        directories.remember(if (parent.isEmpty()) name else "$parent/$name", id)
        return StagingDirectory(isCurrent = { current() != null }, discard = { removeChild(parent, name, child) })
    }

    override fun openOutput(relDir: String, name: String): OutputStream {
        val dirId = dirDocId(relDir, create = true) ?: throw FileNotFoundException("Cannot create $relDir")
        childByName(relDir, name)?.let { existing ->
            DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, existing.docId))
        }
        val dirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, dirId)
        val mime = mimeFor(name)
        val fileUri = DocumentsContract.createDocument(resolver, dirUri, mime, name) ?: throw FileNotFoundException("Cannot create $name in $relDir")
        // Providers may append a suffix. A rename can change the document ID, making
        // the URI returned by createDocument invalid even for the first write.
        val created = childByName(relDir, name) ?: run {
            runCatching { DocumentsContract.renameDocument(resolver, fileUri, name) }
            childByName(relDir, name)
        }
        if (created == null || created.name != name || created.isDir)
            throw FileNotFoundException("Provider changed the name of $name")
        val writeUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, created.docId)
        return resolver.openOutputStream(writeUri, "w") ?: throw FileNotFoundException("Cannot open $name for writing")
    }

    /**
     * The frontend must never see a half-written ROM, so the copy goes to a hidden temp name
     * and only a rename (cheap, atomic for the provider) publishes the final name. Writing
     * straight to `name` would leave a scannable partial file for the whole copy.
     */
    override fun moveIn(src: File, relDir: String, name: String): Boolean {
        if (!src.inputStream().use { copyAndPublish(it, src.length(), relDir, name) }) return false
        src.delete()
        return true
    }

    private fun copyAndPublish(
        input: InputStream, expected: Long, relDir: String, name: String,
        original: SafChild? = childByName(relDir, name),
    ): Boolean {
        if (original?.isDir == true) return false
        val temporary = ".romm-${UUID.randomUUID()}.rommpart"
        var published = false
        try {
            val copied = openOutput(relDir, temporary).use { input.copyTo(it, 1 shl 18) }
            if (copied != expected) return false
            published = publishSafFile(temporary, name, expected, original,
                find = { childByName(relDir, it) },
                rename = { source, target ->
                    val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, source.docId)
                    DocumentsContract.renameDocument(resolver, uri, target)?.let { DocumentsContract.getDocumentId(it) }
                },
                remove = { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, it.docId)) },
            )
            return published
        } finally {
            if (!published) runCatching { delete(relDir, temporary) }
        }
    }

    override fun deleteIndexed(relDir: String, name: String, isDirectory: Boolean, sizeBytes: Long, modified: Long?): Boolean {
        if (!validIndexedPath(relDir, name)) return false
        var id = rootDocId
        if (relDir.isNotEmpty()) for (folder in relDir.split('/')) {
            id = children(id).indexedChild(folder, true, 0)?.docId ?: return false
        }
        val child = children(id).indexedChild(name, isDirectory, sizeBytes, modified) ?: return false
        return removeChild(relDir, name, child)
    }

    override fun delete(relDir: String, name: String): Boolean {
        val child = childByName(relDir, name) ?: return false
        return removeChild(relDir, name, child)
    }

    private fun removeChild(relDir: String, name: String, child: SafChild): Boolean {
        val ok = runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, child.docId)) }.getOrDefault(false)
        if (child.isDir) directories.forget("$relDir/$name".trimStart('/'))
        return ok
    }

    override fun moveWithin(fromRelDir: String, name: String, toRelDir: String): Boolean {
        val child = childByName(fromRelDir, name) ?: return false
        val fromId = dirDocId(fromRelDir, create = false) ?: return false
        val toId = dirDocId(toRelDir, create = true) ?: return false
        if (fromId == toId) return false
        val existing = childByName(toRelDir, name)
        if (existing != null && (existing.isDir || child.isDir)) return false
        val srcUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, child.docId)
        if (existing == null) {
            // Some providers throw after a successful move. Verify that the source disappeared.
            val result = runCatching {
                DocumentsContract.moveDocument(
                    resolver, srcUri,
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, fromId),
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, toId),
                )
            }.getOrNull()
            directories.forget("$fromRelDir/$name".trimStart('/'))
            val moved = childByName(toRelDir, name)
            val remaining = childByName(fromRelDir, name)
            if (moved != null) return remaining == null && moved.isDir == child.isDir &&
                (child.isDir || moved.size == child.size) && (result == null || DocumentsContract.getDocumentId(result) == moved.docId)
            if (child.isDir || remaining?.docId != child.docId) return false
        }
        // Replacements and providers without move support use the same staged copy as moveIn.
        if (resolver.openInputStream(srcUri)?.use { copyAndPublish(it, child.size, toRelDir, name, existing) } != true) return false
        runCatching { DocumentsContract.deleteDocument(resolver, srcUri) }
        return true
    }

    override fun sizeOf(relDir: String, name: String): Long = childByName(relDir, name)?.size ?: -1L

    override fun freeSpaceBytes(): Long = runCatching {
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        resolver.openFileDescriptor(uri, "r")?.use { pfd ->
            android.system.Os.fstatvfs(pfd.fileDescriptor).let { it.f_bavail * it.f_frsize }
        } ?: -1L
    }.getOrDefault(-1L)

    override fun displayPath(relDir: String): String = if (relDir.isEmpty()) root.displayName else root.displayName + "/" + relDir

    override fun isWritable(): Boolean = runCatching {
        val persisted = resolver.persistedUriPermissions.any { it.uri == treeUri && it.isWritePermission }
        persisted && dirDocId("", create = false) != null && children(rootDocId).let { true }
    }.getOrDefault(false)

    private fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "zip" -> "application/zip"
        "7z" -> "application/x-7z-compressed"
        // Android's external storage provider appends .txt to playlists and cue sheets
        // created as text/plain. Keep their exact names for the disc references.
        "txt" -> "text/plain"
        else -> "application/octet-stream"
    }
}
