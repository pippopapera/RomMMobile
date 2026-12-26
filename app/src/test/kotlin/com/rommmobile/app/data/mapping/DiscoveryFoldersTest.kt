package com.rommmobile.app.data.mapping

import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.FileInfo
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.storage.listForIndex
import com.rommmobile.app.data.db.FolderMappingEntity
import com.rommmobile.app.data.db.MappingSource
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class DiscoveryFoldersTest {
    private val direct = StorageRoot.Direct("/card/ROMs")
    private val tree = StorageRoot.Saf("content://tree/ROMs")
    private fun entry(name: String, dir: Boolean = true) = FileInfo(name, dir, 0, 0)

    @Test fun oneListingPerBatchEvenWhenMixingChecksWithDiscovery() {
        var calls = 0
        repeat(2) { batch ->
            val folders = DiscoveryFolders()
            repeat(240) {
                val dirs = folders.at(direct.copy()) { calls++; listOf(entry("SFC"), entry("snes"), entry("f$batch")) }
                assertTrue("SFC" in dirs)
                assertFalse("sfc" in dirs)
                assertTrue("f$batch" in dirs)
                assertEquals(listOf("SFC", "snes"), dirs.matching(setOf("snes", "sfc")))
            }
            assertEquals(batch + 1, calls)
        }
    }

    @Test fun preservesProviderOrderDuplicatesAndCaseWhileExcludingRegularFiles() {
        val listing = listOf(entry("G-B.A"), entry("GBA", false), entry("g_b a"), entry("gb"), entry("G-B.A"))
        val dirs = DiscoveryFolders().at(tree) { listing }
        assertFalse("GBA" in dirs)
        assertEquals(listOf("G-B.A", "g_b a", "gb", "G-B.A"), dirs.matching(setOf("gb", "gba")))
        assertTrue(dirs.matching(setOf("nes")).isEmpty())
    }

    @Test fun switchAndFailureDiscardPreviousNames() {
        val folders = DiscoveryFolders()
        assertTrue("old" in folders.at(direct) { listOf(entry("old")) })
        assertThrows(IOException::class.java) { folders.at(tree) { throw IOException() } }
        assertTrue("new" in folders.at(direct) { listOf(entry("new")) })
        assertTrue("other" in folders.at(tree) { listOf(entry("other")) })
        assertFalse("new" in folders.at(direct) { emptyList() })
    }

    @Test fun folderCreatedAfterTheSnapshotIsNotMissing() {
        val folders = DiscoveryFolders()
        val snapshot = folders.at(direct) { listOf(entry("gba")) }
        var reads = 0
        val live = { reads++; listOf(entry("gba"), entry("My GBA"), entry("notes", false)) }
        assertTrue(stillListed("gba", snapshot, live))
        assertTrue(stillListed("GBA", snapshot, live))
        assertEquals(0, reads)
        assertTrue(stillListed("my gba", snapshot, live))
        assertFalse(stillListed("notes", snapshot, live))
        assertFalse(stillListed("nes", snapshot, live))
        assertEquals(3, reads)
        assertThrows(IOException::class.java) { stillListed("nes", snapshot) { throw IOException() } }
    }

    @Test fun onlyAConfirmedAbsenceReleasesAnAutomaticFolder() {
        fun mapping(slug: String, dir: String) = FolderMappingEntity(slug, dir, MappingSource.CREATED, 0, 1)
        val saved = listOf(mapping("gba", "My GBA"), mapping("nes", "NES"), mapping("snes", "gone"),
            mapping("psx", "sony/psx"), mapping("psp", "sony/psp"), mapping("wii", "nowhere/wii"), mapping("n64", "broken/n64"))
        val listed = ArrayList<String>()
        val missing = missingFolders(saved) { dir ->
            listed += dir
            when (dir) {
                "" -> listOf(entry("My GBA"), entry("nes"), entry("gone", false))
                "sony" -> listOf(entry("psx"))
                "nowhere" -> null
                else -> throw IOException()
            }
        }
        assertEquals(listOf("snes", "psp", "wii"), missing.map { it.platformSlug })
        assertEquals(listOf("", "sony", "nowhere", "broken"), listed)
        assertThrows(CancellationException::class.java) { missingFolders(saved) { throw CancellationException() } }
    }

    @Test fun failedProviderCanRecoverWithinSameBatch() {
        val folders = DiscoveryFolders()
        assertThrows(SecurityException::class.java) { folders.at(tree) { throw SecurityException() } }
        assertTrue("gba" in folders.at(tree) { listOf(entry("gba")) })
    }

    @Test fun emptyAndUnavailableHaveDifferentCounts() {
        assertNull(readFolderCount { throw IOException() })
        assertNull(readFolderCount { throw SecurityException() })
        assertEquals(0, readFolderCount { emptyList() })
        assertEquals(0, readFolderCount { listOf(entry("SystemInfo.TXT", false)) })
        assertEquals(2, readFolderCount { listOf(entry("systeminfo.txt", false), entry("Game"), entry("Rom.zip", false)) })
    }

    @Test fun ejectedCardDoesNotLookEmpty() {
        val folder = Files.createTempDirectory("discovery")
        val gw = DirectFileGateway(StorageRoot.Direct(folder.toString()))
        try {
            assertEquals(0, readFolderCount { gw.listForIndex("gba") })
        } finally {
            Files.delete(folder)
        }
        assertNull(readFolderCount { gw.listForIndex("gba") })
        assertThrows(IOException::class.java) { DiscoveryFolders().at(gw.root) { gw.listForIndex("") } }
        assertThrows(IOException::class.java) { gw.listExisting("gba") }
    }

    @Test fun removalBetweenRootListingAndCountCannotCreateAPhantomMapping() {
        val folder = Files.createTempDirectory("discovery")
        val gw = DirectFileGateway(StorageRoot.Direct(folder.toString()))
        val arcade = Files.createDirectory(folder.resolve("fbneo"))
        try {
            val hits = DiscoveryFolders().at(gw.root) { gw.listForIndex("") }.matching(setOf("fbneo"))
            assertEquals(listOf(FolderCandidate("fbneo", 0)), discoveryCandidates(hits, gw::listExisting))
            Files.delete(arcade)
            assertTrue(discoveryCandidates(hits, gw::listExisting).isEmpty())
        } finally {
            Files.deleteIfExists(arcade)
            Files.delete(folder)
        }
    }

    @Test fun onlyConfirmedDisappearancesCanBreakATie() {
        val hits = listOf("fbneo", "arcade")
        val confirmed = discoveryCandidates(hits) { if (it == "arcade") null else emptyList() }
        assertEquals(listOf(FolderCandidate("fbneo", 0)), confirmed)
        assertThrows(IOException::class.java) {
            discoveryCandidates(hits) { if (it == "arcade") throw IOException() else emptyList() }
        }
        assertThrows(SecurityException::class.java) { discoveryCandidates(hits) { throw SecurityException() } }
        assertThrows(CancellationException::class.java) { discoveryCandidates(hits) { throw CancellationException() } }
    }

    @Test fun directoriesWithOnlyMetadataAreStillValidCandidates() {
        val hits = listOf("sfc", "snes")
        assertEquals(listOf(FolderCandidate("sfc", 0), FolderCandidate("snes", 0)),
            discoveryCandidates(hits) { if (it == "sfc") listOf(entry("SystemInfo.txt", false)) else emptyList() })
    }

    @Test fun cancellationRemainsCancellation() {
        assertThrows(CancellationException::class.java) { readFolderCount { throw CancellationException() } }
        assertThrows(CancellationException::class.java) { DiscoveryFolders().at(tree) { throw CancellationException() } }
    }
}
