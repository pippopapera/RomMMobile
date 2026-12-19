package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.FileGateway
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.feature.downloads.engine.Extractor
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExtractorReplacementTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir by lazy { folder.newFolder("psx") }
    private val gateway by lazy { DirectFileGateway(StorageRoot.Direct(folder.root.path)) }
    private val discs = listOf("Galaxy (Disc 1).bin", "Galaxy (Disc 2).bin")

    private fun extract(members: List<String>, approved: List<String>?, storage: FileGateway = gateway) {
        val archive = folder.newFile("game.zip")
        ZipOutputStream(archive.outputStream()).use { zip ->
            for (name in members) {
                zip.putNextEntry(ZipEntry(name))
                zip.write("new $name".toByteArray())
                zip.closeEntry()
            }
        }
        runBlocking {
            Extractor(storage, approved).extractZip(archive, dir.name, ".romm-test.tmp", { false }, {})
        }
    }

    @Test fun sameApprovedSetReplacesBothDiscsRegardlessOfOrder() {
        discs.forEach { dir.resolve(it).writeText("old $it") }
        extract(discs.reversed(), discs)
        discs.forEach { assertThat(dir.resolve(it).readText()).isEqualTo("new $it") }
        assertThat(dir.list()!!.toList()).containsExactlyElementsIn(discs)
    }

    @Test fun changedMemberSetLeavesEveryOriginalUntouched() {
        discs.forEach { dir.resolve(it).writeText("old $it") }
        val failure = runCatching { extract(listOf(discs[0], "Other.bin"), discs) }.exceptionOrNull()
        assertThat(failure).isInstanceOf(Extractor.Conflict::class.java)
        discs.forEach { assertThat(dir.resolve(it).readText()).isEqualTo("old $it") }
        assertThat(dir.list()!!.toList()).containsExactlyElementsIn(discs)
    }

    @Test fun unapprovedCollisionOnLastMemberPublishesNothing() {
        dir.resolve(discs[1]).writeText("existing")
        val failure = runCatching { extract(discs, null) }.exceptionOrNull()
        assertThat(failure).isInstanceOf(Extractor.Conflict::class.java)
        assertThat(dir.resolve(discs[1]).readText()).isEqualTo("existing")
        assertThat(dir.list()!!.toList()).containsExactly(discs[1])
    }

    @Test fun lateCollisionDuringFirstInstallPreservesTheNewcomerAndRollsBack() {
        val competing = object : FileGateway by gateway {
            override fun moveWithin(fromRelDir: String, name: String, toRelDir: String): Boolean {
                val moved = gateway.moveWithin(fromRelDir, name, toRelDir)
                if (name == discs.first()) dir.resolve(discs.last()).writeText("other download")
                return moved
            }
        }
        val failure = runCatching { extract(discs, null, competing) }.exceptionOrNull()
        assertThat(failure).isInstanceOf(Extractor.Conflict::class.java)
        assertThat(dir.resolve(discs.last()).readText()).isEqualTo("other download")
        assertThat(dir.list()!!.toList()).containsExactly(discs.last())
    }

    @Test fun ioExceptionOnSecondMoveRollsBackOnlyTheNewFiles() {
        val save = dir.resolve("Galaxy.srm").apply { writeText("progress") }
        val error = IOException("storage full")
        val failing = object : FileGateway by gateway {
            override fun moveWithin(fromRelDir: String, name: String, toRelDir: String): Boolean {
                if (name == discs.last()) throw error
                return gateway.moveWithin(fromRelDir, name, toRelDir)
            }
        }
        val failure = runCatching { extract(discs, null, failing) }.exceptionOrNull()
        assertThat(failure).isInstanceOf(IOException::class.java)
        assertThat(failure).hasMessageThat().isEqualTo(error.message)
        assertThat(save.readText()).isEqualTo("progress")
        assertThat(dir.list()!!.toList()).containsExactly(save.name)
    }

    @Test fun matchingFolderNameDoesNotAuthorizeReplacingSaves() {
        val game = dir.resolve("Galaxy").apply { mkdir() }
        game.resolve("disc.bin").writeText("existing")
        game.resolve("save.srm").writeText("progress")
        val failure = runCatching { extract(listOf("Galaxy/disc.bin"), listOf("Galaxy")) }.exceptionOrNull()
        assertThat(failure).isInstanceOf(Extractor.Conflict::class.java)
        assertThat(game.resolve("disc.bin").readText()).isEqualTo("existing")
        assertThat(game.resolve("save.srm").readText()).isEqualTo("progress")
        assertThat(dir.list()!!.toList()).containsExactly("Galaxy")
    }

    @Test fun failureOnSecondReplacementDoesNotDeleteTheFirstDisc() {
        discs.forEach { dir.resolve(it).writeText("old $it") }
        var published = 0
        val failing = object : FileGateway by gateway {
            override fun moveWithin(fromRelDir: String, name: String, toRelDir: String): Boolean {
                if (toRelDir == dir.name && ++published == 2) return false
                return gateway.moveWithin(fromRelDir, name, toRelDir)
            }
        }
        val failure = runCatching { extract(discs, discs, failing) }.exceptionOrNull()
        assertThat(failure).isInstanceOf(IOException::class.java)
        assertThat(published).isAtLeast(2)
        assertThat(dir.resolve(discs[0]).readText()).isAnyOf("old ${discs[0]}", "new ${discs[0]}")
        assertThat(dir.resolve(discs[1]).readText()).isEqualTo("old ${discs[1]}")
        assertThat(dir.list()!!.toList()).containsExactlyElementsIn(discs)
    }
}
