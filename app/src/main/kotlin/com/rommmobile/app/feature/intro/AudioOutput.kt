package com.rommmobile.app.feature.intro

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext

private const val RATE = 48_000
private const val FRAMES = RATE / 10
private const val BYTES = FRAMES * 2 * 2

/**
 * This console needs up to 300 ms to wake its audio output, and the film waits for it on a frozen
 * frame. Loop silence while the START terminal is on screen: Android keeps an output awake for
 * three seconds after its last sound, so the film finds it ready. The film itself is untouched.
 */
@Composable
internal fun KeepAudioOutputAwake() {
    if (!useIntroClockCheck(Build.MANUFACTURER, Build.MODEL, Build.VERSION.SDK_INT)) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            withContext(Dispatchers.IO) {
                val silence = playSilence() ?: return@withContext
                try {
                    awaitCancellation()
                } finally {
                    silence.release()
                }
            }
        }
    }
}

/** Null when the device refuses the track: the film still plays, with its old pause. */
private fun playSilence(): AudioTrack? {
    var track: AudioTrack? = null
    return try {
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(BYTES)
            .build()
            .also {
                track = it
                it.write(ByteArray(BYTES), 0, BYTES)
                it.setLoopPoints(0, FRAMES, -1)
                it.play()
            }
    } catch (_: RuntimeException) {
        track?.release()
        null
    }
}
