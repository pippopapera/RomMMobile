package com.rommmobile.app.feature.downloads.engine

import androidx.work.WorkInfo.State
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DownloadDrainTest {
    @Test fun anEnqueueWhileWorkManagerIsClosingIsDetectedAfterSuccess() = runTest {
        var pending = false
        val updates = flow {
            emit(State.RUNNING)
            pending = true
            emit(State.SUCCEEDED)
        }
        assertThat(needsNewWorker(updates) { pending }).isTrue()
    }

    @Test fun successfulEmptyQueueStaysIdle() = runTest {
        assertThat(needsNewWorker(flowOf(State.SUCCEEDED)) { false }).isFalse()
    }

    @Test fun neverRestartCancelledFailedMissingOrRescheduledWork() = runTest {
        for (state in listOf(State.CANCELLED, State.FAILED, null, State.ENQUEUED, State.BLOCKED)) {
            assertThat(needsNewWorker(flowOf(State.RUNNING, state)) { error("unexpected query") }).isFalse()
        }
    }
}
