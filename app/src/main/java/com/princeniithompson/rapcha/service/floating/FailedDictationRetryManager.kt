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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the audio of failed dictations (no internet, weak signal, socket not ready) until the user
 * retries them through the offline transcription module (`gemini-3.5-transcribe`).
 *
 * Guarantees:
 * - Every failed talk is its own item. A new failed talk NEVER deletes an older one.
 * - Up to [MAX_TALKS] talks are kept, newest first. Only the 11th pushes out the oldest.
 * - Only failed dictations are saved; successful, silent, or cancelled sessions are never stored.
 * - Retrying with no internet keeps the audio on disk and uses zero quota.
 * - A retry that works saves the text to history, deletes only THAT talk's audio, and leaves the
 *   other talks alone. Texts are never joined together.
 */
object FailedDictationRetryManager {
    private const val TAG = "FailedDictationRetry"
    private const val PREFS_NAME = "rapcha_failed_dictation_retry_v1"
    private const val RETRY_DIR_NAME = "failed_dictation_retry"

    /** How many failed talks are kept. The next one pushes out the oldest. */
    const val MAX_TALKS = 10
    private const val MAX_TYPED_KEPT = 12

    /** All talks as one JSON list. */
    private const val KEY_TALKS = "talks_v2"
    private const val KEY_APP_PACKAGE = "app_package"

    // Old keys (one talk only). They are read once and then removed.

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
        val createdAtMs: Long,
        /** The app the user was typing in, for its picture in the list. Null when unknown. */
        val appPackage: String? = null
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

    private val _talks = MutableStateFlow<List<PendingRetryDictation>>(emptyList())

    /** Every failed talk that still waits, newest first. */
    val talks: StateFlow<List<PendingRetryDictation>> = _talks.asStateFlow()

    private val _pendingRetry = MutableStateFlow<PendingRetryDictation?>(null)

    /** The newest failed talk, or null. */
    val pendingRetry: StateFlow<PendingRetryDictation?> = _pendingRetry.asStateFlow()

    private val _retryingId = MutableStateFlow<String?>(null)

    /** Id of the talk that is being typed right now, or null. */
    val retryingId: StateFlow<String?> = _retryingId.asStateFlow()

    private val _isRetrying = MutableStateFlow(false)
    val isRetrying: StateFlow<Boolean> = _isRetrying.asStateFlow()

    private val _typed = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Talk id -> text, for talks that were just typed and may still be pasted. Memory only. */
    val typed: StateFlow<Map<String, String>> = _typed.asStateFlow()

    /** The app that was open when the current talk started. */
    @Volatile
    private var talkAppPackage: String? = null

    /** Test seam for deterministic offline/online checks in unit tests. */
    internal var networkAvailabilityProvider: ((Context) -> Boolean)? = null

    /** Test seam for deterministic API key resolution in unit tests. */
    internal var apiKeyProvider: ((Context) -> String)? = null

    fun init(context: Context) {
        synchronized(lock) { ensureLoadedLocked(context.applicationContext) }
    }

    /** Remembers which app is open when a talk starts, so a failed talk can show its picture. */
    fun noteTalkStarted(appPackage: String?) {
        talkAppPackage = appPackage?.takeIf { it.isNotBlank() }
    }

    fun talkById(id: String): PendingRetryDictation? = _talks.value.firstOrNull { it.id == id }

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
        // Load first: loading also cleans up sound files that belong to no talk, and the new file
        // must not be there yet when that happens.
        init(appContext)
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
                createdAtMs = System.currentTimeMillis(),
                appPackage = talkAppPackage
            )
            synchronized(lock) {
                ensureLoadedLocked(appContext)
                // The new talk goes on top. Older talks stay. Only what is over the limit goes away.
                val all = listOf(entry) + _talks.value
                all.drop(MAX_TALKS).forEach { old -> runCatching { File(old.filePath).delete() } }
                publishLocked(all.take(MAX_TALKS))
            }
            FloatingNotificationManager.cancelDictationRetryNotification(appContext)
            Log.i(
                TAG,
                "Saved failed dictation audio for retry (id=${id.take(8)}, bytes=${exported.bytes.size}, mime=${exported.mimeType}, sec=$audioSec, waiting=${_talks.value.size})"
            )
            FailedDictationAutoRetry.onTalkFailed(appContext, id)
            entry
        } catch (t: Throwable) {
            Log.e(TAG, "Failed saving failed dictation audio for retry", t)
            runCatching { targetFile.delete() }
            null
        }
    }

    /**
     * Retries ONE saved talk via the offline batch module.
     *
     * @param id the talk to retry. Null = the newest one.
     * @param copy also put the text on the clipboard. False for automatic retries and "Retry all",
     *   because the clipboard only holds the last text.
     */
    suspend fun retryPending(
        context: Context,
        triggerSource: String = "manual",
        showToast: Boolean = true,
        id: String? = null,
        copy: Boolean = true
    ): RetryResult {
        val appContext = context.applicationContext
        init(appContext)
        val pending = (if (id == null) _talks.value.firstOrNull() else talkById(id))
            ?: return RetryResult.NoPending
        val audioFile = File(pending.filePath)
        if (!audioFile.exists() || audioFile.length() <= 0L) {
            removeTalk(appContext, pending.id)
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
            _retryingId.value = pending.id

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
                removeTalk(appContext, pending.id)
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
                batchResult.errorName.isNotBlank() -> "network_error:${batchResult.errorName}"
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

            if (copy) copyToClipboard(appContext, finalText)

            // Show it as typed first, then take only THIS talk away. The other talks stay.
            rememberTyped(pending.id, finalText)
            removeTalk(appContext, pending.id)

            if (showToast && copy) {
                showShortToast(appContext, "Copied")
            }
            RetryResult.Success(finalText)
        } finally {
            _isRetrying.value = false
            _retryingId.value = null
            retryInFlight.set(false)
        }
    }

    /**
     * Google answered, and there are no words in this talk. Trying again would only cost one more of
     * the few offline uses of the day.
     */
    internal fun hasNoWords(result: RetryResult): Boolean =
        result is RetryResult.Failed && result.httpCode in 200..299

    /** Was it only a tap, a cough or a noise? Then the talk goes away by itself. */
    internal fun wasOnlyNoise(talk: PendingRetryDictation?, result: RetryResult): Boolean =
        talk != null && hasNoWords(result) &&
            talk.audioSec * 1_000L < FloatingDictationSessionManager.SHORT_TALK_MS

    /** Deletes one failed talk and its audio. The other talks stay. */
    fun removeTalk(context: Context, id: String) {
        val appContext = context.applicationContext
        synchronized(lock) {
            ensureLoadedLocked(appContext)
            val gone = _talks.value.firstOrNull { it.id == id } ?: return
            runCatching { File(gone.filePath).delete() }
            publishLocked(_talks.value.filterNot { it.id == id })
        }
        FloatingNotificationManager.refreshDictationRetryNotification(appContext, _talks.value)
    }

    /**
     * Takes one talk out of the list but keeps its sound, so the user can still undo.
     * If the app closes before [dropSound], the sound is cleaned up at the next start.
     */
    fun takeOut(context: Context, id: String): Boolean {
        val appContext = context.applicationContext
        synchronized(lock) {
            ensureLoadedLocked(appContext)
            if (_talks.value.none { it.id == id }) return false
            publishLocked(_talks.value.filterNot { it.id == id })
        }
        FloatingNotificationManager.refreshDictationRetryNotification(appContext, _talks.value)
        return true
    }

    /** Undo of [takeOut]: the talk goes back to its old place. */
    fun putBack(context: Context, talk: PendingRetryDictation) {
        val appContext = context.applicationContext
        synchronized(lock) {
            ensureLoadedLocked(appContext)
            if (_talks.value.any { it.id == talk.id } || !File(talk.filePath).exists()) return
            val all = (_talks.value + talk).sortedByDescending { it.createdAtMs }
            all.drop(MAX_TALKS).forEach { old -> runCatching { File(old.filePath).delete() } }
            publishLocked(all.take(MAX_TALKS))
        }
    }

    /** Deletes the sound of a talk that was taken out and is not coming back. */
    fun dropSound(talk: PendingRetryDictation) {
        synchronized(lock) {
            if (_talks.value.none { it.id == talk.id }) runCatching { File(talk.filePath).delete() }
        }
    }

    /** Call this after the text was pasted, or when its box is closed. */
    fun forgetTyped(id: String) {
        synchronized(lock) { _typed.value = _typed.value - id }
    }

    private fun rememberTyped(id: String, text: String) {
        synchronized(lock) {
            _typed.value = (_typed.value + (id to text)).entries
                .toList()
                .takeLast(MAX_TYPED_KEPT)
                .associate { it.key to it.value }
        }
    }

    /** Deletes ALL stored audio and clears the pill, notification, and Home card state. */
    fun clearPending(context: Context) {
        val appContext = context.applicationContext
        synchronized(lock) {
            if (prefs == null) {
                prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            val dir = File(appContext.filesDir, RETRY_DIR_NAME)
            if (dir.exists()) {
                dir.listFiles()?.forEach { runCatching { it.delete() } }
            }
            prefs?.edit()?.clear()?.apply()
            _talks.value = emptyList()
            _pendingRetry.value = null
            _typed.value = emptyMap()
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

    internal fun copyToClipboard(context: Context, text: String) {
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

    /** Saves the list and tells every screen about it. Call only while holding [lock]. */
    private fun publishLocked(list: List<PendingRetryDictation>) {
        val array = JSONArray()
        list.forEach { array.put(toJson(it)) }
        prefs?.edit()?.putString(KEY_TALKS, array.toString())?.apply()
        _talks.value = list
        _pendingRetry.value = list.firstOrNull()
    }

    private fun ensureLoadedLocked(appContext: Context) {
        if (prefs != null) return
        val sp = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        val saved = sp.getString(KEY_TALKS, null)
        val loaded = if (saved != null) {
            runCatching {
                val array = JSONArray(saved)
                (0 until array.length()).mapNotNull { fromJson(array.getJSONObject(it)) }
            }.getOrElse {
                Log.w(TAG, "Could not read the saved talks", it)
                emptyList()
            }
        } else {
            listOfNotNull(readOldSingleTalk(sp))
        }
        val alive = loaded
            .filter { File(it.filePath).let { f -> f.exists() && f.length() > 0L } }
            .sortedByDescending { it.createdAtMs }
            .take(MAX_TALKS)

        // Sound files that belong to no talk only take up space.
        val keep = alive.map { it.filePath }.toSet()
        File(appContext.filesDir, RETRY_DIR_NAME).listFiles()?.forEach { file ->
            if (file.absolutePath !in keep) runCatching { file.delete() }
        }
        if (saved == null && sp.contains(KEY_ID)) sp.edit().clear().apply()
        if (alive.isNotEmpty() || saved != null) {
            publishLocked(alive)
        } else {
            _talks.value = emptyList()
            _pendingRetry.value = null
        }
    }

    private fun toJson(t: PendingRetryDictation): JSONObject = JSONObject()
        .put(KEY_ID, t.id)
        .put(KEY_FILE_PATH, t.filePath)
        .put(KEY_MIME_TYPE, t.mimeType)
        .put(KEY_AUDIO_BYTES, t.audioBytes)
        .put(KEY_AUDIO_SEC, t.audioSec)
        .put(KEY_SMART_MODE, t.smartMode)
        .put(KEY_ENCODE_MS, t.encodeMs)
        .put(KEY_WAIT_MS, t.waitMs)
        .put(KEY_RMS_MEAN, t.rawRmsMean)
        .put(KEY_RMS_MAX, t.rawRmsMax)
        .put(KEY_BOOST_RMS_MEAN, t.boostedRmsMean)
        .put(KEY_BOOST_RMS_MAX, t.boostedRmsMax)
        .put(KEY_AUDIO_SOURCE, t.audioSource)
        .put(KEY_CREATED_AT_MS, t.createdAtMs)
        .put(KEY_APP_PACKAGE, t.appPackage ?: "")

    private fun fromJson(o: JSONObject): PendingRetryDictation? {
        val id = o.optString(KEY_ID, "")
        val path = o.optString(KEY_FILE_PATH, "")
        if (id.isBlank() || path.isBlank()) return null
        return PendingRetryDictation(
            id = id,
            filePath = path,
            mimeType = o.optString(KEY_MIME_TYPE, "audio/mp4"),
            audioBytes = o.optInt(KEY_AUDIO_BYTES, 0),
            audioSec = o.optInt(KEY_AUDIO_SEC, 1).coerceAtLeast(1),
            smartMode = o.optBoolean(KEY_SMART_MODE, true),
            encodeMs = o.optLong(KEY_ENCODE_MS, 0L),
            waitMs = o.optLong(KEY_WAIT_MS, 0L),
            rawRmsMean = o.optInt(KEY_RMS_MEAN, 0),
            rawRmsMax = o.optInt(KEY_RMS_MAX, 0),
            boostedRmsMean = o.optInt(KEY_BOOST_RMS_MEAN, 0),
            boostedRmsMax = o.optInt(KEY_BOOST_RMS_MAX, 0),
            audioSource = o.optString(KEY_AUDIO_SOURCE, "MIC"),
            createdAtMs = o.optLong(KEY_CREATED_AT_MS, 0L),
            appPackage = o.optString(KEY_APP_PACKAGE, "").ifBlank { null }
        )
    }

    /** A talk that the last app version saved must not get lost by the update. */
    private fun readOldSingleTalk(sp: SharedPreferences): PendingRetryDictation? {
        val id = sp.getString(KEY_ID, null)
        val path = sp.getString(KEY_FILE_PATH, null)
        if (id.isNullOrBlank() || path.isNullOrBlank()) return null
        return PendingRetryDictation(
            id = id,
            filePath = path,
            mimeType = sp.getString(KEY_MIME_TYPE, "audio/mp4") ?: "audio/mp4",
            audioBytes = sp.getInt(KEY_AUDIO_BYTES, 0),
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
        talkAppPackage = null
        retryInFlight.set(false)
        _isRetrying.value = false
        _retryingId.value = null
        FailedDictationAutoRetry.stop()
        synchronized(lock) {
            _talks.value = emptyList()
            _pendingRetry.value = null
            _typed.value = emptyMap()
            prefs = null
        }
    }
}
