package com.rommmobile.app.feature.downloads.engine

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.data.db.DownloadKind.FIRMWARE
import com.rommmobile.app.data.db.DownloadKind.ROM
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadValidationTest {
    @get:Rule val folder = TemporaryFolder()

    private fun rejected(code: String, run: () -> Unit) {
        val error = runCatching { run() }.exceptionOrNull()
        assertThat(error).isInstanceOf(InvalidDownload::class.java)
        assertThat((error as InvalidDownload).code).isEqualTo(code)
    }

    private fun zip(vararg entries: Pair<String, String>): File = folder.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { out ->
            for ((name, text) in entries) {
                out.putNextEntry(ZipEntry(name))
                out.write(text.toByteArray())
                out.closeEntry()
            }
        }
    }

    @Test fun htmlIsNotAGameOrBiosOnFullOrResumedTransfers() {
        for (status in listOf(200, 206)) {
            for (type in listOf(" Text/HTML; charset=utf-8", "application/xhtml+xml")) {
                rejected("html_response") { checkContentType(status, type, ROM, "Game.zip") }
                rejected("html_response") { checkContentType(status, type, FIRMWARE, "bios.bin") }
            }
        }
    }

    @Test fun errorResponsesAreHandledByStatusAndNotByMimeType() {
        for (status in listOf(401, 403, 404, 416, 503)) {
            checkContentType(status, "text/html", ROM, "Game.gba")
        }
        checkContentType(200, null, ROM, "Game.gba")
        checkContentType(206, "application/octet-stream", FIRMWARE, "bios.bin")
    }

    @Test fun htmlLoginDisguisedAsBinaryIsDetectedOnDiskToo() {
        val page = folder.newFile()
        for (content in listOf("\uFEFF  <!DOCTYPE html><body>login", "\n <HtML lang='en'>Sign in")) {
            page.writeText(content)
            rejected("html_response") { checkDownloadedFile(page, ROM, "Galaxy.nds") }
            rejected("html_response") { checkDownloadedFile(page, ROM, "Galaxy.zip") }
            rejected("html_response") { checkDownloadedFile(page, FIRMWARE, "bios.bin") }
        }
    }

    @Test fun intentionalWebGamesAndBinaryDataContainingMarkupAreAllowed() {
        val html = folder.newFile().apply { writeText("<html>game</html>") }
        checkContentType(200, "text/html", ROM, "Game.HTML")
        checkDownloadedFile(html, ROM, "Game.HTML")
        rejected("html_response") { checkDownloadedFile(html, FIRMWARE, "bios.html") }
        val binary = folder.newFile().apply { writeBytes(byteArrayOf(0, 4) + html.readBytes()) }
        checkDownloadedFile(binary, ROM, "Game.gbc")
        checkDownloadedFile(binary, FIRMWARE, "bios.bin")
    }

    @Test fun retainedArcadeAndFirmwareArchivesStayByteIdentical() {
        val archive = zip("empty.bin" to "", "Disc/Étoile 星.bin" to "data")
        val before = archive.readBytes()
        checkDownloadedFile(archive, ROM, "mslug.ZIP")
        checkDownloadedFile(archive, FIRMWARE, "neogeo.zip")
        assertThat(archive.readBytes()).isEqualTo(before)
    }

    @Test fun rejectUnusableArchivesEvenIfTheUserKeepsTheZip() {
        val fake = folder.newFile().apply { writeBytes(ByteArray(256) { it.toByte() }) }
        val partial = zip("game.rom" to "bytes").apply { writeBytes(readBytes().dropLast(22).toByteArray()) }
        for (file in listOf(fake, partial, zip(), zip("game.gba" to ""), zip("folder/" to ""),
            zip(".DS_Store" to "meta", "__MACOSX/._game" to "meta"))) {
            rejected("invalid_archive") { checkDownloadedFile(file, ROM, "game.zip") }
            rejected("invalid_archive") { checkDownloadedFile(file, FIRMWARE, "bios.zip") }
        }
    }

    @Test fun emptyOrFakeExtractionRemovesStagingAndLeavesExistingFilesAlone() {
        val gateway = DirectFileGateway(StorageRoot.Direct(folder.root.path))
        val dir = folder.newFolder("gba")
        val saved = dir.resolve("Game.gba").apply { writeText("original") }
        val fake = folder.newFile().apply { writeText("not an archive") }
        for (file in listOf(fake, zip(), zip("Game.gba" to ""), zip("folder/" to ""), zip(".DS_Store" to "meta"))) {
            rejected("invalid_archive") {
                runBlocking {
                    Extractor(gateway, listOf(saved.name)).extractZip(file, dir.name, ".romm-test.tmp", { false }, {})
                }
            }
            assertThat(dir.list()!!.toList()).containsExactly(saved.name)
            assertThat(saved.readText()).isEqualTo("original")
        }
    }

    @Test fun rejectZipMembersThatResolveToTheSameFile() {
        val gateway = DirectFileGateway(StorageRoot.Direct(folder.root.path))
        val dir = folder.newFolder("roms")
        val archive = zip("Disc/track.bin" to "first", "Disc\\track.bin" to "second")
        rejected("invalid_archive") {
            runBlocking { Extractor(gateway).extractZip(archive, dir.name, ".romm-test.tmp", { false }, {}) }
        }
        assertThat(dir.list()!!.toList()).isEmpty()
    }

    @Test fun emptySevenZExtractionCannotBeMarkedComplete() {
        val gateway = DirectFileGateway(StorageRoot.Direct(folder.root.path))
        val dir = folder.newFolder("gba")
        val archive = folder.newFile("empty.7z")
        SevenZOutputFile(archive).use { it.finish() }
        rejected("invalid_archive") {
            runBlocking { Extractor(gateway).extract7z(archive, dir.name, ".romm-test.tmp", { false }, {}) }
        }
        assertThat(dir.list()!!.toList()).isEmpty()
    }
}
