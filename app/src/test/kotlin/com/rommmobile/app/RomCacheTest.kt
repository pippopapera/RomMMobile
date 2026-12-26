package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.data.api.RomDto
import com.rommmobile.app.data.api.RomFileDto
import com.rommmobile.app.data.db.RomDao
import com.rommmobile.app.data.db.RomEntity
import com.rommmobile.app.data.repo.RomCache
import com.rommmobile.app.data.repo.RomFile
import com.rommmobile.app.data.repo.downloadNames
import com.rommmobile.app.data.repo.libraryKey
import com.rommmobile.app.data.repo.originalFileName
import com.rommmobile.app.data.repo.prepare
import com.rommmobile.app.data.repo.toEntity
import com.rommmobile.app.data.repo.toModel
import com.rommmobile.app.di.AppModule
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test

class RomCacheTest {
    private val json = AppModule.json()
    private val lan = "http://user:secret@nas.local/romm"
    private var server = lan
    private val dao = MemoryDao()
    private val cache = RomCache(dao, json) { server }
    private val fileName = "Travel (Italy) (Rev 1).gba"
    private val summary = RomDto(
        id = 106, platformId = 1, platformSlug = "gba", platformFsSlug = "gba",
        name = "Travel", fsName = "Travel v1.2", fsNameNoExt = "Travel v1.2", fsExtension = "",
        fsSizeBytes = 32768, hasNestedSingleFile = true, hasSimpleSingleFile = false,
        md5Hash = "ab".repeat(16), sha1Hash = "cd".repeat(20), crcHash = "f0123456",
    )
    private val member = RomFileDto(1060, romId = 106, fileName = fileName, fileSizeBytes = 32768, isTopLevel = false)
    private val full = summary.copy(files = listOf(member))
    private val row get() = dao.data.getValue(106)
    private val offline get() = row.toModel("https://tunnel.example/romm", json, libraryKey(server))

    private suspend fun detail(dto: RomDto = full, request: RomCache.Request = cache.begin(106)) =
        try { cache.detail(request, dto.prepare(json, 10, request.source)) }
        finally { cache.end(request) }

    private suspend fun page(
        dto: RomDto = summary,
        request: RomCache.Request = cache.begin(),
        target: RomCache = cache,
    ) {
        try {
            val item = dto.prepare(json, 20, request.source)
            val versions = item.nestedVersion?.let { mapOf(dto.id to it) }.orEmpty()
            target.page(request, listOf(item.entity), versions)
        } finally { target.end(request) }
    }

    @Test fun travelSurvivesFreshSummaryAndProcessRestartWithBothNamingModes() = runBlocking {
        detail()
        val saved = row.filesJson
        val reopened = RomCache(dao, json) { server }
        page(summary.copy(name = "Travel: new", summary = "new description"), reopened.begin(), reopened)
        assertThat(row.filesJson).isEqualTo(saved)
        assertThat(row.cachedAt).isEqualTo(20)
        assertThat(offline.summary).isEqualTo("new description")
        assertThat(offline.originalFileName()).isEqualTo(fileName)
        assertThat(offline.downloadNames(true)?.requested).isEqualTo(fileName)
        assertThat(offline.downloadNames(false)?.requested).isEqualTo("Travel new.gba")
        assertThat(offline.nameKey).isEqualTo("travel v1.2")
        assertThat(summary.prepare(json, 20).toModel(lan).files).isEmpty()
    }

    @Test fun oldReaderUnderstandsNewArrayAndUnscopedLegacyNamesAreNotCarriedForward() = runBlocking {
        detail()
        val stored = requireNotNull(row.filesJson)
        assertThat(stored).doesNotContain("secret")
        assertThat(stored).doesNotContain("nas.local")
        assertThat(json.decodeFromString<List<RomFile>>(stored)).isEqualTo(offline.files)
        dao.upsert(full.toEntity(json, 0))
        assertThat(offline.originalFileName()).isEqualTo(fileName)
        page()
        assertThat(offline.originalFileName()).isNull()
    }

    @Test fun changedIdentityOrContentNeverReusesAMember() = runBlocking {
        for (incoming in listOf(
            summary.copy(fsName = "Travel v1.3"), summary.copy(fsNameNoExt = "v1.3"),
            summary.copy(platformId = 9), summary.copy(platformSlug = "nds"),
            summary.copy(fsSizeBytes = 777), summary.copy(revision = "2"),
            summary.copy(sha1Hash = "aa".repeat(20)), summary.copy(crcHash = "aaaaaaaa"),
            summary.copy(md5Hash = null), summary.copy(updatedAt = "2026-03-01T10:00:00Z"),
            summary.copy(createdAt = "2024-01-01T11:00:00Z"), summary.copy(hasMultipleFiles = true),
            summary.copy(hasNestedSingleFile = false), summary.copy(missingFromFs = true),
        )) {
            detail()
            page(incoming)
            assertThat(row.filesJson).isNull()
            page()
            assertThat(offline.files).isEmpty()
        }
    }

    @Test fun unversionedOrMalformedCannotBePromotedButTimestampWithoutHashesWorks() = runBlocking {
        val bare = summary.copy(sha1Hash = null, md5Hash = null)
        for (dto in listOf(bare, bare.copy(sha1Hash = "not-a-hash"), bare.copy(md5Hash = "0".repeat(32)),
            summary.copy(fsSizeBytes = 0))) {
            detail(dto.copy(files = listOf(member)))
            assertThat(offline.originalFileName()).isEqualTo(fileName)
            page(dto)
            assertThat(offline.files).isEmpty()
        }
        val dated = bare.copy(updatedAt = "2026-03-01T10:00:00Z")
        detail(dated.copy(files = listOf(member)))
        page(dated)
        assertThat(offline.originalFileName()).isEqualTo(fileName)
        page(dated.copy(updatedAt = "2026-03-01T10:00:01Z"))
        assertThat(offline.files).isEmpty()
        dao.upsert(row.copy(filesJson = "[{broken"))
        page()
        assertThat(offline.files).isEmpty()
    }

    @Test fun newerAuthoritativeAnswersCanRenameOrForgetAMember() = runBlocking {
        detail()
        detail(full.copy(files = listOf(member.copy(fileName = "Travel.gba"))))
        page()
        assertThat(offline.originalFileName()).isEqualTo("Travel.gba")
        detail(summary)
        page()
        assertThat(offline.files).isEmpty()
        detail()
        detail(full.copy(missingFromFs = true))
        assertThat(offline.files).isEmpty()
        detail()
        val deleted = cache.begin(106)
        try { cache.notFound(deleted) } finally { cache.end(deleted) }
        page()
        assertThat(offline.files).isEmpty()
    }

    @Test fun lateStalePageCannotRevertNewerDetailEvenWithLaterWallClock() = runBlocking {
        val oldPage = cache.begin()
        detail()
        page(summary.copy(name = "stale", missingFromFs = true), oldPage)
        assertThat(row.cachedAt).isEqualTo(10)
        assertThat(offline.name).isEqualTo("Travel")
        assertThat(offline.originalFileName()).isEqualTo(fileName)
    }

    @Test fun overlappingPagesProtectShapeChangesWithoutDiscardingUnrelatedRows() = runBlocking {
        val flat = summary.copy(hasNestedSingleFile = false, fsName = "Travel.gba")
        for (replacement in listOf(flat, flat.copy(hasMultipleFiles = true), summary.copy(missingFromFs = true))) {
            detail()
            val older = cache.begin()
            try {
                val stale = full.prepare(json, 100, older.source)
                val unrelated = flat.copy(id = 200).prepare(json, 100, older.source)
                page(replacement)
                assertThat(older.skippedIds).containsExactly(106)
                cache.page(older, listOf(stale.entity, unrelated.entity), mapOf(106 to stale.nestedVersion!!))
                assertThat(row).isEqualTo(replacement.toEntity(json, 20))
                assertThat(dao.data.remove(200)).isEqualTo(unrelated.entity)
            } finally { cache.end(older) }
        }
        val single = cache.begin()
        page(flat, single)
        assertThat(single.skippedIds).isNull()
    }

    @Test fun lateDeletedOrRenamedDetailCannotUndoANewerDetail() = runBlocking {
        val obsolete = cache.begin(106)
        detail()
        try { cache.notFound(obsolete) } finally { cache.end(obsolete) }
        assertThat(offline.originalFileName()).isEqualTo(fileName)
        val beforeDeletion = cache.begin(106)
        val deleted = cache.begin(106)
        try { cache.notFound(deleted) } finally { cache.end(deleted) }
        detail(full, beforeDeletion)
        assertThat(offline.files).isEmpty()
    }

    @Test fun lateDetailOnlyFillsMissingMemberOfAnIdenticalNewerSummary() = runBlocking {
        val first = cache.begin(106)
        page(summary.copy(name = "fresh"))
        detail(full, first)
        assertThat(row.cachedAt).isEqualTo(20)
        assertThat(offline.name).isEqualTo("fresh")
        assertThat(offline.originalFileName()).isEqualTo(fileName)
        val second = cache.begin(106)
        page(summary.copy(fsSizeBytes = 321))
        detail(full, second)
        assertThat(offline.files).isEmpty()
        assertThat(offline.sizeBytes).isEqualTo(321)
        val third = cache.begin(106)
        detail(summary)
        detail(full, third)
        assertThat(offline.files).isEmpty()
    }

    @Test fun lateOrdinaryAndMultiFileDetailsStillReachTheCallerAndTheCache() = runBlocking {
        val flat = summary.copy(hasNestedSingleFile = false, fsName = "Travel.gba")
        val multi = flat.copy(hasMultipleFiles = true, fsName = "Travel folder")
        for (dto in listOf(flat.copy(files = listOf(member)),
            multi.copy(files = listOf(member, member.copy(id = 1061, fileName = "Disc 2.bin"))))) {
            val request = cache.begin(106)
            page(dto.copy(files = emptyList()), cache.begin())
            val delivered = detail(dto, request).toModel(lan, json)
            assertThat(delivered.files).hasSize(dto.files.size)
            assertThat(offline.files).isEqualTo(delivered.files)
        }
    }

    @Test fun lateDetailCanUpdateAnEarlierMemberEvenIfAnInterveningSummaryReusedIt() = runBlocking {
        detail()
        val request = cache.begin(106)
        page()
        detail(full.copy(files = listOf(member.copy(fileName = "Renamed.gba"))), request)
        assertThat(offline.originalFileName()).isEqualTo("Renamed.gba")
    }

    @Test fun switchingLibraryDuringFetchCannotLeakOrReplaceAnotherLibraryMember() = runBlocking {
        detail()
        val oldRequest = cache.begin()
        server = "http://nas.local/other"
        assertThat(offline.files).isEmpty()
        page()
        assertThat(row.filesJson).isNull()
        detail(full.copy(files = listOf(member.copy(fileName = "Other.gba"))))
        page(summary.copy(missingFromFs = true), oldRequest)
        assertThat(offline.originalFileName()).isEqualTo("Other.gba")
        server = lan
        assertThat(offline.files).isEmpty()
    }

    @Test fun cancelledReadCannotPublishOrInvalidatePreviousResult() = runBlocking {
        detail()
        dao.interruptRead = true
        val job = launch { page(summary.copy(name = "cancelled")) }
        job.join()
        assertThat(job.isCancelled).isTrue()
        assertThat(offline.name).isEqualTo("Travel")
        assertThat(offline.originalFileName()).isEqualTo(fileName)
    }

    @Test fun onlyNestedCandidatesAreReadAndLargePagesStayWithinSqliteLimits() = runBlocking {
        val request = cache.begin()
        val nested = List(1001) { i -> summary.copy(id = i + 1).prepare(json, 0, request.source) }
        val flat = summary.copy(id = 1002, hasNestedSingleFile = false).prepare(json, 0, request.source)
        try {
            cache.page(request, (nested + flat).map { it.entity }, nested.associate { it.entity.id to it.nestedVersion!! })
        } finally { cache.end(request) }
        assertThat(dao.readSizes).containsExactly(400, 400, 201).inOrder()
        assertThat(dao.data).hasSize(1002)
    }

    private class MemoryDao : RomDao {
        val data = mutableMapOf<Int, RomEntity>()
        val readSizes = mutableListOf<Int>()
        var interruptRead = false
        override suspend fun upsertAll(items: List<RomEntity>) { items.forEach { data[it.id] = it } }
        override suspend fun upsert(item: RomEntity) { data[item.id] = item }
        override suspend fun byId(id: Int) = data[id]
        override suspend fun nestedDetails(ids: List<Int>): List<RomEntity> {
            if (interruptRead) currentCoroutineContext().cancel()
            readSizes += ids.size
            return ids.mapNotNull { data[it] }.filter { it.hasNestedSingleFile && it.filesJson != null }
        }
        override suspend fun forgetNestedFile(id: Int) {
            data[id]?.takeIf { it.hasNestedSingleFile }?.let { data[id] = it.copy(filesJson = null) }
        }
        override fun pagingByPlatform(platformId: Int) = error("unused")
        override fun pagingByPlatformLike(platformId: Int, pattern: String) = error("unused")
        override suspend fun countByPlatform(platformId: Int) = error("unused")
        override suspend fun prune(olderThan: Long) = error("unused")
        override suspend fun count() = data.size
    }
}
