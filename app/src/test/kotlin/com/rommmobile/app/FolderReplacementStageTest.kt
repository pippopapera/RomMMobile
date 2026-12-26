package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.storage.infoForIndex
import com.rommmobile.app.data.db.LocalFileEntity
import com.rommmobile.app.data.db.MappingSource
import com.rommmobile.app.data.mapping.FolderMapping
import com.rommmobile.app.data.repo.DownloadAliasStore
import com.rommmobile.app.data.repo.RomReplacement
import com.rommmobile.app.data.repo.checkedReplacement
import com.rommmobile.app.data.repo.permits
import com.rommmobile.app.data.repo.readIndexRows
import com.rommmobile.app.data.repo.replacementStageParent
import com.rommmobile.app.feature.downloads.engine.Extractor
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class FolderReplacementStageTest(private val format: String) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun formats() = listOf("zip", "7z")
    }

    @get:Rule val folder = TemporaryFolder()
    private val direct get() = DirectFileGateway(StorageRoot.Direct(folder.root.path))
    private val storage get() = DownloadAliasStore(folder.root.resolve("private"))
    private val stamp = 1_698_000_000_000L
    private val stageName = ".romm-617.tmp"
    private val stage get() = folder.root.resolve("psx/$stageName")
    private val game get() = folder.root.resolve("psx/Disc")
    private val members = listOf("Disc.bin", "Disc.cue")
    private val mapping = FolderMapping("psx", "psx", MappingSource.USER, 1)
    private val approved get() = RomReplacement(direct.root.serialize(), "psx/Disc", members, true)
    private val row = LocalFileEntity("psx", "Disc", "disc (italy)", 0, "psx/Disc", true, true, stamp)

    private fun fixture(): File {
        check(game.mkdirs())
        val book = storage.open(direct.root, "psx")
        for (name in members) {
            game.resolve(name).apply { writeText("old"); check(setLastModified(stamp)) }
            book.remember("psx/Disc/$name", checkNotNull(direct.infoForIndex("psx/Disc", name)), row.nameKey)
        }
        check(game.setLastModified(stamp))
        book.remember(row.relPath, checkNotNull(direct.infoForIndex("psx", "Disc")), row.nameKey)
        book.commit()
        val archive = folder.newFile("Disc.$format")
        if (format == "zip") {
            ZipOutputStream(archive.outputStream()).use { stream ->
                members.forEach { name ->
                    stream.putNextEntry(ZipEntry(name))
                    stream.write("new".toByteArray())
                    stream.closeEntry()
                }
            }
        } else {
            SevenZOutputFile(archive).use { stream ->
                stream.setContentCompression(SevenZMethod.DEFLATE)
                members.forEach { file ->
                    stream.putArchiveEntry(SevenZArchiveEntry().apply { name = file })
                    stream.write("new".toByteArray())
                    stream.closeArchiveEntry()
                }
            }
        }
        return archive
    }

    private fun rescan() {
        val book = storage.open(direct.root, "psx")
        val rows = readIndexRows("psx", listOf("psx"), direct, emptyList(), stamp + 3_000, book) { false }
        book.reconcile(listOf("psx"), rows)
        book.commit()
        assertThat(rows.single().downloadedByApp).isTrue()
        assertThat(rows.single().nameKey).isEqualTo(row.nameKey)
        assertThat(game.lastModified()).isEqualTo(stamp)
    }

    private fun perform(archive: File, beforePublish: () -> Unit = {}, abort: () -> Boolean = { false }) = runBlocking {
        val parent = checkNotNull(replacementStageParent(row.relPath, listOf(row), listOf(mapping)))
        fun valid() = checkedReplacement(direct, row.relPath, archive.name, true, listOf(row), stamp + 2_000) {
            storage.open(direct.root, "psx")
        }.permits(approved, archive.name)
        check(valid())
        val extractor = Extractor(direct, members, parent) { publish ->
            beforePublish()
            if (!valid()) throw Extractor.Conflict()
            publish()
        }
        if (format == "zip") extractor.extractZip(archive, row.relPath, stageName, abort, {})
        else extractor.extract7z(archive, row.relPath, stageName, abort, {})
    }

    @Test fun rescanWhileExtractingAndPauseKeepTheOldFolderUnchangedAndResumable() {
        val archive = fixture()
        val error = runCatching {
            perform(archive) {
                if (!stage.resolve(members.first()).isFile) false else {
                    rescan()
                    true
                }
            }
        }.exceptionOrNull()
        assertThat(error).isInstanceOf(Extractor.Aborted::class.java)
        assertThat(stage.exists()).isFalse()
        rescan()
        for (name in members) assertThat(game.resolve(name).readText()).isEqualTo("old")
        perform(archive, beforePublish = { rescan() })
        assertThat(stage.exists()).isFalse()
        for (name in members) assertThat(game.resolve(name).readText()).isEqualTo("new")
    }

    @Test fun modifiedMemberBetweenExtractionAndPublicationPreventsTheWholeReplacement() {
        val archive = fixture()
        val error = runCatching {
            perform(archive, beforePublish = {
                game.resolve(members.last()).apply { writeText("alt"); check(setLastModified(stamp + 1_000)) }
            })
        }.exceptionOrNull()
        assertThat(error).isInstanceOf(Extractor.Conflict::class.java)
        assertThat(game.resolve(members.first()).readText()).isEqualTo("old")
        assertThat(game.resolve(members.last()).readText()).isEqualTo("alt")
        assertThat(stage.exists()).isFalse()
    }

    @Test fun existingDirectoryIsNotReusedOrRemoved() {
        val archive = fixture()
        check(stage.mkdir())
        val keep = stage.resolve(members.first()).apply { writeText("unrelated") }
        assertThat(runCatching { perform(archive) }.exceptionOrNull()).isInstanceOf(IOException::class.java)
        assertThat(keep.readText()).isEqualTo("unrelated")
        assertThat(game.resolve(members.first()).readText()).isEqualTo("old")
    }

    @Test fun swappedStagingDirectoryIsNotRemovedOnAbort() {
        val archive = fixture()
        val other = stage.resolve("keep")
        val error = runCatching {
            perform(archive) {
                Files.move(stage.toPath(), folder.root.resolve("previous").toPath())
                check(stage.mkdir())
                other.writeText("foreign")
                true
            }
        }.exceptionOrNull()
        assertThat(error).isInstanceOf(Extractor.Aborted::class.java)
        assertThat(other.readText()).isEqualTo("foreign")
    }

    @Test fun onlyAnOwnedGameDirectoryCanStageAboveTheTarget() {
        fun parent(entry: LocalFileEntity, vararg mappings: FolderMapping) =
            replacementStageParent(row.relPath, listOf(entry), mappings.toList())
        assertThat(parent(row, mapping)).isEqualTo("psx")
        assertThat(parent(row.copy(downloadedByApp = false), mapping)).isNull()
        assertThat(parent(row, mapping.copy(relDir = "elsewhere"))).isNull()
        assertThat(parent(row, mapping, mapping.copy(platformSlug = "other", relDir = "psx/Disc/Saves"))).isNull()
        val regular = row.copy(fileName = "game.bin", relPath = "psx/Disc/game.bin", isDirectory = false)
        assertThat(parent(regular, mapping.copy(relDir = "psx/Disc"))).isEqualTo("psx/Disc")
    }
}
