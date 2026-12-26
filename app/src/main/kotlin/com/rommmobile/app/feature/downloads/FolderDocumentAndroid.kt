package com.rommmobile.app.feature.downloads

import android.content.Context
import androidx.core.net.toUri
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.data.db.DownloadEntity
import com.rommmobile.app.data.db.DownloadKind
import com.rommmobile.app.data.repo.RomDownloadContext
import com.rommmobile.app.feature.downloads.engine.Extractor
import java.io.File
import kotlinx.serialization.json.Json

private const val EXTERNAL_DOCUMENTS = "com.android.externalstorage.documents"

// Only the platform external storage provider exposes UUID:path document IDs.
// No attempt to convert arbitrary provider labels into filesystem paths.
private fun recordedFolderRoot(row: DownloadEntity): String? {
    val encoded = row.romContextJson ?: return null
    val snapshot = Json.decodeFromString<RomDownloadContext>(encoded)
    return when (val root = StorageRoot.parse(snapshot.root)) {
        is StorageRoot.Direct -> root.path
        is StorageRoot.Saf -> {
            val tree = root.treeUri.toUri()
            if (tree.scheme != "content" || tree.authority != EXTERNAL_DOCUMENTS ||
                tree.query != null || tree.fragment != null || tree.pathSegments.size != 2 ||
                tree.pathSegments.first() != "tree") return null
            val id = DocumentsContract.getTreeDocumentId(tree)
            if (id.count { it == ':' } != 1) return null
            root.displayName
        }
        null -> null
    }
}

/** Call on IO, from the explicit Open folder action, never while displaying a row. */
internal fun checkedFolderDocument(
    context: Context, row: DownloadEntity, resultPath: String,
): FolderTarget {
    return try {
        val root = if (Build.VERSION.SDK_INT >= 30) recordedFolderRoot(row) else null
        if (root == null) {
            val path = File(resultPath)
            val dir = if (path.isDirectory) path else path.parentFile ?: return FolderTarget(resultPath, FolderDocument.Clipboard)
            return FolderTarget(dir.absolutePath, FolderDocument.Unchanged)
        }
        val extracted = row.kind != DownloadKind.FIRMWARE && row.extract &&
            (Extractor.isZip(row.fileName) || Extractor.is7z(row.fileName))
        folderDocument(resultPath, root, row.targetRelDir, row.fileName, extracted) { uuid, mount, directory ->
            if (Build.VERSION.SDK_INT < 30) return@folderDocument false
            val manager = context.getSystemService(StorageManager::class.java)
            val volume = manager?.storageVolumes?.singleOrNull { it.uuid == uuid } ?: return@folderDocument false
            !volume.isPrimary && !volume.isEmulated && volume.isRemovable &&
                (volume.state == Environment.MEDIA_MOUNTED || volume.state == Environment.MEDIA_MOUNTED_READ_ONLY) &&
                volume.directory?.absolutePath == mount &&
                exactFolderPath(File(resultPath).toPath(), File(directory).toPath(), File(mount).toPath())
        }
    } catch (_: Exception) {
        FolderTarget(resultPath, FolderDocument.Clipboard)
    }
}

internal fun folderDocumentUri(folder: FolderDocument, dir: String): Uri? = when (folder) {
    FolderDocument.Clipboard -> null
    is FolderDocument.Removable -> DocumentsContract.buildDocumentUri(EXTERNAL_DOCUMENTS, folder.id)
    FolderDocument.Unchanged -> (
        "content://com.android.externalstorage.documents/document/primary%3A" +
            Uri.encode(dir.removePrefix("/storage/emulated/0/"))
    ).toUri()
}
