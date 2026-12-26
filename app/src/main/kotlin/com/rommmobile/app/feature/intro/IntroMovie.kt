package com.rommmobile.app.feature.intro

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaPlayer
import android.os.SystemClock
import android.os.Build
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.rommmobile.app.R

@Composable
internal fun IntroMovie(onFinished: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val position = rememberSaveable { mutableIntStateOf(0) }
    val finish by rememberUpdatedState(onFinished)
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { MovieView(it, lifecycle, position) { finish() } },
            modifier = Modifier.aspectRatio(16f / 9f),
            onReset = null,
            onRelease = { it.release() },
        )
    }
}

// Only this Android 12 player has been verified to wait for the next audio refill.
internal fun useIntroClockCheck(manufacturer: String, model: String, sdk: Int): Boolean =
    sdk == 31 && manufacturer == "Anbernic" && model == "RG Rotate"

private const val CHECK_INTERVAL_MS = 40L
private const val START_WINDOW_MS = 250L

// Don't queue a read that would start too late. Never catch up after a stalled UI thread.
internal fun nextIntroClockRead(positionMs: Int, reads: Int, elapsedMs: Long): Boolean =
    positionMs == 0 && reads < 5 && elapsedMs in 0 until (START_WINDOW_MS - CHECK_INTERVAL_MS)

// Constructed exclusively by AndroidView, never inflated from XML.
@SuppressLint("ViewConstructor")
private class MovieView(
    context: Context,
    private val lifecycle: Lifecycle,
    private val position: MutableIntState,
    private val onFinished: () -> Unit,
) : VideoView(context), DefaultLifecycleObserver {
    private var finished = false
    private var clockCheck: ClockCheck? = null

    // Android 12 NuPlayer can initialize its clock from a valid audio timestamp
    // when the position is read. Never seek, delay playback or save this value.
    private inner class ClockCheck(val player: MediaPlayer) : Runnable {
        private val preparedAt = SystemClock.elapsedRealtime()
        private var firstFrameAt = -1L
        private var reads = 0

        fun onFirstFrame() {
            if (firstFrameAt >= 0L) return
            firstFrameAt = SystemClock.elapsedRealtime()
            if (firstFrameAt - preparedAt >= START_WINDOW_MS || !postDelayed(this, CHECK_INTERVAL_MS)) {
                clockCheck = null
            }
        }

        override fun run() {
            if (clockCheck !== this) return
            if (finished || !isAttachedToWindow || !holder.surface.isValid ||
                !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
                SystemClock.elapsedRealtime() - firstFrameAt >= START_WINDOW_MS
            ) {
                clockCheck = null
                return
            }

            // Use the view's state check in case its surface was replaced.
            val at = try {
                this@MovieView.currentPosition
            } catch (_: IllegalStateException) {
                clockCheck = null
                return
            }
            reads++
            val elapsed = SystemClock.elapsedRealtime() - firstFrameAt
            if (!nextIntroClockRead(at, reads, elapsed) || !postDelayed(this, CHECK_INTERVAL_MS)) {
                clockCheck = null
            }
        }
    }

    private fun cancelClockCheck() {
        val old = clockCheck ?: return
        clockCheck = null
        removeCallbacks(old)
    }

    init {
        keepScreenOn = true
        isFocusable = false
        setOnCompletionListener { finishOnce() }
        setOnErrorListener { _, _, _ ->
            // A device without a compatible decoder must still reach setup.
            finishOnce()
            true
        }
        val checkClock = useIntroClockCheck(Build.MANUFACTURER, Build.MODEL, Build.VERSION.SDK_INT)
        if (checkClock) setOnInfoListener { player, what, _ ->
            val check = clockCheck
            if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && check != null && check.player === player) {
                check.onFirstFrame()
            }
            false
        }
        setOnPreparedListener { player ->
            if (finished) return@setOnPreparedListener
            cancelClockCheck()
            // VideoView recreates its player when Android destroys the surface in the background.
            if (position.intValue > 0) {
                player.seekTo(position.intValue.toLong(), MediaPlayer.SEEK_CLOSEST)
            } else if (checkClock && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                clockCheck = ClockCheck(player)
            }
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) start()
        }
        setVideoURI("android.resource://${context.packageName}/${R.raw.popo_intro}".toUri())
        lifecycle.addObserver(this)
    }

    override fun onResume(owner: LifecycleOwner) {
        if (!finished) start()
    }

    override fun onPause(owner: LifecycleOwner) {
        if (finished) return
        cancelClockCheck()
        pause()
        val at = currentPosition
        if (at > 0) position.intValue = at
    }

    private fun finishOnce() {
        if (finished) return
        finished = true
        cancelClockCheck()
        onFinished()
    }

    fun release() {
        finished = true
        cancelClockCheck()
        lifecycle.removeObserver(this)
        stopPlayback()
    }
}
