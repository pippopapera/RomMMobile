package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.FileGateway
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.feature.downloads.engine.Extractor
import java.io.FilterOutputStream
import java.io.OutputStream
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

    private fun extract(vararg names: String, abort: () -> Boolean = { false }): Extractor.Result =
        extractMembers(names.map { it to it.toByteArray() }, abort)

    private fun extractMembers(
        members: List<Pair<String, ByteArray>>,
        abort: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {},
        storage: FileGateway = gateway,
    ): Extractor.Result {
        val archive = folder.newFile("Étoile.$format")
        if (format == "zip") {
            ZipOutputStream(archive.outputStream()).use { out ->
                for ((name, data) in members) {
                    out.putNextEntry(ZipEntry(name))
                    out.write(data)
                    out.closeEntry()
                }
            }
        } else {
            SevenZOutputFile(archive).use { out ->
                out.setContentCompression(SevenZMethod.DEFLATE)
                for ((entry, data) in members) {
                    out.putArchiveEntry(SevenZArchiveEntry().apply {
                        name = entry
                        isDirectory = entry.endsWith('/')
                    })
                    if (data.isNotEmpty()) out.write(data)
                    out.closeArchiveEntry()
                }
            }
        }
        return runBlocking {
            val extractor = Extractor(storage)
            if (format == "zip") extractor.extractZip(archive, dir.name, ".romm-test.tmp", abort, onProgress)
            else extractor.extract7z(archive, dir.name, ".romm-test.tmp", abort, onProgress)
        }
    }

    @Test fun preserveMemberBoundariesAndProgressAcrossEmptyAndIgnoredEntries() {
        val first = ByteArray(1 shl 20) { (it * 31).toByte() }
        val second = ByteArray(first.size + 17) { (it * 13 + 1).toByte() }
        val tail = byteArrayOf(0, -1, 42)
        val ticks = mutableListOf<Long>()
        val result = extractMembers(
            listOf(
                "Disc.bin" to first,
                "Extra/" to byteArrayOf(),
                "Extra/empty" to byteArrayOf(),
                "__MACOSX/ignored" to first,
                "Extra/.DS_Store" to tail,
                "Extra/Disc 2.bin" to second,
                "end" to tail,
            ),
            onProgress = { ticks += it },
        )
        assertThat(result.topLevelNames).containsExactly("Disc.bin", "Extra", "end").inOrder()
        assertThat(result.bytesWritten).isEqualTo(first.size.toLong() + second.size + tail.size)
        assertThat(dir.resolve("Disc.bin").readBytes()).isEqualTo(first)
        assertThat(dir.resolve("Extra/empty").readBytes()).isEmpty()
        assertThat(dir.resolve("Extra/Disc 2.bin").readBytes()).isEqualTo(second)
        assertThat(dir.resolve("end").readBytes()).isEqualTo(tail)
        assertThat(dir.resolve("Extra").list()!!.toList()).containsExactly("empty", "Disc 2.bin")
        assertThat(dir.list()!!.toList()).containsExactlyElementsIn(result.topLevelNames)
        // Exactly 1 MiB does not tick. The second member crosses the threshold once.
        if (format == "7z") assertThat(ticks).containsExactly(first.size.toLong())
        else {
            assertThat(ticks.single()).isGreaterThan(0L)
            assertThat(ticks.single()).isAtMost(folder.root.resolve("Étoile.zip").length())
        }
    }

    @Test fun smallMembersReuseTheSameTransferBuffer() {
        val buffers = mutableListOf<ByteArray>()
        val recording = object : FileGateway by gateway {
            override fun openOutput(relDir: String, name: String): OutputStream =
                object : FilterOutputStream(gateway.openOutput(relDir, name)) {
                    override fun write(bytes: ByteArray, off: Int, len: Int) {
                        buffers.add(bytes)
                        out.write(bytes, off, len)
                    }
                }
        }
        val entries = List(12) { "part$it.bin" to byteArrayOf(it.toByte()) }
        val result = extractMembers(entries, storage = recording)
        assertThat(result.bytesWritten).isEqualTo(entries.size.toLong())
        assertThat(buffers).hasSize(entries.size)
        assertThat(buffers.first()).hasLength(1 shl 18)
        assertThat(buffers.all { it === buffers.first() }).isTrue()
    }

    @Test fun abortInsideMemberPrecedesItsProgressTickAndRemovesAllStagedFiles() {
        val save = dir.resolve("keep.sav").apply { writeText("progress") }
        val ticks = mutableListOf<Long>()
        val error = runCatching {
            extractMembers(
                listOf("small" to byteArrayOf(1), "large" to ByteArray((1 shl 20) + 1)),
                abort = { dir.resolve(".romm-test.tmp/large").length() > (1L shl 20) },
                onProgress = { ticks += it },
            )
        }.exceptionOrNull()
        assertThat(error).isInstanceOf(Extractor.Aborted::class.java)
        assertThat(ticks).isEmpty()
        assertThat(save.readText()).isEqualTo("progress")
        assertThat(dir.list()!!.toList()).containsExactly(save.name)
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
