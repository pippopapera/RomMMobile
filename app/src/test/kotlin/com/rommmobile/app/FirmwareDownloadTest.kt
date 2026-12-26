package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.storage.DirectFileGateway
import com.rommmobile.app.core.storage.StorageRoot
import com.rommmobile.app.core.storage.publishFirmware
import com.rommmobile.app.data.db.DownloadDao
import com.rommmobile.app.data.db.DownloadEntity
import com.rommmobile.app.data.db.DownloadKind
import com.rommmobile.app.data.db.DownloadState
import com.rommmobile.app.data.repo.EnqueueResult
import com.rommmobile.app.data.repo.enqueueFirmwareIfAbsent
import com.rommmobile.app.feature.downloads.engine.TaskOutcome
import com.rommmobile.app.feature.downloads.engine.firmwareDestinationConflict
import com.rommmobile.app.feature.downloads.engine.isLocalGame
import java.io.IOException
import java.lang.reflect.Proxy
import java.nio.file.FileAlreadyExistsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FirmwareDownloadTest {
    @get:Rule val folder = TemporaryFolder()
    private val bios by lazy { folder.newFolder("system") }
    private val gateway get() = DirectFileGateway(StorageRoot.Direct(bios.path))
    private val lock = Mutex()
    private val rows = mutableListOf<DownloadEntity>()
    private val dao = Proxy.newProxyInstance(
        DownloadDao::class.java.classLoader, arrayOf(DownloadDao::class.java),
    ) { _, method, args ->
        check(lock.isLocked)
        when (method.name) {
            "byRomAndName" -> rows.find { it.romId == args[0] && it.fileName == args[1] }
            "hasOpenTarget" -> rows.any {
                !it.state.isTerminal && it.targetRelDir == args[0] && it.fileName.equals(args[1] as String, true)
            }
            "delete" -> { rows.removeAll { it.id == args[0] }; Unit }
            "insert" -> {
                val row = args[0] as DownloadEntity
                val id = (rows.maxOfOrNull { it.id } ?: 0L) + 1
                rows.add(row.copy(id = id))
                id
            }
            else -> error("Unexpected DAO call ${method.name}")
        }
    } as DownloadDao

    private fun row(id: Int = 1, name: String = "bios.bin") = DownloadEntity(
        kind = DownloadKind.FIRMWARE, romId = -id, title = name, platformSlug = "bios", platformName = "Test",
        fileName = name, url = "api/firmware/$id/content/$name", targetRelDir = "abs:${bios.path}/$name",
        extract = false, totalBytes = 3, downloadedBytes = 0, state = DownloadState.PENDING, error = null,
        attempt = 0, priority = 1, notBefore = 0, md5 = null, sha1 = null, crc = null, coverSmallPath = null,
        resultPath = null, createdAt = 1, updatedAt = 1, completedAt = null,
    )

    @Test fun firmwareDestinationsNeverBecomeRelativeGameIndexEntries() {
        val firmware = row()
        assertThat(firmware.isLocalGame).isFalse()
        assertThat(firmware.copy(targetRelDir = "").isLocalGame).isFalse()
        assertThat(firmware.copy(kind = DownloadKind.ROM).isLocalGame).isFalse()
        assertThat(firmware.copy(kind = DownloadKind.ROM, targetRelDir = "psx").isLocalGame).isTrue()
    }

    @Test fun rapidTapsAndDifferentIdsSharingOneBiosEnqueueOnce() = runBlocking<Unit> {
        val requests = List(12) { row(it % 2 + 1) }
        val results = requests.map { async(Dispatchers.Default) { dao.enqueueFirmwareIfAbsent(lock, bios.path, it) } }.awaitAll()
        assertThat(rows).hasSize(1)
        assertThat(results.filterIsInstance<EnqueueResult.Enqueued>()).hasSize(1)
        assertThat(results.count { it == EnqueueResult.AlreadyQueued }).isEqualTo(11)
    }

    @Test fun pausedTargetCannotBeClaimedByAnotherSystem() = runBlocking<Unit> {
        val paused = row().copy(id = 9, state = DownloadState.PAUSED)
        rows.add(paused)
        assertThat(dao.enqueueFirmwareIfAbsent(lock, bios.path, row(2))).isEqualTo(EnqueueResult.AlreadyQueued)
        assertThat(rows).containsExactly(paused)
    }

    @Test fun completedHistoryIsKeptUntilADeletedBiosIsRequeued() = runBlocking<Unit> {
        val completed = row().copy(id = 9, state = DownloadState.COMPLETED)
        rows.add(completed)
        val installed = bios.resolve(completed.fileName).apply { writeText("old") }
        assertThat(dao.enqueueFirmwareIfAbsent(lock, bios.path, row())).isEqualTo(EnqueueResult.AlreadyPresent)
        assertThat(rows).containsExactly(completed)
        assertThat(installed.delete()).isTrue()
        assertThat(dao.enqueueFirmwareIfAbsent(lock, bios.path, row())).isInstanceOf(EnqueueResult.Enqueued::class.java)
        assertThat(rows.single().state).isEqualTo(DownloadState.PENDING)
    }

    @Test fun resumeAndFinalCheckSeeAFileAddedAfterEnqueue() {
        val item = row()
        assertThat(firmwareDestinationConflict(item, gateway)).isNull()
        val other = bios.resolve(item.fileName).apply { writeText("old") }
        for (state in listOf(DownloadState.PAUSED, DownloadState.VERIFYING)) {
            assertThat(firmwareDestinationConflict(item.copy(state = state), gateway))
                .isEqualTo(TaskOutcome.Failed("name_taken", retryable = false))
        }
        assertThat(other.readText()).isEqualTo("old")
    }

    @Test fun pathsAreRejectedBothForNewAndLegacyQueueRows() = runBlocking<Unit> {
        for (name in listOf("", ".", "..", "sub/file.bin", "sub\\file.bin", "bad\u0000name")) {
            val item = row(name = name)
            assertThat(dao.enqueueFirmwareIfAbsent(lock, bios.path, item)).isEqualTo(EnqueueResult.MissingName)
            assertThat(firmwareDestinationConflict(item, gateway)?.retryable).isFalse()
        }
        assertThat(rows).isEmpty()
    }

    @Test fun lateCollisionPreservesBothTheBiosAndThePrivatePart() {
        val part = folder.newFile("1.part").apply { writeText("new") }
        val item = row()
        assertThat(firmwareDestinationConflict(item, gateway)).isNull()
        val other = bios.resolve(item.fileName).apply { writeText("old") }
        val error = runCatching { gateway.moveFirmwareIn(part, item.fileName) }.exceptionOrNull()
        assertThat(error).isInstanceOf(FileAlreadyExistsException::class.java)
        assertThat(other.readText()).isEqualTo("old")
        assertThat(part.readText()).isEqualTo("new")
        assertThat(bios.list()!!.toList()).containsExactly(other.name)
    }

    @Test fun concurrentPublishersInstallOneCompleteBiosAndLeaveNoStagingFile() = runBlocking<Unit> {
        val name = "shared.zip"
        val parts = List(6) { i -> folder.newFile("$i.part").apply { writeText("payload $i") } }
        val results = parts.map { part ->
            async(Dispatchers.IO) { runCatching { gateway.moveFirmwareIn(part, name) } }
        }.awaitAll()
        val winner = results.indices.single { results[it].getOrNull() == true }
        assertThat(results.count { it.exceptionOrNull() is FileAlreadyExistsException }).isEqualTo(5)
        assertThat(bios.resolve(name).readText()).isEqualTo("payload $winner")
        assertThat(parts[winner].exists()).isFalse()
        assertThat(bios.list()!!.toList()).containsExactly(name)
    }

    @Test fun volumesWithoutLinksPublishOnlyToUnusedNames() {
        val errors = listOf(UnsupportedOperationException(), IOException("EPERM"), SecurityException())
        errors.forEachIndexed { index, error ->
            val staged = bios.resolve(".tmp$index").apply { writeText("verified") }
            val target = bios.resolve("bios$index.bin")
            publishFirmware(staged.toPath(), target.toPath()) { _, _ -> throw error }
            assertThat(staged.exists()).isFalse()
            staged.writeText("other")
            val conflict = runCatching {
                publishFirmware(staged.toPath(), target.toPath()) { _, _ -> throw error }
            }.exceptionOrNull()
            assertThat(conflict).isInstanceOf(FileAlreadyExistsException::class.java)
            assertThat(target.readText()).isEqualTo("verified")
        }
    }

    @Test fun failedCopyNeverPublishesAnEmptyBiosOrLeavesStagingBehind() {
        val error = runCatching { gateway.moveFirmwareIn(folder.root.resolve("missing.part"), "bios.bin") }.exceptionOrNull()
        assertThat(error).isInstanceOf(IOException::class.java)
        assertThat(bios.list()!!).isEmpty()
    }
}
