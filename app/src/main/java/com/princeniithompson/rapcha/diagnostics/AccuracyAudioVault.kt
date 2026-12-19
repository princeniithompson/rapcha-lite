package com.princeniithompson.rapcha.diagnostics

import android.content.Context
import android.content.SharedPreferences
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.princeniithompson.rapcha.audio.SessionAudioBackup
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class AccuracyAudioClip(
    val sessionTimestampMs: Long,
    val fileName: String,
    val durationMs: Long,
    val sizeBytes: Long
)

data class AccuracyVaultSnapshot(
    val enabled: Boolean = true,
    val clipCount: Int = 0,
    val totalDurationMs: Long = 0L,
    val totalBytes: Long = 0L,
    val maxDurationMs: Long = AccuracyAudioVault.MAX_TOTAL_DURATION_MS,
    val maxBytes: Long = AccuracyAudioVault.MAX_TOTAL_BYTES,
    val usageFraction: Float = 0f,
    val isNearFull: Boolean = false,
    val nearFullAlertPending: Boolean = false,
    val evictedCount: Int = 0,
    val clips: List<AccuracyAudioClip> = emptyList()
)

data class CombinedClipRange(
    val sessionTimestampMs: Long,
    val talkIndex: Int,
    val startMs: Long,
    val endMs: Long
)

data class CombinedAudioExportResult(
    val audioFile: File,
    val totalDurationMs: Long,
    val clipRanges: List<CombinedClipRange>
)

/**
 * Private, rolling full-audio accuracy vault for Rapcha dictation testing.
 *
 * - Stores compact 16 kbps mono AAC (.m4a) recordings of complete talks inside app-private
 *   `filesDir/accuracy_audio_vault` with a `.nomedia` marker so Android Music/Gallery apps
 *   never index or display them.
 * - Rolling BIG cap: 3 hours OR 30 MB (whichever is hit first) — compact enough for low-end
 *   phones and directly compatible with Gemini Pro (3h) and Google AI Studio (9.5h).
 * - Raises an 80% full warning flag so the user can export before oldest clips are evicted.
 * - Joins all stored clips chronologically into ONE continuous `.m4a` file (`rapcha_audio_*.m4a`)
 *   with exact start/end timestamps per talk for the companion `rapcha_log_*.txt` report.
 */
object AccuracyAudioVault {
    private const val TAG = "AccuracyAudioVault"
    private const val PREFS_NAME = "rapcha_accuracy_vault_v1"
    private const val KEY_ENABLED = "accuracy_capture_enabled"
    private const val KEY_CLIPS = "clips_json"
    private const val KEY_EVICTED_COUNT = "evicted_count"
    private const val KEY_NEAR_FULL_ALERT_PENDING = "near_full_alert_pending"
    private const val KEY_NEAR_FULL_NOTIFIED = "near_full_notified"
    private const val VAULT_DIR_NAME = "accuracy_audio_vault"
    private const val SEPARATOR_FILE_NAME = "silence_separator_800ms.m4a"

    /** BIG rolling cap: 3 hours of speech or 30 MB, whichever is reached first. */
    const val MAX_TOTAL_DURATION_MS: Long = 3L * 60L * 60L * 1000L
    const val MAX_TOTAL_BYTES: Long = 30L * 1024L * 1024L
    const val WARNING_THRESHOLD_RATIO: Double = 0.80

    private const val SILENCE_GAP_MS: Int = 800
    private const val PCM_BYTES_PER_MS: Int = 32
    /** 1024 samples at 16 kHz = 64,000 us per AAC-LC frame. */
    private const val AAC_FRAME_DURATION_US: Long = 64_000L

    private val lock = Any()
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "rapcha-audio-vault-io").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY + 1
        }
    }

    private var prefs: SharedPreferences? = null
    private val clipsList = ArrayList<AccuracyAudioClip>()
    private var enabledFlag: Boolean = true
    private var evictedTotal: Int = 0
    private var nearFullAlertPendingFlag: Boolean = false
    private var nearFullNotifiedFlag: Boolean = false

    private val _snapshot = MutableStateFlow(AccuracyVaultSnapshot())
    val snapshot: StateFlow<AccuracyVaultSnapshot> = _snapshot.asStateFlow()

    fun init(context: Context) {
        runCatching {
            synchronized(lock) {
                if (prefs == null) {
                    val appCtx = context.applicationContext
                    prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    ensureVaultDir(appCtx)
                    loadLocked(appCtx)
                }
            }
        }
    }

    fun isEnabled(context: Context): Boolean {
        init(context)
        return synchronized(lock) { enabledFlag }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        init(context)
        val sp: SharedPreferences?
        synchronized(lock) {
            enabledFlag = enabled
            sp = prefs
            publishSnapshotLocked()
        }
        sp?.edit()?.putBoolean(KEY_ENABLED, enabled)?.apply()
    }

    fun dismissNearFullAlert(context: Context) {
        init(context)
        val sp: SharedPreferences?
        synchronized(lock) {
            nearFullAlertPendingFlag = false
            sp = prefs
            publishSnapshotLocked()
        }
        sp?.edit()?.putBoolean(KEY_NEAR_FULL_ALERT_PENDING, false)?.apply()
    }

    fun hasClipForSession(context: Context, sessionTimestampMs: Long): Boolean {
        if (sessionTimestampMs <= 0L) return false
        init(context)
        val appCtx = context.applicationContext
        return synchronized(lock) {
            val clip = clipsList.firstOrNull { it.sessionTimestampMs == sessionTimestampMs } ?: return@synchronized false
            File(vaultDir(appCtx), clip.fileName).exists()
        }
    }

    fun getClipFileForSession(context: Context, sessionTimestampMs: Long): File? {
        if (sessionTimestampMs <= 0L) return null
        init(context)
        val appCtx = context.applicationContext
        val clip = synchronized(lock) {
            clipsList.firstOrNull { it.sessionTimestampMs == sessionTimestampMs }
        } ?: return null
        val file = File(vaultDir(appCtx), clip.fileName)
        return if (file.exists() && file.length() > 0L) file else null
    }

    /**
     * Hands a finished talk's detached PCM file (and optional already-encoded M4A bytes) to the
     * background worker so encoding and cap eviction never touch UI or dictation audio threads.
     * The detached [pcmFile] is ALWAYS deleted once copied/encoded.
     */
    fun enqueueCaptureFromPcm(
        context: Context,
        sessionTimestampMs: Long,
        pcmFile: File?,
        durationMs: Long,
        alreadyEncodedM4aBytes: ByteArray? = null,
        onNearFullTriggered: (() -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        if (sessionTimestampMs <= 0L) {
            runCatching { pcmFile?.delete() }
            return
        }
        if (!isEnabled(appCtx)) {
            runCatching { pcmFile?.delete() }
            return
        }
        runCatching {
            worker.execute {
                var triggeredWarningNow = false
                try {
                    val dir = ensureVaultDir(appCtx)
                    val fileName = "clip_${sessionTimestampMs}.m4a"
                    val destFile = File(dir, fileName)
                    val savedOk = when {
                        alreadyEncodedM4aBytes != null && alreadyEncodedM4aBytes.size > 128 -> {
                            FileOutputStream(destFile).use { it.write(alreadyEncodedM4aBytes) }
                            true
                        }
                        pcmFile != null && pcmFile.exists() && pcmFile.length() > 0L -> {
                            SessionAudioBackup.encodePcmFileToM4a(pcmFile, destFile)
                        }
                        else -> false
                    }
                    if (!savedOk || !destFile.exists() || destFile.length() <= 128L) {
                        runCatching { if (destFile.exists()) destFile.delete() }
                        return@execute
                    }
                    val actualDurMs = durationMs.coerceAtLeast(
                        (pcmFile?.length() ?: 0L) / PCM_BYTES_PER_MS.toLong()
                    ).coerceAtLeast(500L)
                    val clip = AccuracyAudioClip(
                        sessionTimestampMs = sessionTimestampMs,
                        fileName = fileName,
                        durationMs = actualDurMs,
                        sizeBytes = destFile.length()
                    )
                    triggeredWarningNow = registerClipAndEnforceCap(appCtx, clip)
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed archiving session audio: ${t.message}")
                } finally {
                    runCatching { pcmFile?.delete() }
                }
                if (triggeredWarningNow) {
                    runCatching { onNearFullTriggered?.invoke() }
                }
            }
        }.onFailure {
            runCatching { pcmFile?.delete() }
        }
    }

    /**
     * Direct registration seam for JVM unit tests (registers an existing file in the vault
     * and applies the 3h / 30MB rolling eviction + 80% warning logic synchronously).
     */
    internal fun registerClipForTest(context: Context, clip: AccuracyAudioClip): Boolean {
        init(context)
        return registerClipAndEnforceCap(context.applicationContext, clip)
    }

    private fun registerClipAndEnforceCap(appCtx: Context, clip: AccuracyAudioClip): Boolean {
        val dir = ensureVaultDir(appCtx)
        val sp: SharedPreferences?
        val toDeleteFiles = ArrayList<File>()
        var newlyTriggeredWarning = false

        synchronized(lock) {
            if (prefs == null) {
                prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                loadLocked(appCtx)
            }
            clipsList.removeAll { it.sessionTimestampMs == clip.sessionTimestampMs }
            clipsList.add(clip)
            clipsList.sortBy { it.sessionTimestampMs }

            val eviction = evictOldestToFit(
                chronologicalClips = clipsList,
                maxDurationMs = MAX_TOTAL_DURATION_MS,
                maxBytes = MAX_TOTAL_BYTES
            )
            clipsList.clear()
            clipsList.addAll(eviction.kept)
            eviction.evicted.forEach { old ->
                toDeleteFiles.add(File(dir, old.fileName))
            }
            evictedTotal += eviction.evicted.size

            val ratio = computeUsageFraction(
                totalDurationMs = clipsList.sumOf { it.durationMs },
                totalBytes = clipsList.sumOf { it.sizeBytes },
                maxDurationMs = MAX_TOTAL_DURATION_MS,
                maxBytes = MAX_TOTAL_BYTES
            )
            val nearFullNow = ratio >= WARNING_THRESHOLD_RATIO
            if (nearFullNow && !nearFullNotifiedFlag) {
                nearFullNotifiedFlag = true
                nearFullAlertPendingFlag = true
                newlyTriggeredWarning = true
            } else if (!nearFullNow) {
                nearFullNotifiedFlag = false
                nearFullAlertPendingFlag = false
            }

            sp = prefs
            publishSnapshotLocked()
            sp?.let { persistLocked(it) }
        }

        toDeleteFiles.forEach { f -> runCatching { if (f.exists()) f.delete() } }
        return newlyTriggeredWarning
    }

    /**
     * Joins all stored vault clips in chronological order (oldest first = Talk #1 at 00:00)
     * into ONE continuous `.m4a` file at [destM4aFile], inserting a short 800ms silent pause
     * between consecutive talks, and returns the exact start/end timestamps of every talk.
     */
    fun exportCombinedAudio(
        context: Context,
        destM4aFile: File
    ): CombinedAudioExportResult? {
        init(context)
        val appCtx = context.applicationContext
        val dir = ensureVaultDir(appCtx)
        val orderedClips = synchronized(lock) {
            clipsList.sortedBy { it.sessionTimestampMs }
        }.filter { File(dir, it.fileName).let { f -> f.exists() && f.length() > 128L } }

        if (orderedClips.isEmpty()) return null

        val separatorFile = ensureSilenceSeparatorFile(appCtx, dir)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var muxTrackIndex = -1
        var targetSampleRate = -1
        var targetChannelCount = -1
        var currentOffsetUs = 0L
        var lastWrittenPtsUs = -1L
        val ranges = ArrayList<CombinedClipRange>(orderedClips.size)
        val sampleBuf = ByteBuffer.allocate(256 * 1024)
        val bufferInfo = MediaCodec.BufferInfo()

        fun appendM4aSamples(sourceFile: File): Boolean {
            var extractor: MediaExtractor? = null
            return try {
                extractor = MediaExtractor()
                extractor.setDataSource(sourceFile.absolutePath)
                var audioTrack = -1
                var format: MediaFormat? = null
                for (t in 0 until extractor.trackCount) {
                    val f = extractor.getTrackFormat(t)
                    val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        audioTrack = t
                        format = f
                        break
                    }
                }
                if (audioTrack < 0 || format == null) return false

                val sr = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else {
                    16_000
                }
                val ch = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else {
                    1
                }

                if (!muxerStarted) {
                    targetSampleRate = sr
                    targetChannelCount = ch
                    muxTrackIndex = muxer!!.addTrack(format)
                    muxer!!.start()
                    muxerStarted = true
                } else if (sr != targetSampleRate || ch != targetChannelCount) {
                    Log.w(TAG, "Skipping mismatched audio clip ${sourceFile.name}: sr=$sr ch=$ch")
                    return false
                }

                extractor.selectTrack(audioTrack)
                var firstSamplePtsUs = -1L
                var wroteAny = false
                while (true) {
                    sampleBuf.clear()
                    val sampleSize = extractor.readSampleData(sampleBuf, 0)
                    if (sampleSize < 0) break
                    val rawPtsUs = extractor.sampleTime.coerceAtLeast(0L)
                    if (firstSamplePtsUs < 0L) {
                        firstSamplePtsUs = rawPtsUs
                    }
                    val relPtsUs = (rawPtsUs - firstSamplePtsUs).coerceAtLeast(0L)
                    var outPtsUs = currentOffsetUs + relPtsUs
                    if (outPtsUs <= lastWrittenPtsUs) {
                        outPtsUs = lastWrittenPtsUs + AAC_FRAME_DURATION_US
                    }
                    bufferInfo.offset = 0
                    bufferInfo.size = sampleSize
                    bufferInfo.presentationTimeUs = outPtsUs
                    bufferInfo.flags = extractor.sampleFlags
                    sampleBuf.position(0)
                    sampleBuf.limit(sampleSize)
                    muxer!!.writeSampleData(muxTrackIndex, sampleBuf, bufferInfo)
                    lastWrittenPtsUs = outPtsUs
                    wroteAny = true
                    extractor.advance()
                }
                if (wroteAny) {
                    currentOffsetUs = lastWrittenPtsUs + AAC_FRAME_DURATION_US
                }
                wroteAny
            } catch (t: Throwable) {
                Log.w(TAG, "Could not mux clip ${sourceFile.name}: ${t.message}")
                false
            } finally {
                runCatching { extractor?.release() }
            }
        }

        return try {
            destM4aFile.parentFile?.mkdirs()
            if (destM4aFile.exists()) runCatching { destM4aFile.delete() }
            muxer = MediaMuxer(destM4aFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            orderedClips.forEachIndexed { idx, clip ->
                val clipFile = File(dir, clip.fileName)
                val startMs = currentOffsetUs / 1000L
                val wrote = appendM4aSamples(clipFile)
                if (wrote) {
                    val endMs = currentOffsetUs / 1000L
                    ranges.add(
                        CombinedClipRange(
                            sessionTimestampMs = clip.sessionTimestampMs,
                            talkIndex = ranges.size + 1,
                            startMs = startMs,
                            endMs = endMs
                        )
                    )
                    if (idx < orderedClips.lastIndex && separatorFile != null && separatorFile.exists()) {
                        appendM4aSamples(separatorFile)
                    }
                }
            }

            if (!muxerStarted || ranges.isEmpty()) {
                runCatching { if (destM4aFile.exists()) destM4aFile.delete() }
                null
            } else {
                CombinedAudioExportResult(
                    audioFile = destM4aFile,
                    totalDurationMs = currentOffsetUs / 1000L,
                    clipRanges = ranges
                )
            }
        } catch (t: Throwable) {
            Log.w(TAG, "exportCombinedAudio failed: ${t.message}")
            runCatching { if (destM4aFile.exists()) destM4aFile.delete() }
            null
        } finally {
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }

    /**
     * Generates deterministic estimated timestamp ranges from clip durations when no muxer pass
     * has run yet (used for text-only log export or JVM tests).
     */
    fun estimateCombinedRanges(context: Context): List<CombinedClipRange> {
        init(context)
        val ordered = synchronized(lock) { clipsList.sortedBy { it.sessionTimestampMs } }
        return computeEstimatedRanges(ordered, SILENCE_GAP_MS.toLong())
    }

    fun clearAll(context: Context) {
        val appCtx = context.applicationContext
        init(appCtx)
        val sp: SharedPreferences?
        synchronized(lock) {
            clipsList.clear()
            evictedTotal = 0
            nearFullAlertPendingFlag = false
            nearFullNotifiedFlag = false
            sp = prefs
            publishSnapshotLocked()
            sp?.let { persistLocked(it) }
        }
        runCatching {
            worker.execute {
                val dir = vaultDir(appCtx)
                dir.listFiles()?.forEach { f ->
                    if (f.name != ".nomedia" && f.name != SEPARATOR_FILE_NAME) {
                        runCatching { f.delete() }
                    }
                }
            }
        }
    }

    internal fun flushWorkerForTest(timeoutMs: Long = 3_000L) {
        val latch = CountDownLatch(1)
        runCatching {
            worker.execute { latch.countDown() }
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        }
    }

    fun suggestedCombinedAudioFileName(nowMs: Long = System.currentTimeMillis()): String {
        val fileTs = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMs))
        return "rapcha_audio_$fileTs.m4a"
    }

    private fun ensureVaultDir(appCtx: Context): File {
        val dir = vaultDir(appCtx)
        if (!dir.exists()) dir.mkdirs()
        val nomedia = File(dir, ".nomedia")
        if (!nomedia.exists()) {
            runCatching { nomedia.createNewFile() }
        }
        return dir
    }

    private fun vaultDir(appCtx: Context): File = File(appCtx.filesDir, VAULT_DIR_NAME)

    private fun ensureSilenceSeparatorFile(appCtx: Context, dir: File): File? {
        val sepFile = File(dir, SEPARATOR_FILE_NAME)
        if (sepFile.exists() && sepFile.length() > 128L) return sepFile
        val tempPcm = File(appCtx.cacheDir, "rapcha_silence_sep_tmp.pcm")
        return try {
            val silentBytes = ByteArray(SILENCE_GAP_MS * PCM_BYTES_PER_MS)
            FileOutputStream(tempPcm).use { it.write(silentBytes) }
            val ok = SessionAudioBackup.encodePcmFileToM4a(tempPcm, sepFile)
            if (ok && sepFile.exists() && sepFile.length() > 128L) sepFile else null
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { if (tempPcm.exists()) tempPcm.delete() }
        }
    }

    private fun loadLocked(appCtx: Context) {
        val sp = prefs ?: return
        val dir = vaultDir(appCtx)
        enabledFlag = runCatching { sp.getBoolean(KEY_ENABLED, true) }.getOrDefault(true)
        evictedTotal = runCatching { sp.getInt(KEY_EVICTED_COUNT, 0) }.getOrDefault(0).coerceAtLeast(0)
        nearFullAlertPendingFlag = runCatching { sp.getBoolean(KEY_NEAR_FULL_ALERT_PENDING, false) }.getOrDefault(false)
        nearFullNotifiedFlag = runCatching { sp.getBoolean(KEY_NEAR_FULL_NOTIFIED, false) }.getOrDefault(false)

        clipsList.clear()
        val raw = runCatching { sp.getString(KEY_CLIPS, null) }.getOrNull()
        if (!raw.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val ts = o.optLong("ts", 0L)
                    val fileName = o.optString("file", "")
                    val durMs = o.optLong("durMs", 0L).coerceAtLeast(0L)
                    if (ts > 0L && fileName.isNotBlank()) {
                        val f = File(dir, fileName)
                        if (f.exists() && f.length() > 0L) {
                            clipsList.add(
                                AccuracyAudioClip(
                                    sessionTimestampMs = ts,
                                    fileName = fileName,
                                    durationMs = durMs,
                                    sizeBytes = f.length()
                                )
                            )
                        }
                    }
                }
            }
        }
        clipsList.sortBy { it.sessionTimestampMs }
        publishSnapshotLocked()
    }

    private fun persistLocked(sp: SharedPreferences) {
        val arr = JSONArray()
        clipsList.forEach { c ->
            arr.put(
                JSONObject().apply {
                    put("ts", c.sessionTimestampMs)
                    put("file", c.fileName)
                    put("durMs", c.durationMs)
                    put("bytes", c.sizeBytes)
                }
            )
        }
        sp.edit()
            .putBoolean(KEY_ENABLED, enabledFlag)
            .putString(KEY_CLIPS, arr.toString())
            .putInt(KEY_EVICTED_COUNT, evictedTotal)
            .putBoolean(KEY_NEAR_FULL_ALERT_PENDING, nearFullAlertPendingFlag)
            .putBoolean(KEY_NEAR_FULL_NOTIFIED, nearFullNotifiedFlag)
            .apply()
    }

    private fun publishSnapshotLocked() {
        val totalDur = clipsList.sumOf { it.durationMs }
        val totalBytes = clipsList.sumOf { it.sizeBytes }
        val ratio = computeUsageFraction(totalDur, totalBytes, MAX_TOTAL_DURATION_MS, MAX_TOTAL_BYTES)
        _snapshot.value = AccuracyVaultSnapshot(
            enabled = enabledFlag,
            clipCount = clipsList.size,
            totalDurationMs = totalDur,
            totalBytes = totalBytes,
            maxDurationMs = MAX_TOTAL_DURATION_MS,
            maxBytes = MAX_TOTAL_BYTES,
            usageFraction = ratio.toFloat().coerceIn(0f, 1f),
            isNearFull = ratio >= WARNING_THRESHOLD_RATIO,
            nearFullAlertPending = nearFullAlertPendingFlag,
            evictedCount = evictedTotal,
            clips = clipsList.toList()
        )
    }

    internal data class EvictionResult(
        val kept: List<AccuracyAudioClip>,
        val evicted: List<AccuracyAudioClip>
    )

    internal fun evictOldestToFit(
        chronologicalClips: List<AccuracyAudioClip>,
        maxDurationMs: Long = MAX_TOTAL_DURATION_MS,
        maxBytes: Long = MAX_TOTAL_BYTES
    ): EvictionResult {
        val kept = chronologicalClips.sortedBy { it.sessionTimestampMs }.toMutableList()
        val evicted = ArrayList<AccuracyAudioClip>()
        while (kept.size > 1) {
            val totalDur = kept.sumOf { it.durationMs }
            val totalBytes = kept.sumOf { it.sizeBytes }
            if (totalDur <= maxDurationMs && totalBytes <= maxBytes) break
            evicted.add(kept.removeAt(0))
        }
        return EvictionResult(kept = kept, evicted = evicted)
    }

    internal fun computeUsageFraction(
        totalDurationMs: Long,
        totalBytes: Long,
        maxDurationMs: Long = MAX_TOTAL_DURATION_MS,
        maxBytes: Long = MAX_TOTAL_BYTES
    ): Double {
        val durRatio = if (maxDurationMs > 0L) totalDurationMs.toDouble() / maxDurationMs.toDouble() else 0.0
        val byteRatio = if (maxBytes > 0L) totalBytes.toDouble() / maxBytes.toDouble() else 0.0
        return maxOf(durRatio, byteRatio).coerceIn(0.0, 1.0)
    }

    internal fun computeEstimatedRanges(
        chronologicalClips: List<AccuracyAudioClip>,
        gapMs: Long = SILENCE_GAP_MS.toLong()
    ): List<CombinedClipRange> {
        val ordered = chronologicalClips.sortedBy { it.sessionTimestampMs }
        var cursorMs = 0L
        return ordered.mapIndexed { idx, clip ->
            val start = cursorMs
            val end = start + clip.durationMs.coerceAtLeast(0L)
            cursorMs = end + if (idx < ordered.lastIndex) gapMs else 0L
            CombinedClipRange(
                sessionTimestampMs = clip.sessionTimestampMs,
                talkIndex = idx + 1,
                startMs = start,
                endMs = end
            )
        }
    }

    fun formatTimestampMs(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    fun formatAudioRange(startMs: Long, endMs: Long): String =
        "${formatTimestampMs(startMs)} - ${formatTimestampMs(endMs)}"

    fun formatDurationShort(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return when {
            hours > 0L -> "${hours}h ${mins}m"
            mins > 0L -> "${mins}m ${secs}s"
            else -> "${secs}s"
        }
    }

    fun formatSizeMb(bytes: Long): String {
        val mb = bytes.coerceAtLeast(0L) / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f MB", mb)
    }
}
