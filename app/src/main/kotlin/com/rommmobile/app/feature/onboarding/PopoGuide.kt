package com.rommmobile.app.feature.onboarding

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.rommmobile.app.R
import com.rommmobile.app.core.design.PopoActor
import com.rommmobile.app.core.design.PopoSprite
import com.rommmobile.app.core.design.bubblePath
import com.rommmobile.app.core.design.PopoIcons
import com.rommmobile.app.core.design.RommTheme
import com.rommmobile.app.core.design.gamepadFocusRing
import kotlin.math.roundToInt

/** A pad-focusable switch in the toolbar keeps the story panel out of the D-pad path. */
@Composable
internal fun PopoGuideToggle(enabled: Boolean, onChange: (Boolean) -> Unit) {
    val colors = RommTheme.colors
    val shape = MaterialTheme.shapes.small
    val ink = if (enabled) colors.primaryLighten else colors.onSurfaceMuted
    Row(
        Modifier
            .padding(horizontal = 6.dp)
            .gamepadFocusRing(shape)
            .clip(shape)
            .toggleable(value = enabled, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 40.dp)
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PopoIcons.Paw, contentDescription = stringResource(R.string.popo_ob_guide), tint = ink, modifier = Modifier.size(20.dp))
        Box(
            Modifier.size(26.dp, 14.dp).background(ink.copy(alpha = 0.2f)).border(1.dp, ink).padding(3.dp),
            contentAlignment = if (enabled) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(Modifier.size(8.dp).background(ink))
        }
    }
}

@Composable
internal fun PopoStepMeter(step: Int, total: Int) {
    val colors = RommTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 6.dp)
            .progressSemantics((step + 1f) / total),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        repeat(total) { index ->
            val fill = when {
                index < step -> colors.primaryLighten
                index == step -> colors.primary
                else -> colors.toplayer
            }
            Box(Modifier.weight(1f).height(4.dp).background(fill))
        }
    }
}

/** Responsive NPC dialogue. The bubble grows with the translation and the chosen text scale. */
@Composable
internal fun PopoGuide(
    @StringRes hint: Int,
    side: Dp,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.padding(start = 4.dp, end = 12.dp, bottom = 6.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PopoSprite(PopoActor.Johnny, Modifier.size(side))
        PopoHint(hint, compact, Modifier.weight(1f, fill = false).widthIn(max = 440.dp))
    }
}

@Composable
internal fun PopoHint(@StringRes hint: Int, compact: Boolean, modifier: Modifier) {
    val colors = RommTheme.colors
    Box(modifier) {
        Box(
            Modifier
                .padding(top = if (RommTheme.layout.fontScale > 1.15f) 14.dp else 9.dp)
                .fillMaxWidth()
                .heightIn(min = if (compact) 52.dp else 66.dp)
                .drawWithCache {
                    // Draw both outlines in whole pixels, including the stepped speech tail.
                    val u = 2.dp.toPx().roundToInt().coerceAtLeast(1).toFloat()
                    val outside = bubblePath(size, u, 0f)
                    val inside = bubblePath(size, u, u)
                    onDrawBehind {
                        drawPath(outside, colors.primaryLighten)
                        drawPath(inside, colors.surface)
                    }
                }
                .padding(start = 24.dp, end = 12.dp, top = 13.dp, bottom = 9.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = stringResource(hint),
                style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                color = colors.onSurface,
            )
        }
        Row(
            Modifier.padding(start = 23.dp).background(colors.accent, MaterialTheme.shapes.extraSmall)
                .padding(horizontal = 9.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(PopoIcons.Paw, contentDescription = null, modifier = Modifier.size(12.dp), tint = colors.background)
            Text(stringResource(R.string.popo_ob_name), maxLines = 1, color = colors.background, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
internal fun PopoSideGuide(@StringRes hint: Int, side: Dp, modifier: Modifier, snug: Boolean) {
    val colors = RommTheme.colors
    val compact = RommTheme.layout.widthDp < 740 || RommTheme.layout.heightDp < 400
    val margin = if (snug) 2.dp else 6.dp
    val inset = if (snug) 6.dp else 10.dp
    BoxWithConstraints(modifier.padding(start = inset, end = if (snug) 2.dp else 4.dp, top = margin, bottom = margin),
        contentAlignment=Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(contentAlignment=Alignment.TopCenter) {
                Box(Modifier.padding(top=10.dp).fillMaxWidth()
                    .background(colors.surface, MaterialTheme.shapes.medium)
                    .border(2.dp, colors.primaryLighten, MaterialTheme.shapes.medium)
                    .padding(start = inset, end = inset, top = if (snug) 14.dp else 16.dp, bottom = inset)) {
                    Text(text = stringResource(hint),
                        style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                        color=colors.onSurface, textAlign=androidx.compose.ui.text.style.TextAlign.Center,
                        softWrap=true)
                }
                Row(Modifier.background(colors.accent, MaterialTheme.shapes.extraSmall)
                    .padding(horizontal=4.dp,vertical=1.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    if (this@BoxWithConstraints.maxWidth >= 172.dp) Icon(PopoIcons.Paw,null,Modifier.size(12.dp),tint=colors.background)
                    Text(stringResource(R.string.popo_ob_name), maxLines=1, color=colors.background,
                        style=MaterialTheme.typography.labelMedium)
                }
            }
            Canvas(Modifier.size(22.dp,8.dp)) {
                val u = 2.dp.toPx().roundToInt().toFloat()
                for(i in 0..3){
                    drawRect(colors.primaryLighten,Offset(i*u,i*u),Size(size.width-2*i*u,u))
                    if(i<3) drawRect(colors.surface,Offset((i+1)*u,(i-1)*u),Size(size.width-2*(i+1)*u,2*u))
                }
            }
            Box(Modifier.weight(1f,fill=false)) {
                PopoSprite(PopoActor.Johnny, Modifier.size(side))
            }
        }
    }
}

/** The first screen on a phone still describes the available input, even without the guide. */
@Composable
internal fun PopoTouchStatus() {
    val colors = RommTheme.colors
    val shape = MaterialTheme.shapes.medium
    Row(
        Modifier.widthIn(max = 510.dp).fillMaxWidth()
            .background(colors.surface, shape)
            .border(1.dp, colors.primaryLighten.copy(alpha = 0.5f), shape)
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(48.dp)) {
            val cell = (size.width / 16).roundToInt().coerceAtLeast(1).toFloat()
            touchIcon.forEachIndexed { y, row ->
                row.forEachIndexed { x, pixel ->
                    if (pixel != '.') {
                        drawRect(
                            if (pixel == '*') colors.primary else colors.primaryLighten,
                            Offset(x * cell, y * cell), Size(cell, cell),
                        )
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.popo_ob_touch_title), style = MaterialTheme.typography.titleMedium, color = colors.primaryLighten)
            Text(stringResource(R.string.controls_no_pad), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
        }
    }
}

private val touchIcon = listOf(
    "......*.........",
    "..*...*...*.....",
    "...*.....*......",
    "......##........",
    ".....####.......",
    ".**..####..**...",
    ".....####.......",
    ".....######.....",
    ".....########...",
    "..##.#########..",
    "..############..",
    "...###########..",
    "....##########..",
    ".....########...",
    "......#######...",
    "......#######...",
)
