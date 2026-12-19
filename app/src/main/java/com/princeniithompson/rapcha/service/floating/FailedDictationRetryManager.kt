package com.princeniithompson.rapcha.service.floating

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import com.princeniithompson.rapcha.audio.SessionAudioBackup
import com.princeniithompson.rapcha.core.ApiConfig
import com.princeniithompson.rapcha.data.CustomVocabularyRepository
import com.princeniithompson.rapcha.data.DictationStats
import com.princeniithompson.rapcha.data.RecentDictations
import com.princeniithompson.rapcha.diagnostics.DeviceDiagnosticsCollector
import com.princeniithompson.rapcha.diagnostics.DictationFallbackReason
import com.princeniithompson.rapcha.diagnostics.DictationSessionOutcome
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryEvent
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository
import com.princeniithompson.rapcha.diagnostics.RetryTelemetryEvent
import com.princeniithompson.rapcha.service.FloatingBubbleService
import com.princeniithompson.rapcha.websocket.GeminiBatchTranscribeClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Persists audio from a failed dictation (e.g. no internet or socket not ready) until the user
 * retries it through the offline transcription module (`gemini-3.5-transcribe`).
 *
 * Guarantees:
 * - Only failed dictations are saved; successful, silent, or cancelled sessions are never stored.
 * - Retrying with no internet shows "No internet", keeps the audio on disk, and uses zero quota.
 * - Retrying with internet sends audio to the offline module, saves the text to history and
 *   clipboard, deletes the saved audio, and clears the Retry pill, notification, and Home card.
 */
object FailedDictationRetryManager {
    private const val TAG = "FailedDictationRetry"
    private const val PREFS_NAME = "rapcha_failed_dictation_retry_v1"
    private const val RETRY_DIR_NAME = "failed_dictation_retry"

    private const val KEY_ID = "id"
    private const val KEY_FILE_PATH = "file_path"
    private const val KEY_MIME_TYPE = "mime_type"
    private const val KEY_AUDIO_BYTES = "audio_bytes"
    private const val KEY_AUDIO_SEC = "audio_sec"
    private const val KEY_SMART_MODE = "smart_mode"
    private const val KEY_ENCODE_MS = "encode_ms"
    private const val KEY_WAIT_MS = "wait_ms"
    private const val KEY_RMS_MEAN = "rms_mean"
    private const val KEY_RMS_MAX = "rms_max"
    private const val KEY_BOOST_RMS_MEAN = "boost_rms_mean"
    private const val KEY_BOOST_RMS_MAX = "boost_rms_max"
    private const val KEY_AUDIO_SOURCE = "audio_source"
    private const val KEY_CREATED_AT_MS = "created_at_ms"

    data class PendingRetryDictation(
        val id: String,
        val filePath: String,
        val mimeType: String,
        val audioBytes: Int,
        val audioSec: Int,
        val smartMode: Boolean,
        val encodeMs: Long,
        val waitMs: Long,
        val rawRmsMean: Int,
        val rawRmsMax: Int,
        val boostedRmsMean: Int,
        val boostedRmsMax: Int,
        val audioSource: String,
        val createdAtMs: Long
    )

    sealed class RetryResult {
        data object NoPending : RetryResult()
        data object AlreadyRunning : RetryResult()
        data object NoInternet : RetryResult()
        data object MissingApiKey : RetryResult()
        data class Success(val text: String) : RetryResult()
        data class Failed(val httpCode: Int) : RetryResult()
    }

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val retryInFlight = AtomicBoolean(false)
    private var prefs: SharedPreferences? = null

    private val _pendingRetry = MutableStateFlow<PendingRetryDictation?>(null)
    val pendingRetry: StateFlow<PendingRetryDictation?> = _pendingRetry.asStateFlow()

    private val _isRetrying = MutableStateFlow(false)
    val isRetrying: StateFlow<Boolean> = _isRetrying.asStateFlow()

    /** Test seam for deterministic offline/online checks in unit tests. */
    internal var networkAvailabilityProvider: ((Context) -> Boolean)? = null

    /** Test seam for deterministic API key resolution in unit tests. */
    internal var apiKeyProvider: ((Context) -> String)? = null

    fun init(context: Context) {
        val appContext = context.applicationContext
        synchronized(lock) {
            if (prefs == null) {
                prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            loadLocked()
        }
    }

    /**
     * Saves the gain-boosted encoded audio from a failed dictation to private app storage and
     * exposes it reactively to the Retry pill, notification, and Home Retry card.
     */
    fun saveFailedAudio(
        context: Context,
        exported: SessionAudioBackup.ExportedAudio,
        audioSec: Int,
        smartMode: Boolean,
        encodeMs: Long,
        waitMs: Long,
        rawRmsMean: Int,
        rawRmsMax: Int,
        boostedRmsMean: Int,
        boostedRmsMax: Int,
        audioSource: String
    ): PendingRetryDictation? {
        if (exported.bytes.isEmpty()) return null
        val appContext = context.applicationContext
        val dir = File(appContext.filesDir, RETRY_DIR_NAME).apply { mkdirs() }
        val id = UUID.randomUUID().toString()
        val ext = if (exported.mimeType == "audio/mp4") "m4a" else "wav"
        val targetFile = File(dir, "retry_$id.$ext")

        return try {
            targetFile.writeBytes(exported.bytes)
            val entry = PendingRetryDictation(
                id = id,
                filePath = targetFile.absolutePath,
                mimeType = exported.mimeType,
                audioBytes = exported.bytes.size,
                audioSec = audioSec.coerceAtLeast(1),
                smartMode = smartMode,
                encodeMs = encodeMs.coerceAtLeast(0L),
                waitMs = waitMs.coerceAtLeast(0L),
                rawRmsMean = rawRmsMean,
                rawRmsMax = rawRmsMax,
                boostedRmsMean = boostedRmsMean,
                boostedRmsMax = boostedRmsMax,
                audioSource = audioSource.ifBlank { "MIC" },
                createdAtMs = System.currentTimeMillis()
            )
            synchronized(lock) {
                if (prefs == null) {
                    prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                }
                // Remove any older pending audio file so disk usage stays bounded to one clip.
                _pendingRetry.value?.filePath?.let { oldPath ->
                    if (oldPath != targetFile.absolutePath) {
                        runCatching { File(oldPath).delete() }
                    }
                }
                dir.listFiles()?.forEach { file ->
                    if (file.absolutePath != targetFile.absolutePath) {
                        runCatching { file.delete() }
                    }
                }
                persistLocked(entry)
                _pendingRetry.value = entry
            }
            FloatingNotificationManager.cancelDictationRetryNotification(appContext)
            Log.i(
                TAG,
                "Saved failed dictation audio for retry (id=${id.take(8)}, bytes=${exported.bytes.size}, mime=${exported.mimeType}, sec=$audioSec)"
            )
            entry
        } catch (t: Throwable) {
            Log.e(TAG, "Failed saving failed dictation audio for retry", t)
            runCatching { targetFile.delete() }
            null
        }
    }

    /**
     * Retries the saved failed dictation via the offline batch module.
     * - No internet: shows "No internet", keeps audio, uses zero quota.
     * - Internet available: uploads to `gemini-3.5-transcribe`, saves transcript to history and
     *   clipboard, deletes the saved audio, and clears pill, notification, and Home card.
     */
    suspend fun retryPending(
        context: Context,
        triggerSource: String = "manual",
        showToast: Boolean = true
    ): RetryResult {
        val appContext = context.applicationContext
        init(appContext)
        val pending = _pendingRetry.value ?: return RetryResult.NoPending
        val audioFile = File(pending.filePath)
        if (!audioFile.exists() || audioFile.length() <= 0L) {
            clearPending(appContext)
            return RetryResult.NoPending
        }

        if (!retryInFlight.compareAndSet(false, true)) {
            return RetryResult.AlreadyRunning
        }

        return try {
            val retryStartedWallMs = System.currentTimeMillis()
            val retryStartedElapsed = SystemClock.elapsedRealtime()
            val startHealth = DeviceDiagnosticsCollector.captureThermalAndBattery(appContext)
            val netSnap = DeviceDiagnosticsCollector.captureNetwork(appContext)

            // Check connectivity BEFORE touching quota or making any network request.
            if (!isNetworkAvailable(appContext)) {
                val durMs = (SystemClock.elapsedRealtime() - retryStartedElapsed).coerceAtLeast(0L)
                DictationTelemetryRepository.recordRetryEvent(
                    context = appContext,
                    event = RetryTelemetryEvent(
                        timestampMs = retryStartedWallMs,
                        triggerSource = triggerSource,
                        durationMs = durMs,
                        outcome = "failed",
                        reason = "no_internet",
                        audioSec = pending.audioSec,
                        audioBytes = pending.audioBytes,
                        netTransport = netSnap.transport,
                        signalBars = netSnap.signalBars,
                        cellularGen = netSnap.cellularGen,
                        estUpKbps = netSnap.estUpKbps,
                        estDownKbps = netSnap.estDownKbps,
                        internetWorking = "no",
                        airplaneMode = netSnap.airplaneMode,
                        httpCode = 0
                    )
                )
                if (showToast) {
                    showShortToast(appContext, "No internet")
                }
                Log.i(TAG, "Retry skipped ($triggerSource): no internet; keeping audio, zero quota used")
                return RetryResult.NoInternet
            }

            _isRetrying.value = true

            val apiKey = (apiKeyProvider?.invoke(appContext) ?: ApiConfig.resolveApiKey(appContext)).trim()
            if (ApiConfig.isPlaceholder(apiKey)) {
                val durMs = (SystemClock.elapsedRealtime() - retryStartedElapsed).coerceAtLeast(0L)
                DictationTelemetryRepository.recordRetryEvent(
                    context = appContext,
                    event = RetryTelemetryEvent(
                        timestampMs = retryStartedWallMs,
                        triggerSource = triggerSource,
                        durationMs = durMs,
                        outcome = "failed",
                        reason = "missing_api_key",
                        audioSec = pending.audioSec,
                        audioBytes = pending.audioBytes,
                        netTransport = netSnap.transport,
                        signalBars = netSnap.signalBars,
                        cellularGen = netSnap.cellularGen,
                        estUpKbps = netSnap.estUpKbps,
                        estDownKbps = netSnap.estDownKbps,
                        internetWorking = netSnap.internetWorking,
                        airplaneMode = netSnap.airplaneMode,
                        httpCode = 0
                    )
                )
                if (showToast) {
                    showShortToast(appContext, "No key")
                }
                return RetryResult.MissingApiKey
            }

            val audioBytes = withContext(Dispatchers.IO) {
                runCatching { audioFile.readBytes() }.getOrNull()
            }
            if (audioBytes == null || audioBytes.isEmpty()) {
                clearPending(appContext)
                return RetryResult.NoPending
            }

            CustomVocabularyRepository.init(appContext)
            val topVocab = CustomVocabularyRepository.getTopVocabularyForGemini()

            val totalStartAt = SystemClock.elapsedRealtime()
            val uploadStartAt = SystemClock.elapsedRealtime()
            val batchResult = GeminiBatchTranscribeClient.transcribeDetailed(
                apiKey = apiKey,
                audioBytes = audioBytes,
                mimeType = pending.mimeType,
                smartMode = pending.smartMode,
                customVocabulary = topVocab
            )
            val callTotalMs = if (batchResult.totalCallMs > 0L) {
                batchResult.totalCallMs
            } else {
                (SystemClock.elapsedRealtime() - uploadStartAt).coerceAtLeast(1L)
            }
            val uploadMs = batchResult.uploadMs
            val serverWaitMs = batchResult.serverWaitMs
            val speedKBps = batchResult.uploadSpeedKBps
            val connectMs = batchResult.connectMs
            val totalMs = (SystemClock.elapsedRealtime() - totalStartAt).coerceAtLeast(callTotalMs)
            val endHealth = DeviceDiagnosticsCollector.captureThermalAndBattery(appContext)
            val rawText = batchResult.text?.trim().orEmpty()
            val retryWorked = rawText.isNotEmpty()
            val retryDurationMs = (SystemClock.elapsedRealtime() - retryStartedElapsed).coerceAtLeast(totalMs)
            val retryReason = when {
                retryWorked -> "ok"
                !isNetworkAvailable(appContext) -> "no_internet"
                batchResult.lastHttpCode > 0 -> "http_${batchResult.lastHttpCode}"
                else -> "network_error"
            }

            val svc = FloatingBubbleService.instance
            val bubbleAnimAfter = when {
                svc != null -> if (svc.isBubbleAnimationRunning()) "yes" else "no"
                com.princeniithompson.rapcha.ui.components.overlay.PixelGlowAnimationTracker.isRunning -> "yes"
                else -> DeviceDiagnosticsCollector.UNKNOWN
            }

            DictationTelemetryRepository.recordRetryEvent(
                context = appContext,
                event = RetryTelemetryEvent(
                    timestampMs = retryStartedWallMs,
                    triggerSource = triggerSource,
                    durationMs = retryDurationMs,
                    outcome = if (retryWorked) "worked" else "failed",
                    reason = retryReason,
                    audioSec = pending.audioSec,
                    audioBytes = audioBytes.size,
                    uploadedBytes = batchResult.uploadedBytes,
                    uploadMs = uploadMs,
                    serverWaitMs = serverWaitMs,
                    speedKBps = speedKBps,
                    connectMs = connectMs,
                    netTransport = netSnap.transport,
                    signalBars = netSnap.signalBars,
                    cellularGen = netSnap.cellularGen,
                    estUpKbps = netSnap.estUpKbps,
                    estDownKbps = netSnap.estDownKbps,
                    internetWorking = netSnap.internetWorking,
                    airplaneMode = netSnap.airplaneMode,
                    httpCode = batchResult.lastHttpCode
                )
            )

            DictationTelemetryRepository.recordSession(
                context = appContext,
                event = DictationTelemetryEvent(
                    timestampMs = System.currentTimeMillis(),
                    outcome = if (retryWorked) {
                        DictationSessionOutcome.BATCH_FALLBACK
                    } else {
                        DictationSessionOutcome.EMPTY_RESULT
                    },
                    reason = DictationFallbackReason.MANUAL_RETRY_OFFLINE,
                    audioSec = pending.audioSec,
                    smartMode = pending.smartMode,
                    tailMs = 0L,
                    liveMs = 0L,
                    liveTimeoutBudgetMs = 0L,
                    encodeMs = 0L,
                    batchMs = callTotalMs,
                    totalMs = totalMs,
                    hadPreview = false,
                    socketState = "retry",
                    wsReconnects = 0,
                    rmsMean = pending.rawRmsMean,
                    rmsMax = pending.rawRmsMax,
                    batchMime = pending.mimeType,
                    batchBytes = audioBytes.size,
                    batchHttpCode = batchResult.lastHttpCode,
                    batchAttempts = batchResult.attempts,
                    networkType = netSnap.transport,
                    postEndFrames = "retry:$triggerSource",
                    boostedRmsMean = pending.boostedRmsMean,
                    boostedRmsMax = pending.boostedRmsMax,
                    audioSource = pending.audioSource,
                    offlineSpeedKBps = speedKBps,
                    linkUpKbps = netSnap.estUpKbps ?: 0,
                    offlineUploadMs = uploadMs,
                    offlineServerWaitMs = serverWaitMs,
                    signalStrengthDbm = netSnap.signalStrengthDbm,
                    signalBars = netSnap.signalBars,
                    cellularGen = netSnap.cellularGen,
                    estUpKbps = netSnap.estUpKbps,
                    estDownKbps = netSnap.estDownKbps,
                    internetWorking = netSnap.internetWorking,
                    airplaneMode = netSnap.airplaneMode,
                    connectMs = connectMs,
                    batchUploadedBytes = batchResult.uploadedBytes,
                    thermalStart = startHealth.thermalStatus,
                    thermalEnd = endHealth.thermalStatus,
                    batteryTempStartC = startHealth.batteryTempC,
                    batteryTempEndC = endHealth.batteryTempC,
                    batteryPctEnd = endHealth.batteryPct,
                    chargingEnd = endHealth.charging,
                    afterEndMic = "no",
                    afterEndSocket = "no",
                    afterEndWakeLock = "no",
                    afterEndBubbleAnim = bubbleAnimAfter
                )
            )
            Log.i(
                TAG,
                "Offline retry ($triggerSource): waiting=0ms encode=0ms " +
                    "upload=${DeviceDiagnosticsCollector.formatMsOrUnknown(uploadMs)} " +
                    "server_wait=${DeviceDiagnosticsCollector.formatMsOrUnknown(serverWaitMs)} " +
                    "total=${totalMs}ms size=${DeviceDiagnosticsCollector.formatAudioSizeOrUnknown(audioBytes.size)} " +
                    "speed=${DeviceDiagnosticsCollector.formatSpeedKBpsOrUnknown(speedKBps)} " +
                    "net=${netSnap.transport} http=${batchResult.lastHttpCode}"
            )

            if (!retryWorked) {
                if (showToast) {
                    val msg = if (!isNetworkAvailable(appContext)) "No internet" else "Retry failed"
                    showShortToast(appContext, msg)
                }
                return RetryResult.Failed(batchResult.lastHttpCode)
            }

            val finalText = CustomVocabularyRepository.expandShortcutsInTranscript(rawText)

            // Save to history and stats.
            RecentDictations.load(appContext)
            RecentDictations.add(finalText)
            DictationStats.record(appContext, finalText, pending.audioSec)

            // Save to clipboard.
            copyToClipboard(appContext, finalText)

            // Delete saved audio and clear pill, notification, and Home card.
            clearPending(appContext)

            if (showToast) {
                showShortToast(appContext, "Copied")
            }
            RetryResult.Success(finalText)
        } finally {
            _isRetrying.value = false
            retryInFlight.set(false)
        }
    }

    /** Deletes any stored audio and clears the pill, notification, and Home card state. */
    fun clearPending(context: Context) {
        val appContext = context.applicationContext
        synchronized(lock) {
            if (prefs == null) {
                prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            _pendingRetry.value?.filePath?.let { runCatching { File(it).delete() } }
            val dir = File(appContext.filesDir, RETRY_DIR_NAME)
            if (dir.exists()) {
                dir.listFiles()?.forEach { runCatching { it.delete() } }
            }
            prefs?.edit()?.clear()?.apply()
            _pendingRetry.value = null
        }
        FloatingNotificationManager.cancelDictationRetryNotification(appContext)
        FloatingBubbleService.instance?.dismissDictationRetryPill()
    }

    fun isNetworkAvailable(context: Context): Boolean {
        networkAvailabilityProvider?.let { return it(context) }
        return try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(network) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.isConnected == true
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun currentNetworkTypeLabel(context: Context): String {
        return try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return "UNKNOWN"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = cm.activeNetwork ?: return "NONE"
                val caps = cm.getNetworkCapabilities(network) ?: return "NONE"
                when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> "OTHER"
                    else -> "NONE"
                }
            } else {
                @Suppress("DEPRECATION")
                val info = cm.activeNetworkInfo
                if (info == null || !info.isConnected) "NONE" else info.typeName.uppercase(Locale.US)
            }
        } catch (_: Throwable) {
            "UNKNOWN"
        }
    }

    fun currentLinkUpstreamKbps(context: Context): Int {
        return try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return 0
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return 0
            val network = cm.activeNetwork ?: return 0
            val caps = cm.getNetworkCapabilities(network) ?: return 0
            caps.linkUpstreamBandwidthKbps.coerceAtLeast(0)
        } catch (_: Throwable) {
            0
        }
    }

    fun computeSpeedKBps(audioBytes: Int, uploadMs: Long): Double {
        if (audioBytes <= 0 || uploadMs <= 0L) return -1.0
        return GeminiBatchTranscribeClient.computeUploadSpeedKBps(
            uploadedBytes = audioBytes.toLong(),
            uploadNanos = uploadMs * 1_000_000L
        )
    }

    fun formatAudioSize(bytes: Int): String {
        if (bytes <= 0) return "0B"
        return if (bytes >= 1024) {
            String.format(Locale.US, "%.1fKB", bytes / 1024.0)
        } else {
            "${bytes}B"
        }
    }

    private fun copyToClipboard(context: Context, text: String) {
        val copyAction: () -> Unit = {
            try {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("Rapcha Dictation", text))
            } catch (t: Throwable) {
                Log.w(TAG, "Failed copying retried dictation to clipboard", t)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            copyAction()
        } else {
            mainHandler.post(copyAction)
        }
    }

    private fun showShortToast(context: Context, message: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runCatching { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
        } else {
            mainHandler.post {
                runCatching { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun persistLocked(entry: PendingRetryDictation) {
        prefs?.edit()
            ?.putString(KEY_ID, entry.id)
            ?.putString(KEY_FILE_PATH, entry.filePath)
            ?.putString(KEY_MIME_TYPE, entry.mimeType)
            ?.putInt(KEY_AUDIO_BYTES, entry.audioBytes)
            ?.putInt(KEY_AUDIO_SEC, entry.audioSec)
            ?.putBoolean(KEY_SMART_MODE, entry.smartMode)
            ?.putLong(KEY_ENCODE_MS, entry.encodeMs)
            ?.putLong(KEY_WAIT_MS, entry.waitMs)
            ?.putInt(KEY_RMS_MEAN, entry.rawRmsMean)
            ?.putInt(KEY_RMS_MAX, entry.rawRmsMax)
            ?.putInt(KEY_BOOST_RMS_MEAN, entry.boostedRmsMean)
            ?.putInt(KEY_BOOST_RMS_MAX, entry.boostedRmsMax)
            ?.putString(KEY_AUDIO_SOURCE, entry.audioSource)
            ?.putLong(KEY_CREATED_AT_MS, entry.createdAtMs)
            ?.apply()
    }

    private fun loadLocked() {
        val sp = prefs ?: return
        val id = sp.getString(KEY_ID, null)
        val path = sp.getString(KEY_FILE_PATH, null)
        if (id.isNullOrBlank() || path.isNullOrBlank()) {
            _pendingRetry.value = null
            return
        }
        val file = File(path)
        if (!file.exists() || file.length() <= 0L) {
            sp.edit().clear().apply()
            _pendingRetry.value = null
            return
        }
        _pendingRetry.value = PendingRetryDictation(
            id = id,
            filePath = path,
            mimeType = sp.getString(KEY_MIME_TYPE, "audio/mp4") ?: "audio/mp4",
            audioBytes = sp.getInt(KEY_AUDIO_BYTES, file.length().toInt()),
            audioSec = sp.getInt(KEY_AUDIO_SEC, 1).coerceAtLeast(1),
            smartMode = sp.getBoolean(KEY_SMART_MODE, true),
            encodeMs = sp.getLong(KEY_ENCODE_MS, 0L),
            waitMs = sp.getLong(KEY_WAIT_MS, 0L),
            rawRmsMean = sp.getInt(KEY_RMS_MEAN, 0),
            rawRmsMax = sp.getInt(KEY_RMS_MAX, 0),
            boostedRmsMean = sp.getInt(KEY_BOOST_RMS_MEAN, 0),
            boostedRmsMax = sp.getInt(KEY_BOOST_RMS_MAX, 0),
            audioSource = sp.getString(KEY_AUDIO_SOURCE, "MIC") ?: "MIC",
            createdAtMs = sp.getLong(KEY_CREATED_AT_MS, 0L)
        )
    }

    internal fun resetForTest() {
        networkAvailabilityProvider = null
        apiKeyProvider = null
        retryInFlight.set(false)
        _isRetrying.value = false
        synchronized(lock) {
            _pendingRetry.value = null
            prefs = null
        }
    }
}
