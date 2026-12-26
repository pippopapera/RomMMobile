package com.rommmobile.app.data.db

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ForgetMappingTransactionTest {
    private val expected = FolderMappingEntity("gba", "Custom", MappingSource.USER, 1, 23)
    private val item = LocalFileEntity("gba", "Travel.gba", "travel", 64, "gba/Travel.gba", false, false, 35)

    @Test fun neverReplaceAnIndexAfterAChangedOrRepeatedChoice() = runBlocking {
        for (now in listOf(
            null,
            expected.copy(updatedAt = 24),
            expected.copy(source = MappingSource.DISCOVERED),
            expected.copy(relDir = "Other"),
            expected.copy(platformSlug = "gb"),
        )) {
            val dao = Index(now)
            assertFalse(dao.forgetAndReplace(expected, listOf(item)))
            assertEquals(now, dao.mapping)
            assertEquals(0, dao.replaced)
        }
    }

    @Test fun countRefreshIsNotAUserChoice() = runBlocking {
        val dao = Index(expected.copy(fileCount = 8))
        assertTrue(dao.forgetAndReplace(expected, listOf(item)))
        assertNull(dao.mapping)
        assertEquals(1, dao.replaced)
        assertEquals(listOf(item), dao.rows)
    }

    @Test fun confirmedEmptyScanOnlyRemovesIndexRows() = runBlocking {
        val dao = Index(expected)
        assertTrue(dao.forgetAndReplace(expected, emptyList()))
        assertNull(dao.mapping)
        assertEquals(1, dao.replaced)
        assertTrue(dao.rows.isEmpty())
    }

    private class Index(var mapping: FolderMappingEntity?) : LocalFileDao {
        var replaced = 0
        var rows = emptyList<LocalFileEntity>()

        override suspend fun forgetIfCurrent(slug: String, dir: String, source: MappingSource, updatedAt: Long): Int {
            val m = mapping ?: return 0
            if (m.platformSlug != slug || m.relDir != dir || m.source != source || m.updatedAt != updatedAt) return 0
            mapping = null
            return 1
        }

        override suspend fun deleteBySlug(slug: String) {
            assertEquals("gba", slug)
            assertNull(mapping)
            replaced++
        }

        override suspend fun upsertAll(items: List<LocalFileEntity>) {
            assertEquals(1, replaced)
            assertFalse(items.isEmpty())
            rows = items
        }

        override suspend fun clearIndex() = error("Unexpected clear")
        override fun observeKeys(slug: String) = error("Unexpected read")
        override fun observePresence() = error("Unexpected read")
        override suspend fun indexedSlugs() = error("Unexpected read")
        override suspend fun downloadedSlugs() = error("Unexpected read")
        override suspend fun downloadedForScan(slug: String) = error("Unexpected read")
        override fun observeBySlug(slug: String) = error("Unexpected read")
        override fun observeAll() = error("Unexpected read")
        override fun observeSummary() = error("Unexpected read")
        override suspend fun byFileName(slug: String, fileName: String) = error("Unexpected read")
        override suspend fun byKey(slug: String, nameKey: String) = error("Unexpected read")
        override fun observeGameFiles(slug: String, nameKey: String) = error("Unexpected read")
        override suspend fun delete(slug: String, fileName: String) = error("Unexpected delete")
    }
}
