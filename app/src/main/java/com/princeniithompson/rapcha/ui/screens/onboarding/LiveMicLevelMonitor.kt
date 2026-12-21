package com.princeniithompson.rapcha.ui.screens.onboarding

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * Purely local live microphone level reader for Step 2 ("Tap to talk").
 * - Makes ZERO network or Gemini calls (there is no API key yet on Step 2).
 * - Only opens [AudioRecord] while [isListening] is true and [hasMicPermission] is granted.
 * - Immediately releases hardware and returns 0f as soon as listening stops.
 */
@SuppressLint("MissingPermission")
@Composable
internal fun rememberLiveMicLevel(
    isListening: Boolean,
    hasMicPermission: Boolean,
    isSimulationMode: Boolean,
    onAutoStopListening: () -> Unit
): Float {
    var level by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(isListening, hasMicPermission, isSimulationMode) {
        if (!isListening || !hasMicPermission) {
            level = 0f
            return@LaunchedEffect
        }

        if (isSimulationMode) {
            // Short calm simulated voice envelope in Test Mode (stops cleanly after ~2s)
            val pattern = floatArrayOf(0.28f, 0.55f, 0.82f, 0.64f, 0.90f, 0.48f, 0.70f, 0.35f, 0.16f, 0f)
            for (sample in pattern) {
                if (!isActive) break
                level = sample
                delay(180L)
            }
            level = 0f
            onAutoStopListening()
            return@LaunchedEffect
        }

        withContext(Dispatchers.IO) {
            val sampleRate = 16_000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                level = 0f
                return@withContext
            }

            val bufferSize = maxOf(minBuf, 2048)
            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder?.release() }
                level = 0f
                return@withContext
            }

            val pcm = ShortArray(bufferSize / 2)
            var smoothed = 0f
            try {
                recorder.startRecording()
                while (isActive) {
                    val read = recorder.read(pcm, 0, pcm.size)
                    if (read > 0) {
                        var sumSquares = 0.0
                        for (i in 0 until read) {
                            val v = pcm[i].toDouble()
                            sumSquares += v * v
                        }
                        val rms = sqrt(sumSquares / read)
                        val normalized = ((rms - 180.0) / 4800.0).toFloat().coerceIn(0f, 1f)
                        smoothed = smoothed * 0.45f + normalized * 0.55f
                        level = smoothed
                    }
                    delay(32L)
                }
            } catch (_: Throwable) {
                level = 0f
            } finally {
                level = 0f
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }
        }
    }

    return level
}
