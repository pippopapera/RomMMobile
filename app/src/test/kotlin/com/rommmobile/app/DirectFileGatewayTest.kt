package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.StorageRoot
import java.io.File
import java.io.IOException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DirectFileGatewayTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun stagingCleanupLeavesSiblingsAloneAndIgnoresOutOfRootMappings() {
        val library = folder.newFolder("library")
        val gateway = DirectFileGateway(StorageRoot.Direct(library.path))
        val saved = folder.newFile("library/Galaxy.srm").apply { writeText("progress") }
        folder.newFolder("library", ".romm-22.tmp", "disc").resolve("disc.bin").writeText("dummy")
        folder.newFile(".romm-23.rommpart")
        assertThat(gateway.stagingEntries("..")).isEmpty()
        assertThat(gateway.stagingEntries("").map { it.name }).containsExactly(".romm-22.tmp")
        assertThat(gateway.delete("", ".romm-22.tmp")).isTrue()
        assertThat(library.list()!!.toList()).containsExactly(saved.name)
        assertThat(saved.readText()).isEqualTo("progress")
    }

    @Test fun missingOrEmptyFoldersAreDistinctFromAFailedListing() {
        val gateway = DirectFileGateway(StorageRoot.Direct(folder.root.path))
        val empty = folder.newFolder("empty")
        val blocked = folder.newFile("nds").apply { writeText("not a folder") }
        assertThat(gateway.list("missing")).isEmpty()
        assertThat(gateway.list(empty.name)).isEmpty()
        val failure = runCatching { gateway.list(blocked.name) }.exceptionOrNull()
        assertThat(failure).isInstanceOf(IOException::class.java)
        assertThat(blocked.readText()).isEqualTo("not a folder")
    }

    @Test fun replacementKeepsTheInstalledNameAndUnrelatedSave() {
        val gateway = DirectFileGateway(StorageRoot.Direct(folder.root.path))
        val gameDir = folder.newFolder("ROMs", "nds")
        val base = "Étoile 星 (Europe) (Rev 1) [Patch]"
        val original = gameDir.resolve("$base.NDS").apply { writeText("old") }
        val save = gameDir.resolve("$base.sav").apply { writeText("progress") }
        val part = folder.newFile("game.part").apply { writeText("replacement") }
        assertThat(gateway.moveIn(part, "ROMs/nds", original.name)).isTrue()
        assertThat(original.readText()).isEqualTo("replacement")
        assertThat(save.readText()).isEqualTo("progress")
        assertThat(part.exists()).isFalse()
        assertThat(gameDir.list()!!.toList()).containsExactly(original.name, save.name)
    }

    @Test fun movingAFolderCannotMergeWithAnExistingFolder() {
        val gateway = DirectFileGateway(StorageRoot.Direct(folder.root.path))
        val incoming = folder.newFolder("stage", "Galaxy").resolve("disc.bin").apply { writeText("incoming") }
        val saved = folder.newFolder("psx", "Galaxy").resolve("Galaxy.srm").apply { writeText("progress") }
        assertThat(gateway.moveWithin("stage", "Galaxy", "psx")).isFalse()
        assertThat(incoming.readText()).isEqualTo("incoming")
        assertThat(saved.readText()).isEqualTo("progress")
        assertThat(saved.parentFile!!.list()!!.toList()).containsExactly(saved.name)
    }

    @Test fun failedCopyPreservesExistingGameAndRemovesTemporaryFile() {
        val gateway = DirectFileGateway(StorageRoot.Direct(folder.root.path))
        val original = folder.newFile("Galaxy.nds").apply { writeText("original") }
        val missing = File(folder.root, "missing.part")
        assertThat(runCatching { gateway.moveIn(missing, "", original.name) }.isFailure).isTrue()
        assertThat(original.readText()).isEqualTo("original")
        assertThat(folder.root.list()!!.toList()).containsExactly(original.name)
    }

    @Test fun moveDoesNotReplaceDirectory() {
        val gateway = DirectFileGateway(StorageRoot.Direct(folder.root.path))
        val target = folder.newFolder("Galaxy.nds")
        val part = folder.newFile("game.part")
        assertThat(gateway.moveIn(part, "", target.name)).isFalse()
        assertThat(target.isDirectory).isTrue()
        assertThat(part.exists()).isTrue()
    }
}
