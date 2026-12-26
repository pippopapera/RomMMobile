package com.rommmobile.app.feature.search

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.Dp
import com.rommmobile.app.core.design.RommTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import com.rommmobile.app.core.design.tabSheet
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.rommmobile.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

// The top of popo_netrunner.png stores 32 different body cels in eight columns.
// Each of the 78 ticks at 12 fps keeps the original blink, breathing and tail.
private val bodySequence = intArrayOf(
    0, 0, 0, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9,
    10, 11, 11, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20,
    21, 22, 23, 24, 25, 26, 26, 0, 0, 0, 0, 0, 0,
    0, 0, 1, 2, 27, 27, 4, 5, 6, 6, 7, 7, 8,
    28, 9, 9, 9, 28, 28, 16, 29, 29, 18, 18, 19, 20,
    21, 30, 31, 31, 26, 26, 26, 26, 0, 0, 0, 0, 0,
)

/**
 * The caller increments the high bits on every stroke, including repeats.
 * The low two bits select a key from left to right. Zero means no input.
 */
@Composable
internal fun PopoNetrunner(
    modifier: Modifier = Modifier,
    interactive: Boolean = false,
    stroke: Int = 0,
) {
    val atlas = tabSheet(R.drawable.popo_netrunner)
    val tick = remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val start = SystemClock.uptimeMillis()
            while (isActive) {
                val elapsed = (SystemClock.uptimeMillis() - start) % 6500L
                val frame = (elapsed * 12 / 1000).toInt()
                tick.intValue = frame
                // Sleep until the next exact tick so missed frames do not cause drift.
                delay(((frame + 1) * 1000L + 11) / 12 - elapsed)
            }
        }
    }

    // The bottom strip has 78 original keyboard poses, four sets of three
    // reactive poses (down, lift, return) and one last hologram pulse.
    // Replace the previous gesture immediately, independently of the body clock.
    val hands = remember(stroke) {
        mutableIntStateOf(if (interactive && stroke != 0) 78 + (stroke and 3) * 3 else 0)
    }
    LaunchedEffect(stroke, interactive) {
        if (!interactive || hands.intValue == 0) {
            hands.intValue = 0
            return@LaunchedEffect
        }
        delay(83)
        hands.intValue++
        delay(84)
        hands.intValue++
        delay(83)
        hands.intValue = 90
        delay(83)
        hands.intValue = 0
    }

    val bodyFrame = remember {
        derivedStateOf(structuralEqualityPolicy()) { bodySequence[tick.intValue] }
    }
    Canvas(modifier.size(96.dp).graphicsLayer()) {
        val body = bodyFrame.value
        // Idle hands have 78 distinct poses. Only the interactive deck can skip held cels.
        val keys = if (interactive) hands.intValue else tick.intValue
        val side = size.minDimension
        if (side <= 0f) return@Canvas
        // One transform keeps the two transparent layers on the same pixel grid.
        withTransform({
            translate((size.width - side) / 2f, (size.height - side) / 2f)
            scale(side / 128f, side / 128f, pivot = Offset.Zero)
        }) {
            drawImage(
                image = atlas,
                srcOffset = IntOffset(body % 8 * 128, body / 8 * 128),
                srcSize = IntSize(128, 128),
                filterQuality = FilterQuality.None,
            )
            drawImage(
                image = atlas,
                srcOffset = IntOffset(keys % 13 * 76, 512 + keys / 13 * 44),
                srcSize = IntSize(76, 44),
                dstOffset = IntOffset(40, 59),
                filterQuality = FilterQuality.None,
            )
        }
    }
}

// Place the actor beside the field and the results only when the text column
// stays wide enough. The deck is a sibling, so all four key rows keep their size.
@Composable
internal fun ColumnScope.NetrunnerPane(
    enabled: Boolean,
    stroke: Int,
    minimum: Dp,
    content: @Composable ColumnScope.(Boolean) -> Unit,
) {
    if (!RommTheme.isPopo) {
        content(false)
        return
    }
    val fontScale = RommTheme.layout.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val span = minOf(maxWidth * .25f, maxWidth - 328.dp * fontScale, maxHeight - 4.dp, 200.dp)
        val aside = enabled && span >= minimum
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).fillMaxHeight()) { content(aside) }
            if (aside) PopoNetrunner(Modifier.size(span), interactive = true, stroke = stroke)
        }
    }
}
