package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.FileGateway
import com.rommmobile.app.core.storage.FileInfo
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.data.db.LocalFileEntity
import com.rommmobile.app.data.repo.DownloadAliasStore
import com.rommmobile.app.data.repo.Installation
import com.rommmobile.app.data.repo.RomReplacement
import com.rommmobile.app.data.repo.checkedReplacement
import com.rommmobile.app.data.repo.flatArchive
import com.rommmobile.app.data.repo.isSidecar
import com.rommmobile.app.data.repo.permits
import com.rommmobile.app.data.repo.readIndexRows
import com.rommmobile.app.feature.downloads.engine.Extractor
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FlatArchiveMembersTest {
    @get:Rule val folder = TemporaryFolder()
    private val gateway get() = DirectFileGateway(StorageRoot.Direct(folder.root.path))
    private val store get() = DownloadAliasStore(folder.root.resolve("private"))
    private val stamp = 1_689_000_000_000L
    private val key = "travel (italy)"
    private val game = "Travel.gba"
    private val extra = "README.txt"
    private val names = listOf(game, extra).sorted()
    private val approval get() = RomReplacement(gateway.root.serialize(), "gba", names, true)

    private fun install(members: List<String> = names): List<LocalFileEntity> {
        val dir = folder.newFolder("gba")
        for (name in members) dir.resolve(name).apply { writeText("game"); check(setLastModified(stamp)) }
        val book = store.open(gateway.root, "gba")
        val rows = book.rememberExtraction("gba", "gba", false, members.toSet(), gateway.list("gba"), key, stamp + 100)
        book.commit()
        return rows
    }

    private fun rescan(): List<LocalFileEntity> {
        val book = store.open(gateway.root, "gba")
        val rows = readIndexRows("gba", listOf("gba"), gateway, emptyList(), stamp + 500, book, ::isSidecar)
        book.reconcile(listOf("gba"), rows)
        book.commit()
        return rows
    }

    private fun verify(rows: List<LocalFileEntity>, approvedAt: Long = stamp + 300) =
        checkedReplacement(gateway, "gba", "Travel.zip", true, rows, approvedAt) {
            store.open(gateway.root, "gba")
        }

    private fun permits(rows: List<LocalFileEntity>) = verify(rows).permits(approval, "Travel.zip")

    @Test fun rescanDuringPauseKeepsExactApprovedSetWithoutIndexingTheReadme() {
        val original = install()
        assertThat(original.map { it.fileName }).containsExactly(game)
        assertThat(permits(original)).isTrue()
        val scanned = rescan()
        assertThat(scanned.map { it.fileName }).containsExactly(game)
        assertThat(permits(scanned)).isTrue()
        assertThat(verify(rescan(), Long.MAX_VALUE)).isEqualTo(Installation.Present(approval))
    }

    @Test fun replacementUsesOnlyApprovedNamesAndDoesNotTouchAdjacentSaves() {
        install()
        val dir = folder.root.resolve("gba")
        val save = dir.resolve("Travel.sav").apply { writeText("progress") }
        val archive = folder.newFile("Travel.zip")
        ZipOutputStream(archive.outputStream()).use { zip ->
            for (name in names) {
                zip.putNextEntry(ZipEntry(name))
                zip.write("new".toByteArray())
                zip.closeEntry()
            }
        }
        val approved = (verify(rescan(), Long.MAX_VALUE) as Installation.Present).replacement
        assertThat(approved).isEqualTo(approval)
        val extractor = Extractor(gateway, approved.names, "gba") { move ->
            check(verify(rescan()).permits(approved, archive.name))
            move()
        }
        runBlocking { extractor.extractZip(archive, "gba", ".romm-test.tmp", { false }, {}) }
        for (member in names) assertThat(dir.resolve(member).readText()).isEqualTo("new")
        assertThat(save.readText()).isEqualTo("progress")
    }

    @Test fun changedOrMissingNoteCannotBeRestoredByReusingItsOldTimestamp() {
        val initial = install()
        val readme = folder.root.resolve("gba/$extra")
        check(readme.setLastModified(stamp - 10_000))
        assertThat(verify(initial)).isEqualTo(Installation.Ambiguous)
        assertThat(verify(rescan())).isEqualTo(Installation.Ambiguous)
        check(readme.setLastModified(stamp))
        assertThat(verify(rescan(), Long.MAX_VALUE)).isEqualTo(Installation.Ambiguous)
        check(readme.delete())
        assertThat(permits(rescan())).isFalse()
    }

    @Test fun aNoteAloneIsNeitherAnInstallationNorAnEntryForRemoval() {
        val indexed = install().single()
        val fake = indexed.copy(fileName = extra, relPath = "gba/$extra")
        val book = store.open(gateway.root, "gba")
        assertThat(book.remove(gateway, fake)).isFalse()
        assertThat(book.remove(gateway, indexed)).isTrue()
        assertThat(rescan()).isEmpty()
        assertThat(folder.root.resolve("gba/$extra").readText()).isEqualTo("game")
        assertThat(book.remove(gateway, fake)).isFalse()
    }

    @Test fun aNewGameWithTheSameKeyCannotAdoptAnotherExtraOrLegacyEvidence() {
        val rows = install()
        val book = store.open(gateway.root, "gba")
        val live = gateway.list("gba")
        for (file in live) book.remember("gba/${file.name}", file, key)
        book.commit()
        assertThat(permits(rows)).isFalse()
        assertThat(permits(rescan())).isFalse()
        val second = rows.single().copy(fileName = extra, relPath = "gba/$extra")
        assertThat(verify(rows + second)).isEqualTo(Installation.Ambiguous)
    }

    @Test fun savesPatchesAndUnknownNotesCannotBeAddedToApprovalOrExposedForRemoval() {
        val unsafe = listOf("save.sav", "save.SRM", "game.rtc", "game.state", "patch.ips", "settings.ini", ".save")
        val rows = install(names + unsafe)
        assertThat(rows.map { it.fileName }).containsExactly(game)
        assertThat(rescan().map { it.fileName }).containsExactly(game)
        val proposal = verify(rows) as Installation.Present
        assertThat(proposal.replacement.names).containsExactly(game)
        assertThat(proposal.permits(approval, "Travel.zip")).isFalse()
        val gameInfo = FileInfo(game, false, 4L, stamp)
        for (note in unsafe) {
            val files = listOf(gameInfo, FileInfo(note, false, 4L, stamp))
            assertThat(flatArchive(setOf(game, note), files, key)).isNull()
        }
    }

    @Test fun incompleteOrAmbiguousMetadataNeverCreatesAGroup() {
        val gameInfo = FileInfo(game, false, 4L, stamp)
        val note = FileInfo(extra, false, 4L, stamp)
        val files = listOf(gameInfo, note)
        val published = names.toSet()
        assertThat(flatArchive(published, files, null)).isNull()
        assertThat(flatArchive(published, files + note, key)).isNull()
        assertThat(flatArchive(published, listOf(gameInfo), key)).isNull()
        assertThat(flatArchive(published, listOf(gameInfo, note.copy(lastModified = 0L)), key)).isNull()
        assertThat(flatArchive(published, listOf(gameInfo, note.copy(isDirectory = true)), key)).isNull()
        assertThat(flatArchive(setOf(extra), listOf(note), key)).isNull()
        val other = note.copy(name = extra.uppercase())
        assertThat(flatArchive(published + other.name, files + other, key)).isNull()
    }

    @Test fun safChecksEveryMemberInOneListingAndRejectsDuplicates() {
        val provider = object : FileGateway by gateway {
            override val root = StorageRoot.Saf("content://documents/tree/test")
            var listings = 0
            var files = (names + "Release.NFO").map { FileInfo(it, false, 4L, stamp) }
            override fun list(relDir: String): List<FileInfo> { listings++; return files }
            override fun exists(relDir: String, name: String): Boolean = error("individual probe")
        }
        val published = provider.files.map { it.name }.toSet()
        val book = store.open(provider.root, "gba")
        val rows = book.rememberExtraction("gba", "gba", false, published, provider.files, key, stamp + 100)
        book.commit()
        fun decision() = checkedReplacement(provider, "gba", "Travel.zip", true, rows, stamp + 300) {
            store.open(provider.root, "gba")
        }
        assertThat(rows.map { it.fileName }).containsExactly(game)
        assertThat((decision() as Installation.Present).replacement.names).containsExactlyElementsIn(published)
        assertThat(provider.listings).isEqualTo(1)
        provider.files += provider.files.last()
        assertThat(decision()).isEqualTo(Installation.Ambiguous)
        assertThat(provider.listings).isEqualTo(2)
    }

    @Test fun staleGroupWithOnePayloadMissingMustNotProposeAnySubset() {
        install(names + "Travel2.gba")
        check(folder.root.resolve("gba/Travel2.gba").delete())
        val remaining = rescan()
        assertThat(remaining.map { it.fileName }).containsExactly(game)
        assertThat(verify(remaining, Long.MAX_VALUE)).isEqualTo(Installation.Ambiguous)
    }
}
