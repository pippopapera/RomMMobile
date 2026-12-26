package com.rommmobile.app.feature.library

import android.view.MotionEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.paging.LoadState
import kotlin.math.abs

// For a filtered list without placeholders the last item can already be visible
// while there is still room to scroll. Wait until the user actually reaches the end.
internal fun touchesFailedEdge(
    append: Boolean, count: Int, missing: Int, visible: Int?, canScroll: Boolean,
): Boolean {
    if (visible == null || visible !in 0 until count) return false
    val distance = if (append) count - visible - 1 else visible
    return if (missing > 0) distance < missing else distance == 0 && !canScroll
}

internal class LibraryTouchRetry(
    private val x: Float, private val y: Float, private val slop: Float,
    private val prepend: LoadState.Error?, private val append: LoadState.Error?,
) {
    private var direction: Boolean? = null
    private var done = false

    // Ignore a tap, a horizontal drag and a change of direction through the origin.
    // Require a genuine move before UP, even if the release is far from DOWN.
    fun accept(
        action: Int, pointers: Int, inside: Boolean, currentX: Float, currentY: Float,
        visibleError: (Boolean) -> LoadState.Error?,
    ): Boolean {
        if (done) return false
        val up = action == MotionEvent.ACTION_UP
        done = true
        if (pointers != 1 || !inside || (!up && action != MotionEvent.ACTION_MOVE)) return false
        val dx = abs(currentX - x)
        val dy = currentY - y
        if (dx <= slop && abs(dy) <= slop) {
            done = up
            return false
        }
        val forward = dy < 0
        if (dx >= abs(dy) || (direction != null && direction != forward)) return false
        val error = (if (forward) append else prepend) ?: return false
        if (up) return direction == forward && visibleError(forward) === error
        direction = forward
        done = false
        return false
    }
}

// Observe only the content, never the rail. The lazy layout and the cards still
// receive every event. Removing this modifier mid-gesture drops the whole attempt.
internal fun Modifier.libraryTouchRetry(
    grid: Boolean, term: String,
    edge: (append: Boolean, visible: Boolean) -> LoadState.Error?, retry: () -> Unit,
): Modifier = composed {
    val currentEdge by rememberUpdatedState(edge)
    val currentRetry by rememberUpdatedState(retry)
    pointerInput(grid, term) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val start = currentEvent.motionEvent ?: return@awaitEachGesture
            if (down.isConsumed || down.type != PointerType.Touch || start.pointerCount != 1 ||
                start.actionMasked != MotionEvent.ACTION_DOWN) return@awaitEachGesture
            fun inside(x: Float, y: Float) = x >= 0f && x < size.width && y >= 0f && y < size.height
            if (!inside(down.position.x, down.position.y)) return@awaitEachGesture
            val before = currentEdge(false, false)
            val after = currentEdge(true, false)
            if (before == null && after == null) return@awaitEachGesture
            val attempt = LibraryTouchRetry(down.position.x, down.position.y, viewConfiguration.touchSlop, before, after)
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.singleOrNull() ?: return@awaitEachGesture
                val raw = event.motionEvent ?: return@awaitEachGesture
                if (change.id != down.id || change.isConsumed) return@awaitEachGesture
                val (x, y) = change.position
                if (attempt.accept(raw.actionMasked, raw.pointerCount, inside(x, y), x, y) { currentEdge(it, true) }) {
                    currentRetry()
                }
                if (!change.pressed || raw.actionMasked != MotionEvent.ACTION_MOVE) return@awaitEachGesture
            }
        }
    }
}
