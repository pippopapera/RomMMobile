package com.rommmobile.app.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PlatformDao {
    @Query("SELECT * FROM platforms WHERE romCount > 0 ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<PlatformEntity>>

    @Query("SELECT * FROM platforms ORDER BY name COLLATE NOCASE")
    suspend fun all(): List<PlatformEntity>

    @Query("SELECT * FROM platforms WHERE id = :id")
    suspend fun byId(id: Int): PlatformEntity?

    @Query("SELECT * FROM platforms WHERE slug = :slug")
    suspend fun bySlug(slug: String): PlatformEntity?

    @Upsert
    suspend fun upsertAll(items: List<PlatformEntity>)

    @Query("DELETE FROM platforms WHERE id NOT IN (:keep)")
    suspend fun deleteNotIn(keep: List<Int>)

    @Transaction
    suspend fun replaceAll(items: List<PlatformEntity>) {
        upsertAll(items)
        deleteNotIn(items.map { it.id })
    }

    @Query("SELECT COUNT(*) FROM platforms")
    suspend fun count(): Int
}

@Dao
interface RomDao {
    @Upsert
    suspend fun upsertAll(items: List<RomEntity>)

    @Upsert
    suspend fun upsert(item: RomEntity)

    @Query("SELECT * FROM roms WHERE id = :id")
    suspend fun byId(id: Int): RomEntity?

    @Query("SELECT * FROM roms WHERE id IN (:ids) AND hasNestedSingleFile = 1 AND filesJson IS NOT NULL")
    suspend fun nestedDetails(ids: List<Int>): List<RomEntity>

    @Query("UPDATE roms SET filesJson = NULL WHERE id = :id AND hasNestedSingleFile = 1 AND filesJson IS NOT NULL")
    suspend fun forgetNestedFile(id: Int)

    @Query("SELECT * FROM roms WHERE platformId = :platformId ORDER BY name COLLATE NOCASE, id")
    fun pagingByPlatform(platformId: Int): PagingSource<Int, RomEntity>

    /** Offline search inside one platform; [pattern] is already wrapped in % and escaped with a backslash. */
    @Query("SELECT * FROM roms WHERE platformId = :platformId AND name LIKE :pattern ESCAPE '\\' ORDER BY name COLLATE NOCASE, id")
    fun pagingByPlatformLike(platformId: Int, pattern: String): PagingSource<Int, RomEntity>

    @Query("SELECT COUNT(*) FROM roms WHERE platformId = :platformId")
    suspend fun countByPlatform(platformId: Int): Int

    @Query("DELETE FROM roms WHERE cachedAt < :olderThan")
    suspend fun prune(olderThan: Long)

    @Query("SELECT COUNT(*) FROM roms")
    suspend fun count(): Int
}

/** Only the fields used by the progress indicators and the worker's queue summary. */
data class OpenDownloadRow(
    val id: Long,
    val romId: Int,
    val title: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val state: DownloadState,
)

private const val OPEN_DOWNLOAD_FIELDS = "id, romId, title, downloadedBytes, totalBytes, state"
private const val OPEN_DOWNLOADS = "state IN ('PENDING','DOWNLOADING','VERIFYING','EXTRACTING','MOVING','PAUSED')"
private const val OPEN_FOR_ROM = "romId = :romId AND state NOT IN ('COMPLETED','FAILED','CANCELLED','SKIPPED')"

data class ReplacementTicket(val romId: Int, val createdAt: Long)

@Dao
interface DownloadDao {
    @Query("SELECT romId, createdAt FROM downloads WHERE replacementJson IS NOT NULL AND state NOT IN ('COMPLETED','SKIPPED')")
    suspend fun replacementTickets(): List<ReplacementTicket>

    @Insert
    suspend fun insert(item: DownloadEntity): Long

    @Upsert
    suspend fun upsert(item: DownloadEntity)

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun byId(id: Long): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE romId = :romId AND fileName = :fileName LIMIT 1")
    suspend fun byRomAndName(romId: Int, fileName: String): DownloadEntity?

    @Query("SELECT * FROM downloads ORDER BY CASE state WHEN 'DOWNLOADING' THEN 0 WHEN 'VERIFYING' THEN 0 WHEN 'EXTRACTING' THEN 0 WHEN 'MOVING' THEN 0 WHEN 'PENDING' THEN 1 WHEN 'PAUSED' THEN 2 WHEN 'FAILED' THEN 3 ELSE 4 END, priority DESC, createdAt ASC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT " + OPEN_DOWNLOAD_FIELDS + " FROM downloads WHERE " + OPEN_DOWNLOADS)
    fun observeOpen(): Flow<List<OpenDownloadRow>>

    /** The badge includes paused items, unlike the scheduler's countOpen(). */
    @Query("SELECT COUNT(*) FROM downloads WHERE " + OPEN_DOWNLOADS)
    fun observeOpenCount(): Flow<Int>

    @Query("SELECT " + OPEN_DOWNLOAD_FIELDS + " FROM downloads WHERE " + OPEN_FOR_ROM)
    fun observeOpenForRom(romId: Int): Flow<List<OpenDownloadRow>>

    @Query("SELECT EXISTS(SELECT 1 FROM downloads WHERE " + OPEN_FOR_ROM + ")")
    suspend fun hasOpenForRom(romId: Int): Boolean

    @Query("SELECT * FROM downloads WHERE state = 'PENDING' AND notBefore <= :now ORDER BY priority DESC, createdAt ASC LIMIT :limit")
    suspend fun nextPending(limit: Int, now: Long = System.currentTimeMillis()): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE state IN ('DOWNLOADING','VERIFYING','EXTRACTING','MOVING')")
    suspend fun active(): List<DownloadEntity>

    /** Items the scheduler still has to deal with: paused ones are not counted. */
    @Query("SELECT COUNT(*) FROM downloads WHERE state IN ('PENDING','DOWNLOADING','VERIFYING','EXTRACTING','MOVING')")
    suspend fun countOpen(): Int

    @Query("UPDATE downloads SET state = 'PENDING', error = :error, notBefore = :notBefore, updatedAt = :now WHERE id = :id")
    suspend fun scheduleRetry(id: Long, notBefore: Long, error: String?, now: Long = System.currentTimeMillis())

    @Query("UPDATE downloads SET state = :state, error = :error, updatedAt = :now WHERE id = :id")
    suspend fun setState(id: Long, state: DownloadState, error: String? = null, now: Long = System.currentTimeMillis())

    @Query("UPDATE downloads SET state = 'PENDING', error = NULL, updatedAt = :now WHERE state IN ('DOWNLOADING','VERIFYING','EXTRACTING','MOVING')")
    suspend fun requeueInterrupted(now: Long = System.currentTimeMillis())

    @Query("UPDATE downloads SET state = 'PAUSED', updatedAt = :now WHERE state IN ('PENDING','DOWNLOADING')")
    suspend fun pauseAllOpen(now: Long = System.currentTimeMillis())

    @Query("UPDATE downloads SET state = 'PENDING', error = NULL, notBefore = 0, updatedAt = :now WHERE state = 'PAUSED'")
    suspend fun resumeAllPaused(now: Long = System.currentTimeMillis())

    @Query("UPDATE downloads SET downloadedBytes = :downloaded, totalBytes = :total, updatedAt = :now WHERE id = :id")
    suspend fun setProgress(id: Long, downloaded: Long, total: Long, now: Long = System.currentTimeMillis())

    @Query("SELECT EXISTS(SELECT 1 FROM downloads WHERE targetRelDir = :dir AND fileName = :name COLLATE NOCASE AND state NOT IN ('COMPLETED','FAILED','CANCELLED','SKIPPED'))")
    suspend fun hasOpenTarget(dir: String, name: String): Boolean

    @Query("UPDATE downloads SET state = 'COMPLETED', resultPath = :resultPath, completedAt = :now, updatedAt = :now, downloadedBytes = totalBytes WHERE id = :id")
    suspend fun complete(id: Long, resultPath: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE downloads SET attempt = attempt + 1 WHERE id = :id")
    suspend fun bumpAttempt(id: Long)

    @Query("DELETE FROM downloads WHERE state IN ('COMPLETED','CANCELLED','SKIPPED')")
    suspend fun clearFinished()

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM downloads WHERE state = 'COMPLETED' ORDER BY completedAt DESC LIMIT :limit")
    suspend fun recentCompleted(limit: Int): List<DownloadEntity>

    @Query("SELECT * FROM downloads ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<DownloadEntity>
}

@Dao
interface LocalFileDao {
    @Query("DELETE FROM local_files")
    suspend fun clearIndex()

    @Query("SELECT DISTINCT nameKey FROM local_files WHERE platformSlug = :slug")
    fun observeKeys(slug: String): Flow<List<String>>

    @Query("SELECT DISTINCT platformSlug, nameKey FROM local_files")
    fun observePresence(): Flow<List<LocalPresenceRow>>

    @Query("SELECT DISTINCT platformSlug FROM local_files ORDER BY platformSlug")
    suspend fun indexedSlugs(): List<String>

    @Query("SELECT DISTINCT platformSlug FROM local_files WHERE downloadedByApp = 1")
    suspend fun downloadedSlugs(): List<String>

    @Query("SELECT fileName, relPath, nameKey, isDirectory, sizeBytes, verifiedAt FROM local_files WHERE platformSlug = :slug AND downloadedByApp = 1")
    suspend fun downloadedForScan(slug: String): List<DownloadedFileRow>

    @Query("SELECT * FROM local_files WHERE platformSlug = :slug ORDER BY fileName COLLATE NOCASE")
    fun observeBySlug(slug: String): Flow<List<LocalFileEntity>>

    @Query("SELECT * FROM local_files ORDER BY platformSlug, fileName COLLATE NOCASE")
    fun observeAll(): Flow<List<LocalFileEntity>>

    @Query("SELECT platformSlug, COUNT(*) AS count, SUM(sizeBytes) AS bytes FROM local_files GROUP BY platformSlug")
    fun observeSummary(): Flow<List<LocalSummaryRow>>

    @Query("SELECT * FROM local_files WHERE platformSlug = :slug AND fileName = :fileName COLLATE NOCASE LIMIT 1")
    suspend fun byFileName(slug: String, fileName: String): LocalFileEntity?

    @Query("SELECT * FROM local_files WHERE platformSlug = :slug AND nameKey = :nameKey")
    suspend fun byKey(slug: String, nameKey: String): List<LocalFileEntity>

    @Query("SELECT * FROM local_files WHERE platformSlug = :slug AND nameKey = :nameKey ORDER BY fileName")
    fun observeGameFiles(slug: String, nameKey: String): Flow<List<LocalFileEntity>>

    @Upsert
    suspend fun upsertAll(items: List<LocalFileEntity>)

    @Query("DELETE FROM local_files WHERE platformSlug = :slug")
    suspend fun deleteBySlug(slug: String)

    @Query("DELETE FROM local_files WHERE platformSlug = :slug AND fileName = :fileName")
    suspend fun delete(slug: String, fileName: String)

    @Transaction
    suspend fun replaceForSlug(slug: String, items: List<LocalFileEntity>) {
        deleteBySlug(slug)
        if (items.isNotEmpty()) upsertAll(items)
    }

    @Query("DELETE FROM folder_mappings WHERE platformSlug = :slug AND relDir = :dir AND source = :source AND updatedAt = :updatedAt")
    suspend fun forgetIfCurrent(slug: String, dir: String, source: MappingSource, updatedAt: Long): Int

    /** A later user choice wins, even when it points to the same folder. */
    @Transaction
    suspend fun forgetAndReplace(expected: FolderMappingEntity, items: List<LocalFileEntity>): Boolean {
        val slug = expected.platformSlug
        if (forgetIfCurrent(slug, expected.relDir, expected.source, expected.updatedAt) != 1) return false
        replaceForSlug(slug, items)
        return true
    }
}

data class LocalPresenceRow(val platformSlug: String, val nameKey: String)
data class DownloadedFileRow(
    val fileName: String, val relPath: String, val nameKey: String,
    val isDirectory: Boolean, val sizeBytes: Long,
    val verifiedAt: Long = Long.MAX_VALUE,
)
data class LocalSummaryRow(val platformSlug: String, val count: Int, val bytes: Long)

@Dao
interface FolderMappingDao {
    @Query("SELECT * FROM folder_mappings ORDER BY platformSlug")
    fun observeAll(): Flow<List<FolderMappingEntity>>

    @Query("SELECT * FROM folder_mappings")
    suspend fun all(): List<FolderMappingEntity>

    @Query("SELECT * FROM folder_mappings WHERE platformSlug = :slug")
    suspend fun bySlug(slug: String): FolderMappingEntity?

    @Query("SELECT * FROM folder_mappings WHERE platformSlug = :slug")
    fun observeBySlug(slug: String): Flow<FolderMappingEntity?>

    @Upsert
    suspend fun upsert(item: FolderMappingEntity)

    /** A slow directory listing must not supersede a selection made while it was running. */
    @Transaction
    suspend fun publishDiscovery(expected: FolderMappingEntity?, item: FolderMappingEntity): FolderMappingEntity? {
        val current = bySlug(item.platformSlug)
        if (current != expected) return current
        upsert(item)
        return item
    }

    @Query("DELETE FROM folder_mappings WHERE platformSlug = :slug")
    suspend fun delete(slug: String)

    @Query("DELETE FROM folder_mappings WHERE source != 'USER'")
    suspend fun deleteAutomatic()

    @Query("DELETE FROM folder_mappings")
    suspend fun deleteAll()

    @Query("UPDATE folder_mappings SET fileCount = :count WHERE platformSlug = :slug AND relDir = :dir AND updatedAt = :revision AND fileCount = :previous")
    suspend fun setFileCount(slug: String, dir: String, revision: Long, previous: Int, count: Int)
}

@Dao
interface CollectionDao {
    @Query("SELECT * FROM collections WHERE kind = :kind AND (:virtualType IS NULL OR virtualType = :virtualType) ORDER BY sortOrder, name COLLATE NOCASE")
    fun observeByKind(kind: CollectionKind, virtualType: String?): Flow<List<CollectionEntity>>

    @Query("SELECT * FROM collections WHERE key = :key")
    suspend fun byKey(key: String): CollectionEntity?

    @Upsert
    suspend fun upsertAll(items: List<CollectionEntity>)

    @Query("SELECT * FROM collections WHERE key IN (:keys)")
    suspend fun byKeys(keys: List<String>): List<CollectionEntity>

    @Query("SELECT key FROM collections WHERE kind = :kind")
    suspend fun keysOf(kind: CollectionKind): List<String>

    @Query("DELETE FROM collections WHERE key IN (:keys)")
    suspend fun deleteKeys(keys: List<String>)

    @Transaction
    suspend fun replaceKind(kind: CollectionKind, items: List<CollectionEntity>) {
        check(kind != CollectionKind.VIRTUAL)
        upsertAll(items)
        // Android 8–10 limit the number of variables in each statement.
        val keep = items.mapTo(HashSet(items.size)) { it.key }
        val stale = keysOf(kind).filterNot { it in keep }
        stale.chunked(500).forEach { deleteKeys(it) }
    }

    @Update
    suspend fun updateVirtual(items: List<CollectionEntity>): Int

    @Insert
    suspend fun insertVirtual(items: List<CollectionEntity>)

    @Transaction
    suspend fun commitVirtual(added: List<CollectionEntity>, changed: List<CollectionEntity>, stale: List<String>) {
        // The comparison has already identified existing keys. Avoid an insert constraint
        // failure for every update and keep the original SQLite row ids.
        if (added.isNotEmpty()) insertVirtual(added)
        if (changed.isNotEmpty()) check(updateVirtual(changed) == changed.size)
        stale.chunked(500).forEach { deleteKeys(it) }
    }
}

internal fun changedCollections(
    batch: List<CollectionEntity>,
    stored: List<CollectionEntity>,
): List<CollectionEntity> {
    val latest = stored.associateByTo(HashMap()) { it.key }
    return batch.filter { latest.put(it.key, it) != it }
}

@Dao
interface RecentSearchDao {
    @Query("SELECT * FROM recent_searches ORDER BY at DESC LIMIT 12")
    fun observeRecent(): Flow<List<RecentSearchEntity>>

    @Upsert
    suspend fun upsert(item: RecentSearchEntity)

    @Query("DELETE FROM recent_searches WHERE term = :term")
    suspend fun delete(term: String)

    @Query("DELETE FROM recent_searches")
    suspend fun clear()
}
