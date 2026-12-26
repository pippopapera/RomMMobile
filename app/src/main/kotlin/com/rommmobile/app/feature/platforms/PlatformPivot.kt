package com.rommmobile.app.feature.platforms

import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.runtime.withFrameNanos
import com.rommmobile.app.core.input.GridBringIntoViewSpec
import kotlin.math.abs

internal const val PLATFORM_FOCUS_SCALE = 1.035f

/**
 * At focus restoration the graphics layer is about to expand around its centre.
 * A second scroll by the half-difference can otherwise alternate by two pixels
 * on every return. Ordinary navigation always uses the existing grid policy.
 */
internal class PlatformPivot : BringIntoViewSpec by GridBringIntoViewSpec {
    private var savedRowAligned = false
    var restoring = false
        set(value) {
            field = value
            if (!value) savedRowAligned = false
        }

    // Leaving touch mode can transiently focus the first visible tile. Ignore
    // its scroll only if the saved target is already fully visible at the pivot.
    fun holdSavedRow(offset: Float, size: Float, containerSize: Float) {
        savedRowAligned = restoring && isAligned(
            offset, size, containerSize,
            GridBringIntoViewSpec.calculateScrollDistance(offset, size, containerSize),
        )
    }

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        if (savedRowAligned) return 0f
        val distance = GridBringIntoViewSpec.calculateScrollDistance(offset, size, containerSize)
        return if (restoring && isAligned(offset, size, containerSize, distance)) 0f else distance
    }

    private fun isAligned(offset: Float, size: Float, containerSize: Float, distance: Float): Boolean {
        val inset = size * (PLATFORM_FOCUS_SCALE - 1f) / 2f
        return size > 0f && offset >= inset && offset + size + inset <= containerSize &&
            abs(distance) <= inset + 0.5f
    }
}

// Protect both focus requests and release the guard even on cancellation.
internal suspend inline fun PlatformPivot?.restoreFocus(request: () -> Unit) {
    if (this == null) return request()
    restoring = true
    try {
        request()
        withFrameNanos { }
    } finally {
        restoring = false
    }
}
