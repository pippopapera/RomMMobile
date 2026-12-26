package com.rommmobile.app.feature.downloads

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import com.rommmobile.app.core.design.RommIcon as Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.rommmobile.app.core.design.PopoIcons
import com.rommmobile.app.core.design.RommTheme
import kotlin.math.roundToInt

/** A packet line between the server and Popo. The compact strip already has its own icon. */
@Composable
internal fun PopoTransfer(
    percent: Int,
    paused: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val colors = RommTheme.colors
    val ink = if (paused) colors.primary else colors.primaryLighten
    val fraction = percent.coerceIn(0, 100) / 100f
    Row(modifier.fillMaxWidth().progressSemantics(fraction), verticalAlignment = Alignment.CenterVertically) {
        if (!compact) {
            Icon(PopoIcons.Server, null, tint = colors.onSurfaceMuted, modifier = Modifier.size(16.dp))
        }
        Canvas(
            Modifier
                .weight(1f)
                .padding(horizontal = if (compact) 0.dp else 6.dp)
                .height(if (compact) 4.dp else 6.dp)
        ) {
            val count = (size.width / 9.dp.toPx()).toInt().coerceIn(1, 72)
            val pitch = size.width / count
            val gap = minOf(2.dp.roundToPx().toFloat(), pitch * .3f)
            val cursor = size.width * fraction
            for (index in 0 until count) {
                val start = (index * pitch).roundToInt().toFloat()
                val end = ((index + 1) * pitch).roundToInt() - if (index == count - 1) 0f else gap
                val width = end - start
                if (width <= 0f) continue
                val rtl = layoutDirection == LayoutDirection.Rtl
                drawRect(
                    if (compact) colors.surface else colors.onSurfaceMuted.copy(alpha = .22f),
                    Offset(if (rtl) size.width - end else start, 0f),
                    Size(width, size.height),
                )
                // Keep a fractional last packet so filling a short track never rounds to 100%.
                val filled = (cursor - start).coerceIn(0f, width)
                if (filled > 0f) drawRect(
                    ink,
                    Offset(if (rtl) size.width - start - filled else start, 0f),
                    Size(filled, size.height),
                )
            }
        }
        if (!compact) {
            Icon(PopoIcons.Paw, null, tint = ink, modifier = Modifier.size(16.dp))
        }
    }
}
