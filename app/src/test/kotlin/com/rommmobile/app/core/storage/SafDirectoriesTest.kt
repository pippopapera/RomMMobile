package com.rommmobile.app.core.storage

import com.rommmobile.app.data.mapping.FolderCandidate
import com.rommmobile.app.data.mapping.discoveryCandidates
import java.io.FileNotFoundException
import org.junit.Assert.*
import org.junit.Test

/** Document ids are opaque: a provider may keep answering one after its folder has gone. */
class SafDirectoriesTest {
    private val tree = linkedMapOf<String, MutableList<SafChild>>("root" to mutableListOf())
    private val listed = ArrayList<String>()
    private var lenient = true
    private var next = 0

    private fun children(id: String): List<SafChild> {
        listed += id
        return tree[id]?.toList() ?: if (lenient) emptyList() else throw FileNotFoundException(id)
    }

    private fun add(parent: String, name: String, files: Int = 0): String {
        val id = "id${next++}"
        tree.getValue(parent) += SafChild(id, name, true, 0, 1)
        tree[id] = MutableList(files) { SafChild("$id/$it", "game$it.rom", false, 4, 1) }
        return id
    }

    private fun remove(parent: String, name: String) = tree.getValue(parent).single { it.name == name }.let {
        tree.getValue(parent).remove(it)
        it.docId
    }

    private val directories = SafDirectories("root", ::children) { parent, name -> add(parent, name) }

    private fun existing(relDir: String): List<FileInfo>? =
        directories.current(relDir)?.let { id -> children(id).map { FileInfo(it.name, it.isDir, it.size, it.modified) } }

    @Test fun folderSharedByTwoPlatformsIsNotProposedAgainAfterItsRemoval() {
        for (answersStaleId in listOf(true, false)) {
            lenient = answersStaleId
            add("root", "pc")
            assertEquals(listOf(FolderCandidate("pc", 0)), discoveryCandidates(listOf("pc"), ::existing))
            tree.remove(remove("root", "pc"))
            assertTrue(discoveryCandidates(listOf("pc"), ::existing).isEmpty())
        }
    }

    @Test fun renamedFolderKeepsItsIdButNotItsName() {
        val id = add("root", "pc", files = 2)
        assertEquals(2, existing("pc")!!.size)
        remove("root", "pc")
        tree.getValue("root") += SafChild(id, "pc-old", true, 0, 1)
        assertNull(existing("pc"))
        assertEquals(2, existing("pc-old")!!.size)
    }

    @Test fun recreatedFolderIsReadThroughItsNewId() {
        val old = add("root", "pc", files = 3)
        add(old, "saves")
        assertEquals(4, existing("pc")!!.size)
        assertEquals(0, existing("pc/saves")!!.size)
        remove("root", "pc")
        val new = add("root", "pc", files = 1)
        assertEquals(1, existing("pc")!!.size)
        assertEquals(new, directories.find("pc", create = false))
        assertNull(directories.find("pc/saves", create = false))
    }

    @Test fun emptyFolderIsNotAMissingOne() {
        add("root", "pc")
        repeat(2) { assertEquals(emptyList<FileInfo>(), existing("pc")) }
        assertNull(existing("snes"))
    }

    @Test fun confirmationCostsOneListingPerSegmentAndOrdinaryReadsStayCached() {
        val console = add("root", "console")
        val snes = add(console, "snes")
        assertEquals(snes, directories.current("console/snes"))
        assertEquals(listOf("root", console), listed)
        listed.clear()
        repeat(5) { assertEquals(snes, directories.find("console/snes", create = false)) }
        assertTrue(listed.isEmpty())
    }

    @Test fun failedParentListingIsAnErrorRatherThanADisappearance() {
        val console = add("root", "console")
        add(console, "snes")
        assertNotNull(directories.current("console/snes"))
        lenient = false
        tree.remove(console)
        assertThrows(FileNotFoundException::class.java) { directories.current("console/snes") }
        tree.remove("root")
        assertThrows(FileNotFoundException::class.java) { directories.current("console") }
    }

    @Test fun creationAndForgettingKeepTheirMeaning() {
        val id = directories.find("console/snes", create = true)
        assertEquals(id, directories.find("console/snes", create = false))
        assertNull(directories.find("console/gba", create = false))
        val sibling = add("root", "console-old")
        assertEquals(sibling, directories.find("console-old", create = false))
        remove("root", "console")
        directories.forget("console")
        listed.clear()
        assertNull(directories.find("console/snes", create = false))
        assertEquals(sibling, directories.find("console-old", create = false))
        assertEquals(listOf("root"), listed)
    }
}
