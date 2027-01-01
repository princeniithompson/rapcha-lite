package com.princeniithompson.rapcha.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.princeniithompson.rapcha.websocket.InterimPreviewMonitor
import com.princeniithompson.rapcha.websocket.TranscriptAcceptance
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight, privacy-safe rolling backup of the active dictation's uncommitted PCM audio.
 *
 * Audio is written to a temporary file inside [Context.getCacheDir] while recording and deleted
 * immediately when the session finishes or cancels. If the live WebSocket stalls or drops on
 * slow/broken internet, [exportForFallback] compresses the saved PCM into compact AAC/M4A
 * (~8x smaller than raw WAV) — falling back to WAV if MediaCodec is unavailable — so Rapcha
 * can transcribe it via non-live `gemini-3.5-transcribe`.
 */
class SessionAudioBackup(private val context: Context) {

    data class ExportedAudio(
        val bytes: ByteArray,
        val mimeType: String,
        val durationMs: Long,
        val pcmBytes: Long
    )

    companion object {
        private const val TAG = "SessionAudioBackup"
        private const val FILE_PREFIX = "rapcha_session_backup_"
        private const val SAMPLE_RATE_HZ = 16_000
        private const val CHANNEL_COUNT = 1
        private const val BITS_PER_SAMPLE = 16
        private const val BYTES_PER_MS = 32L
        /** 16 kbps mono 16 kHz AAC-LC halves fallback upload size with clear ASR speech quality. */
        private const val AAC_BITRATE_BPS = 16_000
        private const val AAC_FALLBACK_BITRATE_BPS = 32_000
        private const val CODEC_TIMEOUT_US = 10_000L
        /** Minimum 100 ms of PCM before attempting fallback upload. */
        private const val MIN_FALLBACK_PCM_BYTES = 3_200L
        /** Hard cap (~10 min of 16 kHz 16-bit mono PCM) so cache can never grow unbounded. */
        private const val MAX_BACKUP_PCM_BYTES = 16_000L * 2L * 600L
        private const val ORPHAN_MAX_AGE_MS = 30L * 60L * 1000L
        /** Minimum raw PCM RMS treated as active speech for end-of-talk cutoff timing. */
        internal const val SPEECH_ACTIVITY_RMS_FLOOR = 250.0

        /** Shorter than this can be a tap by mistake. */
        private const val TAP_MAX_MS = 1_200L

        /** Even a very short word is longer than this. */
        private const val TAP_MAX_SPEECH_MS = 150L

        /**
         * The user only tapped the ring and stopped again: a very short recording with almost nothing
         * that could be a voice. It must not become a failed talk.
         */
        internal fun isJustATap(totalMs: Long, speechMs: Long): Boolean =
            totalMs < TAP_MAX_MS && speechMs < TAP_MAX_SPEECH_MS
        private val fileSeq = AtomicLong(0L)

        /** Wraps raw 16 kHz / 16-bit / mono PCM in a standard 44-byte RIFF/WAVE container. */
        fun wrapPcmAsWav(pcm: ByteArray): ByteArray {
            val dataSize = pcm.size
            val totalSize = 36 + dataSize
            val byteRate = SAMPLE_RATE_HZ * CHANNEL_COUNT * (BITS_PER_SAMPLE / 8)
            val blockAlign = (CHANNEL_COUNT * (BITS_PER_SAMPLE / 8)).toShort()

            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(totalSize)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16) // PCM fmt chunk size
                putShort(1) // AudioFormat = 1 (PCM)
                putShort(CHANNEL_COUNT.toShort())
                putInt(SAMPLE_RATE_HZ)
                putInt(byteRate)
                putShort(blockAlign)
                putShort(BITS_PER_SAMPLE.toShort())
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(dataSize)
            }.array()

            val out = ByteArray(44 + dataSize)
            System.arraycopy(header, 0, out, 0, 44)
            System.arraycopy(pcm, 0, out, 44, dataSize)
            return out
        }

        /**
         * Encodes a raw 16 kHz / 16-bit / mono PCM file into a compact MPEG-4 AAC (.m4a) file
         * using Android's built-in MediaCodec + MediaMuxer (tries 16 kbps first, then 32 kbps).
         */
        fun encodePcmFileToM4a(
            pcmSource: File,
            m4aDest: File,
            isCancelled: () -> Boolean = { false }
        ): Boolean {
            if (isCancelled() || !pcmSource.exists() || pcmSource.length() <= 0L) return false
            return encodePcmToM4aStatic(pcmSource, m4aDest, AAC_BITRATE_BPS, isCancelled) ||
                (!isCancelled() && encodePcmToM4aStatic(pcmSource, m4aDest, AAC_FALLBACK_BITRATE_BPS, isCancelled))
        }

        internal fun encodePcmToM4aStatic(
            pcmSource: File,
            m4aDest: File,
            bitrateBps: Int,
            isCancelled: () -> Boolean = { false }
        ): Boolean {
            if (isCancelled()) return false
            var codec: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var muxerStarted = false
            var trackIndex = -1

            return try {
                if (m4aDest.exists()) {
                    runCatching { m4aDest.delete() }
                }
                val format = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC,
                    SAMPLE_RATE_HZ,
                    CHANNEL_COUNT
                ).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
                }

                codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()

                muxer = MediaMuxer(m4aDest.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                val bufferInfo = MediaCodec.BufferInfo()
                val readBuf = ByteArray(16_384)

                var inputDone = false
                var outputDone = false
                var totalBytesFed = 0L
                var noProgressSpins = 0

                FileInputStream(pcmSource).use { fis ->
                    while (!outputDone) {
                        if (isCancelled()) return false
                        var fedInput = false
                        if (!inputDone) {
                            val inIdx = codec.dequeueInputBuffer(0L)
                            if (inIdx >= 0) {
                                val inBuf = codec.getInputBuffer(inIdx)
                                if (inBuf != null) {
                                    inBuf.clear()
                                    val maxRead = minOf(readBuf.size, inBuf.remaining())
                                    val read = fis.read(readBuf, 0, maxRead)
                                    if (read <= 0) {
                                        val ptsUs = (totalBytesFed * 1_000_000L) / (SAMPLE_RATE_HZ * 2L)
                                        codec.queueInputBuffer(
                                            inIdx,
                                            0,
                                            0,
                                            ptsUs,
                                            MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                        )
                                        inputDone = true
                                    } else {
                                        inBuf.put(readBuf, 0, read)
                                        val ptsUs = (totalBytesFed * 1_000_000L) / (SAMPLE_RATE_HZ * 2L)
                                        codec.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                                        totalBytesFed += read
                                    }
                                    fedInput = true
                                }
                            }
                        }

                        var drainedOutput = false
                        while (!outputDone) {
                            val drainTimeoutUs = if (inputDone || (!fedInput && !drainedOutput)) {
                                CODEC_TIMEOUT_US
                            } else {
                                0L
                            }
                            val outIdx = codec.dequeueOutputBuffer(bufferInfo, drainTimeoutUs)
                            when {
                                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                    if (!muxerStarted) {
                                        trackIndex = muxer.addTrack(codec.outputFormat)
                                        muxer.start()
                                        muxerStarted = true
                                    }
                                    drainedOutput = true
                                }
                                outIdx >= 0 -> {
                                    val outBuf = codec.getOutputBuffer(outIdx)
                                    val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                                    if (!isConfig && bufferInfo.size > 0 && outBuf != null && muxerStarted) {
                                        outBuf.position(bufferInfo.offset)
                                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                        muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                                    }
                                    codec.releaseOutputBuffer(outIdx, false)
                                    drainedOutput = true
                                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                        outputDone = true
                                    }
                                }
                                else -> break
                            }
                        }

                        if (fedInput || drainedOutput) {
                            noProgressSpins = 0
                        } else {
                            noProgressSpins++
                            if (noProgressSpins > 200) {
                                break
                            }
                        }
                    }
                }
                muxerStarted
            } catch (t: Throwable) {
                Log.d(TAG, "encodePcmToM4a failed: ${t.javaClass.simpleName}: ${t.message}")
                false
            } finally {
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                if (muxerStarted) {
                    runCatching { muxer?.stop() }
                }
                runCatching { muxer?.release() }
            }
        }
    }

    private val lock = Any()
    private val speechGain = SpeechGain()
    private var pcmFile: File? = null
    private var outputStream: FileOutputStream? = null

    @Volatile var bytesWritten: Long = 0L
        private set

    private var rmsSum: Double = 0.0
    private var rmsMaxValue: Double = 0.0
    private var boostedRmsSum: Double = 0.0
    private var boostedRmsMaxValue: Double = 0.0
    private var rmsSamples: Int = 0
    private var lastSpeechByteOffset: Long = -1L
    private var speechBytes: Long = 0L

    /**
     * Aligned with [TranscriptAcceptance.isNearSilent] so near-silent audio intentionally dropped
     * by Live never triggers a wasted non-live batch fallback call. Evaluated on raw unboosted PCM.
     */
    val hasSpeech: Boolean
        get() = synchronized(lock) {
            rmsSamples > 0 && !TranscriptAcceptance.isNoSpeechAudio(
                rmsMean = rmsSum / rmsSamples,
                rmsMax = rmsMaxValue,
                samples = rmsSamples
            )
        }

    val rmsMean: Double
        get() = synchronized(lock) { if (rmsSamples == 0) 0.0 else rmsSum / rmsSamples }

    val rmsMax: Double
        get() = synchronized(lock) { if (rmsSamples == 0) 0.0 else rmsMaxValue }

    val boostedRmsMean: Double
        get() = synchronized(lock) { if (rmsSamples == 0) 0.0 else boostedRmsSum / rmsSamples }

    val boostedRmsMax: Double
        get() = synchronized(lock) { if (rmsSamples == 0) 0.0 else boostedRmsMaxValue }

    /** Position in ms where speech was last heard in this talk, or -1 if no speech crossed threshold. */
    val lastSpeechMs: Long
        get() = synchronized(lock) {
            if (lastSpeechByteOffset < 0L) -1L else lastSpeechByteOffset / BYTES_PER_MS
        }

    /** How long something was as loud as a voice. */
    val speechMs: Long
        get() = synchronized(lock) { speechBytes / BYTES_PER_MS }

    /** See [Companion.isJustATap]. */
    val isJustATap: Boolean
        get() = synchronized(lock) { isJustATap(bytesWritten / BYTES_PER_MS, speechBytes / BYTES_PER_MS) }

    /** Total recorded PCM duration in ms. */
    val totalDurationMs: Long
        get() = bytesWritten / BYTES_PER_MS

    fun startNewSession() {
        synchronized(lock) {
            speechGain.reset()
            closeAndDeleteLocked()
            sweepOrphanedFiles()
            openFreshFileLocked()
        }
    }

    /**
     * Called when an earlier long-dictation piece has already been cleanly committed over
     * the live WebSocket so any later fallback only uploads the uncommitted trailing audio.
     */
    fun resetForCommittedPiece() {
        synchronized(lock) {
            closeAndDeleteLocked()
            openFreshFileLocked()
        }
    }

    fun append(pcmChunk: ByteArray) {
        if (pcmChunk.isEmpty()) return
        val rawRms = InterimPreviewMonitor.pcm16leRms(pcmChunk)
        synchronized(lock) {
            if (bytesWritten + pcmChunk.size > MAX_BACKUP_PCM_BYTES) return
            val stream = outputStream ?: return
            try {
                // Apply the exact same SpeechGain boost as Live to the backup copy written to disk
                // (feeds both speculative pre-encode and direct AAC/WAV batch fallback) without
                // mutating the raw caller buffer used for Glow metering and raw RMS diagnostics.
                val boostedChunk = speechGain.process(pcmChunk, adapt = true)
                val boostedRms = if (boostedChunk === pcmChunk) {
                    rawRms
                } else {
                    InterimPreviewMonitor.pcm16leRms(boostedChunk)
                }
                stream.write(boostedChunk)
                bytesWritten += boostedChunk.size
                if (rawRms >= SPEECH_ACTIVITY_RMS_FLOOR) {
                    lastSpeechByteOffset = bytesWritten
                    speechBytes += pcmChunk.size
                }
                rmsSum += rawRms
                if (rawRms > rmsMaxValue) rmsMaxValue = rawRms
                boostedRmsSum += boostedRms
                if (boostedRms > boostedRmsMaxValue) boostedRmsMaxValue = boostedRms
                rmsSamples += 1
            } catch (e: Throwable) {
                Log.w(TAG, "Failed writing session backup chunk: ${e.message}")
            }
        }
    }

    /**
     * Flushes the recorded PCM and returns a compact M4A/AAC payload (or WAV fallback) ready
     * for single-POST transcription with `gemini-3.5-transcribe`.
     *
     * Supports cooperative cancellation via [isCancelled] so speculative background encoding
     * started on Done aborts cleanly and deletes its temp M4A if Live settles first.
     */
    fun exportForFallback(isCancelled: () -> Boolean = { false }): ExportedAudio? {
        if (isCancelled()) return null
        val snapshotFile: File
        val capturedBytes: Long
        val heardSpeech: Boolean
        synchronized(lock) {
            try {
                outputStream?.flush()
                outputStream?.close()
            } catch (_: Throwable) {
            }
            outputStream = null
            snapshotFile = pcmFile ?: return null
            capturedBytes = bytesWritten
            heardSpeech = rmsSamples > 0 && !TranscriptAcceptance.isNoSpeechAudio(
                rmsMean = rmsSum / rmsSamples,
                rmsMax = rmsMaxValue,
                samples = rmsSamples
            )
        }

        if (isCancelled() || !heardSpeech || capturedBytes < MIN_FALLBACK_PCM_BYTES || !snapshotFile.exists()) {
            return null
        }

        val durationMs = capturedBytes / BYTES_PER_MS
        val m4aFile = File(context.cacheDir, "${FILE_PREFIX}${fileSeq.incrementAndGet()}.m4a")
        try {
            val encoded = encodePcmToM4a(snapshotFile, m4aFile, AAC_BITRATE_BPS, isCancelled) ||
                (!isCancelled() && encodePcmToM4a(snapshotFile, m4aFile, AAC_FALLBACK_BITRATE_BPS, isCancelled))
            if (isCancelled()) return null
            if (encoded && m4aFile.exists() && m4aFile.length() > 128L) {
                val encodedBytes = m4aFile.readBytes()
                if (isCancelled()) return null
                if (encodedBytes.isNotEmpty() && encodedBytes.size < capturedBytes) {
                    Log.i(
                        TAG,
                        "Compressed fallback audio: ${capturedBytes / 1024}KB PCM -> ${encodedBytes.size / 1024}KB M4A (${durationMs}ms)"
                    )
                    return ExportedAudio(
                        bytes = encodedBytes,
                        mimeType = "audio/mp4",
                        durationMs = durationMs,
                        pcmBytes = capturedBytes
                    )
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "AAC encoding unavailable; falling back to WAV (${t.javaClass.simpleName}: ${t.message})")
        } finally {
            runCatching { if (m4aFile.exists()) m4aFile.delete() }
        }

        if (isCancelled() || !snapshotFile.exists()) return null

        return try {
            val rawPcm = snapshotFile.readBytes()
            if (isCancelled() || rawPcm.size < MIN_FALLBACK_PCM_BYTES) return null
            val wav = wrapPcmAsWav(rawPcm)
            Log.i(TAG, "Prepared WAV fallback audio: ${wav.size / 1024}KB (${durationMs}ms)")
            ExportedAudio(
                bytes = wav,
                mimeType = "audio/wav",
                durationMs = durationMs,
                pcmBytes = capturedBytes
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Failed reading fallback PCM file: ${t.message}")
            null
        }
    }

    /**
     * Flushes and closes the write stream while keeping the complete PCM file intact on disk
     * until the caller confirms the final transcript has been safely saved/injected.
     */
    fun sealWithoutDeleting() {
        synchronized(lock) {
            try {
                outputStream?.flush()
                outputStream?.close()
            } catch (_: Throwable) {
            }
            outputStream = null
        }
    }

    /**
     * Detaches the sealed PCM file from this session manager so starting a new session will NOT
     * delete it (used when final text could not be confirmed saved).
     */
    fun keepAndDetachFile(): File? {
        return synchronized(lock) {
            try {
                outputStream?.flush()
                outputStream?.close()
            } catch (_: Throwable) {
            }
            outputStream = null
            val existing = pcmFile
            pcmFile = null
            bytesWritten = 0L
            rmsSum = 0.0
            rmsMaxValue = 0.0
            boostedRmsSum = 0.0
            boostedRmsMaxValue = 0.0
            rmsSamples = 0
            lastSpeechByteOffset = -1L
            speechBytes = 0L
            if (existing != null && existing.exists()) existing else null
        }
    }

    fun hasBackupFileOnDisk(): Boolean = synchronized(lock) {
        pcmFile?.exists() == true && bytesWritten > 0L
    }

    /**
     * Reads a byte range `[startByteOffset, endByteOffset)` from the active complete PCM recording
     * on disk in chunk-sized pieces (default 1,600 bytes = 50ms at 16 kHz mono 16-bit PCM).
     *
     * Bytes written to this backup already passed through [SpeechGain], so callers replaying these
     * slices to Gemini Live should mark them `preBoosted = true` to avoid double-boosting.
     */
    fun readPcmSlice(
        startByteOffset: Long,
        endByteOffset: Long,
        chunkSizeBytes: Int = 1_600
    ): List<ByteArray> = synchronized(lock) {
        val file = pcmFile ?: return@synchronized emptyList()
        if (!file.exists() || bytesWritten <= 0L || chunkSizeBytes <= 0) {
            return@synchronized emptyList()
        }
        try {
            outputStream?.flush()
        } catch (_: Throwable) {
        }
        // Align to 2-byte PCM16 sample boundaries and clamp to written range.
        val clampedStart = (startByteOffset.coerceIn(0L, bytesWritten) and 1L.inv())
        val clampedEnd = (endByteOffset.coerceIn(clampedStart, bytesWritten) and 1L.inv())
        val totalToRead = clampedEnd - clampedStart
        if (totalToRead <= 0L) return@synchronized emptyList()

        val result = ArrayList<ByteArray>(((totalToRead + chunkSizeBytes - 1) / chunkSizeBytes).toInt().coerceAtLeast(1))
        try {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val fileLen = raf.length().coerceAtMost(clampedEnd)
                if (clampedStart >= fileLen) return@synchronized emptyList()
                raf.seek(clampedStart)
                var remaining = fileLen - clampedStart
                while (remaining > 0L) {
                    val toRead = minOf(chunkSizeBytes.toLong(), remaining).toInt()
                    val buf = ByteArray(toRead)
                    var readTotal = 0
                    while (readTotal < toRead) {
                        val n = raf.read(buf, readTotal, toRead - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }
                    if (readTotal <= 0) break
                    result.add(if (readTotal == toRead) buf else buf.copyOf(readTotal))
                    remaining -= readTotal.toLong()
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed reading PCM rollback slice [$clampedStart..$clampedEnd]: ${t.message}")
        }
        result
    }

    fun cleanup() {
        synchronized(lock) {
            closeAndDeleteLocked()
        }
    }

    private fun openFreshFileLocked() {
        bytesWritten = 0L
        rmsSum = 0.0
        rmsMaxValue = 0.0
        boostedRmsSum = 0.0
        boostedRmsMaxValue = 0.0
        rmsSamples = 0
        lastSpeechByteOffset = -1L
        speechBytes = 0L
        try {
            val dir = context.cacheDir
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "${FILE_PREFIX}${System.currentTimeMillis()}_${fileSeq.incrementAndGet()}.pcm")
            pcmFile = file
            outputStream = FileOutputStream(file)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not open session backup file: ${t.message}")
            pcmFile = null
            outputStream = null
        }
    }

    private fun closeAndDeleteLocked() {
        try {
            outputStream?.flush()
            outputStream?.close()
        } catch (_: Throwable) {
        }
        outputStream = null
        try {
            pcmFile?.let { if (it.exists()) it.delete() }
        } catch (_: Throwable) {
        }
        pcmFile = null
        bytesWritten = 0L
        rmsSum = 0.0
        rmsMaxValue = 0.0
        boostedRmsSum = 0.0
        boostedRmsMaxValue = 0.0
        rmsSamples = 0
        lastSpeechByteOffset = -1L
        speechBytes = 0L
    }

    private fun sweepOrphanedFiles() {
        try {
            val now = System.currentTimeMillis()
            context.cacheDir?.listFiles { file ->
                file.name.startsWith(FILE_PREFIX) && (now - file.lastModified() > ORPHAN_MAX_AGE_MS)
            }?.forEach { stale ->
                runCatching { stale.delete() }
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * Encodes raw 16 kHz / 16-bit / mono PCM into a standard MPEG-4 AAC (.m4a) file using
     * Android's built-in MediaCodec + MediaMuxer (zero external native libraries).
     */
    private fun encodePcmToM4a(
        pcmSource: File,
        m4aDest: File,
        bitrateBps: Int,
        isCancelled: () -> Boolean = { false }
    ): Boolean = encodePcmToM4aStatic(pcmSource, m4aDest, bitrateBps, isCancelled)
}
