package com.rommmobile.app.feature.onboarding

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ServerRecheckTest {
    private val offline = ProbeState.Error("unreachable", offline = true)
    private val ok = ProbeState.Ok("https://romm.example", "5.5.2")

    @Test
    fun `a server that comes back is found without touching the address`() = runTest {
        val answers = ArrayDeque(listOf(offline, offline, offline, ok))
        assertThat(recheckUntilAnswered { answers.removeFirst() }).isEqualTo(ok)
        assertThat(answers).isEmpty()
        // 0.5 + 1 + 2 + 4 seconds
        assertThat(currentTime).isEqualTo(7_500)
    }

    @Test
    fun `an answer that is not a working server ends the rechecks`() = runTest {
        val notRomm = ProbeState.Error("404", offline = false)
        var checks = 0
        assertThat(recheckUntilAnswered { checks++; notRomm }).isEqualTo(notRomm)
        assertThat(checks).isEqualTo(1)
    }

    @Test
    fun `a long outage settles on a slow pace and never gives up`() = runTest {
        val times = mutableListOf<Long>()
        val job = launch { recheckUntilAnswered { times += currentTime; offline } }
        advanceTimeBy(10 * 60_000L)
        runCurrent()
        val gaps = times.zipWithNext { a, b -> b - a }
        assertThat(gaps.take(5)).containsExactly(1_000L, 2_000L, 4_000L, 8_000L, 15_000L).inOrder()
        assertThat(gaps.drop(4).toSet()).containsExactly(RECHECK_MAX_MS)
        assertThat(times.last()).isAtLeast(10 * 60_000L - RECHECK_MAX_MS)
        job.cancel()
    }
}
