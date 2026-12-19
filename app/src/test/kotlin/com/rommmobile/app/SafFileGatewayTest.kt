package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.SafChild
import com.rommmobile.app.core.storage.publishSafFile
import java.io.IOException
import org.junit.Test

class SafFileGatewayTest {
    private val name = "Galaxy (USA).nds"
    private val tmp = ".romm-test.rommpart"
    private val backup = "$tmp.bak"
    private val old = SafChild("old", name, false, 128, 1)
    private val staged = SafChild("new", tmp, false, 128, 2)
    private val files = mutableMapOf(name to old, tmp to staged)

    // Like a path-based provider, assign a new document ID after each rename.
    private fun move(source: SafChild, target: String): String {
        check(files.remove(source.name) == source && target !in files)
        val moved = source.copy(docId = source.docId + "/moved", name = target)
        files[target] = moved
        return moved.docId
    }

    private fun publish(rename: (SafChild, String) -> String? = ::move) =
        publishSafFile(tmp, name, 128, old, files::get, rename) { files.remove(it.name) }

    @Test fun replacementOfSameLengthRequiresTheNewDocument() {
        assertThat(publish()).isTrue()
        assertThat(files.keys).containsExactly(name)
        assertThat(files.getValue(name).docId).isEqualTo("new/moved")
    }

    @Test fun providerRefusingBackupDoesNotDeleteTheOriginal() {
        assertThat(publish { _, _ -> null }).isFalse()
        assertThat(files).containsExactly(name, old, tmp, staged)
    }

    @Test fun failedFinalRenameRestoresTheOldFile() {
        val result = publish { source, target ->
            if (source == staged) throw IOException("rename failed")
            move(source, target)
        }
        assertThat(result).isFalse()
        assertThat(files.keys).containsExactly(name, tmp)
        assertThat(files.getValue(name).docId).startsWith("old/")
    }

    @Test fun restoreRefusedKeepsTheBackupRecoverable() {
        val result = publish { source, target -> if (target == name) null else move(source, target) }
        assertThat(result).isFalse()
        assertThat(files.getValue(backup).docId).startsWith("old/")
        assertThat(files.getValue(tmp)).isEqualTo(staged)
    }

    @Test fun sameSizeInterloperNeverCountsAsSuccess() {
        val result = publish { source, target ->
            if (source != staged) move(source, target) else {
                files[name] = staged.copy(docId = "other", name = name)
                "provider-reported-id"
            }
        }
        assertThat(result).isFalse()
        assertThat(files.getValue(name).docId).isEqualTo("other")
        assertThat(files.getValue(backup).docId).startsWith("old/")
    }

    @Test fun changedDestinationDuringCopyIsNotReplaced() {
        files[name] = old.copy(docId = "other")
        assertThat(publish()).isFalse()
        assertThat(files.getValue(name).docId).isEqualTo("other")
    }

    @Test fun truncatedTemporaryFileCannotDisplaceTheOriginal() {
        files[tmp] = staged.copy(size = 64)
        assertThat(publish()).isFalse()
        assertThat(files[name]).isEqualTo(old)
    }
}
