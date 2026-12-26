package com.rommmobile.app.feature.intro

import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.rommmobile.app.core.input.ButtonMap
import com.rommmobile.app.core.input.LocalGamepad
import com.rommmobile.app.core.input.LogicalButton

internal enum class IntroPhase { TERMINAL, MOVIE, GLITCH, READY }

internal fun entryPhase(blackwall: Boolean, openDownloads: Boolean) =
    if (blackwall && !openDownloads) IntroPhase.TERMINAL else IntroPhase.READY

// The application's legacy default swaps START/SELECT. Only use a swap after
// the player actually recorded it, even when the saved layout matches DEFAULT.
internal data class IntroButtons(val start: Int?, val skip: Int) {
    companion object {
        fun from(recorded: ButtonMap?): IntroButtons {
            val standard = KeyEvent.KEYCODE_BUTTON_START
            val start = recorded?.codeFor(LogicalButton.START)
                ?: standard.takeIf { recorded?.logicalFor(it) == null }
            val skip = recorded?.codeFor(LogicalButton.A) ?: KeyEvent.KEYCODE_BUTTON_A
            return IntroButtons(start, skip)
        }
    }

    fun onKey(phase: IntroPhase, code: Int, action: Int, repeats: Int, remoteOnly: Boolean = false): IntroPhase {
        if (action != KeyEvent.ACTION_DOWN || repeats != 0) return phase
        return when {
            phase == IntroPhase.TERMINAL && (code == start || (remoteOnly && code == KeyEvent.KEYCODE_DPAD_CENTER)) ->
                IntroPhase.MOVIE
            phase == IntroPhase.MOVIE && code == skip -> IntroPhase.GLITCH
            else -> phase
        }
    }
}

/** Keep progress across lifecycle recreation, but give each new launcher intent its own intro. */
@Composable
internal fun PopoIntroGate(
    intentEpoch: Int,
    blackwall: Boolean,
    openDownloads: Boolean,
    buttons: IntroButtons,
    content: @Composable (ready: Boolean) -> Unit,
) {
    // A settings change updates the live UI. The next launch plays the new intro.
    var phase by rememberSaveable(intentEpoch) {
        mutableStateOf(entryPhase(blackwall, openDownloads))
    }
    val remoteOnly = phase == IntroPhase.TERMINAL && isRemoteOnlyTv()
    if (phase != IntroPhase.READY) {
        val bus = LocalGamepad.current
        DisposableEffect(bus, intentEpoch, buttons, remoteOnly) {
            // Keep exclusive capture through the glitch so skip can't also click the first item.
            val sink: (KeyEvent) -> Unit = { event ->
                val remote = remoteOnly && !event.isFromSource(InputDevice.SOURCE_GAMEPAD)
                phase = buttons.onKey(phase, event.keyCode, event.action, event.repeatCount, remote)
            }
            bus.beginCapture(sink)
            onDispose { bus.endCapture(sink) }
        }
    }
    if (phase == IntroPhase.TERMINAL || phase == IntroPhase.MOVIE) {
        ImmersiveIntro()
        if (phase == IntroPhase.TERMINAL) {
            KeepAudioOutputAwake()
            StartTerminal(remoteOnly) {
                if (phase == IntroPhase.TERMINAL) phase = IntroPhase.MOVIE
            }
        } else {
            IntroMovie {
                if (phase == IntroPhase.MOVIE) phase = IntroPhase.GLITCH
            }
        }
        return
    }

    val revealing = phase == IntroPhase.GLITCH
    val transition = if (revealing) Modifier.revealContent { phase = IntroPhase.READY } else Modifier
    Box(Modifier.fillMaxSize().then(transition)) {
        content(!revealing)
        if (revealing) Box(Modifier.matchParentSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent().changes.forEach { it.consume() }
            }
        })
    }
}

// A TV remote with no touch or START key can activate the on-screen START command with OK.
@Composable
private fun isRemoteOnlyTv(): Boolean {
    val context = LocalContext.current
    return LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION &&
        !context.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) &&
        !KeyCharacterMap.deviceHasKey(KeyEvent.KEYCODE_BUTTON_START)
}

@Composable
private fun ImmersiveIntro() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val oldBehavior = controller.systemBarsBehavior
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller.systemBarsBehavior = oldBehavior
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

// Capture the live landing screen once per frame. A few rows lose sync, then settle back in
// place. The layer and its draw modifier go away entirely after the transition.
@Composable
private fun Modifier.revealContent(onSettled: () -> Unit): Modifier {
    val layer = rememberGraphicsLayer()
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(480, easing = LinearEasing))
        onSettled()
    }
    return drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        val p = progress.value
        val frame = (p * 15).toInt()
        val drift = (1f - p) * (1f - p)
        drawRect(Color.Black)
        val h = size.height / 26
        for (i in 0 until 26) {
            val signal = (i * 37 + frame * 53 + i * frame * 7) % 97
            val shift = (signal - 48) * size.width * drift * (if (signal % 4 == 0) .004f else .00065f)
            val top = i * h
            val bottom = (i + 1) * h
            clipRect(top = top, bottom = bottom) {
                if (p > .22f || signal % 3 != 0) translate(left = shift) { drawLayer(layer) }
                if (signal % 4 == 0) {
                    val tint = if (shift > 0) Color(0xFF00E8F8) else Color(0xFFFF2544)
                    drawRect(tint, alpha = .31f * drift)
                    drawRect(tint, Offset(0f, top), Size(size.width, h * .13f), alpha = .84f * drift)
                }
            }
        }
    }
}
