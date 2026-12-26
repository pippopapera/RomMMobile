package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.FileGateway
import com.rommmobile.app.core.storage.FileInfo
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.storage.infoForIndex
import com.rommmobile.app.core.storage.listForIndex
import com.rommmobile.app.data.db.DownloadedFileRow
import com.rommmobile.app.data.db.MappingSource
import com.rommmobile.app.data.mapping.FolderMapping
import com.rommmobile.app.data.mapping.PlatformMap
import com.rommmobile.app.data.mapping.PlatformMapFile
import com.rommmobile.app.data.mapping.candidateDirs
import com.rommmobile.app.data.repo.DownloadAliasStore
import com.rommmobile.app.data.repo.Platform
import com.rommmobile.app.data.repo.indexTargets
import com.rommmobile.app.data.repo.readIndexRows
import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalIndexScanTest {
    @get:Rule val folder = TemporaryFolder()
    private val direct get() = DirectFileGateway(StorageRoot.Direct(folder.root.path))
    private val aliases = PlatformMap(PlatformMapFile())
    private val platform = Platform(1, "gba", "advance", "Game Boy Advance", 1, 0, 0L)
    private val platforms = listOf(platform)
    private val indexed = listOf("gba", "uncached")
    private val previous = DownloadedFileRow("Travel.gba", "gba/Travel.gba", "travel (italy) (rev 1)", false, 4L)

    private fun targets(gateway: FileGateway, mappings: List<FolderMapping> = emptyList()) =
        indexTargets(platforms, mappings, aliases.candidateDirs(platforms, gateway), indexed)

    private fun scan(
        dirs: List<String> = listOf("gba"), gateway: FileGateway = direct, row: DownloadedFileRow = previous,
    ) = readIndexRows("gba", dirs, gateway, listOf(row), 123L,
        DownloadAliasStore(folder.root.resolve("metadata")).open(gateway.root, "gba")) { false }

    private fun failingAt(dir: String, failure: Exception): FileGateway = object : FileGateway by direct {
        override fun list(relDir: String): List<FileInfo> {
            if (relDir == dir) throw failure
            return direct.list(relDir)
        }
    }

    @Test fun failedDiscoveryCannotProduceAPrunePlan() {
        val error = IOException("volume offline")
        val gateway = failingAt("", error)
        assertThat(runCatching { targets(gateway) }.exceptionOrNull()).isSameInstanceAs(error)
        val denied = SecurityException("permission revoked")
        assertThat(runCatching { targets(failingAt("", denied)) }.exceptionOrNull()).isSameInstanceAs(denied)
    }

    @Test fun detachedRootNeverLooksLikeAnEmptyDirectory() {
        val offline = DirectFileGateway(StorageRoot.Direct(folder.root.resolve("gone").path))
        assertThat(runCatching { targets(offline) }.exceptionOrNull()).isInstanceOf(IOException::class.java)
        assertThat(runCatching { scan(gateway = offline) }.exceptionOrNull()).isInstanceOf(IOException::class.java)
    }

    @Test fun confirmedDisappearanceOnlyPrunesSlugsWhoseAliasesWereChecked() {
        assertThat(targets(direct)).containsExactly("gba", emptyList<String>())
        assertThat(indexTargets(emptyList(), emptyList(), emptyMap(), indexed)).isEmpty()
        folder.newFolder("advance")
        assertThat(targets(direct)).containsExactly("gba", listOf("advance"))
    }

    @Test fun manualDiscoveryFindsUnmappedFoldersAndHonoursSavedOverrides() {
        folder.newFolder("GBA")
        folder.newFolder("G-B-A")
        folder.newFolder("advance")
        val discovered = targets(direct).getValue("gba")
        assertThat(discovered).containsExactly("GBA", "G-B-A", "advance")
        val saved = FolderMapping("gba", "manual", MappingSource.USER, 0)
        assertThat(targets(direct, listOf(saved))).containsExactly("gba", listOf("manual"))
    }

    @Test fun fileReplacingPlatformFolderConfirmsDisappearanceWithoutDeletingTheFile() {
        val replaced = folder.newFile("gba").apply { writeText("keep") }
        assertThat(targets(direct)).containsExactly("gba", emptyList<String>())
        assertThat(scan()).isEmpty()
        assertThat(replaced.readText()).isEqualTo("keep")
    }

    @Test fun unreadableDirectoryAndCancelledListingNeverReturnAPartialScan() {
        folder.newFolder("gba").resolve(previous.fileName).writeText("data")
        folder.newFolder("advance")
        for (error in listOf(IOException("read failed"), CancellationException("cancelled"))) {
            val gateway = failingAt("advance", error)
            assertThat(runCatching { scan(listOf("gba", "advance"), gateway) }.exceptionOrNull())
                .isSameInstanceAs(error)
        }
        assertThat(direct.listForIndex("advance")).isEmpty()
    }

    @Test fun exactDownloadedReleaseWinsAnAliasCollisionInEitherOrder() {
        folder.newFolder("gba").resolve(previous.fileName).writeText("data")
        folder.newFolder("advance").resolve(previous.fileName).writeText("also")
        for (dirs in listOf(listOf("gba", "advance"), listOf("advance", "gba"))) {
            val entry = scan(dirs).single()
            assertThat(entry.relPath).isEqualTo(previous.relPath)
            assertThat(entry.fileName).isEqualTo(previous.fileName)
            assertThat(entry.nameKey).isEqualTo(previous.nameKey)
            assertThat(entry.downloadedByApp).isTrue()
            assertThat(entry.verifiedAt).isEqualTo(123L)
        }
    }

    @Test fun movedOrResizedFileDoesNotBorrowAReleaseKey() {
        folder.newFolder("gba").resolve(previous.fileName).writeText("longer")
        folder.newFolder("advance").resolve(previous.fileName).writeText("data")
        for (dir in listOf("gba", "advance")) {
            val entry = scan(listOf(dir)).single()
            assertThat(entry.downloadedByApp).isFalse()
            assertThat(entry.nameKey).isEqualTo("travel")
        }
    }

    @Test fun replacingADownloadedDirectoryWithAnIdenticallyNamedEmptyFileDropsOwnership() {
        val old = previous.copy(isDirectory = true, sizeBytes = 0L)
        val game = folder.newFolder("gba", old.fileName)
        DownloadAliasStore(folder.root.resolve("metadata")).open(direct.root, "gba").apply {
            remember(old.relPath, checkNotNull(direct.infoForIndex("gba", old.fileName)), old.nameKey)
            commit()
        }
        assertThat(scan(row = old).single().nameKey).isEqualTo(old.nameKey)
        assertThat(game.delete()).isTrue()
        assertThat(game.createNewFile()).isTrue()
        val file = scan(row = old).single()
        assertThat(file.isDirectory).isFalse()
        assertThat(file.downloadedByApp).isFalse()
        assertThat(file.nameKey).isEqualTo("travel")
    }

    @Test fun replacementDirectoryCannotInheritAFileReleaseKey() {
        folder.newFolder("gba", previous.fileName)
        val entry = scan(row = previous.copy(sizeBytes = 0L)).single()
        assertThat(entry.isDirectory).isTrue()
        assertThat(entry.downloadedByApp).isFalse()
        assertThat(entry.nameKey).isEqualTo("travel.gba")
    }
}
