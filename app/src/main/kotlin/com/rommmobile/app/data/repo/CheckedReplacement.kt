package com.rommmobile.app.data.repo

import com.rommmobile.app.core.storage.FileGateway
import com.rommmobile.app.core.storage.FileInfo
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.storage.infoForIndex
import com.rommmobile.app.core.storage.listForIndex
import com.rommmobile.app.core.storage.validIndexedPath
import com.rommmobile.app.data.db.DownloadedFileRow
import com.rommmobile.app.data.db.LocalFileEntity
import com.rommmobile.app.data.mapping.FolderMapping
import kotlinx.coroutines.CancellationException

/** Call only after a successful checkedReplacement. Nested mappings alone never authorize
 * staging one level up. The saved row must be the dedicated game folder itself. */
internal fun replacementStageParent(
    dir: String, rows: List<LocalFileEntity>, mappings: List<FolderMapping>,
): String? {
    if (rows.isEmpty()) return null
    if (rows.all { !it.isDirectory && it.relPath == path(dir, it.fileName) }) return dir
    val folder = rows.singleOrNull() ?: return null
    if (!folder.isDirectory || !folder.downloadedByApp || folder.relPath != dir || '/' !in dir ||
        !folder.matchesIndex(folder) || protectedRemoval(folder, mappings)) return null
    val parent = dir.substringBeforeLast('/')
    return parent.takeIf { mappings.any { it.platformSlug == folder.platformSlug && it.relDir == parent } }
}

/** Recheck only previously approved replacements, before the request and again before publication.
 * The caller still compares the resulting root, directory, sorted names and extraction mode
 * against the persisted approval. Reading evidence here must never grant new ownership.
 */
internal fun checkedReplacement(
    gateway: FileGateway, dir: String, name: String, extract: Boolean,
    rows: List<LocalFileEntity>, approvedAt: Long, evidence: ReplacementEvidence? = null, open: () -> DownloadAliases,
): Installation {
    if (rows.isEmpty()) return Installation.Ambiguous
    return try {
        val book = if (rows.any { it.downloadedByApp }) open() else null
        val targets = if (extract && rows.none { it.isDirectory }) {
            if (rows.any { isSidecar(it.fileName) }) return Installation.Ambiguous
            if (book == null) rows else book.withArchiveNotes(dir, rows) ?: return Installation.Ambiguous
        } else rows
        var members: List<FileInfo>? = null
        for ((parent, entries) in targets.groupBy { it.relPath.substringBeforeLast('/', "") }) {
            if (entries.any { !it.matchesIndex(it) || !validIndexedPath(parent, it.fileName) })
                return Installation.Ambiguous
            // SAF's existence and size probes each enumerate a whole directory. Read it once.
            val provider = if (gateway.root is StorageRoot.Saf) {
                val wanted = entries.mapTo(HashSet()) { it.fileName }
                val files = HashMap<String, FileInfo>()
                for (file in gateway.listForIndex(parent)) {
                    if (file.name in wanted && files.put(file.name, file) != null) return Installation.Ambiguous
                }
                files
            } else null
            for (row in entries) {
                val file = (if (provider != null) provider[row.fileName] else gateway.infoForIndex(parent, row.fileName))
                    ?: return Installation.Ambiguous
                if (file.isDirectory != row.isDirectory || (!row.isDirectory && file.sizeBytes != row.sizeBytes))
                    return Installation.Ambiguous
                // A rescan during a pause can demote an obsolete alias to an external row
                // with exactly the same name key. The queue approval still predates that file.
                if (file.lastModified > approvedAt) return Installation.Ambiguous
                evidence?.include(row.relPath, file, row.downloadedByApp)
                if (!row.downloadedByApp) continue
                if (book == null) return Installation.Ambiguous
                if (book.legacy) {
                    val old = DownloadedFileRow(row.fileName, row.relPath, row.nameKey, row.isDirectory, row.sizeBytes, row.verifiedAt)
                    book.identify(row.relPath, file, old)
                }
                if (book.recorded(row)?.matches(file) != true) return Installation.Ambiguous
                if (row.isDirectory) {
                    if (!extract || rows.size != 1 || row.relPath != dir) return Installation.Ambiguous
                    val children = gateway.ownedFolderContents(dir) ?: return Installation.Ambiguous
                    if (!book.completeFolder(dir, children)) return Installation.Ambiguous
                    if (evidence != null) for (child in children) evidence.include(path(dir, child.name), child, true)
                    members = children
                }
            }
        }
        installationFor(gateway.root.serialize(), dir, name, extract, targets) { members.orEmpty() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // An unavailable provider or private index is not evidence that replacement is safe.
        Installation.Ambiguous
    }
}
