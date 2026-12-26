package com.rommmobile.app

import android.view.MotionEvent
import androidx.paging.LoadState
import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.feature.library.LibraryTouchRetry
import com.rommmobile.app.feature.library.touchesFailedEdge
import org.junit.Test
import java.io.IOException

class LibraryTouchRetryTest {
    private val before = LoadState.Error(IOException("prepend"))
    private val after = LoadState.Error(IOException("append"))
    private fun gesture(prepend: LoadState.Error? = before, append: LoadState.Error? = after) =
        LibraryTouchRetry(100f, 100f, 12f, prepend, append)

    private fun LibraryTouchRetry.move(y: Float = 50f, x: Float = 100f) {
        assertThat(accept(MotionEvent.ACTION_MOVE, 1, true, x, y) { error("no retry on MOVE") }).isFalse()
    }

    private fun LibraryTouchRetry.release(
        y: Float = 50f, x: Float = 100f, edge: (Boolean) -> LoadState.Error? = { if (it) after else before },
    ) = accept(MotionEvent.ACTION_UP, 1, true, x, y, edge)

    @Test fun verticalDragCommitsOnceOnReleaseOnlyForThatSameFailedSide() {
        val up = gesture()
        up.move(96f)
        up.move(60f)
        up.move()
        assertThat(up.release { if (it) after else null }).isTrue()
        assertThat(up.release()).isFalse()
        val down = gesture()
        down.move(150f)
        assertThat(down.release(155f) { if (it) null else before }).isTrue()
        assertThat(gesture(append = null).apply { move() }.release()).isFalse()
        assertThat(gesture(prepend = null).apply { move(155f) }.release(170f)).isFalse()
    }

    @Test fun aNewErrorAfterDownOrAnErrorNoLongerVisibleDoesNotBelongToThisGesture() {
        assertThat(gesture(null, null).apply { move() }.release()).isFalse()
        assertThat(gesture().apply { move() }.release { null }).isFalse()
        assertThat(gesture().apply { move() }.release { before }).isFalse()
        assertThat(gesture().apply { move() }.release { LoadState.Error(after.error) }).isFalse()
    }

    @Test fun pressesJitterDiagonalHorizontalAndReverseAreIgnored() {
        assertThat(gesture().release(100f)).isFalse()
        assertThat(gesture().release()).isFalse()
        assertThat(gesture().apply { move(88f) }.release(88f)).isFalse()
        assertThat(gesture().apply { move(75f, 75f) }.release()).isFalse()
        assertThat(gesture().apply { move(99f, 150f); move() }.release()).isFalse()
        assertThat(gesture().apply { move() }.release(96f)).isFalse()
        assertThat(gesture().apply { move() }.release(145f)).isFalse()
        assertThat(gesture().apply { move() }.release(50f, 160f)).isFalse()
    }

    @Test fun multitouchCancellationOrLeavingContentCannotTurnIntoARetry() {
        for ((action, count, inside) in listOf(
            Triple(MotionEvent.ACTION_CANCEL, 1, true),
            Triple(MotionEvent.ACTION_POINTER_DOWN, 2, true),
            Triple(MotionEvent.ACTION_POINTER_UP, 2, true),
            Triple(MotionEvent.ACTION_MOVE, 2, true),
            Triple(MotionEvent.ACTION_MOVE, 1, false),
            Triple(MotionEvent.ACTION_UP, 1, false),
        )) {
            val drag = gesture()
            drag.move()
            assertThat(drag.accept(action, count, inside, 100f, 40f) { error("cancelled") }).isFalse()
            drag.move()
            assertThat(drag.release()).isFalse()
        }
    }

    @Test fun firstMissingItemMustBeVisibleOnTheRequestedSide() {
        assertThat(touchesFailedEdge(true, 145, 65, 79, true)).isFalse()
        assertThat(touchesFailedEdge(true, 145, 65, 80, true)).isTrue()
        assertThat(touchesFailedEdge(false, 780, 640, 640, true)).isFalse()
        assertThat(touchesFailedEdge(false, 780, 640, 639, true)).isTrue()
        assertThat(touchesFailedEdge(true, 145, 65, null, false)).isFalse()
        assertThat(touchesFailedEdge(true, 145, 65, 145, false)).isFalse()
        assertThat(touchesFailedEdge(true, 0, 0, 0, false)).isFalse()
    }

    @Test fun filteredResultsWithoutPlaceholdersNeedTheActualBoundary() {
        for (forward in listOf(false, true)) {
            val last = if (forward) 11 else 0
            assertThat(touchesFailedEdge(forward, 12, 0, last, true)).isFalse()
            assertThat(touchesFailedEdge(forward, 12, 0, 5, false)).isFalse()
            assertThat(touchesFailedEdge(forward, 12, 0, last, false)).isTrue()
            assertThat(touchesFailedEdge(forward, 1, 0, 0, false)).isTrue()
        }
    }
}
