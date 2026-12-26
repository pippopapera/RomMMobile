package com.rommmobile.app.feature.game

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import com.rommmobile.app.core.design.RommIcon as Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rommmobile.app.core.design.CoverImage
import com.rommmobile.app.core.design.PopoIcons
import com.rommmobile.app.core.design.RommTheme
import com.rommmobile.app.data.repo.Rom

/** A cartridge sleeve. The serial and region stay outside the artwork, even on square covers. */
@Composable
internal fun PopoCover(rom: Rom) {
    val colors = RommTheme.colors
    Column(
        Modifier
            .widthIn(max = 260.dp)
            .aspectRatio(1f / 1.53f)
            .drawBehind {
                val u = 2.dp.roundToPx().toFloat()
                val w = size.width
                val h = size.height
                if (minOf(w, h) < u * 16) return@drawBehind
                drawRect(colors.surface, Offset(2 * u, 0f), Size(w - 4 * u, h))
                drawRect(colors.surface, Offset(0f, 2 * u), Size(w, h - 4 * u))
                fun corner(left: Boolean, top: Boolean, ink: Color) {
                    fun block(x: Int, y: Int, width: Int, height: Int) {
                        val dx = if (left) x * u else w - (x + width) * u
                        val dy = if (top) y * u else h - (y + height) * u
                        drawRect(ink, Offset(dx, dy), Size(width * u, height * u))
                    }
                    block(0, 2, 1, 5)
                    block(1, 1, 1, 1)
                    block(2, 0, 5, 1)
                }
                corner(true, true, colors.primary)
                corner(false, true, colors.toplayer)
                corner(true, false, colors.toplayer)
                corner(false, false, colors.primaryLighten)
            }
            .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 4.dp)
    ) {
        CoverImage(
            url = rom.coverLarge ?: rom.coverSmall,
            contentDescription = rom.name,
            modifier = Modifier.fillMaxWidth().weight(1f),
            shape = RectangleShape,
            contentScale = ContentScale.Fit,
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(PopoIcons.Paw, null, tint = colors.primaryLighten, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                "#" + rom.id.toString().padStart(4, '0'),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            rom.regionBadge?.let {
                Text(it, color = colors.primary, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}
