package com.rommmobile.app.data.repo

import android.content.Context
import com.rommmobile.app.core.storage.FileGateway
import com.rommmobile.app.core.storage.FileInfo
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.storage.infoForIndex
import com.rommmobile.app.core.storage.listForIndex
import com.rommmobile.app.core.util.FileLogger
import com.rommmobile.app.data.db.DownloadedFileRow
import com.rommmobile.app.data.db.FolderMappingEntity
import com.rommmobile.app.data.db.LocalFileDao
import com.rommmobile.app.data.db.LocalFileEntity
import com.rommmobile.app.data.db.LocalPresenceRow
import com.rommmobile.app.data.db.LocalSummaryRow
import com.rommmobile.app.data.db.MappingSource
import com.rommmobile.app.data.db.ReplacementTicket
import com.rommmobile.app.data.mapping.FolderMapping
import com.rommmobile.app.data.mapping.MappingRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Index of what is physically on the device. Rebuilt incrementally: one platform at a time,
 * at start-up, after each download and on demand from settings. Presence badges on cards
 * read from this table, never from the filesystem on the UI path.
 */
@Singleton
class LocalLibraryRepository @Inject constructor(
    private val dao: LocalFileDao,
    private val mapping: MappingRepository,
    private val platforms: PlatformRepository,
    private val log: FileLogger,
    @ApplicationContext context: Context,
) {
    private val scanLock = Mutex()
    private val roots = IndexRoot()
    private val aliases by lazy { DownloadAliasStore(File(context.noBackupFilesDir, "download-aliases-v1")) }
    internal val proofs by lazy { ReplacementProofs(File(context.noBackupFilesDir, "replacement-proofs-v1")) }
    internal val rootGeneration: Long get() = roots.generation

    /** Relative entries and download aliases are meaningful only within one ROM root. */
    suspend fun setRoot(root: StorageRoot) = withContext(Dispatchers.IO) {
        scanLock.withLock {
            val old = mapping.gateway()
            if (old != null && old.root != root) {
                for (slug in dao.downloadedSlugs()) {
                    if (!aliases.exists(old.root, slug)) try {
                        aliases.open(old.root, slug).apply {
                            importLegacy(old, dao.downloadedForScan(slug))
                            commit()
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        // An ejected card must not prevent selecting a usable root.
                        log.w("LocalLib", "Cannot verify legacy downloads: ${failure.javaClass.simpleName}")
                    }
                }
            }
            roots.select(old?.root == root, dao::clearIndex) { mapping.setStorageRoot(root) }
            // Choosing the same root again renews its access: only the folders that are gone are recomputed.
            if (old == null || old.root != root) mapping.resetAutomatic()
            else for (gone in mapping.missingAutomatic(old))
                dao.forgetIfCurrent(gone.platformSlug, gone.relDir, gone.source, gone.updatedAt)
        }
    }

    /**
     * Set of normalized name keys present for the platform; cheap to diff in the UI. Room
     * invalidates per TABLE, so every platform's rescan re-runs every observer: the
     * distinctUntilChanged is what keeps a scan of twenty consoles from rebuilding the one list
     * on screen twenty times.
     */
    fun presenceKeys(platformSlug: String): Flow<Set<String>> =
        dao.observeKeys(platformSlug).map<List<String>, Set<String>> { it.toHashSet() }.distinctUntilChanged()
            .flowOn(Dispatchers.Default).buffer(0)

    /** slug -> name keys, for mixed-platform lists (collections, search). */
    fun presenceMap(): Flow<Map<String, Set<String>>> = dao.observePresence().map<List<LocalPresenceRow>, Map<String, Set<String>>> { rows ->
        val out = HashMap<String, HashSet<String>>()
        for (r in rows) out.getOrPut(r.platformSlug) { HashSet() }.add(r.nameKey)
        out
    }.distinctUntilChanged().flowOn(Dispatchers.Default).buffer(0)

    fun files(platformSlug: String): Flow<List<LocalFileEntity>> = dao.observeBySlug(platformSlug)
    fun allFiles(): Flow<List<LocalFileEntity>> = dao.observeAll()
    fun installedFiles(rom: Rom): Flow<List<LocalFileEntity>> =
        dao.observeGameFiles(rom.platformSlug, rom.nameKey).distinctUntilChanged()
    fun summary(): Flow<List<LocalSummaryRow>> = dao.observeSummary()

    /** Only after explicit user confirmation. Never queue a replacement if its record cannot be saved. */
    internal suspend fun saveApproval(
        gateway: FileGateway, slug: String, key: String, name: String, approved: RomReplacement, ticket: ReplacementTicket,
    ): Boolean = withContext(Dispatchers.IO) {
        scanLock.withLock {
            if (!mapping.stillUses(gateway.root)) return@withLock false
            val evidence = ReplacementEvidence()
            val current = checkedReplacement(gateway, approved.dir, name, approved.extract, dao.byKey(slug, key),
                ticket.createdAt, evidence) { aliases.open(gateway.root, slug) }
            if (!current.permits(approved, name)) return@withLock false
            proofs.save(ticket, evidence)
            true
        }
    }

    /** Ignore stale index rows if a frontend removed a game outside RomMMobile. */
    internal suspend fun installation(
        gateway: FileGateway, slug: String, key: String, dir: String, name: String, extract: Boolean,
        ticket: ReplacementTicket? = null,
    ): Installation =
        withContext(Dispatchers.IO) {
            if (ticket != null) return@withContext scanLock.withLock {
                if (!mapping.stillUses(gateway.root)) return@withLock Installation.Ambiguous
                val rows = dao.byKey(slug, key)
                proofs.check(ticket) { evidence ->
                    checkedReplacement(gateway, dir, name, extract, rows, ticket.createdAt, evidence) {
                        aliases.open(gateway.root, slug)
                    }
                }
            }
            val indexed = dao.byKey(slug, key)
            if (extract && indexed.any { it.downloadedByApp && !it.isDirectory }) {
                val proposal = scanLock.withLock {
                    if (!mapping.stillUses(gateway.root)) return@withLock Installation.Ambiguous
                    val book = try {
                        aliases.open(gateway.root, slug)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        return@withLock Installation.Ambiguous
                    }
                    if (!book.hasArchive(indexed)) return@withLock null
                    checkedReplacement(gateway, dir, name, true, dao.byKey(slug, key), Long.MAX_VALUE) { book }
                }
                if (proposal != null) return@withContext proposal
            }
            val entries = indexed.filter { gateway.exists(it.relPath.substringBeforeLast('/', ""), it.fileName) }
            installationFor(gateway.root.serialize(), dir, name, extract, entries, gateway::list)
        }

    /** A short title alone is not evidence of which variant a file belongs to. */
    internal suspend fun knownOtherVariant(slug: String, key: String, dir: String, name: String): Boolean {
        val indexed = dao.byFileName(slug, name) ?: return false
        return indexed.downloadedByApp && !indexed.isDirectory && indexed.relPath == path(dir, name) &&
            indexed.nameKey != key && indexed.nameKey != Rom.nameKeyOf(name)
    }

    internal suspend fun hasUnidentifiedCopy(
        gateway: FileGateway, slug: String, key: String, dir: String, alternates: List<String>,
    ): Boolean = withContext(Dispatchers.IO) {
        alternates.any { gateway.exists(dir, it) && !knownOtherVariant(slug, key, dir, it) }
    }

    /** Manual scans use the same discovery as sync, including offline, from the Room cache. */
    suspend fun rescanAll() = sync(platforms.all())

    suspend fun sync(platforms: List<Platform>) = withContext(Dispatchers.IO) {
        val gw = mapping.gateway() ?: return@withContext
        // Do not let a registration slip between listing the root and pruning missing folders.
        // Release the lock before the (potentially large) per-platform scans.
        val (targets, mapped) = scanLock.withLock {
            val candidates = try {
                mapping.candidateDirs(platforms, gw)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                log.w("LocalLib", "Cannot discover ROM folders", failure)
                return@withContext
            }
            val renamed = renamedFolders(platforms, mapping.observeAll().first(), candidates)
            if (renamed.isNotEmpty()) mapping.discoverAll(renamed, gw)
            val mappings = mapping.observeAll().first()
            val plan = indexTargets(platforms, mappings, candidates, dao.indexedSlugs())
            if (!mapping.stillUses(gw.root)) return@withContext
            // After a root change Room can be empty, even if a previously known folder vanished.
            for (p in platforms) if (plan[p.slug].isNullOrEmpty()) {
                // Rows of an older version are the only evidence left, and are about to be deleted.
                val previous = if (p.slug !in plan || aliases.exists(gw.root, p.slug)) emptyList()
                    else dao.downloadedForScan(p.slug)
                if (previous.isEmpty() && !aliases.exists(gw.root, p.slug)) continue
                try {
                    val book = aliases.open(gw.root, p.slug)
                    recheckUnassigned(p.slug, gw, previous, System.currentTimeMillis(), book, ::isSidecar)
                    book.commit()
                } catch (failure: java.io.IOException) {
                    log.w("LocalLib", "Cannot recheck unassigned downloads")
                    return@withContext
                }
            }
            for ((slug, dirs) in plan) if (dirs.isEmpty()) dao.deleteBySlug(slug)
            plan to mappings.mapTo(HashSet()) { it.platformSlug }
        }
        for ((slug, dirs) in targets) if (dirs.isNotEmpty()) rescan(slug, dirs, gw, wasMapped = slug in mapped)
    }

    suspend fun rescan(platformSlug: String) {
        val gw = mapping.gateway() ?: return
        val m = mapping.get(platformSlug) ?: return
        rescan(platformSlug, listOf(m.relDir), gw)
    }

    /** Forget only after scanning the folders that would be used without the override. */
    suspend fun forgetMapping(slug: String) {
        val generation = rootGeneration
        val previous = mapping.snapshot(slug) ?: return
        val platform = platforms.bySlug(slug) ?: return
        val gw = mapping.gateway() ?: return
        withContext(Dispatchers.IO) {
            scanLock.withLock {
                if (generation != rootGeneration) return@withLock
                val dirs = try {
                    mapping.candidateDirs(listOf(platform), gw)[slug].orEmpty()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    log.w("LocalLib", "Cannot discover ROM folders", failure)
                    return@withLock
                }
                scanLocked(slug, dirs, gw, wasMapped = true, forget = previous)
            }
        }
    }

    private suspend fun rescan(
        platformSlug: String, relDirs: List<String>, gw: FileGateway, wasMapped: Boolean = true,
    ) = withContext(Dispatchers.IO) {
        scanLock.withLock {
            scanLocked(platformSlug, relDirs, gw, wasMapped)
        }
    }

    private suspend fun scanLocked(
        platformSlug: String, relDirs: List<String>, gw: FileGateway, wasMapped: Boolean, forget: FolderMappingEntity? = null,
    ) {
        val now = System.currentTimeMillis()
        // Only app downloads can carry a release key different from the physical filename.
        val book: DownloadAliases
        val rows = try {
            book = aliases.open(gw.root, platformSlug)
            val previous = if (book.legacy) dao.downloadedForScan(platformSlug) else emptyList()
            if (forget != null && previous.isNotEmpty()) {
                // Preserve legacy download names outside the new scan before replacing their Room rows.
                book.importLegacy(gw, previous.filter { it.relPath.substringBeforeLast('/', "") !in relDirs })
            }
            readIndexRows(platformSlug, relDirs, gw, previous, now, book, ::isSidecar)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // A partial scan would lose the link between clean names and server releases.
            log.w("LocalLib", "scan failed for $platformSlug", failure)
            return
        }
        if (!mapping.stillUses(gw.root)) return
        // A settings change can remap this platform after the scan plan was built.
        if (forget != null) {
            val current = mapping.snapshot(platformSlug) ?: return
            if (current.updatedAt != forget.updatedAt || current.relDir != forget.relDir || current.source != forget.source) return
        } else if (!scanStillApplies(wasMapped, relDirs, mapping.get(platformSlug))) return
        currentCoroutineContext().ensureActive()
        book.reconcile(relDirs, rows)
        try {
            book.commit()
        } catch (failure: java.io.IOException) {
            log.w("LocalLib", "Cannot save download aliases")
            return
        }
        currentCoroutineContext().ensureActive()
        if (forget == null) dao.replaceForSlug(platformSlug, rows)
        else if (!dao.forgetAndReplace(forget, rows)) return
        log.i("LocalLib", "$platformSlug: ${rows.size} entries in ${relDirs.joinToString()}")
    }

    internal suspend fun stagingParentForReplacement(
        gateway: FileGateway, slug: String, key: String, dir: String,
    ): String? = scanLock.withLock {
        if (!mapping.stillUses(gateway.root)) return@withLock null
        val rows = dao.byKey(slug, key)
        replacementStageParent(dir, rows, mapping.observeAll().first())
    }

    /** No lock while decompressing. Keep the final destination check, moves and index
     * publication together so a scan cannot observe a half-updated game directory. */
    internal suspend fun <T : Any> publishReplacement(
        gateway: FileGateway, slug: String, key: String, archiveName: String, approved: RomReplacement,
        ticket: ReplacementTicket, stagingParent: String, move: suspend () -> T,
    ): T? = scanLock.withLock {
        if (!mapping.stillUses(gateway.root)) return@withLock null
        val rows = dao.byKey(slug, key)
        if (replacementStageParent(approved.dir, rows, mapping.observeAll().first()) != stagingParent)
            return@withLock null
        val current = proofs.check(ticket) { evidence ->
            checkedReplacement(gateway, approved.dir, archiveName, true, rows, ticket.createdAt, evidence) {
                aliases.open(gateway.root, slug)
            }
        }
        if (!current.permits(approved, archiveName)) return@withLock null
        val result = move()
        registerLocked(gateway, slug, approved.dir, approved.names, key, singleFileSize = null, newFolder = false)
        result
    }

    /** Called by the download engine right after a successful move: instant badge, no rescan. */
    internal suspend fun registerDownloaded(
        gateway: FileGateway, slug: String, dir: String, names: List<String>,
        sourceNameKey: String?, singleFileSize: Long? = null, newFolder: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        scanLock.withLock { registerLocked(gateway, slug, dir, names, sourceNameKey, singleFileSize, newFolder) }
    }

    private suspend fun registerLocked(
        gateway: FileGateway, slug: String, dir: String, names: List<String>,
        sourceNameKey: String?, singleFileSize: Long?, newFolder: Boolean,
    ) {
        try {
            val active = mapping.stillUses(gateway.root)
            val rows = ArrayList<LocalFileEntity>(names.size + 1)
            val now = System.currentTimeMillis()
            val book = aliases.open(gateway.root, slug)
            if (active && book.legacy) book.importLegacy(gateway, dao.downloadedForScan(slug))
            fun add(relPath: String, file: FileInfo, key: String?) {
                val nameKey = key ?: Rom.nameKeyOf(file.name)
                book.remember(relPath, file, nameKey)
                rows += LocalFileEntity(slug, file.name, nameKey, if (file.isDirectory) 0 else file.sizeBytes,
                    relPath, file.isDirectory, downloadedByApp = true, verifiedAt = now)
            }
            if (singleFileSize != null) {
                val file = gateway.infoForIndex(dir, names.single()) ?: return
                if (file.isDirectory || file.sizeBytes != singleFileSize) return
                add(path(dir, file.name), file, sourceNameKey)
            } else {
                val current = gateway.listForIndex(dir)
                val published = names.toSet()
                val mappings = mapping.observeAll().first()
                val protected = mappings.map { it.relDir }
                val parent = mappings.firstOrNull { it.platformSlug == slug }?.relDir
                val dedicated = active && ownsGameFolder(dir, parent, protected,
                    newFolder || book.ownedFolder(dir), published, current)
                if (book.ownedFolder(dir)) book.forget(dir)
                rows += book.rememberExtraction(dir, parent, dedicated, published, current, sourceNameKey, now)
                if (dedicated) {
                    val folder = gateway.infoForIndex(dir.substringBeforeLast('/'), dir.substringAfterLast('/'))
                    if (folder?.isDirectory == true && folder.lastModified > 0) {
                        // As after a scan: one game folder in Room, all its members in private metadata.
                        rows.clear()
                        add(dir, folder, sourceNameKey)
                    }
                }
            }
            book.commit()
            // A transfer completed on the previous volume. Its alias belongs there, never in B.
            if (active && rows.isNotEmpty()) dao.upsertAll(rows)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // The download is already published. A metadata error must never retry the transfer.
            log.w("LocalLib", "Cannot archive download metadata: ${failure.javaClass.simpleName}")
        }
    }

    /**
     * Removes one indexed file from the device. Irreversible and it does not ask, so every caller
     * has to confirm first. External files can still be removed individually. A directory
     * needs a verified list of its contents, even if a rescan has discarded its old alias.
     */
    suspend fun deleteEntry(entry: LocalFileEntity, generation: Long = rootGeneration): Boolean = withContext(Dispatchers.IO) {
        scanLock.withLock {
            if (generation != rootGeneration) return@withLock false
            try {
                val current = dao.byKey(entry.platformSlug, entry.nameKey)
                    .singleOrNull { it.fileName == entry.fileName } ?: return@withLock false
                if (!entry.matchesIndex(current)) return@withLock false
                val gw = mapping.gateway() ?: return@withLock false
                val dir = entry.relPath.substringBeforeLast('/', "")
                if (protectedRemoval(entry, mapping.observeAll().first())) return@withLock false
                val ok = if (entry.downloadedByApp) {
                    val book = aliases.open(gw.root, entry.platformSlug)
                    if (book.legacy) book.importLegacy(gw, dao.downloadedForScan(entry.platformSlug))
                    book.remove(gw, entry)
                } else gw.deleteIndexed(dir, entry.fileName, false, entry.sizeBytes)
                if (ok) dao.delete(entry.platformSlug, entry.fileName)
                ok
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                log.w("LocalLib", "Could not remove indexed entry: ${failure.javaClass.simpleName}")
                false
            }
        }
    }

    /** Every file on the device that belongs to this game. */
    suspend fun entriesFor(platformSlug: String, nameKey: String): List<LocalFileEntity> =
        withContext(Dispatchers.IO) { dao.byKey(platformSlug, nameKey) }

    /** Deletes a game from the device, server untouched. @return how many files went. */
    suspend fun deleteGame(platformSlug: String, nameKey: String, generation: Long): Int =
        if (generation != rootGeneration) 0 else entriesFor(platformSlug, nameKey).count { deleteEntry(it, generation) }
}

/** Called under scanLock. Forget only database rows, never files, before publishing a
 * different storage root. Invalidate outstanding selections even if the user later returns.
 */
internal class IndexRoot {
    @Volatile var generation: Long = 0
        private set

    suspend fun select(unchanged: Boolean, clear: suspend () -> Unit, publish: suspend () -> Unit) {
        if (unchanged) return
        clear()
        generation++
        publish()
    }
}

// Older versions registered firmware by leaf name under the ROM root, losing its actual
// absolute destination. Never interpret that record as permission to delete a namesake.
private val LocalFileEntity.ambiguousFirmware: Boolean
    get() = platformSlug == "bios" && downloadedByApp && !isDirectory && relPath == fileName

internal fun LocalFileEntity.matchesIndex(current: LocalFileEntity): Boolean =
    !ambiguousFirmware && !current.ambiguousFirmware &&
        (!isDirectory || downloadedByApp) &&
        platformSlug == current.platformSlug && nameKey == current.nameKey && fileName == current.fileName &&
        downloadedByApp == current.downloadedByApp &&
        relPath == current.relPath && relPath == path(relPath.substringBeforeLast('/', ""), fileName) &&
        isDirectory == current.isDirectory && (isDirectory || sizeBytes == current.sizeBytes)

/** A scan scheduled for a saved folder must not reinstate it after a user forgets it. */
internal fun scanStillApplies(wasMapped: Boolean, dirs: List<String>, current: FolderMapping?): Boolean =
    if (current == null) !wasMapped else current.relDir == dirs.singleOrNull()

/** Automatic assignments to check again: the only candidate now has another name. Shared storage
 * ignores case, so a folder that differs only by case is still the one its downloads belong to. */
internal fun renamedFolders(
    platforms: List<Platform>, mappings: List<FolderMapping>, candidates: Map<String, List<String>>,
): List<Platform> {
    val slugs = mappings.asSequence().filter { it.source != MappingSource.USER }
        .filter { m -> candidates[m.platformSlug]?.singleOrNull()?.let { !it.equals(m.relDir, ignoreCase = true) } == true }
        .mapTo(HashSet()) { it.platformSlug }
    return if (slugs.isEmpty()) emptyList() else platforms.filter { it.slug in slugs }
}

/** Empty lists mark verified disappearances. A cache miss is not evidence that a folder vanished. */
internal fun indexTargets(
    platforms: List<Platform>,
    mappings: List<FolderMapping>,
    candidates: Map<String, List<String>>,
    indexed: List<String>,
): Map<String, List<String>> = buildMap {
    for (mapping in mappings) put(mapping.platformSlug, listOf(mapping.relDir))
    for ((slug, dirs) in candidates) if (slug !in this) put(slug, dirs)
    val checked = platforms.mapTo(HashSet()) { it.slug }
    for (slug in indexed) if (slug in checked && slug !in this) put(slug, emptyList())
}

/**
 * No folder serves this platform now, but its downloads can still be where they were saved: the
 * user may select that folder again. Retire only what a complete listing no longer confirms.
 * Nothing here makes a file visible or removable: that still needs a scan of an assigned folder.
 */
internal fun recheckUnassigned(
    slug: String, gateway: FileGateway, downloaded: List<DownloadedFileRow>,
    now: Long, aliases: DownloadAliases, isSidecar: (String) -> Boolean,
) {
    if (aliases.legacy) return aliases.importLegacy(gateway, downloaded)
    for (dir in aliases.recordedDirs()) {
        val rows = try {
            readIndexRows(slug, listOf(dir), gateway, emptyList(), now, aliases, isSidecar)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            continue // An unreadable folder proves nothing.
        }
        aliases.reconcile(listOf(dir), rows)
    }
}

internal fun readIndexRows(
    slug: String, dirs: List<String>, gateway: FileGateway, downloaded: List<DownloadedFileRow>,
    now: Long, aliases: DownloadAliases, isSidecar: (String) -> Boolean,
): List<LocalFileEntity> {
    val previous = downloaded.associateBy { it.fileName }
    val rows = LinkedHashMap<String, LocalFileEntity>()
    for (dir in dirs) {
        for (file in gateway.listForIndex(dir)) {
            val name = file.name
            if (isSidecar(name)) {
                aliases.scannedNote(dir, file)
                continue
            }
            val relPath = path(dir, name)
            val installed = aliases.identify(relPath, file, previous[name])
            // Same filename in two candidate folders: prefer the known download's exact path.
            if (installed == null && name in rows) continue
            rows[name] = LocalFileEntity(
                platformSlug = slug,
                fileName = name,
                nameKey = installed ?: if (file.isDirectory) name.lowercase().trim() else Rom.nameKeyOf(name),
                sizeBytes = file.sizeBytes,
                relPath = relPath,
                isDirectory = file.isDirectory,
                downloadedByApp = installed != null,
                verifiedAt = now,
            )
        }
    }
    return rows.values.toList()
}
