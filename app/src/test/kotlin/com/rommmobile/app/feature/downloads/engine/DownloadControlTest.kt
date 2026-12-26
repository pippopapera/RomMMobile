package com.rommmobile.app.feature.downloads.engine

import com.rommmobile.app.data.db.DownloadState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloadControlTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun resumeCannotOvertakePendingPauseOutcomes() = runTest {
        val gate = DownloadControl(this, StandardTestDispatcher(testScheduler))
        val stop = CompletableDeferred<DownloadState>()
        val finish = CompletableDeferred<Unit>()
        var state = DownloadState.DOWNLOADING
        gate.locked {
            gate.start(1L, { stop.complete(it) }) {
                val reason = stop.await()
                finish.await()
                state = reason
            }
        }
        val pause = gate.command { gate.stopAndWait(gate.activeIds(), DownloadState.PAUSED) }
        val resume = gate.command {
            assertEquals(DownloadState.PAUSED, state)
            state = DownloadState.PENDING
        }
        assertEquals(DownloadState.PAUSED, stop.await())
        assertFalse(pause.isCompleted)
        assertFalse(resume.isCompleted)
        finish.complete(Unit)
        resume.join()
        assertTrue(pause.isCompleted)
        assertEquals(DownloadState.PENDING, state)
        assertEquals(0, gate.size)
    }

    @Test fun cancelDuringSelectionSeesTheRegisteredTask() = runTest {
        val gate = DownloadControl(this, StandardTestDispatcher(testScheduler))
        val selected = CompletableDeferred<Unit>()
        val register = CompletableDeferred<Unit>()
        val stop = CompletableDeferred<DownloadState>()
        var settled = false
        launch {
            gate.locked {
                selected.complete(Unit)
                register.await()
                gate.start(42L, { stop.complete(it) }) {
                    assertTrue(gate.contains(42L))
                    assertEquals(DownloadState.CANCELLED, stop.await())
                    settled = true
                }
            }
        }
        selected.await()
        val cancel = gate.command {
            gate.stopAndWait(listOf(42L), DownloadState.CANCELLED)
            assertTrue(settled)
        }
        assertFalse(cancel.isCompleted)
        register.complete(Unit)
        cancel.join()
        assertFalse(gate.contains(42L))
    }

    @Test fun bulkCancellationSignalsEveryTransferBeforeWaitingAndKeepsUnrelatedFiles() = runTest {
        val gate = DownloadControl(this, StandardTestDispatcher(testScheduler))
        val dir = temp.root
        val ids = listOf(1L, 2L)
        val stopped = mutableSetOf<Long>()
        val both = CompletableDeferred<Unit>()
        for (id in ids + 3L) {
            val part = File(dir, "$id.part")
            part.writeText("partial")
            part.resumeTag.writeText("tag")
        }
        gate.locked {
            for (id in ids) gate.start(id, {
                assertEquals(DownloadState.CANCELLED, it)
                stopped += id
                if (stopped.size == ids.size) both.complete(Unit)
            }) {
                both.await()
                assertTrue(File(dir, "$id.part").isFile)
                assertTrue(File(dir, "$id.part").resumeTag.isFile)
            }
        }
        gate.command {
            gate.stopAndWait(ids, DownloadState.CANCELLED)
            ids.forEach { discardDownloadPart(dir, it) }
        }.join()
        assertEquals(ids.toSet(), stopped)
        assertEquals(setOf("3.part", "3.part.etag"), dir.list()!!.toSet())
    }

    @Test fun retryWaitsForFinalProgressButDoesNotStopTheOldTask() = runTest {
        val gate = DownloadControl(this, StandardTestDispatcher(testScheduler))
        val terminal = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var progress = "active"
        gate.locked {
            gate.start(7L, { fail("retry must not stop another task") }) {
                terminal.complete(Unit)
                finish.await()
                progress = "failed"
            }
        }
        terminal.await()
        val retry = gate.command {
            gate.awaitCompletion(7L)
            assertEquals("failed", progress)
            progress = "pending"
        }
        finish.complete(Unit)
        retry.join()
        assertEquals("pending", progress)
    }

    @Test fun orphanPruneHandlesMissingPartsAndSkipsRunningTasks() = runTest {
        val dir = temp.root
        val keep = setOf("2.part", "2.part.etag", "4.part.etag", "plain", "5", "6.etag")
        for (name in keep + setOf("1.part", "1.part.etag", "3.part.etag", "7.part.etag")) {
            File(dir, name).writeText("test")
        }
        pruneDownloadParts(dir, running = { it == 4L }, keep = { it == 2L || it == 3L })
        assertEquals(keep, dir.list()!!.toSet())
    }
}
