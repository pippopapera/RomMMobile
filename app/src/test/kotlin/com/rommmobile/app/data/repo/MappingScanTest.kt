package com.rommmobile.app.data.repo

import com.rommmobile.app.data.db.MappingSource
import com.rommmobile.app.data.mapping.FolderMapping
import org.junit.Assert.*
import org.junit.Test

class MappingScanTest {
    private val mapped = FolderMapping("gba", "Custom", MappingSource.USER, 1)
    private val resolved = FolderMapping("gba", "gba", MappingSource.DISCOVERED, 1)

    @Test fun previousPlanCannotRestoreForgottenFolder() {
        assertFalse(scanStillApplies(true, listOf("Custom"), null))
        assertFalse(scanStillApplies(true, listOf("Custom"), resolved))
        assertTrue(scanStillApplies(true, listOf("Custom"), mapped))
    }

    @Test fun unassignedFoldersAreIndexedAsLongAsNoOnePicksAnotherFolder() {
        val both = listOf("gba", "gameboyadvance")
        assertTrue(scanStillApplies(false, both, null))
        assertTrue(scanStillApplies(false, listOf("gba"), null))
        assertTrue(scanStillApplies(false, listOf("gba"), resolved))
        assertFalse(scanStillApplies(false, listOf("gba"), mapped))
        assertFalse(scanStillApplies(false, both, resolved))
    }

    @Test fun onlyAnAutomaticFolderWithAnotherSingleCandidateIsCheckedAgain() {
        val gba = Platform(1, "gba", "gba", "Advance", 1, 0, 0L)
        val nes = Platform(2, "nes", "nes", "NES", 1, 0, 0L)
        val renamed = mapOf("gba" to listOf("gameboyadvance"), "nes" to listOf("nes"))
        val other = FolderMapping("nes", "nes", MappingSource.DISCOVERED, 1)
        assertEquals(listOf(gba), renamedFolders(listOf(nes, gba), listOf(resolved, other), renamed))
        assertTrue(renamedFolders(listOf(nes, gba), listOf(mapped, other), renamed).isEmpty())
        // Same folder on storage that ignores case: moving to the new spelling would orphan its downloads.
        assertTrue(renamedFolders(listOf(gba), listOf(resolved), mapOf("gba" to listOf("GBA"))).isEmpty())
        // The old folder is still listed, or there is nothing (or too much) to choose from.
        assertTrue(renamedFolders(listOf(gba), listOf(resolved), mapOf("gba" to listOf("gba"))).isEmpty())
        assertTrue(renamedFolders(listOf(gba), listOf(resolved), emptyMap()).isEmpty())
        assertTrue(renamedFolders(listOf(gba), listOf(resolved), mapOf("gba" to listOf("advance", "agb"))).isEmpty())
        // A platform outside the requested scan is left alone.
        assertTrue(renamedFolders(listOf(nes), listOf(resolved), renamed).isEmpty())
    }
}
