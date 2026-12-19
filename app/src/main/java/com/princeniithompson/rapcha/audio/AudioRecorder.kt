package com.princeniithompson.rapcha.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

sealed class AudioRecorderState {
    object Idle : AudioRecorderState()
    object Starting : AudioRecorderState()
    object Recording : AudioRecorderState()
    object Stopping : AudioRecorderState()
    data class Error(val message: String) : AudioRecorderState()
}

/**
 * Microphone capture for Gemini Live.
 *
 * v25:
 * - 16 kHz, mono, 16-bit little-endian PCM (matches audio/pcm;rate=16000).
 * - AudioSource.MIC first (3 tries), then VOICE_RECOGNITION.
 * - Platform NoiseSuppressor / AcousticEchoCanceler / AutomaticGainControl are switched
 *   off for the session when the device exposes them, so quiet speech is not gated away.
 * - A dedicated thread at THREAD_PRIORITY_URGENT_AUDIO reads the mic (no shared IO pool),
 *   with about one second of AudioRecord buffer so a busy CPU does not overrun it.
 * - Clean 100 ms (3200 byte) packets go to [onChunkReady]. The bytes here are raw;
 *   any gain is applied later on the transmitted copy only.
 * - [stopAndJoin] can keep reading a short tail and then flushes the last partial
 *   packet, so the last word before Complete is not cut.
 */
/**
 * Hidden debug preference for A/B testing AudioSource.VOICE_RECOGNITION vs MIC.
 * Default stays false (MIC first).
 */
object AudioSourcePreference {
    private const val PREFS_NAME = "voxstream_settings"
    private const val KEY_FORCE_VOICE_RECOGNITION = "debug_force_voice_recognition"

    fun isForceVoiceRecognitionEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_FORCE_VOICE_RECOGNITION, false)

    fun setForceVoiceRecognitionEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_FORCE_VOICE_RECOGNITION, enabled)
            .apply()
    }
}

class AudioRecorder(
    private val onChunkReady: (ByteArray) -> Unit,
    private val onAmplitudeChanged: (Float) -> Unit,
    private val onError: (String) -> Unit,
    private val onSpeechBandDbChanged: (Float) -> Unit = {},
    private val forceVoiceRecognitionProvider: () -> Boolean = { false }
) {
    companion object {
        const val TAG = "AudioRecorder"
        const val SAMPLE_RATE = 16000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        /** 50 ms at 16 kHz 16-bit mono PCM (lower live preview & tail flush latency). */
        const val CHUNK_SIZE_BYTES = 1600
        /** 10 ms read slices (5 slices per 50 ms packet). */
        private const val SLICE_SIZE_BYTES = 320
        /** 20 ms speech-band meter sub-frame (320 samples = 50 Hz visual metering). */
        const val METER_FRAME_SAMPLES = 320
        const val SILENCE_DB = -96f
        /** About one second of AudioRecord buffer. */
        const val TARGET_BUFFER_BYTES = SAMPLE_RATE * 2
        private const val MIC_OPEN_ATTEMPTS = 3
        private const val MIC_RETRY_DELAY_MS = 150L
        /** Shortest partial packet worth sending at stop (10 ms). */
        private const val MIN_TAIL_BYTES = 320

        /** AudioRecord buffer size: at least 4x the minimum and about one second. */
        fun bufferSizeFor(minBufferSize: Int): Int =
            maxOf(minBufferSize * 4, TARGET_BUFFER_BYTES, CHUNK_SIZE_BYTES * 2)

        /** The partial packet left at stop, or null when it is too short to matter. */
        fun tailPacket(buffer: ByteArray, filled: Int): ByteArray? {
            val even = filled - (filled % 2)
            if (even < MIN_TAIL_BYTES) return null
            return buffer.copyOf(even)
        }
    }

    @Volatile
    private var activeSourceName: String = "MIC"

    /** Short diagnostic label for the AudioSource used in the current/last session ("MIC" or "VR"). */
    val activeSourceTag: String
        get() = if (activeSourceName == "VOICE_RECOGNITION") "VR" else "MIC"

    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var thread: Thread? = null
    @Volatile private var finished: CompletableDeferred<Unit>? = null
    private val isRecording = AtomicBoolean(false)
    private val captureGeneration = AtomicLong(0L)

    /** Elapsed-realtime deadline for a graceful stop; 0 means keep recording. */
    @Volatile private var drainDeadlineMs = 0L
    @Volatile private var hardStop = false

    private val effects = ArrayList<AudioEffect>()

    private val _state = MutableStateFlow<AudioRecorderState>(AudioRecorderState.Idle)
    val state: StateFlow<AudioRecorderState> = _state.asStateFlow()

    fun isFullyReleased(): Boolean = _state.value is AudioRecorderState.Idle && !isRecording.get()

    /** Read-only check for post-session leak diagnostics. */
    val isMicRunning: Boolean
        get() = !isFullyReleased() || audioRecord != null || (thread?.isAlive == true)

    fun start() {
        if (isRecording.getAndSet(true)) {
            Log.w(TAG, "Recording already in progress, restarting session cleanly")
            stop()
            isRecording.set(true)
        }
        val generation = captureGeneration.incrementAndGet()
        activeSourceName = if (forceVoiceRecognitionProvider()) "VOICE_RECOGNITION" else "MIC"
        _state.value = AudioRecorderState.Starting
        drainDeadlineMs = 0L
        hardStop = false
        val done = CompletableDeferred<Unit>()
        finished = done
        val t = Thread({ runCapture(done, generation) }, "rapcha-mic")
        t.isDaemon = true
        thread = t
        t.start()
    }

    private fun runCapture(done: CompletableDeferred<Unit>, generation: Long) {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        } catch (_: Throwable) {
        }
        var recorder: AudioRecord? = null
        try {
            val minBufferSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
            if (minBufferSize <= 0) {
                val err = "AudioRecord initialization error: Invalid minBufferSize ($minBufferSize)"
                if (captureGeneration.get() == generation && isRecording.get() && !hardStop) {
                    _state.value = AudioRecorderState.Error(err)
                    onError(err)
                }
                return
            }
            recorder = openStartedRecorder(bufferSizeFor(minBufferSize), generation)
            if (recorder == null) {
                if (captureGeneration.get() == generation && isRecording.get() && !hardStop) {
                    val err = "Microphone initialization failed"
                    _state.value = AudioRecorderState.Error(err)
                    onError(err)
                }
                return
            }
            if (captureGeneration.get() != generation || !isRecording.get() || hardStop) {
                return
            }
            audioRecord = recorder
            disablePlatformEffects(recorder.audioSessionId)
            _state.value = AudioRecorderState.Recording

            val chunkBuffer = ByteArray(CHUNK_SIZE_BYTES)
            val speechBandMeter = SpeechBandMeter(SAMPLE_RATE, METER_FRAME_SAMPLES)
            var filled = 0
            var consecutiveZeroReads = 0
            while (true) {
                if (hardStop || captureGeneration.get() != generation) break
                val deadline = drainDeadlineMs
                if (deadline > 0L && SystemClock.elapsedRealtime() >= deadline) break
                if (!isRecording.get() && deadline == 0L) break

                val toRead = minOf(SLICE_SIZE_BYTES, CHUNK_SIZE_BYTES - filled)
                val read = recorder.read(chunkBuffer, filled, toRead)
                if (read < 0) {
                    if (captureGeneration.get() == generation && isRecording.get() && !hardStop) {
                        val name = when (read) {
                            AudioRecord.ERROR_INVALID_OPERATION -> "ERROR_INVALID_OPERATION (-3)"
                            AudioRecord.ERROR_BAD_VALUE -> "ERROR_BAD_VALUE (-2)"
                            AudioRecord.ERROR_DEAD_OBJECT -> "ERROR_DEAD_OBJECT (-6)"
                            AudioRecord.ERROR -> "ERROR (-1)"
                            else -> "Code $read"
                        }
                        val err = "AudioRecord read failure: $name"
                        _state.value = AudioRecorderState.Error(err)
                        onError(err)
                    }
                    break
                }
                if (read == 0) {
                    consecutiveZeroReads++
                    if (consecutiveZeroReads >= 5) {
                        try { Thread.sleep(10L) } catch (_: InterruptedException) { break }
                    }
                    continue
                }
                consecutiveZeroReads = 0
                if (captureGeneration.get() == generation) {
                    val bandDb = speechBandMeter.processSlice(chunkBuffer, filled, read)
                    if (bandDb != null) {
                        onSpeechBandDbChanged(bandDb)
                    }
                }
                filled += read
                if (filled >= CHUNK_SIZE_BYTES) {
                    val packet = chunkBuffer.copyOf()
                    filled = 0
                    if (captureGeneration.get() == generation) {
                        onAmplitudeChanged(meterValue(packet))
                        onChunkReady(packet)
                    }
                }
            }
            // Graceful stop: the last partial packet still carries speech.
            if (!hardStop && captureGeneration.get() == generation) {
                tailPacket(chunkBuffer, filled)?.let { onChunkReady(it) }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Exception in capture thread: ${t.message}", t)
            if (captureGeneration.get() == generation && isRecording.get() && !hardStop) {
                val err = "Microphone error: ${t.message ?: t.javaClass.simpleName}"
                _state.value = AudioRecorderState.Error(err)
                onError(err)
            }
        } finally {
            releaseRecorderSafely(recorder, generation)
            done.complete(Unit)
        }
    }

    /**
     * Opens and starts an AudioRecord. Tries MIC up to [MIC_OPEN_ATTEMPTS] times (150 ms apart),
     * then VOICE_RECOGNITION once. MIC stays first: on budget phones VOICE_RECOGNITION is often
     * much quieter, and the near-silence gate in TranscriptAcceptance was calibrated on MIC.
     */
    @SuppressLint("MissingPermission")
    private fun openStartedRecorder(bufferSize: Int, generation: Long): AudioRecord? {
        val forceVr = forceVoiceRecognitionProvider()
        val plan = buildSourcePlan(forceVr)
        var lastProblem = "unknown"
        for ((index, attempt) in plan.withIndex()) {
            if (captureGeneration.get() != generation || !isRecording.get() || hardStop) return null
            if (index > 0) {
                try { Thread.sleep(MIC_RETRY_DELAY_MS) } catch (_: InterruptedException) { return null }
                if (captureGeneration.get() != generation || !isRecording.get() || hardStop) return null
            }
            var candidate: AudioRecord? = null
            try {
                candidate = AudioRecord(attempt.first, SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT, bufferSize)
                if (candidate.state != AudioRecord.STATE_INITIALIZED) {
                    lastProblem = "${attempt.second}:not_initialized"
                    candidate.release()
                    continue
                }
                candidate.startRecording()
                if (candidate.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    lastProblem = "${attempt.second}:start_refused(busy)"
                    try { candidate.stop() } catch (_: Throwable) {}
                    candidate.release()
                    continue
                }
                activeSourceName = attempt.second
                Log.i(TAG, "Opened AudioRecord with source=${attempt.second} (forceVR=$forceVr)")
                return candidate
            } catch (se: SecurityException) {
                lastProblem = "${attempt.second}:SecurityException"
                try { candidate?.release() } catch (_: Throwable) {}
                break
            } catch (t: Throwable) {
                lastProblem = "${attempt.second}:${t.javaClass.simpleName}"
                try { candidate?.release() } catch (_: Throwable) {}
            }
        }
        Log.e(TAG, "Microphone could not be opened: $lastProblem")
        return null
    }

    internal fun buildSourcePlan(forceVoiceRecognition: Boolean): List<Pair<Int, String>> {
        val plan = ArrayList<Pair<Int, String>>(MIC_OPEN_ATTEMPTS + 1)
        if (forceVoiceRecognition) {
            repeat(MIC_OPEN_ATTEMPTS) {
                plan.add(MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION")
            }
            plan.add(MediaRecorder.AudioSource.MIC to "MIC")
        } else {
            repeat(MIC_OPEN_ATTEMPTS) {
                plan.add(MediaRecorder.AudioSource.MIC to "MIC")
            }
            plan.add(MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION")
        }
        return plan
    }

    /**
     * Switches off platform pre-processing on this capture session when the device exposes it.
     * Creating the effect and setting enabled=false overrides an OEM default that applies
     * noise suppression or AGC to AudioSource.MIC.
     */
    private fun disablePlatformEffects(sessionId: Int) {
        releaseEffects()
        fun keepDisabled(effect: AudioEffect?) {
            if (effect == null) return
            try {
                effect.enabled = false
                effects.add(effect)
            } catch (_: Throwable) {
                try { effect.release() } catch (_: Throwable) {}
            }
        }
        try { if (NoiseSuppressor.isAvailable()) keepDisabled(NoiseSuppressor.create(sessionId)) } catch (_: Throwable) {}
        try { if (AcousticEchoCanceler.isAvailable()) keepDisabled(AcousticEchoCanceler.create(sessionId)) } catch (_: Throwable) {}
        try { if (AutomaticGainControl.isAvailable()) keepDisabled(AutomaticGainControl.create(sessionId)) } catch (_: Throwable) {}
    }

    private fun releaseEffects() {
        for (e in effects) {
            try { e.release() } catch (_: Throwable) {}
        }
        effects.clear()
    }

    /** Immediate stop (cancel / teardown). The partial packet is dropped. */
    fun stop() {
        if (!isRecording.getAndSet(false)) return
        hardStop = true
        _state.value = AudioRecorderState.Stopping
        try {
            audioRecord?.let {
                if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) it.stop()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping AudioRecord: ${e.message}")
        }
    }

    /**
     * Stops and waits for the capture thread to release the microphone.
     * With [tailMs] > 0 the thread keeps reading for that long first and then sends the
     * last partial packet, so the end of the final word is kept.
     */
    suspend fun stopAndJoin(tailMs: Long = 0L) {
        val done = finished
        val genAtStop = captureGeneration.get()
        if (tailMs > 0L && isRecording.get() && !hardStop) {
            drainDeadlineMs = SystemClock.elapsedRealtime() + tailMs
            isRecording.set(false)
            _state.value = AudioRecorderState.Stopping
        } else {
            stop()
        }
        try {
            done?.await()
        } catch (_: Throwable) {
        }
        if (captureGeneration.get() == genAtStop) {
            thread = null
            _state.value = AudioRecorderState.Idle
        }
    }

    private fun releaseRecorderSafely(recorder: AudioRecord?, generation: Long) {
        val isCurrentGen = captureGeneration.get() == generation
        if (isCurrentGen) {
            isRecording.set(false)
            releaseEffects()
        }
        try {
            recorder?.apply {
                if (recordingState == AudioRecord.RECORDSTATE_RECORDING) stop()
                release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing AudioRecord: ${e.message}")
        } finally {
            if (isCurrentGen) {
                audioRecord = null
                _state.value = AudioRecorderState.Idle
                onAmplitudeChanged(0f)
                onSpeechBandDbChanged(SILENCE_DB)
            }
        }
    }

    /** 0..1 level of a PCM16 LE packet, for the session's speech tracking. */
    private fun meterValue(pcm: ByteArray): Float {
        val samples = pcm.size / 2
        if (samples <= 0) return 0f
        var sum = 0.0
        var i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toDouble()
            sum += s * s
            i += 2
        }
        val rms = sqrt(sum / samples)
        val normalized = (rms / 3200.0).coerceIn(0.0, 1.0)
        return (sqrt(normalized).toFloat() * 1.25f).coerceIn(0f, 1f)
    }
}

/**
 * Zero-allocation 200 Hz – 4 kHz speech-band energy meter using cascaded 2nd-order
 * Butterworth high-pass (200 Hz) and low-pass (4 kHz) biquads over short 20 ms frames.
 * Rejects low-end handling rumble/AC hum (<200 Hz) and high-frequency hiss (>4 kHz).
 */
internal class SpeechBandMeter(
    sampleRateHz: Int = AudioRecorder.SAMPLE_RATE,
    private val frameSamples: Int = AudioRecorder.METER_FRAME_SAMPLES
) {
    private val hpf = BiquadSection.highPass(sampleRateHz.toDouble(), cutoffHz = 200.0)
    private val lpf = BiquadSection.lowPass(sampleRateHz.toDouble(), cutoffHz = 4000.0)

    private var sumSq: Double = 0.0
    private var maxPeak: Double = 0.0
    private var sampleCount: Int = 0

    fun reset() {
        hpf.reset()
        lpf.reset()
        sumSq = 0.0
        maxPeak = 0.0
        sampleCount = 0
    }

    /**
     * Feeds [lengthBytes] of little-endian 16-bit PCM starting at [offsetBytes] in [pcm].
     * Returns the latest speech-band dB in [-96..0] whenever a full [frameSamples] frame completes,
     * or `null` while accumulating toward the next frame.
     */
    fun processSlice(pcm: ByteArray, offsetBytes: Int, lengthBytes: Int): Float? {
        var latestDb: Float? = null
        val end = minOf(pcm.size, offsetBytes + lengthBytes)
        var i = offsetBytes
        while (i + 1 < end) {
            val raw = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toDouble()
            val band = lpf.process(hpf.process(raw))
            sumSq += band * band
            val a = abs(band)
            if (a > maxPeak) maxPeak = a
            sampleCount++
            if (sampleCount >= frameSamples) {
                val rmsNorm = sqrt(sumSq / sampleCount) / 32768.0
                val peakNorm = maxPeak / 32768.0
                val energy = maxOf(0.78 * rmsNorm + 0.22 * peakNorm, 1e-5)
                latestDb = (20.0 * log10(energy)).toFloat().coerceIn(AudioRecorder.SILENCE_DB, 0f)
                sumSq = 0.0
                maxPeak = 0.0
                sampleCount = 0
            }
            i += 2
        }
        return latestDb
    }

    private class BiquadSection(
        private val b0: Double,
        private val b1: Double,
        private val b2: Double,
        private val a1: Double,
        private val a2: Double
    ) {
        private var z1: Double = 0.0
        private var z2: Double = 0.0

        fun reset() {
            z1 = 0.0
            z2 = 0.0
        }

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }

        companion object {
            fun highPass(sampleRateHz: Double, cutoffHz: Double): BiquadSection {
                val w0 = 2.0 * PI * cutoffHz / sampleRateHz
                val cosW0 = cos(w0)
                val sinW0 = sin(w0)
                val alpha = sinW0 / sqrt(2.0)
                val invA0 = 1.0 / (1.0 + alpha)
                val b0 = ((1.0 + cosW0) * 0.5) * invA0
                val b1 = -(1.0 + cosW0) * invA0
                val b2 = b0
                val a1 = (-2.0 * cosW0) * invA0
                val a2 = (1.0 - alpha) * invA0
                return BiquadSection(b0, b1, b2, a1, a2)
            }

            fun lowPass(sampleRateHz: Double, cutoffHz: Double): BiquadSection {
                val w0 = 2.0 * PI * cutoffHz / sampleRateHz
                val cosW0 = cos(w0)
                val sinW0 = sin(w0)
                val alpha = sinW0 / sqrt(2.0)
                val invA0 = 1.0 / (1.0 + alpha)
                val b0 = ((1.0 - cosW0) * 0.5) * invA0
                val b1 = (1.0 - cosW0) * invA0
                val b2 = b0
                val a1 = (-2.0 * cosW0) * invA0
                val a2 = (1.0 - alpha) * invA0
                return BiquadSection(b0, b1, b2, a1, a2)
            }
        }
    }
}
