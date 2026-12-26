package com.rommmobile.app.feature.downloads.engine

import androidx.work.NetworkType
import com.rommmobile.app.data.db.DownloadState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class WorkerOwnershipTest {
    @Test fun changingWifiOnlySwitchesTheWorkManagerConstraintInBothDirections() {
        assertEquals(NetworkType.UNMETERED, downloadNetwork(true))
        assertEquals(NetworkType.CONNECTED, downloadNetwork(false))
    }

    @Test fun replacementCannotStartUntilCancelledOwnersDatabaseWritesFinish() = runTest {
        val control = DownloadControl(this, StandardTestDispatcher(testScheduler))
        val started = CompletableDeferred<Unit>()
        val stopping = CompletableDeferred<DownloadState>()
        val saved = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val first = launch {
            control.worker {
                control.locked {
                    control.start(1L, { stopping.complete(it) }) {
                        started.complete(Unit)
                        assertEquals(DownloadState.PENDING, stopping.await())
                        saved.await()
                        events += "persist"
                    }
                }
                awaitCancellation()
            }
        }
        started.await()
        first.cancel()
        stopping.await()
        val next = launch {
            control.worker {
                assertEquals(0, control.size)
                events += "next"
            }
        }
        yield()
        assertFalse(next.isCompleted)
        assertFalse(first.isCompleted)
        saved.complete(Unit)
        first.join()
        next.join()
        assertEquals(listOf("persist", "next"), events)
    }

    @Test fun cancelledWaiterCannotStopTransfersOwnedByAnotherWorker() = runTest {
        val control = DownloadControl(this, StandardTestDispatcher(testScheduler))
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val first = launch {
            control.worker {
                control.locked {
                    control.start(2L, { stopped.complete(Unit) }) {
                        started.complete(Unit)
                        stopped.await()
                    }
                }
                awaitCancellation()
            }
        }
        started.await()
        val waiting = launch { control.worker { fail("unexpected owner") } }
        yield()
        waiting.cancelAndJoin()
        assertFalse(stopped.isCompleted)
        first.cancelAndJoin()
        assertTrue(stopped.isCompleted)
        assertEquals(0, control.size)
    }

    @Test fun schedulerStopRespectsAnEarlierManualPause() = runTest {
        val control = DownloadControl(this, StandardTestDispatcher(testScheduler))
        val started = CompletableDeferred<Unit>()
        val stops = mutableListOf<DownloadState>()
        val settled = CompletableDeferred<Unit>()
        val owner = launch {
            control.worker {
                control.locked {
                    control.start(9L, { stops += it }) {
                        started.complete(Unit)
                        settled.await()
                    }
                }
                awaitCancellation()
            }
        }
        started.await()
        val pause = control.command { control.stopAndWait(listOf(9L), DownloadState.PAUSED) }
        owner.cancel()
        settled.complete(Unit)
        pause.join()
        owner.join()
        assertEquals(listOf(DownloadState.PAUSED), stops)
    }

    @Test fun networkLossSignalsBothLiveTransfersBeforeWaitingForEither() = runTest {
        val control = DownloadControl(this, StandardTestDispatcher(testScheduler))
        val signals = mutableMapOf<Long, DownloadState>()
        val all = CompletableDeferred<Unit>()
        control.worker {
            control.locked {
                for (id in 1L..2L) control.start(id, {
                    signals[id] = it
                    if (signals.size == 2) all.complete(Unit)
                }) { all.await() }
            }
            control.interruptTransfers()
            assertEquals(0, control.size)
        }
        assertEquals(mapOf(1L to DownloadState.PENDING, 2L to DownloadState.PENDING), signals)
    }

    @Test fun repeatedCommandsStayOrderedWithRealDispatcherThreads() = runTest {
        val control = DownloadControl(this, Dispatchers.IO)
        val order = mutableListOf<Int>()
        val commands = (0 until 1_000).map { i ->
            control.command {
                if (i % 7 == 0) yield()
                order += i
            }
        }
        commands.forEach { it.join() }
        assertEquals((0 until 1_000).toList(), order)
    }
}
