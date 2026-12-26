package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.feature.downloads.engine.Extractor
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExtractorSolidTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir by lazy { folder.newFolder("roms") }

    // SevenZOutputFile writes separate blocks. This 199-byte fixture was generated
    // with 7-Zip (-ms=on -m0=lzma2 -mqs=off -mtm=off -mta=off -mtc=off).
    // After an empty file, A.bin, B/.DS_Store, C.bin and D.bin share one solid block.
    private val solid = Base64.getDecoder().decode(
        "N3q8ryccAAT80kpuhgAAAAAAAAAhAAAAAAAAACkwuxIBAAwBAgMEBcjJygCA/yoJAAAAgTMHrg/PBHGMB8hD" +
            "f0Gx+v3dg6hQaSoWQxM/B2eRY3w9i7BSO++8WtSyhjmfeAamxq/LKIiwpzcBBIhMRIyPjq8WrsgmAR3V" +
            "fNpcuflSXM3hGwdh0DwwnkwQq2/aJog60lLe0jyf6jfGTVjOjVbpStOr4BcGEQEJdQAHCwEAASMDAQEF" +
            "XQAQAAAMgKIKAUAMhXYAAA=="
    )

    private fun extract(): Extractor.Result = runBlocking {
        val archive = folder.newFile("solid.7z").apply { writeBytes(solid) }
        val gateway = DirectFileGateway(StorageRoot.Direct(folder.root.path))
        Extractor(gateway).extract7z(archive, dir.name, ".romm-test.tmp", { false }, {})
    }

    @Test fun skippedMemberDoesNotShiftTheRestOfTheBlock() {
        val result = extract()
        assertThat(result.topLevelNames).containsExactly("zero", "A.bin", "C.bin", "D.bin").inOrder()
        assertThat(result.bytesWritten).isEqualTo(10L)
        assertThat(dir.resolve("zero").readBytes()).isEmpty()
        assertThat(dir.resolve("A.bin").readBytes()).isEqualTo(byteArrayOf(1, 2, 3, 4, 5))
        assertThat(dir.resolve("C.bin").readBytes()).isEqualTo(byteArrayOf(0, -128, -1, 42))
        assertThat(dir.resolve("D.bin").readBytes()).isEqualTo(byteArrayOf(9))
        assertThat(dir.list()!!.toList()).containsExactlyElementsIn(result.topLevelNames)
    }

    @Test fun damagedSkippedMemberStillFailsTheSolidBlockAndRemovesStaging() {
        // The small LZMA2 chunk is stored uncompressed. Byte 40 belongs to B/.DS_Store.
        solid[40] = 0
        val save = dir.resolve("keep.sav").apply { writeText("progress") }
        val error = runCatching { extract() }.exceptionOrNull()
        assertThat(error).isInstanceOf(IOException::class.java)
        assertThat(save.readText()).isEqualTo("progress")
        assertThat(dir.list()!!.toList()).containsExactly(save.name)
    }
}
