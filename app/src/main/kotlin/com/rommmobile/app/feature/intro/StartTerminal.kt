package com.rommmobile.app.feature.intro

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas as MotionCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.PathParser
import androidx.core.graphics.withSave
import com.rommmobile.app.R
import kotlin.math.PI
import kotlin.math.sin

private val Red = 0xFFFF494B.toInt()
private val Dim = 0xFFAE3039.toInt()
private val Wire = 0xFF632028.toInt()
private val Bright = 0xFFFF6261.toInt()
private val Black = 0xFF100508.toInt()

/** Art is centred in a 720-unit high viewport. The side instruments follow the
 * screen edges, leaving the command large on a square handheld or portrait phone. */
@Composable
internal fun StartTerminal(remoteOnly: Boolean, onStart: () -> Unit) {
    val context = LocalContext.current
    val typeface = remember(context) { ResourcesCompat.getFont(context, R.font.chakra_petch_bold)!! }
    val verb = stringResource(R.string.intro_press)
    val waiting = stringResource(if (remoteOnly) R.string.intro_tv else R.string.intro_wait)
    val ready = stringResource(R.string.intro_ready)
    val label = stringResource(R.string.intro_click)
    val sweep by rememberInfiniteTransition(label = "Terminal").animateFloat(
        0f, 1f, infiniteRepeatable(tween(3600, easing = LinearEasing)), label = "Scan",
    )
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black).displayCutoutPadding(),
        contentAlignment = Alignment.Center,
    ) {
        val scale = minOf(maxWidth / 800, maxHeight / 720)
        val width = maxWidth / scale
        val height = maxHeight / scale
        val panel = remember(width, height, typeface) { TerminalPanel(width, height, typeface) }
        // Keep all the stationary type, traces and scan lines off the animation path.
        Box(Modifier.fillMaxSize().graphicsLayer().drawWithCache {
            val unit = size.width / width
            onDrawBehind {
                drawContext.canvas.nativeCanvas.withSave {
                    scale(unit, unit)
                    panel.draw(this, verb, waiting, ready)
                }
            }
        })
        MotionCanvas(Modifier.fillMaxSize()) {
            val unit = size.width / width
            drawContext.canvas.nativeCanvas.withSave {
                scale(unit, unit)
                panel.animate(this, sweep)
            }
        }
        // Only this command accepts a touch. The intro's raw key capture handles the pad.
        Box(
            Modifier.size(scale * 520, maxOf(48.dp, scale * 100))
                .semantics { contentDescription = label }
                .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onStart),
        )
    }
}

private class TerminalPanel(private val w: Float, private val h: Float, private val display: Typeface) {
    private val cx = w / 2
    private val cy = h / 2
    private val left = w * .045f
    private val right = w - left
    private val top = h * .068f
    private val bottom = h - top
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mono = Typeface.MONOSPACE
    private val badge = PathParser.createPathFromPathData("M-8,-43 H249 V22 L228,43 H-8 Z")
    // Angular feline mask, with a split brow, a chipped ear and two separate optical slits.
    private val mask = PathParser.createPathFromPathData(
        "M-65,-56 L-17,-34 H-5 L-13,-21 H-23 L-50,-34 L-44,-6 L-58,6 Z " +
            "M65,-56 L61,-23 L48,-13 L51,-34 L24,-21 H-7 L2,-34 H17 Z " +
            "M60,-16 L57,6 L46,-4 L47,-8 Z M-39,-13 L-22,-7 L-9,11 L-36,4 L-48,-4 Z " +
            "M39,-13 L48,-4 L36,4 L9,11 L22,-7 Z M-50,5 L-22,15 L-30,20 L-10,39 V50 L-62,16 Z " +
            "M50,5 L62,16 L34,34 L30,26 L43,18 L29,19 L22,15 Z M26,24 L31,36 L10,50 V39 Z " +
            "M-13,18 H13 L0,31 Z M-5,37 H5 V52 L0,56 L-5,52 Z",
    )

    private fun ink(color: Int, stroke: Float = 0f): Paint = pen.apply {
        this.color = color
        style = if (stroke > 0) Paint.Style.STROKE else Paint.Style.FILL
        strokeWidth = stroke
    }

    private fun Canvas.line(x: Float, y: Float, x2: Float, y2: Float, color: Int = Wire, weight: Float = 1f) =
        drawLine(x, y, x2, y2, ink(color, weight))

    private fun Canvas.label(
        text: String, x: Float, baseline: Float, size: Float, color: Int,
        face: Typeface = mono, align: Paint.Align = Paint.Align.LEFT, spacing: Float = .04f,
    ) {
        val brush = ink(color).apply {
            typeface = face
            textSize = size
            textAlign = align
            letterSpacing = spacing
        }
        drawText(text, x, baseline, brush)
    }

    fun draw(canvas: Canvas, verb: String, waiting: String, ready: String) = with(canvas) {
        ink(android.graphics.Color.WHITE)
        pen.shader = RadialGradient(cx, cy, 440f, 0xFF22060B.toInt(), 0xFF010102.toInt(), Shader.TileMode.CLAMP)
        drawRect(0f, 0f, w, h, pen)
        pen.shader = LinearGradient(0f, 0f, w, h, intArrayOf(0x392D090F, 0x00000000, 0x503B080E), null, Shader.TileMode.CLAMP)
        drawRect(0f, 0f, w, h, pen)
        pen.shader = null
        for (i in 0..(h / 4).toInt()) line(0f, i * 4f, w, i * 4f, 0x09FF3544)
        for (i in -4..4) for (j in -2..2) {
            if (i == 0 || j == 0) continue
            val x = cx + i * (cx - left) / 5
            val y = cy + j * 87f
            if (kotlin.math.abs(x - cx) < 170f) continue
            line(x - 3, y, x + 3, y, Wire)
            line(x, y - 3, x, y + 3, Wire)
        }
        instruments(ready)
        withSave {
            translate(cx, cy)
            emblem()
            prompt(verb)
            label(waiting, 0f, 99f, 16f, Red, align = Paint.Align.CENTER, spacing = .18f)
        }
    }

    private fun Canvas.instruments(ready: String) {
        repeat(3) { i -> line(left + i * 10, top + 8, left + i * 10 + 7, top - 10, Red, 6f) }
        label("ROMM", left + 40, top + 8, 24f, Bright, display)
        label("// POPO 2077", left + 129, top + 8, 20f, Red, display)
        label("NC   /   WATSON", right - 54, top + 7, 17f, Red, align = Paint.Align.RIGHT)
        repeat(5) { i ->
            val x = right - 40 + i * 9
            drawRect(x, top + 3 - i * 4, x + 5, top + 8, ink(if (i == 4) Wire else Red))
        }
        line(left, top + 23, left + 276, top + 23, Red, 2f)
        line(left + 276, top + 23, left + 287, top + 34, Red, 2f)
        line(left + 287, top + 34, right, top + 34)
        label("SYS.BOOT_01", left, top + 52, 14f, Dim)
        label("HYDRA   VER. 2.1   //   BIO 30.2", right, top + 58, 13f, Dim, align = Paint.Align.RIGHT)
        repeat(11) { i ->
            val x = cx - 30 + i * 7
            line(x, top + 30, x - 4, top + 38, Dim, 2f)
        }
        for (edge in listOf(left, right)) {
            val dir = if (edge == left) 1 else -1
            val rail = edge - dir * 16
            line(rail, top + 23, rail, bottom - 23)
            repeat(35) { i ->
                val y = cy + (i - 17) * 10
                val major = (i - 17) % 4 == 0
                line(rail, y, rail + dir * (if (major) 11 else 5), y, if (major) Dim else Wire, 2f)
            }
            line(rail, cy - 14, rail, cy + 14, Red, 4f)
            val end = cx - dir * 313
            line(edge + dir * 7, cy, end, cy, Dim)
            line(end, cy, end + dir * 14, cy - 14, Red, 2f)
            drawCircle(edge + dir * 7, cy, 3f, ink(Red))
        }
        label("> MOUNT  /dev/relic_01", left, bottom - 71, 15f, Dim)
        label("> LINK   silverpaw.sys", left, bottom - 50, 15f, Red)
        label("> $ready", left, bottom - 29, 15f, Red)
        var x = right
        repeat(56) { i ->
            val bar = ((i * 13 + i * i) % 7 + 1) * .68f
            drawRect(x - bar, bottom - 75, x, bottom - 47, ink(if (i % 3 == 0) Dim else Red))
            x -= bar + 2.2f
        }
        label("ID   /   JS-2077-0001", right, bottom - 25, 15f, Red, align = Paint.Align.RIGHT)
        line(left, bottom - 9, right - 244, bottom - 9)
        line(right - 244, bottom - 9, right - 232, bottom + 3, Dim, 2f)
        line(right - 232, bottom + 3, right, bottom + 3, Red, 2f)
        repeat(5) { i -> drawRect(left + 16 * i, bottom + 3, left + 16 * i + 12, bottom + 8, ink(Dim)) }
    }

    private fun Canvas.emblem() = withSave {
        translate(0f, -161f)
        for (i in 0..3) drawArc(-84f, -84f, 84f, 84f, 9f + 90 * i, 72f, false, ink(Wire, 1.5f))
        repeat(60) { i ->
            if (i % 5 == 0) line(0f, -94f, 0f, -88f, Dim, 2f) else line(0f, -93f, 0f, -90f, Wire)
            rotate(6f)
        }
        drawPath(mask, ink(Red))
        line(-39f, -7f, -21f, 1f, 0xFFFFB196.toInt(), 3f)
        line(39f, -7f, 21f, 1f, 0xFFFFB196.toInt(), 3f)
    }

    private fun Canvas.prompt(verb: String) {
        line(-250f, -43f, -221f, -43f, Red, 3f)
        line(-249f, -43f, -249f, 42f, Red, 3f)
        line(-250f, 42f, -221f, 42f, Red, 3f)
        drawPath(badge, ink(Red))
        label(verb, -128f, 23f, 66f, Bright, display, Paint.Align.CENTER, .028f)
        label("START", 119f, 23f, 66f, Black, display, Paint.Align.CENTER, .015f)
        line(-220f, 43f, -8f, 43f, Dim)
        line(-220f, -43f, -8f, -43f, Dim)
        for (i in -10..10) line(-245f, i * 4f, 244f, i * 4f, 0x22080002)
    }

    fun animate(canvas: Canvas, t: Float) = with(canvas) {
        val pulse = ((sin(t * 4 * PI) + 1) * 63).toInt()
        val shade = (0x00FF5153 or ((90 + pulse) shl 24))
        val scan = top + 34 + t * (bottom - top - 43)
        line(left, scan, right, scan, 0x25FF454A, 2f)
        withSave {
            translate(cx, cy)
            val shift = pulse / 21f
            for (dir in -1..1 step 2) {
                val x = dir * (269f + shift)
                line(x + dir * 10, -14f, x, 0f, shade, 4f)
                line(x, 0f, x + dir * 10, 14f, shade, 4f)
            }
            if ((t * 8).toInt() % 2 == 0) drawRect(-9f, 119f, 9f, 123f, ink(Red))
            translate(0f, -161f)
            drawArc(-84f, -84f, 84f, 84f, 360f * t, 24f, false, ink(Red, 3f))
            drawArc(-84f, -84f, 84f, 84f, 180f + 360f * t, 24f, false, ink(Red, 3f))
        }
    }
}
