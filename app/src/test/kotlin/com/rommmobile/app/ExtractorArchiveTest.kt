package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.feature.downloads.engine.Extractor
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
class ExtractorArchiveTest(private val format: String) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun formats() = listOf("zip", "7z")
    }

    @get:Rule val folder = TemporaryFolder()
    private val dir by lazy { folder.newFolder("roms") }
    private val gateway by lazy { DirectFileGateway(StorageRoot.Direct(folder.root.path)) }
    private val original = "Étoile 星 (Europe) (Rev 1) [Patch].NDS"

    private fun extract(vararg names: String, abort: () -> Boolean = { false }): Extractor.Result {
        val archive = folder.newFile("Étoile.$format")
        if (format == "zip") {
            ZipOutputStream(archive.outputStream()).use { out ->
                for (name in names) {
                    out.putNextEntry(ZipEntry(name))
                    out.write(name.toByteArray())
                    out.closeEntry()
                }
            }
        } else {
            SevenZOutputFile(archive).use { out ->
                out.setContentCompression(SevenZMethod.DEFLATE)
                for (entry in names) {
                    out.putArchiveEntry(SevenZArchiveEntry().apply { name = entry })
                    out.write(entry.toByteArray())
                    out.closeArchiveEntry()
                }
            }
        }
        return runBlocking {
            val extractor = Extractor(gateway)
            if (format == "zip") extractor.extractZip(archive, dir.name, ".romm-test.tmp", abort, {})
            else extractor.extract7z(archive, dir.name, ".romm-test.tmp", abort, {})
        }
    }

    @Test fun cleanArchiveTitleKeepsMemberNamesAndFolders() {
        val nested = "Extra/Disc 2.bin"
        val result = extract(original, nested, "__MACOSX/._disc", ".DS_Store")
        assertThat(result.topLevelNames).containsExactly(original, "Extra")
        assertThat(result.bytesWritten).isEqualTo((original + nested).toByteArray().size.toLong())
        assertThat(dir.resolve(original).readText()).isEqualTo(original)
        assertThat(dir.resolve(nested).readText()).isEqualTo(nested)
        assertThat(dir.list()!!.toList()).containsExactly(original, "Extra")
    }

    @Test fun nameConflictKeepsBothUserDataAndDestinationUnchanged() {
        dir.resolve(original).writeText("existing")
        val error = runCatching { extract("Other.nds", original) }.exceptionOrNull()
        assertThat(error).isInstanceOf(Extractor.Conflict::class.java)
        assertThat(dir.resolve(original).readText()).isEqualTo("existing")
        assertThat(dir.list()!!.toList()).containsExactly(original)
    }

    @Test fun abortAfterTheFirstWriteRemovesStagingAndPreservesSaves() {
        val save = dir.resolve("Étoile.sav").apply { writeText("progress") }
        val error = runCatching {
            extract(original, "Other.nds") { dir.resolve(".romm-test.tmp/$original").length() > 0 }
        }.exceptionOrNull()
        assertThat(error).isInstanceOf(Extractor.Aborted::class.java)
        assertThat(save.readText()).isEqualTo("progress")
        assertThat(dir.list()!!.toList()).containsExactly(save.name)
    }
}
