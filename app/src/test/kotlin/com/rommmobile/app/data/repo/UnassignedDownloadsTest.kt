package com.rommmobile.app.data.repo

import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.FileGateway
import com.rommmobile.app.core.storage.FileInfo
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.storage.infoForIndex
import com.rommmobile.app.core.storage.listForIndex
import com.rommmobile.app.data.db.DownloadedFileRow
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A platform without folders goes through a full scan before the user selects its folder again. */
class UnassignedDownloadsTest {
    @get:Rule val folder = TemporaryFolder()
    private val private get() = folder.root.resolve("private")
    // A new reader on every access, as after a process restart.
    private val store get() = DownloadAliasStore(private)
    private val stamp = 1_668_000_000_000L

    private fun root(which: String) = DirectFileGateway(StorageRoot.Direct(folder.newFolder(which).path))

    private fun FileGateway.at(path: String) = File((root as StorageRoot.Direct).path, path)

    private fun FileGateway.put(path: String, data: String = "romA", modified: Long = stamp) = at(path).apply {
        parentFile!!.mkdirs()
        writeText(data)
        check(setLastModified(modified))
    }

    private fun FileGateway.downloaded(path: String, key: String) {
        val book = store.open(root, "gba")
        book.remember(path, checkNotNull(infoForIndex(path.substringBeforeLast('/', ""), path.substringAfterLast('/'))), key)
        book.commit()
    }

    private fun recheck(gateway: FileGateway, previous: List<DownloadedFileRow> = emptyList()) {
        val book = store.open(gateway.root, "gba")
        recheckUnassigned("gba", gateway, previous, stamp + 9_000, book, ::isSidecar)
        book.commit()
    }

    private fun select(gateway: FileGateway, dir: String) = store.open(gateway.root, "gba").let { book ->
        val rows = readIndexRows("gba", listOf(dir), gateway, emptyList(), stamp + 9_000, book, ::isSidecar)
        book.reconcile(listOf(dir), rows)
        book.commit()
        rows.map { Triple(it.relPath, it.nameKey, it.downloadedByApp) }
    }

    private fun failingAt(gateway: FileGateway, dir: String, failure: Exception): FileGateway = object : FileGateway by gateway {
        override fun list(relDir: String): List<FileInfo> = if (relDir == dir) throw failure else gateway.list(relDir)
    }

    /** The index keeps one row per file name, but both files were downloaded and are still there. */
    @Test fun sameNameDownloadedInTwoCandidatesKeepsBothEditions() {
        val card = root("card")
        val dirs = listOf("gba", "gameboyadvance")
        for (dir in dirs) {
            card.put("$dir/Same.gba")
            card.downloaded("$dir/Same.gba", "same usa")
        }
        val book = store.open(card.root, "gba")
        val rows = readIndexRows("gba", dirs, card, emptyList(), stamp + 9_000, book, ::isSidecar)
        assertEquals(1, rows.size)
        book.reconcile(dirs, rows)
        book.commit()
        for (dir in dirs) assertEquals(listOf(Triple("$dir/Same.gba", "same usa", true)), select(card, dir))
        // A later scan still retires the copy that really disappears.
        assertTrue(card.at("gba/Same.gba").delete())
        val later = store.open(card.root, "gba")
        later.reconcile(dirs, readIndexRows("gba", dirs, card, emptyList(), stamp + 9_000, later, ::isSidecar))
        later.commit()
        card.put("gba/Same.gba")
        assertEquals(listOf(Triple("gba/Same.gba", "same", false)), select(card, "gba"))
        assertEquals(listOf(Triple("gameboyadvance/Same.gba", "same usa", true)), select(card, "gameboyadvance"))
    }

    @Test fun fullScanBetweenForgetAndReselectionKeepsTheDownloadedEdition() {
        val card = root("card")
        card.put("Custom/Pocket.gba")
        card.downloaded("Custom/Pocket.gba", "pocket edition")
        repeat(3) { recheck(card) }
        assertEquals(listOf(Triple("Custom/Pocket.gba", "pocket edition", true)), select(card, "Custom"))
    }

    @Test fun replacedCopyIsRetiredForGoodEvenIfItsDateIsRestored() {
        val card = root("card")
        card.put("Custom/Pocket.gba")
        card.downloaded("Custom/Pocket.gba", "pocket edition")
        card.put("Custom/Pocket.gba", "romB", stamp + 5_000)
        recheck(card)
        card.put("Custom/Pocket.gba", "romB", stamp)
        assertEquals(listOf(Triple("Custom/Pocket.gba", "pocket", false)), select(card, "Custom"))
    }

    @Test fun differentLengthWithTheSameDateIsNotTheDownload() {
        val card = root("card")
        card.put("Custom/Pocket.gba")
        card.downloaded("Custom/Pocket.gba", "pocket edition")
        card.put("Custom/Pocket.gba", "longer rom")
        recheck(card)
        assertEquals(listOf(Triple("Custom/Pocket.gba", "pocket", false)), select(card, "Custom"))
    }

    @Test fun removedFileOrFolderCannotLendItsEditionToALaterCopy() {
        for (whole in listOf(false, true)) {
            val card = root("card$whole")
            card.put("Custom/Pocket.gba")
            card.downloaded("Custom/Pocket.gba", "pocket edition")
            if (whole) check(card.at("Custom").deleteRecursively()) else check(card.at("Custom/Pocket.gba").delete())
            recheck(card)
            card.put("Custom/Pocket.gba")
            assertEquals(listOf(Triple("Custom/Pocket.gba", "pocket", false)), select(card, "Custom"))
        }
    }

    @Test fun identicalCopyOnAnotherCardStaysExternal() {
        val card = root("card")
        val other = root("other")
        for (gateway in listOf(card, other)) gateway.put("Custom/Pocket.gba")
        card.downloaded("Custom/Pocket.gba", "pocket edition")
        recheck(other)
        recheck(card)
        assertEquals(listOf(Triple("Custom/Pocket.gba", "pocket", false)), select(other, "Custom"))
        assertEquals(listOf(Triple("Custom/Pocket.gba", "pocket edition", true)), select(card, "Custom"))
    }

    @Test fun unreadableFolderAndEjectedCardProveNothing() {
        val card = root("card")
        for (dir in listOf("Custom", "Second")) {
            card.put("$dir/Pocket.gba")
            card.downloaded("$dir/Pocket.gba", "pocket edition")
        }
        check(card.at("Second/Pocket.gba").delete())
        for (failure in listOf(IOException("read"), SecurityException("revoked"))) recheck(failingAt(card, "Custom", failure))
        assertEquals(listOf(Triple("Custom/Pocket.gba", "pocket edition", true)), select(card, "Custom"))
        card.put("Second/Pocket.gba")
        assertEquals(listOf(Triple("Second/Pocket.gba", "pocket", false)), select(card, "Second"))

        val away = card.at("").resolveSibling("ejected")
        check(card.at("").renameTo(away))
        recheck(card)
        check(away.renameTo(card.at("")))
        assertEquals(listOf(Triple("Custom/Pocket.gba", "pocket edition", true)), select(card, "Custom"))
    }

    @Test fun cancellationLeavesTheSavedRecordUntouched() {
        val card = root("card")
        card.put("Custom/Pocket.gba")
        card.downloaded("Custom/Pocket.gba", "pocket edition")
        assertThrows(CancellationException::class.java) { recheck(failingAt(card, "Custom", CancellationException())) }
        assertEquals(listOf(Triple("Custom/Pocket.gba", "pocket edition", true)), select(card, "Custom"))
    }

    @Test fun homonymsInTwoFoldersAreCheckedSeparately() {
        val card = root("card")
        card.put("First/Pocket.gba")
        card.put("Second/Pocket.gba")
        card.downloaded("First/Pocket.gba", "pocket (italy)")
        card.downloaded("Second/Pocket.gba", "pocket (japan)")
        recheck(card)
        assertEquals(listOf(Triple("First/Pocket.gba", "pocket (italy)", true)), select(card, "First"))
        assertEquals(listOf(Triple("Second/Pocket.gba", "pocket (japan)", true)), select(card, "Second"))
    }

    @Test fun ownedGameFolderKeepsItsMemberListUntilTheFolderItselfChanges() {
        val card = root("card")
        for (disc in 1..2) card.put("Custom/Duo/Disc $disc.bin")
        check(card.at("Custom/Duo").setLastModified(stamp))
        for (disc in 1..2) card.downloaded("Custom/Duo/Disc $disc.bin", "duo (europe)")
        card.downloaded("Custom/Duo", "duo (europe)")
        recheck(card)
        val book = store.open(card.root, "gba")
        assertTrue(book.ownedFolder("Custom/Duo"))
        assertTrue(book.completeFolder("Custom/Duo", card.ownedFolderContents("Custom/Duo")!!))

        check(card.at("Custom/Duo").setLastModified(stamp + 5_000))
        recheck(card)
        assertTrue(store.open(card.root, "gba").recordedDirs().isEmpty())
        assertEquals(listOf(Triple("Custom/Duo", "duo", false)), select(card, "Custom"))
    }

    @Test fun flatArchiveKeepsItsNotesOnlyWhileItsGameIsThere() {
        val card = root("card")
        val names = setOf("Pocket.gba", "readme.txt")
        for (name in names) card.put("Custom/$name")
        fun extract() {
            val book = store.open(card.root, "gba")
            val rows = book.rememberExtraction("Custom", "Custom", false, names, card.listForIndex("Custom"), "pocket edition", stamp)
            assertEquals(listOf("Pocket.gba"), rows.map { it.fileName })
            book.commit()
        }
        extract()
        val saved = private.listFiles()!!.single().readText()
        assertTrue("readme.txt" in saved)
        recheck(card)
        assertEquals(saved, private.listFiles()!!.single().readText())
        check(card.at("Custom/Pocket.gba").delete())
        recheck(card)
        assertTrue(store.open(card.root, "gba").recordedDirs().isEmpty())
    }

    @Test fun oldVersionRowsAreVerifiedBeforeTheIndexForgetsThem() {
        val card = root("card")
        card.put("Custom/Pocket.gba")
        card.put("Custom/Newer.gba", modified = stamp + 5_000)
        fun row(name: String) = DownloadedFileRow(name, "Custom/$name", "$name edition", false, 4L, stamp + 1_000)
        recheck(card, listOf(row("Pocket.gba"), row("Newer.gba"), row("Missing.gba")))
        assertEquals(setOf(Triple("Custom/Pocket.gba", "Pocket.gba edition", true), Triple("Custom/Newer.gba", "newer", false)),
            select(card, "Custom").toSet())
    }

    @Test fun unchangedRecordIsNotRewritten() {
        val card = root("card")
        card.put("Custom/Pocket.gba")
        card.downloaded("Custom/Pocket.gba", "pocket edition")
        val record = private.listFiles()!!.single()
        check(record.setLastModified(stamp))
        recheck(card)
        assertEquals(stamp, record.lastModified())
    }
}
