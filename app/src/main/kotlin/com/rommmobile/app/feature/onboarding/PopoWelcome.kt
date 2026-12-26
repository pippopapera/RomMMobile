package com.rommmobile.app.feature.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.rommmobile.app.R
import com.rommmobile.app.core.design.PopoIcons
import com.rommmobile.app.core.design.RommTheme
import com.rommmobile.app.core.design.gamepadFocusRing
import kotlin.math.floor

@Composable
internal fun PopoPadWelcome(
    recorded: Boolean,
    expanded: Boolean,
    recordFocus: FocusRequester,
    onRecord: () -> Unit,
    onDetails: () -> Unit,
) {
    val c = RommTheme.colors
    val shape = MaterialTheme.shapes.small
    val layout = RommTheme.layout
    val controls: @Composable () -> Unit = {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(if (recorded) R.string.popo_ob_pad_ready else R.string.popo_ob_pad_found),
                style = MaterialTheme.typography.titleMedium,
                color = if (recorded) c.green else c.onSurface,
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onRecord,
                shape = shape,
                modifier = Modifier.focusRequester(recordFocus).gamepadFocusRing(shape),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(stringResource(if (recorded) R.string.controls_redo else R.string.controls_map))
                Spacer(Modifier.width(8.dp))
                Icon(PopoIcons.Right, null, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.height(4.dp))
            TextButton(
                onClick = onDetails,
                shape = shape,
                modifier = Modifier.gamepadFocusRing(shape),
                contentPadding = PaddingValues(horizontal = 5.dp, vertical = 6.dp),
            ) {
                Text(
                    stringResource(if (expanded) R.string.popo_ob_hide_map else R.string.controls_current_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = c.primaryLighten,
                )
                Spacer(Modifier.width(6.dp))
                Icon(if (expanded) PopoIcons.Up else PopoIcons.Down, null, modifier = Modifier.size(14.dp), tint = c.primaryLighten)
            }
        }
    }
    BoxWithConstraints {
        when {
            maxWidth < 296.dp -> controls()
            layout.heightDp > 650 && layout.widthDp < 590 -> {
                WelcomePad(Modifier.width(190.dp))
                Spacer(Modifier.height(22.dp))
                controls()
            }
            layout.widthDp >= 340 && layout.fontScale <= 1.15f -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.widthIn(max = 574.dp),
            ) {
                WelcomePad(Modifier.weight(1f, fill = false).widthIn(max = if (layout.widthDp >= 730) 212.dp else 162.dp))
                Spacer(Modifier.width(if (layout.widthDp > 400) 22.dp else 12.dp))
                controls()
            }
            else -> controls()
        }
    }
}

/** Original 48 x 28 gamepad, drawn on an integral grid even at a fractional screen density. */
@Composable
private fun WelcomePad(modifier: Modifier) {
    val c = RommTheme.colors
    Canvas(modifier.aspectRatio(48f / 28f)) {
        val unit = floor(minOf(size.width / 48f, size.height / 28f)).coerceAtLeast(1f)
        val ox = floor((size.width - unit * 48f) / 2)
        val oy = floor((size.height - unit * 28f) / 2)
        fun pixels(x: Int, y: Int, w: Int, h: Int, color: Color) {
            drawRect(color, Offset(ox + x * unit, oy + y * unit), Size(w * unit, h * unit))
        }
        fun spark(x: Int, y: Int, color: Color) {
            pixels(x, y - 2, 1, 5, color)
            pixels(x - 2, y, 5, 1, color)
        }
        val shell = Color(0xFF384569)
        val shadow = Color(0xFF151B37)
        val gold = Color(0xFFF69B30)
        val cyan = c.primaryLighten
        val dark = c.background
        spark(3, 5, cyan)
        spark(44, 3, c.primary)
        pixels(9, 1, 1, 1, c.primary)
        pixels(45, 10, 1, 1, c.accent)
        pixels(3, 13, 1, 1, c.accent)
        pixels(17, 26, 1, 1, cyan)
        pixels(39, 26, 1, 1, c.primary)
        pixels(12, 4, 24, 16, dark)
        pixels(12, 5, 24, 14, shadow)
        pixels(14, 6, 20, 12, shell)
        pixels(16, 7, 16, 10, c.toplayer)
        pixels(20, 6, 8, 1, cyan)
        repeat(2) { side ->
            fun grip(x: Int, y: Int, w: Int, h: Int, color: Color) =
                pixels(if (side == 0) x else 48 - x - w, y, w, h, color)
            grip(11, 3, 7, 2, dark)
            grip(12, 3, 5, 1, c.accent)
            grip(9, 5, 9, 16, dark)
            grip(7, 7, 9, 16, dark)
            grip(5, 11, 9, 14, dark)
            grip(4, 16, 2, 7, dark)
            grip(6, 12, 7, 12, gold)
            grip(5, 16, 3, 6, gold)
            grip(7, 9, 8, 12, c.primary)
            grip(6, 13, 6, 9, c.primary)
            grip(8, 6, 10, 12, c.primary)
            grip(10, 5, 7, 1, c.onSurface)
            grip(7, 12, 10, 5, dark)
            grip(8, 9, 9, 8, shadow)
            grip(9, 8, 7, 10, shadow)
            grip(12, 15, 5, 4, shadow)
            grip(7, 20, 1, 1, shadow)
            grip(8, 19, 1, 1, shadow)
            grip(9, 18, 1, 1, shadow)
            grip(16, 6, 2, 1, c.onSurface)
            grip(18, 14, 2, 1, cyan)
            grip(19, 15, 1, 1, cyan)
        }
        pixels(9, 12, 7, 2, c.onSurface)
        pixels(11, 10, 3, 6, c.onSurface)
        pixels(11, 12, 3, 2, c.onSurfaceMuted)
        pixels(34, 9, 2, 2, cyan)
        pixels(37, 12, 2, 2, c.accent)
        pixels(31, 12, 2, 2, c.primary)
        pixels(34, 15, 2, 2, c.green)
        // The tiny paw on the back of Popo's handheld.
        pixels(20, 10, 1, 2, cyan)
        pixels(22, 9, 1, 2, cyan)
        pixels(25, 9, 1, 2, cyan)
        pixels(27, 10, 1, 2, cyan)
        pixels(23, 12, 2, 1, cyan)
        pixels(22, 13, 4, 2, cyan)
    }
}
