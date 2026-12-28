package com.rommmobile.app.feature.downloads.engine

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.data.db.DownloadKind.ROM
import java.io.File
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StoredZipTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir by lazy { folder.newFolder("roms") }

    // Python zipfile writing 星.m3u and Disc.bin as ZIP_STORED to a non-seekable stream.
    // Both local headers have bit 3 set, with CRC and sizes in trailing data descriptors.
    private val bytes = Base64.getDecoder().decode(
        "UEsDBBQACAgAAAAAIQAAAAAAAAAAAAAAAAAHAAAA5pifLm0zdURpc2MuYmluClBLBwgCu0BKCQAAAAkAAABQ" +
            "SwMEFAAIAAAAAAAhAAAAAAAAAAAAAAAAAAgAAABEaXNjLmJpbgABAv9QSwcIJDiyPwQAAAAEAAAAUEsBAhQD" +
            "FAAICAAAAAAhAAK7QEoJAAAACQAAAAcAAAAAAAAAAAAAAIABAAAAAOaYny5tM3VQSwECFAMUAAgAAAAAACEA" +
            "JDiyPwQAAAAEAAAACAAAAAAAAAAAAAAAgAE+AAAARGlzYy5iaW5QSwUGAAAAAAIAAgBrAAAAeAAAAAAA"
    )

    private fun download() = folder.newFile("game.part").apply {
        writeBytes(bytes)
        checkDownloadedFile(this, ROM, "game.zip")
    }

    private fun extract(archive: File): Extractor.Result = runBlocking {
        val gateway = DirectFileGateway(StorageRoot.Direct(folder.root.path))
        Extractor(gateway).extractZip(archive, dir.name, ".romm-test.tmp", { false }, {})
    }

    @Test fun extractsStoredMembersWithDataDescriptors() {
        val result = extract(download())
        assertThat(result.topLevelNames).containsExactly("星.m3u", "Disc.bin").inOrder()
        assertThat(result.bytesWritten).isEqualTo(13L)
        assertThat(dir.resolve("星.m3u").readText()).isEqualTo("Disc.bin\n")
        assertThat(dir.resolve("Disc.bin").readBytes()).isEqualTo(byteArrayOf(0, 1, 2, -1))
        assertThat(dir.list()!!.toList()).containsExactlyElementsIn(result.topLevelNames)
    }

    @Test fun corruptSecondMemberPreventsPublishingThePlaylist() {
        bytes[100] = 42 // First byte of Disc.bin. Keep the original CRC.
        assertRejectedBeforePublication()
    }

    @Test fun wrongUncompressedSizePreventsPublishingThePlaylist() {
        bytes[197] = 5 // Central directory size for Disc.bin. The four bytes and CRC are intact.
        assertRejectedBeforePublication()
    }

    private fun assertRejectedBeforePublication() {
        val archive = download()
        val save = dir.resolve("keep.sav").apply { writeText("progress") }
        val error = runCatching { extract(archive) }.exceptionOrNull()
        assertThat(error).isInstanceOf(InvalidDownload::class.java)
        assertThat(save.readText()).isEqualTo("progress")
        assertThat(dir.list()!!.toList()).containsExactly(save.name)
    }
}
