package com.rommmobile.app

import coil3.network.HttpException
import coil3.network.NetworkResponse
import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.design.CoverAttempt.INITIAL
import com.rommmobile.app.core.design.CoverAttempt.LAST_RETRY
import com.rommmobile.app.core.design.CoverAttempt.REPAIR
import com.rommmobile.app.core.design.CoverAttempt.RETRY
import com.rommmobile.app.core.design.CoverRepairGate
import java.io.EOFException
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CoverRecoveryTest {
    private val url = "https://example.invalid/cover.png"
    private var now = 100L
    private val gate = CoverRepairGate(now = { now })

    @Test fun cached404AndInvalidImageBytesGetOneRepair() {
        val missing = HttpException(NetworkResponse(code = 404))
        for (error in listOf(missing, IllegalStateException("BitmapFactory returned a null bitmap."), EOFException())) {
            assertThat(INITIAL.next(error)).isEqualTo(REPAIR)
            assertThat(RETRY.next(error)).isEqualTo(REPAIR)
            assertThat(REPAIR.next(error)).isNull()
        }
    }

    @Test fun networkFailuresKeepTheOrdinaryBoundedRetries() {
        for (error in listOf(HttpException(NetworkResponse(code = 503)), SocketTimeoutException())) {
            assertThat(INITIAL.next(error)).isEqualTo(RETRY)
            assertThat(RETRY.next(error)).isEqualTo(LAST_RETRY)
            assertThat(LAST_RETRY.next(error)).isNull()
            assertThat(REPAIR.next(error)).isNull()
        }
        assertThat(INITIAL.next(CancellationException())).isNull()
        assertThat(INITIAL.next(OutOfMemoryError())).isNull()
    }

    @Test fun reenteringTheGridCannotBypassAgainBeforeExpiry() = runTest {
        assertThat(gate.run(url) { it }).isTrue()
        repeat(30) { assertThat(gate.run(url) { it }).isFalse() }
        now += 59_999
        assertThat(gate.run(url) { it }).isFalse()
        now++
        assertThat(gate.run(url) { it }).isTrue()
    }

    @Test fun simultaneousCellsWaitForTheOwnerAndRereadOnlyAfterItsResult() = runTest {
        val finish = CompletableDeferred<Unit>()
        val calls = mutableListOf<Boolean>()
        val cells = List(12) {
            async {
                gate.run(url) { bypass ->
                    calls += bypass
                    if (bypass) finish.await()
                    bypass
                }
            }
        }
        runCurrent()
        assertThat(calls).containsExactly(true)
        assertThat(gate.run("$url?size=large") { it }).isTrue()
        finish.complete(Unit)
        assertThat(cells.awaitAll().count { it }).isEqualTo(1)
        assertThat(calls.count { !it }).isEqualTo(11)
    }

    @Test fun removingACellBeforeTheDelayLeavesTheNextAttemptAvailable() = runTest {
        val left = launch {
            delay(1500)
            gate.run(url) { error("Disposed before requesting") }
        }
        runCurrent()
        left.cancelAndJoin()
        assertThat(gate.run(url) { it }).isTrue()
    }

    @Test fun cancellingAnOwnerLetsExactlyOneVisibleCellTakeOver() = runTest {
        val owner = launch { gate.run(url) { awaitCancellation() } }
        runCurrent()
        val waiting = List(5) { async { gate.run(url) { it } } }
        runCurrent()
        owner.cancelAndJoin()
        assertThat(waiting.awaitAll().count { it }).isEqualTo(1)
        assertThat(gate.run(url) { it }).isFalse()
    }

    @Test fun cancellingAWaitingCellDoesNotReleaseTheOwner() = runTest {
        val finish = CompletableDeferred<Unit>()
        val owner = async { gate.run(url) { finish.await(); it } }
        runCurrent()
        val waiting = launch { gate.run(url) { error("Unexpected second owner") } }
        runCurrent()
        waiting.cancelAndJoin()
        val third = async { gate.run(url) { it } }
        runCurrent()
        assertThat(third.isCompleted).isFalse()
        finish.complete(Unit)
        assertThat(owner.await()).isTrue()
        assertThat(third.await()).isFalse()
    }

    @Test fun failedRepairStillStartsTheCooldown() = runTest {
        val failed = runCatching { gate.run<Unit>(url) { throw IOException("offline") } }
        assertThat(failed.exceptionOrNull()).isInstanceOf(IOException::class.java)
        assertThat(gate.run(url) { it }).isFalse()
    }

    @Test fun completedUrlsUseABoundedLeastRecentlyUsedSet() = runTest {
        val small = CoverRepairGate(now = { now }, capacity = 2)
        assertThat(small.run("a") { it }).isTrue()
        assertThat(small.run("b") { it }).isTrue()
        assertThat(small.run("a") { it }).isFalse()
        assertThat(small.run("c") { it }).isTrue()
        assertThat(small.run("a") { it }).isFalse()
        assertThat(small.run("b") { it }).isTrue()
    }
}
