package com.rommmobile.app

import androidx.compose.runtime.MonotonicFrameClock
import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.input.GridBringIntoViewSpec
import com.rommmobile.app.feature.platforms.PlatformPivot
import com.rommmobile.app.feature.platforms.restoreFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Test

class PlatformPivotTest {
    @Test fun restoreDoesNotRecentreTheVisibleRowDuringFocusExpansion() {
        val pivot = PlatformPivot()
        for (top in listOf(143f, 145f)) {
            pivot.restoring = true
            assertThat(pivot.calculateScrollDistance(top, 185f, 405f)).isEqualTo(0f)
            pivot.restoring = false
            assertThat(pivot.calculateScrollDistance(top, 185f, 405f)).isEqualTo(top - 141.75f)
        }
    }

    @Test fun offscreenLargeOrDisplacedRowsUseTheNormalPolicy() {
        val pivot = PlatformPivot().apply { restoring = true }
        for ((top, size) in listOf(0f to 185f, 260f to 185f, 155f to 185f, 4f to 400f, 70f to 450f)) {
            assertThat(pivot.calculateScrollDistance(top, size, 405f))
                .isEqualTo(GridBringIntoViewSpec.calculateScrollDistance(top, size, 405f))
        }
    }

    @Test fun touchToKeyboardIgnoresTemporaryFocusOnlyUntilNextFrame() {
        val pivot = PlatformPivot()
        var frames = 0
        val clock = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                frames++
                assertThat(pivot.restoring).isTrue()
                return onFrame(0L)
            }
        }
        runBlocking(clock) {
            for (top in listOf(143f, 145f)) {
                pivot.restoreFocus {
                    pivot.holdSavedRow(top, 185f, 405f)
                    // The clipped row above gets focus before the saved tile.
                    assertThat(pivot.calculateScrollDistance(-52f, 185f, 405f)).isEqualTo(0f)
                    assertThat(pivot.calculateScrollDistance(top, 185f, 405f)).isEqualTo(0f)
                }
                assertThat(pivot.restoring).isFalse()
                assertThat(pivot.calculateScrollDistance(-52f, 185f, 405f)).isEqualTo(-193.75f)
            }
        }
        assertThat(frames).isEqualTo(2)
    }

    @Test fun displacedAndEndRowsNeverBlockNormalScrolling() {
        val pivot = PlatformPivot().apply { restoring = true }
        for (top in listOf(9f, 14f, 155f, 211f, 260f)) {
            pivot.holdSavedRow(top, 185f, 405f)
            for (offset in listOf(-52f, top)) {
                assertThat(pivot.calculateScrollDistance(offset, 185f, 405f))
                    .isEqualTo(GridBringIntoViewSpec.calculateScrollDistance(offset, 185f, 405f))
            }
        }
    }

    @Test fun cancellationDuringFocusRequestClearsBothGuards() {
        val pivot = PlatformPivot()
        val cancelled = CancellationException("screen left")
        val error = runCatching {
            runBlocking {
                pivot.restoreFocus {
                    pivot.holdSavedRow(145f, 185f, 405f)
                    throw cancelled
                }
            }
        }.exceptionOrNull()
        assertThat(error).isInstanceOf(CancellationException::class.java)
        assertThat(pivot.restoring).isFalse()
        assertThat(pivot.calculateScrollDistance(-52f, 185f, 405f)).isEqualTo(-193.75f)
        assertThat(pivot.calculateScrollDistance(145f, 185f, 405f)).isEqualTo(3.25f)
    }

    @Test fun otherThemesRequestFocusOnceWithoutWaitingForAFrame() {
        val pivot: PlatformPivot? = null
        var requests = 0
        runBlocking { pivot.restoreFocus { requests++ } }
        assertThat(requests).isEqualTo(1)
    }

    @Test fun regularPadMovesMatchTheOriginalDistanceAtEveryOffset() {
        val pivot = PlatformPivot()
        for (height in listOf(405f, 429f)) for (top in -200..600) {
            val offset = top + 0.25f
            assertThat(pivot.calculateScrollDistance(offset, 185f, height))
                .isEqualTo(GridBringIntoViewSpec.calculateScrollDistance(offset, 185f, height))
        }
    }
}
