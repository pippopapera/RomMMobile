package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.FileGateway
import com.rommmobile.app.core.storage.FileInfo
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.storage.infoForIndex
import com.rommmobile.app.data.db.LocalFileEntity
import com.rommmobile.app.data.repo.DownloadAliasStore
import com.rommmobile.app.data.repo.Installation
import com.rommmobile.app.data.repo.RomReplacement
import com.rommmobile.app.data.repo.checkedReplacement
import com.rommmobile.app.data.repo.permits
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CheckedReplacementTest {
    @get:Rule val folder = TemporaryFolder()
    private val gateway get() = DirectFileGateway(StorageRoot.Direct(folder.root.path))
    private val store get() = DownloadAliasStore(folder.root.resolve("private"))
    private val created = 1_698_000_000_000L
    private val stamp = created - 10_000
    private val name = "Travel.gba"
    private val key = "travel (italy) (rev 1)"
    private val row = LocalFileEntity("gba", name, key, 4L, "gba/$name", false, true, created - 1_000)
    private val approval get() = RomReplacement(gateway.root.serialize(), "gba", listOf(name), false)

    private fun install() = folder.newFolder("gba").resolve(name).apply {
        writeText("game")
        check(setLastModified(stamp))
        store.open(gateway.root, "gba").apply {
            remember(row.relPath, checkNotNull(gateway.infoForIndex("gba", name)), key)
            commit()
        }
    }

    private fun verify(entry: LocalFileEntity = row) =
        checkedReplacement(gateway, "gba", name, false, listOf(entry), created) { store.open(gateway.root, "gba") }

    @Test fun queuedApprovalStillWorksAfterRestartButRejectsChangesDuringTransfer() {
        val game = install()
        val restored = Json.decodeFromString<RomReplacement>(Json.encodeToString(approval))
        assertThat(verify().permits(restored, name)).isTrue()
        game.writeText("new!")
        // Even a date older than the queue entry must match the archived version.
        check(game.setLastModified(stamp - 2_000))
        assertThat(verify().permits(restored, name)).isFalse()
        assertThat(game.readText()).isEqualTo("new!")
        game.writeText("larger")
        check(game.setLastModified(stamp))
        assertThat(verify()).isEqualTo(Installation.Ambiguous)
        check(game.delete())
        assertThat(verify().permits(restored, name)).isFalse()
        check(game.mkdir())
        assertThat(verify().permits(restored, name)).isFalse()
    }

    @Test fun demotionAfterRescanCannotAuthorizeNewerExternalCopy() {
        val game = install()
        val external = row.copy(downloadedByApp = false, nameKey = "travel", verifiedAt = created + 3_000)
        assertThat(verify(external).permits(approval, name)).isTrue()
        game.writeText("mine")
        check(game.setLastModified(created + 2_000))
        assertThat(verify(external).permits(approval, name)).isFalse()
        assertThat(game.readText()).isEqualTo("mine")
    }

    @Test fun inaccessibleCorruptOrInvalidatedOwnershipCannotAllowAWrite() {
        val game = install()
        assertThat(checkedReplacement(gateway, "gba", name, false, listOf(row), created) {
            throw IOException("offline")
        }).isEqualTo(Installation.Ambiguous)
        store.open(gateway.root, "gba").apply { forget(row.relPath); commit() }
        assertThat(verify()).isEqualTo(Installation.Ambiguous)
        folder.root.resolve("private").listFiles()!!.single().writeText("{broken")
        assertThat(verify()).isEqualTo(Installation.Ambiguous)
        val cancellation = CancellationException("stop")
        val error = runCatching {
            checkedReplacement(gateway, "gba", name, false, listOf(row), created) { throw cancellation }
        }.exceptionOrNull()
        assertThat(error).isSameInstanceAs(cancellation)
        assertThat(game.readText()).isEqualTo("game")
    }

    @Test fun legacyEvidenceIsReadOnlyAndMustPredateItsLastVerification() {
        val game = folder.newFolder("gba").resolve(name).apply { writeText("game"); check(setLastModified(stamp)) }
        assertThat(verify().permits(approval, name)).isTrue()
        assertThat(verify(row.copy(verifiedAt = stamp - 1))).isEqualTo(Installation.Ambiguous)
        assertThat(store.exists(gateway.root, "gba")).isFalse()
        assertThat(game.readText()).isEqualTo("game")
    }

    @Test fun folderApprovalIsBoundToEveryMemberIncludingAnUnexpectedHiddenFile() {
        val dir = "gba/Travel"
        val game = folder.newFolder("gba", "Travel")
        val disc = game.resolve("disc.bin").apply { writeText("game"); check(setLastModified(stamp)) }
        check(game.setLastModified(stamp))
        val parent = row.copy(fileName = "Travel", relPath = dir, isDirectory = true, sizeBytes = 0)
        store.open(gateway.root, "gba").apply {
            remember(dir, checkNotNull(gateway.infoForIndex("gba", "Travel")), key)
            remember("$dir/disc.bin", checkNotNull(gateway.infoForIndex(dir, "disc.bin")), key)
            commit()
        }
        fun decision() = checkedReplacement(gateway, dir, "Travel.zip", true, listOf(parent), created) {
            store.open(gateway.root, "gba")
        }
        val approved = RomReplacement(gateway.root.serialize(), dir, listOf("disc.bin"), true)
        assertThat(decision().permits(approved, "Travel.zip")).isTrue()
        check(disc.setLastModified(stamp + 2_000))
        assertThat(decision()).isEqualTo(Installation.Ambiguous)
        check(disc.setLastModified(stamp))
        val save = game.resolve(".save").apply { writeText("keep") }
        check(game.setLastModified(stamp))
        assertThat(decision()).isEqualTo(Installation.Ambiguous)
        assertThat(save.readText()).isEqualTo("keep")
    }

    @Test fun manySafMembersUseOneListingAndRejectDuplicateOrChangedDocuments() {
        val provider = object : FileGateway by gateway {
            override val root = StorageRoot.Saf("content://documents/tree/test")
            var listings = 0
            var files = (1..100).map { FileInfo("disc$it.bin", false, 4, stamp) }
            override fun list(relDir: String): List<FileInfo> { listings++; return files }
            override fun exists(relDir: String, name: String): Boolean = error("individual probe")
        }
        val entries = provider.files.map { row.copy(fileName = it.name, relPath = "gba/${it.name}") }
        store.open(provider.root, "gba").apply {
            provider.files.forEach { remember("gba/${it.name}", it, key) }
            commit()
        }
        fun decision() = checkedReplacement(provider, "gba", "Travel.zip", true, entries, created) {
            store.open(provider.root, "gba")
        }
        val approved = RomReplacement(provider.root.serialize(), "gba", entries.map { it.fileName }.sorted(), true)
        assertThat(decision().permits(approved, "Travel.zip")).isTrue()
        assertThat(provider.listings).isEqualTo(1)
        provider.files += provider.files.first()
        assertThat(decision()).isEqualTo(Installation.Ambiguous)
        provider.files = provider.files.drop(1).map { if (it.name == "disc5.bin") it.copy(lastModified = 0) else it }
        assertThat(decision()).isEqualTo(Installation.Ambiguous)
        assertThat(provider.listings).isEqualTo(3)
    }
}
