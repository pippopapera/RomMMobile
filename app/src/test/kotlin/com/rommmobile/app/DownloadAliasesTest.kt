package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.FileGateway
import com.rommmobile.app.core.storage.FileInfo
import com.rommmobile.app.core.storage.SafChild
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.storage.indexedChild
import com.rommmobile.app.core.storage.infoForIndex
import com.rommmobile.app.data.db.DownloadedFileRow
import com.rommmobile.app.data.db.MappingSource
import com.rommmobile.app.data.mapping.FolderMapping
import com.rommmobile.app.data.repo.DownloadAliasStore
import com.rommmobile.app.data.repo.matchesIndex
import com.rommmobile.app.data.repo.ownsGameFolder
import com.rommmobile.app.data.repo.protectedFolder
import com.rommmobile.app.data.repo.protectedRemoval
import com.rommmobile.app.data.repo.readIndexRows
import java.io.File
import java.io.IOException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadAliasesTest {
    @get:Rule val folder = TemporaryFolder()
    private val privateDir get() = folder.root.resolve("private")
    // Deliberately instantiate a new reader on every access to simulate a process restart.
    private val store get() = DownloadAliasStore(privateDir)
    private val name = "Travel.gba"
    private val key = "travel (italy) (rev 1)"
    private val relative = "gba/$name"
    private val stamp = 1_668_000_000_000L
    private val legacy = DownloadedFileRow(name, relative, key, false, 4L, stamp + 1_000)

    private fun root(which: String, data: String = "romA"): DirectFileGateway {
        val roms = folder.newFolder(which, "gba")
        roms.resolve(name).apply {
            writeText(data)
            check(setLastModified(stamp))
        }
        return DirectFileGateway(StorageRoot.Direct(roms.parentFile!!.path))
    }

    private fun DirectFileGateway.game() = File(root.path, relative)

    private fun install(gateway: DirectFileGateway, source: String = key) {
        val book = store.open(gateway.root, "gba")
        book.remember(relative, checkNotNull(gateway.infoForIndex("gba", name)), source)
        book.commit()
    }

    private fun scan(gateway: FileGateway, old: List<DownloadedFileRow> = emptyList(), slug: String = "gba") =
        store.open(gateway.root, slug).let { book ->
            val dirs = listOf("gba")
            val rows = readIndexRows(slug, dirs, gateway, old, stamp + 4_000, book) { false }
            book.reconcile(dirs, rows)
            book.commit()
            rows
        }

    @Test fun identicalRelativePathSizeAndTimestampNeverCrossRootsOrPlatforms() {
        val a = root("A")
        val b = root("B", "romB")
        install(a)
        val external = scan(b).single()
        assertThat(external.downloadedByApp).isFalse()
        assertThat(external.nameKey).isEqualTo("travel")
        assertThat(scan(a, slug = "gb").single().downloadedByApp).isFalse()
        val otherKey = "travel (usa)"
        install(b, otherKey)
        repeat(2) {
            val original = scan(a).single()
            assertThat(original.downloadedByApp).isTrue()
            assertThat(original.nameKey).isEqualTo(key)
            assertThat(scan(b).single().nameKey).isEqualTo(otherKey)
        }
        assertThat(a.game().readText()).isEqualTo("romA")
        assertThat(b.game().readText()).isEqualTo("romB")
    }

    @Test fun v4FirstSwitchBeforeScanMigratesOnceWithOneListingPerParent() {
        val a = root("A")
        val fakeSaf = object : FileGateway by a {
            override val root = StorageRoot.Saf("content://documents/tree/private-name")
            var listings = 0
            override fun list(relDir: String): List<FileInfo> {
                listings++
                return (1..100).map { FileInfo("Game $it.gba", false, 4, stamp) }
            }
        }
        val old = (1..100).map { legacy.copy(fileName = "Game $it.gba", relPath = "gba/Game $it.gba") }
        store.open(fakeSaf.root, "gba").apply {
            importLegacy(fakeSaf, old)
            commit()
        }
        assertThat(fakeSaf.listings).isEqualTo(1)
        assertThat(scan(fakeSaf).count { it.downloadedByApp && it.nameKey == key }).isEqualTo(100)
        assertThat(fakeSaf.listings).isEqualTo(2)
        assertThat(privateDir.listFiles()!!.single().readText()).doesNotContain("private-name")
    }

    @Test fun v4FirstScanUsesExistingListingRejectsNewerFileAndIgnoresBios() {
        val a = root("A")
        var count = 0
        val gateway = object : FileGateway by a {
            override fun list(relDir: String): List<FileInfo> { count++; return a.list(relDir) }
        }
        assertThat(scan(gateway, listOf(legacy)).single().nameKey).isEqualTo(key)
        assertThat(count).isEqualTo(1)
        assertThat(scan(a).single().nameKey).isEqualTo(key)
        val b = root("B")
        assertThat(scan(b, listOf(legacy.copy(verifiedAt = stamp - 1))).single().downloadedByApp).isFalse()
        val bios = store.open(a.root, "bios")
        val info = FileInfo(name, false, 4, stamp)
        assertThat(bios.identify(name, info, legacy.copy(relPath = name))).isNull()
    }

    @Test fun timestampChangeBlocksRemovalAndPermanentlyRetiresTheOldAlias() {
        val a = root("A")
        install(a)
        val row = scan(a).single()
        val previous = checkNotNull(store.open(a.root, "gba").recorded(row))
        a.game().apply { writeText("new!"); check(setLastModified(stamp + 2_000)) }
        assertThat(a.deleteIndexed("gba", name, false, 4, previous.modified)).isFalse()
        assertThat(a.game().readText()).isEqualTo("new!")
        val documents = listOf(SafChild("doc", name, false, 4, stamp + 2_000))
        assertThat(documents.indexedChild(name, false, 4, previous.modified)).isNull()
        assertThat(scan(a).single().downloadedByApp).isFalse()
        check(a.game().setLastModified(stamp))
        assertThat(scan(a, listOf(legacy)).single().downloadedByApp).isFalse()
    }

    @Test fun disappearanceAndTypeOrSizeChangesCannotCarryTheOldRelease() {
        val a = root("A")
        install(a)
        a.game().apply { writeText("longer"); check(setLastModified(stamp)) }
        assertThat(scan(a).single().downloadedByApp).isFalse()
        install(a)
        check(a.game().delete())
        assertThat(scan(a)).isEmpty()
        a.game().apply { writeText("longer"); check(setLastModified(stamp)) }
        assertThat(scan(a).single().downloadedByApp).isFalse()
        install(a)
        check(a.game().delete())
        check(a.game().mkdir())
        check(a.game().setLastModified(stamp))
        assertThat(scan(a).single().downloadedByApp).isFalse()
    }

    @Test fun failedOrPartialScanDoesNotOverwriteGoodMetadata() {
        val a = root("A")
        install(a)
        val gateway = object : FileGateway by a {
            override fun list(relDir: String): List<FileInfo> = throw IOException("offline")
        }
        assertThat(runCatching { scan(gateway) }.exceptionOrNull()).isInstanceOf(IOException::class.java)
        val book = store.open(a.root, "gba")
        book.forget(relative) // abandoned edit
        assertThat(scan(a).single().nameKey).isEqualTo(key)
    }

    @Test fun truncatedOrCopiedMetadataCannotAuthorizeRemovalOrLegacyRecovery() {
        val a = root("A")
        val b = root("B")
        install(a)
        val row = scan(a).single()
        val original = privateDir.listFiles()!!.single()
        install(b, "other")
        val copied = privateDir.listFiles()!!.single { it != original }
        original.copyTo(copied, overwrite = true)
        assertThat(scan(b, listOf(legacy)).single().downloadedByApp).isFalse()
        original.writeText("{broken")
        assertThat(store.open(a.root, "gba").recorded(row)).isNull()
        assertThat(scan(a, listOf(legacy)).single().downloadedByApp).isFalse()
    }

    @Test fun removalCannotReassociateARecreatedFileEvenWithIdenticalTimeAndSize() {
        val a = root("A")
        install(a)
        val row = scan(a).single()
        val book = store.open(a.root, "gba")
        assertThat(book.remove(a, row)).isTrue()
        a.game().apply { writeText("new!"); check(setLastModified(stamp)) }
        assertThat(scan(a, listOf(legacy)).single().downloadedByApp).isFalse()
    }

    @Test fun v4UnavailableProviderDefersValidationAndUncertainDatesDoNotConferOwnership() {
        val a = root("A")
        val disconnected = object : FileGateway by a {
            override fun list(relDir: String): List<FileInfo> = throw IOException("offline")
        }
        store.open(a.root, "gba").apply {
            importLegacy(disconnected, listOf(this@DownloadAliasesTest.legacy))
            commit()
        }
        assertThat(scan(a).single().nameKey).isEqualTo(key)
        val other = store.open(root("B").root, "gba")
        for (date in listOf(0L, -1L, legacy.verifiedAt + 1)) {
            assertThat(other.identify(relative, FileInfo(name, false, 4, date), legacy)).isNull()
        }
        assertThat(other.identify(relative, FileInfo(name, true, 0, stamp), legacy.copy(isDirectory = true))).isNull()
    }

    @Test fun uncommittedInvalidationNeverDeletesTheGame() {
        val a = root("A")
        install(a)
        val row = scan(a).single()
        val book = store.open(a.root, "gba")
        val temp = File(privateDir, privateDir.listFiles()!!.single().name + ".new")
        check(temp.mkdir())
        assertThat(runCatching { book.remove(a, row) }.exceptionOrNull()).isInstanceOf(IOException::class.java)
        assertThat(a.game().readText()).isEqualTo("romA")
        assertThat(scan(a).single().nameKey).isEqualTo(key)
    }

    @Test fun onlyDedicatedGameFoldersCanBecomeOwned() {
        val file = FileInfo("disc.bin", false, 4, stamp)
        val names = setOf(file.name)
        val dir = "roms/psx/Game"
        fun allowed(parent: String?, protected: List<String>, created: Boolean, current: List<FileInfo> = listOf(file)) =
            ownsGameFolder(dir, parent, protected, created, names, current)
        assertThat(allowed("roms/psx", listOf("roms/psx"), true)).isTrue()
        assertThat(allowed(dir, listOf(dir), true)).isFalse()
        assertThat(allowed("roms/psx", listOf(dir), true)).isFalse()
        assertThat(allowed("roms/psx", listOf("$dir/Shared"), true)).isFalse()
        assertThat(allowed("roms/psx", emptyList(), false)).isFalse()
        assertThat(allowed(null, emptyList(), true)).isFalse()
        assertThat(allowed("roms/psx", emptyList(), true, listOf(file, file.copy(name = "save.sav")))).isFalse()
        assertThat(allowed("roms/psx", emptyList(), true, listOf(file.copy(isDirectory = true)))).isFalse()
        assertThat(protectedFolder("roms/psx", listOf("ROMS/PSX/other"))).isTrue()
        assertThat(protectedFolder("roms/psx/Game", listOf("roms/psx/Game2"))).isFalse()
    }

    @Test fun legacyParentAndNestedPlatformAreProtectedDuringRemoval() {
        val row = scan(root("A")).single()
        val folderRow = row.copy(isDirectory = true, relPath = "roms/gb", fileName = "gb")
        val shared = FolderMapping("gb", "roms/gb", MappingSource.USER, 0)
        assertThat(protectedRemoval(folderRow, listOf(shared))).isTrue()
        assertThat(protectedRemoval(folderRow, listOf(shared.copy(relDir = "ROMS/GB/SGB")))).isTrue()
        assertThat(protectedRemoval(row.copy(relPath = "roms/gb/$name"), listOf(shared))).isTrue()
        assertThat(protectedRemoval(row, listOf(shared))).isFalse()
        assertThat(protectedRemoval(row, listOf(shared.copy(platformSlug = "gba", relDir = "gba")))).isFalse()
    }

    @Test fun hiddenCompanionMustPreventRemovalEvenWithMatchingDirectoryTimestamp() {
        val a = root("A")
        val game = folder.newFolder("A", "gba", "Game")
        game.resolve("disc.bin").apply { writeText("1234"); check(setLastModified(stamp)) }
        check(game.setLastModified(stamp))
        store.open(a.root, "gba").apply {
            remember("gba/Game", checkNotNull(a.infoForIndex("gba", "Game")), key)
            remember("gba/Game/disc.bin", checkNotNull(a.infoForIndex("gba/Game", "disc.bin")), key)
            commit()
        }
        val row = scan(a).single { it.isDirectory }
        val save = game.resolve(".save").apply { writeText("progress") }
        check(game.setLastModified(stamp))
        assertThat(a.list("gba/Game").map { it.name }).containsExactly("disc.bin")
        assertThat(store.open(a.root, "gba").remove(a, row)).isFalse()
        assertThat(save.readText()).isEqualTo("progress")
        assertThat(game.resolve("disc.bin").readText()).isEqualTo("1234")
    }

    @Test fun rescanningChangedDirectoryNeverBypassesTheMembershipCheck() {
        val a = root("A")
        val game = folder.newFolder("A", "gba", "Game")
        game.resolve("disc.bin").writeText("1234")
        check(game.setLastModified(stamp))
        store.open(a.root, "gba").apply {
            remember("gba/Game", checkNotNull(a.infoForIndex("gba", "Game")), "game")
            remember("gba/Game/disc.bin", checkNotNull(a.infoForIndex("gba/Game", "disc.bin")), "game")
            commit()
        }
        val before = scan(a).single { it.isDirectory }
        assertThat(before.matchesIndex(before)).isTrue()
        game.resolve(".save").writeText("progress")
        check(game.setLastModified(stamp + 2_000))
        val scanned = scan(a)
        val after = scanned.single { it.isDirectory }
        assertThat(after.downloadedByApp).isFalse()
        assertThat(before.matchesIndex(after)).isFalse()
        assertThat(after.matchesIndex(after)).isFalse()
        val externalFile = scanned.single { !it.isDirectory }
        assertThat(externalFile.matchesIndex(externalFile)).isTrue()
        assertThat(game.resolve(".save").readText()).isEqualTo("progress")
    }

    @Test fun thousandsOfAliasesSurviveRestartAndUseOneListingPerScan() {
        val a = root("A")
        val files = List(5_000) { FileInfo("Test $it.gba", false, it.toLong(), stamp) }
        var reads = 0
        val provider = object : FileGateway by a {
            override val root = StorageRoot.Saf("content://documents/tree/test")
            override fun list(relDir: String): List<FileInfo> {
                reads++
                return files
            }
        }
        val rows = files.map {
            legacy.copy(fileName = it.name, relPath = "gba/${it.name}", sizeBytes = it.sizeBytes, nameKey = "Title ${it.sizeBytes}")
        }
        assertThat(scan(provider, rows)).hasSize(files.size)
        val snapshot = privateDir.listFiles()!!.single()
        val prior = snapshot.readBytes()
        val restored = scan(provider)
        assertThat(restored.map { it.nameKey }).isEqualTo(rows.map { it.nameKey })
        assertThat(restored.all { it.downloadedByApp }).isTrue()
        assertThat(snapshot.readBytes()).isEqualTo(prior)
        assertThat(reads).isEqualTo(2)
    }

    @Test fun sameDirectoryTimestampCannotConcealAChangedMemberOrAnExtraFile() {
        val a = root("A")
        val game = folder.newFolder("A", "gba", "Game")
        val disc = game.resolve("disc.bin").apply { writeText("1234"); check(setLastModified(stamp)) }
        check(game.setLastModified(stamp))
        store.open(a.root, "gba").apply {
            remember("gba/Game", checkNotNull(a.infoForIndex("gba", "Game")), key)
            remember("gba/Game/disc.bin", checkNotNull(a.infoForIndex("gba/Game", "disc.bin")), key)
            commit()
        }
        val row = scan(a).single { it.isDirectory }
        val saved = store.open(a.root, "gba")
        disc.writeText("new!")
        check(disc.setLastModified(stamp + 2_000))
        assertThat(saved.remove(a, row)).isFalse()
        check(disc.setLastModified(stamp))
        val save = game.resolve("keep.sav").apply { writeText("progress") }
        check(game.setLastModified(stamp))
        assertThat(saved.remove(a, row)).isFalse()
        assertThat(save.readText()).isEqualTo("progress")
        check(save.delete())
        check(game.setLastModified(stamp))
        assertThat(saved.remove(a, row)).isTrue()
        assertThat(game.exists()).isFalse()
        assertThat(a.game().readText()).isEqualTo("romA")
    }
}
