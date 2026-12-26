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
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

/**
 * One private snapshot per exact root and platform. Only app downloads are stored here.
 * The public index remains disposable. All access is under LocalLibraryRepository.scanLock on IO.
 */
internal class DownloadAliasStore(private val directory: File) {
    private fun key(root: StorageRoot, slug: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest((root.serialize() + "\u0000" + slug).toByteArray())
        val digits = "0123456789abcdef"
        return buildString(64) {
            for (b in bytes) {
                append(digits[(b.toInt() ushr 4) and 15])
                append(digits[b.toInt() and 15])
            }
        }
    }

    fun exists(root: StorageRoot, slug: String): Boolean = File(directory, key(root, slug)).isFile

    fun open(root: StorageRoot, slug: String): DownloadAliases {
        val id = key(root, slug)
        val file = File(directory, id)
        if (Files.notExists(file.toPath())) return DownloadAliases(file, slug, null)
        // A broken or misplaced snapshot must never fall back to unrelated Room rows.
        val snapshot = try {
            file.inputStream().buffered().use { Json.decodeFromStream<AliasSnapshot>(it) }
        } catch (_: SerializationException) { null }
        return DownloadAliases(file, slug, snapshot?.takeIf { it.id == id }?.byPath ?: emptyMap())
    }
}

@Serializable
internal data class AliasSnapshot(val id: String, val byPath: Map<String, DownloadAlias>)

@Serializable
internal data class DownloadAlias(
    val key: String, val directory: Boolean, val size: Long, val modified: Long,
    val pendingVerification: Long? = null,
    val archive: FlatArchive? = null,
) {
    fun matches(file: FileInfo): Boolean =
        directory == file.isDirectory && (directory || size == file.sizeBytes) &&
            modified > 0 && modified == file.lastModified

    fun matches(entry: LocalFileEntity): Boolean =
        key == entry.nameKey && directory == entry.isDirectory && (directory || size == entry.sizeBytes) &&
            modified > 0 && pendingVerification == null
}

/** An isolated edit. Discarding an unsuccessful or cancelled scan leaves the previous file intact. */
internal class DownloadAliases(
    private val file: File,
    private val slug: String,
    stored: Map<String, DownloadAlias>?,
) {
    val legacy = stored == null
    private val byPath = stored.orEmpty().toMutableMap()
    private var dirty = false
    private val scannedNotes = HashSet<String>()
    private val confirmed = HashSet<String>()

    fun remember(relPath: String, info: FileInfo, key: String, archive: FlatArchive? = null) {
        val alias = DownloadAlias(key, info.isDirectory, if (info.isDirectory) 0 else info.sizeBytes, info.lastModified,
            archive = archive)
        if (byPath.put(relPath, alias) != alias) dirty = true
    }

    fun rememberExtraction(
        dir: String, platformDir: String?, dedicated: Boolean, published: Set<String>, current: List<FileInfo>,
        key: String?, now: Long,
    ): List<LocalFileEntity> {
        val members = current.filter { it.name in published }
        val group = if (dir == platformDir) flatArchive(published, members, key) else null
        val rows = ArrayList<LocalFileEntity>(members.size)
        for (file in members) {
            if (file.isDirectory) continue
            val relative = path(dir, file.name)
            val source = key ?: Rom.nameKeyOf(file.name)
            if (!dedicated && isSidecar(file.name)) {
                if (group != null && isArchiveNote(file.name)) remember(relative, file, source, group)
                continue
            }
            remember(relative, file, source, group)
            rows += LocalFileEntity(slug, file.name, source, file.sizeBytes, relative, false, true, now)
        }
        return rows
    }

    /** Reuse only the scan's existing listing. Never import an attachment from legacy rows. */
    fun scannedNote(dir: String, file: FileInfo) {
        if (!isArchiveNote(file.name) || file.isDirectory) return
        val relPath = path(dir, file.name)
        val saved = byPath[relPath] ?: return
        if (saved.archive != null && saved.matches(file)) scannedNotes.add(relPath)
    }

    fun hasArchive(rows: List<LocalFileEntity>) = rows.any { byPath[it.relPath]?.archive != null }

    /** Temporary candidates for the same live size/date verification as the game files.
     * Never store these in Room, expose them for removal, or infer them from the filename. */
    fun withArchiveNotes(dir: String, rows: List<LocalFileEntity>): List<LocalFileEntity>? {
        val group = rows.firstNotNullOfOrNull { byPath[it.relPath]?.archive } ?: return rows
        val first = rows.first()
        if (rows.any { !it.downloadedByApp || it.isDirectory || it.nameKey != first.nameKey ||
                it.relPath != path(dir, it.fileName) || isSidecar(it.fileName) || recorded(it)?.archive != group })
            return null
        val result = rows.toMutableList()
        for ((relative, saved) in byPath) {
            if (saved.archive != group) continue
            val name = relative.substringAfterLast('/')
            if (!isArchiveNote(name)) continue
            if (saved.key != first.nameKey || saved.directory || relative != path(dir, name)) return null
            result += first.copy(fileName = name, relPath = relative, sizeBytes = saved.size)
        }
        return result.takeIf { it.size == group.size && it.size > rows.size }
    }

    // v4 knows the last verification time, but has no modification timestamp. Never import
    // a file newer than its verification, and never reconstruct an already invalidated alias.
    fun identify(relPath: String, info: FileInfo, old: DownloadedFileRow?): String? {
        // v4 registered the parent of any nested path, even a shared platform folder.
        // Only a new, explicit download can prove ownership of a directory.
        if (legacy && old != null && old.relPath == relPath && old.fileName == info.name && eligible(old) &&
            !info.isDirectory && old.sizeBytes == info.sizeBytes && info.lastModified in 1..old.verifiedAt
        ) remember(relPath, info, old.nameKey)
        val saved = byPath[relPath]
        if (saved?.pendingVerification != null && !info.isDirectory && saved.size == info.sizeBytes &&
            info.lastModified in 1..saved.pendingVerification
        ) remember(relPath, info, saved.key)
        return byPath[relPath]?.takeIf { it.matches(info) }?.also { confirmed.add(relPath) }?.key
    }

    private fun eligible(old: DownloadedFileRow) = !old.isDirectory && old.nameKey.isNotBlank() &&
        !(slug == "bios" && old.relPath == old.fileName)

    /** Outside a normal scan only: import v4 entries once, with one listing per parent on SAF. */
    fun importLegacy(gateway: FileGateway, rows: List<DownloadedFileRow>) {
        if (!legacy || rows.isEmpty()) return
        for ((dir, group) in rows.groupBy { it.relPath.substringBeforeLast('/', "") }) {
            val wanted = group.filter { validIndexedPath(dir, it.fileName) && path(dir, it.fileName) == it.relPath }
                .associateBy { it.fileName }
            if (wanted.isEmpty()) continue
            val entries = try {
                gateway.listForIndex(dir)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // A disconnected provider cannot verify anything. Preserve v4 evidence for
                // the next successful listing of THIS root without authorizing any deletion.
                for (old in wanted.values) if (eligible(old)) {
                    byPath[old.relPath] = DownloadAlias(old.nameKey, false, old.sizeBytes, 0, old.verifiedAt)
                }
                continue
            }
            for (item in entries) {
                val old = wanted[item.name] ?: continue
                identify(old.relPath, item, old)
            }
        }
        dirty = true
    }

    /** Retire displaced or missing downloads only after a complete platform listing. */
    fun reconcile(dirs: List<String>, rows: List<LocalFileEntity>) {
        if (byPath.isEmpty()) return
        val retained = rows.asSequence().filter { it.downloadedByApp }.map { it.relPath }.toHashSet()
        // The index keeps one row per name: an identical name in another folder is still there.
        retained.addAll(confirmed)
        confirmed.clear()
        if (scannedNotes.isNotEmpty()) {
            val groups = retained.mapNotNullTo(HashSet()) { byPath[it]?.archive }
            for (note in scannedNotes) if (byPath[note]?.archive in groups) retained.add(note)
            scannedNotes.clear()
        }
        val stale = byPath.keys.filter { it.substringBeforeLast('/', "") in dirs && it !in retained }
        for (relPath in stale) forget(relPath)
    }

    fun recorded(entry: LocalFileEntity): DownloadAlias? =
        byPath[entry.relPath]?.takeIf { it.matches(entry) && entry.platformSlug == slug }

    fun ownedFolder(dir: String): Boolean = byPath[dir]?.directory == true

    /** A directory timestamp can remain unchanged when one of its members is overwritten. */
    fun completeFolder(dir: String, children: List<FileInfo>): Boolean {
        val expected = byPath.filterKeys { it.substringBeforeLast('/', "") == dir }
        return expected.isNotEmpty() && children.size == expected.size && children.map { it.name }.toSet().size == children.size &&
            children.all { !it.isDirectory && expected[path(dir, it.name)]?.matches(it) == true }
    }

    /** Commit the tombstone first. No filesystem mutation if the private write fails. The
     * gateway checks type, size and time again after the commit, immediately before deletion. */
    fun remove(gateway: FileGateway, entry: LocalFileEntity): Boolean {
        val alias = recorded(entry) ?: return false
        if (alias.archive != null && isArchiveNote(entry.fileName)) return false
        val dir = entry.relPath.substringBeforeLast('/', "")
        val live = gateway.infoForIndex(dir, entry.fileName) ?: return false
        if (!alias.matches(live)) return false
        if (entry.isDirectory) {
            val children = gateway.ownedFolderContents(entry.relPath) ?: return false
            if (!completeFolder(entry.relPath, children)) return false
        }
        forget(entry.relPath)
        commit()
        return gateway.deleteIndexed(dir, entry.fileName, entry.isDirectory, entry.sizeBytes, alias.modified)
    }

    fun forget(relPath: String) {
        val old = byPath.remove(relPath) ?: return
        if (old.directory) byPath.keys.removeAll { it.startsWith("$relPath/") }
        dirty = true
    }

    /** Folders that directly hold recorded downloads. An owned game folder is checked as one entry. */
    fun recordedDirs(): List<String> =
        byPath.keys.map { it.substringBeforeLast('/', "") }.distinct().filterNot(::ownedFolder)

    /** Empty snapshots are intentional tombstones if Room is older than this commit. */
    fun commit() {
        if (!dirty) return
        val parent = checkNotNull(file.parentFile)
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create private download index")
        val temp = File(parent, file.name + ".new")
        try {
            temp.outputStream().use { stream ->
                Json.encodeToStream(AliasSnapshot(file.name, byPath), stream)
                stream.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            dirty = false
        } finally {
            temp.delete()
        }
    }
}

/** A slash alone is never evidence of a dedicated game folder. */
internal fun ownsGameFolder(
    dir: String, platformDir: String?, protectedDirs: List<String>, createdOrOwned: Boolean,
    published: Set<String>, current: List<FileInfo>,
): Boolean = createdOrOwned && '/' in dir && platformDir == dir.substringBeforeLast('/') &&
    !protectedFolder(dir, protectedDirs) && published.isNotEmpty() && published.size == current.size &&
    current.map { it.name }.toSet() == published && current.all { !it.isDirectory && it.lastModified > 0 }

internal fun protectedFolder(dir: String, protectedDirs: List<String>): Boolean =
    protectedDirs.any { it.equals(dir, ignoreCase = true) || it.startsWith("$dir/", ignoreCase = true) }

/** Recheck mappings at removal, even for an old v4 row or a directory the app did not create. */
internal fun protectedRemoval(entry: LocalFileEntity, mappings: List<FolderMapping>): Boolean =
    mappings.any { mapping ->
        val folder = mapping.relDir.trimEnd('/')
        entry.relPath.equals(folder, true) ||
            (entry.isDirectory && folder.startsWith("${entry.relPath}/", true)) ||
            (mapping.platformSlug != entry.platformSlug &&
                (folder.isEmpty() || entry.relPath.startsWith("$folder/", true)))
    }
