package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.SafChild
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.storage.indexedChild
import com.rommmobile.app.core.storage.validIndexedPath
import com.rommmobile.app.data.api.RomDto
import com.rommmobile.app.data.db.LocalFileEntity
import com.rommmobile.app.data.repo.IndexRoot
import com.rommmobile.app.data.repo.matchesIndex
import com.rommmobile.app.data.repo.toEntity
import com.rommmobile.app.data.repo.toModel
import com.rommmobile.app.feature.game.matchesRemoval
import com.rommmobile.app.feature.game.RemovalTarget
import kotlinx.serialization.json.Json
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RemovalTest {
    @get:Rule val folder = TemporaryFolder()
    private val gateway get() = DirectFileGateway(StorageRoot.Direct(folder.root.absolutePath))
    private val rom = RomDto(5, platformId = 1, platformSlug = "gba", name = "Pilot", fsName = "Pilot.zip")
        .toEntity(Json, 1L).toModel(null, Json)
    private val row = LocalFileEntity("gba", "Pilot.zip", "pilot", 3, "gba/Pilot.zip", false, true, 1)

    @Test fun cachedDialogNeverChangesItsTargetWhenFreshDetailsLand() {
        assertThat(rom.matchesRemoval(rom.copy(summary = "Updated", name = "New title"))).isTrue()
        for (replacement in listOf(
            null, rom.copy(id = 77), rom.copy(platformId = 9), rom.copy(platformSlug = "gbc"),
            rom.copy(fsName = "Other.zip"), rom.copy(fsName = "Pilot.7z"), rom.copy(hasMultipleFiles = true),
        )) assertThat(rom.matchesRemoval(replacement)).isFalse()
        val unnamed = rom.copy(fsName = "")
        assertThat(unnamed.matchesRemoval(unnamed)).isFalse()
    }

    @Test fun mixedOrStaleFileListsCannotAuthorizeARemoval() {
        val target = RemovalTarget(rom, listOf(row))
        assertThat(target.rowsFor(rom.copy(summary = "Updated"))).containsExactly(row)
        assertThat(target.rowsFor(rom.copy(fsName = "Other.zip"))).isEmpty()
        val mixed = RemovalTarget(rom, listOf(row, row.copy(nameKey = "other")))
        assertThat(mixed.rowsFor(rom)).isEmpty()
        assertThat(RemovalTarget(rom, listOf(row.copy(platformSlug = "gb"))).rowsFor(rom)).isEmpty()
    }

    @Test fun rescansMayRefreshTheTimeButCannotRedirectTheRemoval() {
        assertThat(row.matchesIndex(row.copy(verifiedAt = 2))).isTrue()
        for (replacement in listOf(
            row.copy(platformSlug = "gb"), row.copy(nameKey = "other"), row.copy(fileName = "pilot.zip"),
            row.copy(sizeBytes = 1), row.copy(isDirectory = true), row.copy(relPath = "gb/Pilot.zip"),
            row.copy(downloadedByApp = false),
        )) assertThat(row.matchesIndex(replacement)).isFalse()
        val inconsistent = row.copy(relPath = "gb/Other.zip")
        assertThat(inconsistent.matchesIndex(inconsistent)).isFalse()
    }

    @Test fun rootChangesDiscardOnlyOldIndexRowsBeforePublishingAndInvalidateSelections() = runTest {
        val roots = IndexRoot()
        val old = roots.generation
        val rows = mutableListOf(row)
        val file = folder.newFile("Pilot.zip").apply { writeText("123") }
        roots.select(unchanged = false, clear = { rows.clear() }) {
            assertThat(rows).isEmpty()
            assertThat(roots.generation).isNotEqualTo(old)
        }
        val second = roots.generation
        roots.select(false, {}, {})
        assertThat(roots.generation).isNotEqualTo(old)
        assertThat(roots.generation).isNotEqualTo(second)
        assertThat(file.readText()).isEqualTo("123")
    }

    @Test fun choosingTheSameVolumeLeavesTheDownloadAssociationsIntact() = runTest {
        val roots = IndexRoot()
        val generation = roots.generation
        roots.select(true, { error("must not clear") }, { error("must not change root") })
        assertThat(roots.generation).isEqualTo(generation)
    }

    @Test fun failedIndexCleanupCannotRedirectOldEntriesToAnotherRoot() = runTest {
        val roots = IndexRoot()
        var changed = false
        val attempt = runCatching { roots.select(false, { error("unavailable") }, { changed = true }) }
        assertThat(attempt.isFailure).isTrue()
        assertThat(changed).isFalse()
    }

    @Test fun anEmptyFileThatHasSinceBeenFilledCannotBeDeletedByTheOldSelection() {
        val file = folder.newFile("empty.zip")
        val indexed = gateway.list("").single()
        assertThat(indexed.sizeBytes).isEqualTo(0L)
        file.writeText("123")
        assertThat(gateway.deleteIndexed("", file.name, false, indexed.sizeBytes)).isFalse()
        val provider = listOf(SafChild("doc", file.name, false, file.length(), 1))
        assertThat(provider.indexedChild(file.name, false, indexed.sizeBytes)).isNull()
        assertThat(file.readText()).isEqualTo("123")
    }

    @Test fun legacyFirmwareEntryCannotDeleteANamesakeAtTheGameRoot() {
        val legacy = row.copy(platformSlug = "bios", relPath = row.fileName)
        val scanned = legacy.copy(downloadedByApp = false)
        assertThat(legacy.matchesIndex(legacy)).isFalse()
        assertThat(legacy.matchesIndex(scanned)).isFalse()
        assertThat(scanned.matchesIndex(legacy)).isFalse()
        assertThat(scanned.matchesIndex(scanned)).isTrue()
        assertThat(row.matchesIndex(row)).isTrue()
    }

    @Test fun aFileReplacedByADirectoryNeverTriggersRecursiveRemoval() {
        val dir = folder.newFolder("gba", "Pilot.zip")
        val keep = File(dir, "keep.bin").apply { writeText("123") }
        assertThat(gateway.deleteIndexed("gba", "Pilot.zip", false, 3)).isFalse()
        assertThat(keep.readText()).isEqualTo("123")
    }

    @Test fun changedFilesArePreservedAndMatchingFilesCanBeRemoved() {
        val f = folder.newFile("Pilot.zip").apply { writeText("123") }
        assertThat(gateway.deleteIndexed("", f.name, true, 0)).isFalse()
        assertThat(gateway.deleteIndexed("", f.name, false, 4)).isFalse()
        assertThat(f.readText()).isEqualTo("123")
        assertThat(gateway.deleteIndexed("", f.name, false, 3)).isTrue()
        assertThat(f.exists()).isFalse()
        assertThat(gateway.deleteIndexed("", f.name, false, 3)).isFalse()
    }

    @Test fun anIndexedDirectoryCanStillBeRemovedWithoutTouchingItsNeighbour() {
        val folderA = folder.newFolder("gba", "disc", "A")
        File(folderA, "one.bin").writeText("1")
        val other = folder.newFolder("gba", "disc", "B")
        assertThat(gateway.deleteIndexed("gba/disc", "A", true, 0)).isTrue()
        assertThat(folderA.exists()).isFalse()
        assertThat(other.exists()).isTrue()
    }

    @Test fun indexedPathsMustIdentifyOneChildUnderTheSelectedRoot() {
        for (bad in listOf("", " ", "../A", "..", "A/B", ".", "A\\B", "/A"))
            assertThat(validIndexedPath("gba", bad)).isFalse()
        for (bad in listOf("..", "gba/..", "gba//roms", "/gba", "gba/", "./gba"))
            assertThat(validIndexedPath(bad, "A")).isFalse()
        assertThat(validIndexedPath("GBA/USA", "Pilot [USA] (Rev 1).zip")).isTrue()
    }

    @Test fun safRemovalRequiresASingleExactDocument() {
        val original = SafChild("1", "Pilot.zip", false, 3, 0)
        val list = listOf(original)
        assertThat(list.indexedChild("Pilot.zip", false, 3)).isEqualTo(original)
        assertThat(list.indexedChild("pilot.zip", false, 3)).isNull()
        assertThat(list.indexedChild("Pilot.zip", true, 0)).isNull()
        assertThat(list.indexedChild("Pilot.zip", false, 2)).isNull()
        assertThat((list + original.copy(docId = "2")).indexedChild("Pilot.zip", false, 3)).isNull()
    }
}
