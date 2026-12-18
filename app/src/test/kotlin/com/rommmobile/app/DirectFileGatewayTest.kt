package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.StorageRoot
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DirectFileGatewayTest {
    @get:Rule val folder = TemporaryFolder()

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
