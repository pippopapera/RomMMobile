package com.rommmobile.app.data.mapping

import com.rommmobile.app.data.db.FolderMappingDao
import com.rommmobile.app.data.db.FolderMappingEntity
import com.rommmobile.app.data.db.MappingSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DiscoveryPublicationTest {
    private val found = FolderMappingEntity("gba", "gba", MappingSource.DISCOVERED, 1, 120)
    private val missing = found.copy(relDir = "previous", updatedAt = 90)
    private val selected = found.copy(relDir = "My Games", source = MappingSource.USER, updatedAt = 110)

    @Test fun noMappingOrUnchangedMappingAllowsDiscovery() = runBlocking {
        for (start in listOf(null, missing)) {
            val dao = SingleRow(start)
            assertEquals(found, dao.publishDiscovery(start, found))
            assertEquals(1, dao.writes)
            assertEquals(found, dao.row)
        }
    }

    @Test fun aSelectionMadeDuringTheListingWins() = runBlocking {
        for (start in listOf(missing, null)) {
            val dao = SingleRow(selected)
            assertEquals(selected, dao.publishDiscovery(start, found))
            assertEquals(0, dao.writes)
        }
    }

    @Test fun lateResultDoesNotUndoClearOrRootReset() = runBlocking {
        val dao = SingleRow(null)
        assertNull(dao.publishDiscovery(missing, found))
        assertEquals(0, dao.writes)
    }

    @Test fun aNewerDiscoveryIsNotOverwritten() = runBlocking {
        val newer = found.copy(updatedAt = 130, fileCount = 15)
        val dao = SingleRow(newer)
        assertEquals(newer, dao.publishDiscovery(null, found))
        assertEquals(0, dao.writes)
    }

    private class SingleRow(var row: FolderMappingEntity?) : FolderMappingDao {
        var writes = 0
        override fun observeAll() = flowOf(listOfNotNull(row))
        override suspend fun all() = listOfNotNull(row)
        override suspend fun bySlug(slug: String) = row?.takeIf { it.platformSlug == slug }
        override fun observeBySlug(slug: String): Flow<FolderMappingEntity?> = flowOf(row)
        override suspend fun upsert(item: FolderMappingEntity) { writes++; row = item }
        override suspend fun delete(slug: String) = error("Unexpected delete")
        override suspend fun deleteAutomatic() = error("Unexpected delete")
        override suspend fun deleteAll() = error("Unexpected delete")
        override suspend fun setFileCount(slug: String, dir: String, revision: Long, previous: Int, count: Int) =
            error("Unexpected count")
    }
}
