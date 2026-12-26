package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.FileGateway
import com.rommmobile.app.core.storage.FileInfo
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.storage.infoForIndex
import com.rommmobile.app.data.db.LocalFileEntity
import com.rommmobile.app.data.db.ReplacementTicket
import com.rommmobile.app.data.repo.DownloadAliasStore
import com.rommmobile.app.data.repo.Installation
import com.rommmobile.app.data.repo.ReplacementEvidence
import com.rommmobile.app.data.repo.ReplacementProofs
import com.rommmobile.app.data.repo.RomReplacement
import com.rommmobile.app.data.repo.checkedReplacement
import com.rommmobile.app.data.repo.isSidecar
import com.rommmobile.app.data.repo.permits
import com.rommmobile.app.data.repo.readIndexRows
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReplacementProofsTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir by lazy { folder.newFolder("gba") }
    private val gateway get() = DirectFileGateway(StorageRoot.Direct(folder.root.path))
    private val aliases get() = DownloadAliasStore(folder.root.resolve("aliases"))
    private val privateDir get() = folder.root.resolve("proofs")
    private val store get() = ReplacementProofs(privateDir)
    private val ticket = ReplacementTicket(106, 1_690_000_000_000L)
    private val stamp = ticket.createdAt - 10_000L
    private val name = "Travel.gba"
    private val key = "travel"
    private val target get() = RomReplacement(gateway.root.serialize(), "gba", listOf(name), false)

    private fun scan(): LocalFileEntity {
        val book = aliases.open(gateway.root, "gba")
        val rows = readIndexRows("gba", listOf("gba"), gateway, emptyList(), stamp + 20_000L, book, ::isSidecar)
        book.reconcile(listOf("gba"), rows)
        book.commit()
        return rows.single()
    }

    private fun verify(row: LocalFileEntity, evidence: ReplacementEvidence?): Installation =
        checkedReplacement(gateway, "gba", name, false, listOf(row), ticket.createdAt, evidence) {
            aliases.open(gateway.root, "gba")
        }

    private fun approve(owned: Boolean): LocalFileEntity {
        dir.resolve(name).apply { writeText("game"); check(setLastModified(stamp)) }
        if (owned) aliases.open(gateway.root, "gba").apply {
            remember("gba/$name", checkNotNull(gateway.infoForIndex("gba", name)), key)
            commit()
        }
        val row = scan()
        val proof = ReplacementEvidence()
        check(verify(row, proof).permits(target, name))
        store.save(ticket, proof)
        return row
    }

    @Test fun rescanOfBackdatedCopyCannotReauthorizeAReplacementWhilePaused() {
        val before = approve(true)
        assertThat(before.downloadedByApp).isTrue()
        val serialized = Json.encodeToString(target)
        val approved = Json.decodeFromString<RomReplacement>(serialized)
        assertThat(store.check(ticket) { verify(scan(), it) }.permits(approved, name)).isTrue()
        dir.resolve(name).apply { writeText("user"); check(setLastModified(stamp - 10_000L)) }
        val other = scan()
        assertThat(other.downloadedByApp).isFalse()
        assertThat(other.sizeBytes).isEqualTo(before.sizeBytes)
        assertThat(verify(other, null).permits(approved, name)).isTrue() // old queue and rules
        assertThat(store.check(ticket) { verify(other, it) }).isEqualTo(Installation.Ambiguous)
        check(dir.resolve(name).setLastModified(stamp))
        assertThat(store.check(ticket) { verify(scan(), it) }).isEqualTo(Installation.Ambiguous)
        assertThat(dir.resolve(name).readText()).isEqualTo("user")
        assertThat(Json.encodeToString(approved)).isEqualTo(serialized)
    }

    @Test fun ordinaryExternalFileStillWorksButDifferentSizeOrDateDoesNot() {
        val before = approve(false)
        assertThat(store.check(ticket) { verify(before, it) }.permits(target, name)).isTrue()
        dir.resolve(name).apply { writeText("next"); check(setLastModified(stamp - 2_000)) }
        assertThat(store.check(ticket) { verify(scan(), it) }).isEqualTo(Installation.Ambiguous)
        dir.resolve(name).apply { writeText("new version"); check(setLastModified(stamp)) }
        assertThat(store.check(ticket) { verify(scan(), it) }).isEqualTo(Installation.Ambiguous)
    }

    @Test fun oldQueueWithoutProofIsReadableButUnreadableOrCorruptProofFailsClosed() {
        val row = approve(true)
        val old = ticket.copy(createdAt = ticket.createdAt - 2_000)
        assertThat(store.check(old) { verify(row, it) }.permits(target, name)).isTrue()
        val proof = privateDir.listFiles()!!.single()
        assertThat(proof.length()).isEqualTo(32L)
        proof.writeBytes(ByteArray(32))
        assertThat(store.check(ticket) { verify(row, it) }).isEqualTo(Installation.Ambiguous)
        proof.writeText("truncated")
        assertThat(store.check(ticket) { error("must not inspect") }).isEqualTo(Installation.Ambiguous)
        check(proof.delete())
        check(proof.mkdir())
        assertThat(store.check(ticket) { verify(row, it) }).isEqualTo(Installation.Ambiguous)
    }

    @Test fun failedStorageCannotProduceAnApproval() {
        privateDir.writeText("not a folder")
        assertThat(runCatching { approve(true) }.exceptionOrNull()).isInstanceOf(IOException::class.java)
        assertThat(privateDir.readText()).isEqualTo("not a folder")
    }

    @Test fun safEvidenceReusesOneListingAndDoesNotDependOnMemberOrder() {
        val provider = object : FileGateway by gateway {
            override val root = StorageRoot.Saf("content://documents/tree/test")
            var listings = 0
            var files = (1..100).map { FileInfo("Track$it.bin", false, 4L, stamp) }
            override fun list(relDir: String): List<FileInfo> { listings++; return files }
            override fun exists(relDir: String, name: String): Boolean = error("individual probe")
        }
        fun decision(evidence: ReplacementEvidence?) = checkedReplacement(
            provider, "gba", "Travel.zip", true, provider.files.map {
                LocalFileEntity("gba", it.name, key, it.sizeBytes, "gba/${it.name}", false, false, stamp)
            }, ticket.createdAt, evidence,
        ) { error("external") }
        val capture = ReplacementEvidence()
        val approved = decision(capture)
        store.save(ticket, capture)
        provider.files = provider.files.reversed()
        assertThat(store.check(ticket, ::decision)).isEqualTo(approved)
        provider.files = provider.files.mapIndexed { i, file -> if (i == 42) file.copy(lastModified = stamp - 2_000) else file }
        assertThat(store.check(ticket, ::decision)).isEqualTo(Installation.Ambiguous)
        assertThat(provider.listings).isEqualTo(3)
    }

    @Test fun pruneOnlyRetiredApprovalsWithoutLosingRetryRecords() = runBlocking<Unit> {
        store.prune { error("no query for first installation") }
        val row = approve(true)
        val retired = ticket.copy(romId = 107)
        val cancelled = ticket.copy(createdAt = ticket.createdAt + 1)
        store.save(retired, ReplacementEvidence())
        store.save(cancelled, ReplacementEvidence())
        val unrelated = privateDir.resolve("other").apply { writeText("leave alone") }
        val temporary = privateDir.resolve("108-123.new").apply { writeText("partial") }
        store.prune { listOf(ticket, cancelled) }
        assertThat(temporary.exists()).isFalse()
        assertThat(store.check(ticket) { verify(row, it) }.permits(target, name)).isTrue()
        assertThat(privateDir.listFiles()!!.size).isEqualTo(3)
        store.discard(cancelled)
        store.discard(ticket)
        assertThat(privateDir.listFiles()!!.toList()).containsExactly(unrelated)
    }
}
