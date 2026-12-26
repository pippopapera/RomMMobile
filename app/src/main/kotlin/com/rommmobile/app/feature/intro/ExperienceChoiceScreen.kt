package com.rommmobile.app.feature.intro

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rommmobile.app.R
import com.rommmobile.app.core.design.LocalScreenMargin
import com.rommmobile.app.core.input.rememberHasGamepad
import kotlin.random.Random

@Composable
internal fun ExperienceChoiceScreen(onChoose: (blackwall: Boolean) -> Unit) {
    var committed by remember { mutableStateOf(false) }
    val classic = remember { FocusRequester() }
    val wall = remember { FocusRequester() }
    var lastFocused by remember { mutableStateOf(classic) }
    val input = LocalInputModeManager.current
    val hasPad by rememberHasGamepad()
    val windowFocused = LocalWindowInfo.current.isWindowFocused

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color(0xFF0D1117))
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(LocalScreenMargin.current),
        contentAlignment = Alignment.Center,
    ) {
        val stacked = maxHeight > maxWidth * 1.24f || maxWidth < 355.dp && maxHeight >= 340.dp
        val short = maxHeight < 315.dp
        val showHint = maxHeight > 225.dp
        val gap = (maxWidth * .036f).coerceIn(12.dp, 22.dp)
        val width = minOf(maxWidth - gap * 2, if (stacked) 430.dp else 780.dp)
        val artHeight = minOf(maxHeight * .64f, if (stacked) 620.dp else 340.dp, width * if (stacked) 1.46f else .68f)
        // The activity remaps A to DPAD_CENTER. Let clickable consume the entire press,
        // including key-up, before the next screen starts reading START.
        LaunchedEffect(stacked, hasPad, windowFocused) {
            if (windowFocused && (hasPad || input.inputMode == InputMode.Keyboard)) {
                if (input.inputMode == InputMode.Touch) input.requestInputMode(InputMode.Keyboard)
                lastFocused.requestFocus()
            }
        }

        @Composable
        fun Option(blackwall: Boolean, modifier: Modifier) {
            val requester = if (blackwall) wall else classic
            ChoicePanel(
                blackwall, short,
                modifier.focusRequester(requester).focusProperties {
                    if (blackwall) {
                        left = classic
                        up = classic
                    } else {
                        right = wall
                        down = wall
                    }
                }.onFocusChanged { if (it.isFocused) lastFocused = requester },
            ) {
                if (!committed) {
                    committed = true
                    onChoose(blackwall)
                }
            }
        }

        Column(
            Modifier.width(width),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy((maxHeight * .05f).coerceAtMost(30.dp)),
        ) {
            BasicText(
                stringResource(R.string.experience_choice_title),
                style = TextStyle(Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
                autoSize = TextAutoSize.StepBased(14.sp, if (short) 21.sp else 28.sp),
                maxLines = 1,
            )
            val panels = Modifier.fillMaxWidth().height(artHeight)
            if (stacked) {
                Column(panels, verticalArrangement = Arrangement.spacedBy(gap)) {
                    Option(false, Modifier.weight(1f).fillMaxWidth())
                    Option(true, Modifier.weight(1f).fillMaxWidth())
                }
            } else {
                Row(panels, horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Option(false, Modifier.weight(1f))
                    Option(true, Modifier.weight(1f))
                }
            }
            if (showHint) {
                BasicText(
                    stringResource(R.string.experience_choice_hint),
                    style = TextStyle(Color(0xFFAFBACB), textAlign = TextAlign.Center),
                    autoSize = TextAutoSize.StepBased(10.sp, if (short) 12.sp else 14.sp),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ChoicePanel(blackwall: Boolean, short: Boolean, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val zoom by animateFloatAsState(if (focused) 1.03f else 1f, tween(120), label = "choiceFocus")
    val accent = if (blackwall) Color(0xFFFF6366) else Color(0xFFB7A7FF)
    val ground = if (blackwall) Color(0xFF190C13) else Color(0xFF17132C)
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.graphicsLayer { scaleX = zoom; scaleY = zoom }
            .clip(shape).background(ground)
            .border(if (focused) 2.dp else 1.dp, if (focused) accent else accent.copy(.32f), shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) { drawLandscape(blackwall, ground) }
            if (!blackwall) {
                val side = minOf(maxWidth * .39f, maxHeight * .51f)
                Image(
                    painterResource(R.drawable.ic_launcher_foreground), null,
                    Modifier.padding(bottom = maxHeight * .12f).size(side)
                        .background(Color(0xFF6043C8), RoundedCornerShape(26))
                        .border(1.dp, Color(0x60FFFFFF), RoundedCornerShape(26)),
                )
            }
        }
        BasicText(
            stringResource(if (blackwall) R.string.experience_blackwall else R.string.app_name),
            Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = if (short) 12.dp else 20.dp),
            style = TextStyle(Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
            autoSize = TextAutoSize.StepBased(11.sp, if (short) 17.sp else 19.sp),
            maxLines = 2,
        )
    }
}

// Both paths share a vanishing point. In the second one a broken vertical signal splits the sky.
private fun DrawScope.drawLandscape(blackwall: Boolean, ground: Color) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val horizon = h * .76f
    val vanishing = Offset(w / 2, horizon)
    val glow = if (blackwall) Color(0xFFE51031) else Color(0xFF9163FF)
    val sky = if (blackwall) Color(0xFF0B060C) else Color(0xFF0C0D2A)
    drawRect(sky)
    drawRect(Brush.radialGradient(listOf(glow, Color.Transparent), vanishing, h * 1.04f))
    val rng = Random(77)
    repeat(if (blackwall) 56 else 100) {
        val p = Offset(rng.nextFloat() * w, rng.nextFloat() * horizon)
        val side = (.5f + rng.nextFloat()).dp.toPx()
        val color = if (blackwall) glow else Color.White
        drawRect(color.copy(.25f + rng.nextFloat() * .55f), p, Size(if (blackwall) side * 4 else side, side))
    }

    if (blackwall) {
        val step = horizon / 72
        val unit = minOf(w, h)
        repeat(72) { i ->
            val t = i / 72f
            val offset = if (i % 7 == 0) .16f else .042f
            val x = w / 2 + unit * ((.5f - t) * .19f + (rng.nextFloat() - .5f) * offset)
            val y = i * step
            val width = unit * (.013f + rng.nextFloat() * .04f)
            drawRect(glow, Offset(x - width, y), Size(width * 2, step + 1))
            drawRect(Color(0xFFFFD1AD), Offset(x - width * .26f, y), Size(width * .52f, step + 1))
            if (i % 3 == 0) {
                val length = rng.nextFloat() * w * .46f
                drawRect(glow, Offset(if (i % 2 == 0) x else x - length, y), Size(length, step * .7f))
            }
        }
    }

    drawRect(ground, Offset(0f, horizon), Size(w, h - horizon))
    val line = .75.dp.toPx()
    for (i in -10..10) {
        drawLine(glow.copy(.7f), vanishing, Offset(w * (.5f + i * .18f), h), line)
    }
    for (i in 0..5) {
        val y = horizon + (h - horizon) * i * i / 25f
        drawLine(glow, Offset(0f, y), Offset(w, y), line)
    }
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, ground), horizon, h))
}
