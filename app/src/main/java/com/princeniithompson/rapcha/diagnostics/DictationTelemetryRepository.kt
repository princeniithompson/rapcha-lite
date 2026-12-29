package com.princeniithompson.rapcha.diagnostics

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.princeniithompson.rapcha.BuildConfig
import com.princeniithompson.rapcha.data.ApiUsageRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class DictationSessionOutcome(val shortLabel: String) {
    LIVE_OK("Live"),
    BATCH_FALLBACK("Offline"),
    EMERGENCY_INTERIM("Interim"),
    SILENT_SKIPPED("Silent"),
    EMPTY_RESULT("Empty"),
    CANCELLED("Cancelled")
}

enum class DictationFallbackReason(val shortLabel: String) {
    NONE_LIVE_OK("Live settled cleanly"),
    LIVE_TIMEOUT_WITH_PREVIEW("Live timeout (had preview)"),
    LIVE_TIMEOUT_NO_PREVIEW("Live timeout (no preview)"),
    SOCKET_RECONNECTING_AT_COMPLETE("Socket reconnecting"),
    SOCKET_NOT_READY_AT_COMPLETE("Socket not ready"),
    SPLIT_COLLISION_AT_COMPLETE("Piece split collision"),
    LIVE_DISCONNECTED_DURING_FINALIZE("Socket dropped on Complete"),
    LIVE_SILENCE_GATE_DROPPED("Silence gate mismatch"),
    LIVE_EMPTY_SERVER_RESPONSE("Empty live response"),
    NETWORK_OFFLINE_AT_COMPLETE("No internet"),
    NO_SPEECH_IN_BACKUP("Silent / no speech"),
    CANCELLED_BY_USER("Cancelled by user"),
    CANCELLED_MIC_ERROR("Aborted: mic error"),
    CANCELLED_CONNECT_ERROR("Aborted: connect/session error"),
    CANCELLED_SERVICE_STOPPED("Abandoned: service stopped"),
    CANCELLED_TASK_REMOVED("Abandoned: app swiped away"),
    CANCELLED_ABANDONED("Cancelled / abandoned"),
    LIVE_STALLED_2S_AFTER_COMPLETE("Live stalled (no new text)"),
    MANUAL_RETRY_OFFLINE("Retry via offline module"),
    OPTION_B_GAP_RECHECK("Rechecked rough talk via offline")
}

data class DictationTelemetryEvent(
    val timestampMs: Long,
    val outcome: DictationSessionOutcome,
    val reason: DictationFallbackReason,
    val audioSec: Int,
    val smartMode: Boolean,
    val tailMs: Long,
    val liveMs: Long,
    val liveTimeoutBudgetMs: Long,
    val encodeMs: Long,
    val batchMs: Long,
    val totalMs: Long,
    val hadPreview: Boolean,
    val socketState: String,
    val wsReconnects: Int,
    val rmsMean: Int,
    val rmsMax: Int,
    val batchMime: String,
    val batchBytes: Int,
    val batchHttpCode: Int,
    val batchAttempts: Int,
    val networkType: String,
    val wsQueueAtEndBytes: Long = 0L,
    val wsQueueAtDoneBytes: Long = 0L,
    val lastInterimAgeMs: Long = -1L,
    val postEndFrames: String = "none",
    val boostedRmsMean: Int = 0,
    val boostedRmsMax: Int = 0,
    val audioSource: String = "MIC",
    val offlineSpeedKBps: Double = -1.0,
    val linkUpKbps: Int = 0,
    val appVersion: String = DeviceDiagnosticsCollector.currentAppVersionLabel,
    val offlineUploadMs: Long = -1L,
    val offlineServerWaitMs: Long = -1L,
    val signalStrengthDbm: Int? = null,
    val signalBars: Int? = null,
    val cellularGen: String = DeviceDiagnosticsCollector.UNKNOWN,
    val estUpKbps: Int? = linkUpKbps.takeIf { it > 0 },
    val estDownKbps: Int? = null,
    val internetWorking: String = DeviceDiagnosticsCollector.UNKNOWN,
    val airplaneMode: String = DeviceDiagnosticsCollector.UNKNOWN,
    val connectMs: Long = -1L,
    val batchUploadedBytes: Long = 0L,
    val netDropCount: Int = 0,
    val netReturnCount: Int = 0,
    val netAirplaneEvents: Int = 0,
    val netOfflineMs: Long = 0L,
    val netReconnectOk: Int = 0,
    val netReconnectFail: Int = 0,
    val lateAudioBytes: Long = 0L,
    val lostAudioBytes: Long = 0L,
    val netEvents: List<String> = emptyList(),
    val netEventsOverflow: Int = 0,
    val thermalStart: String = DeviceDiagnosticsCollector.UNKNOWN,
    val thermalEnd: String = DeviceDiagnosticsCollector.UNKNOWN,
    val batteryTempStartC: Float? = null,
    val batteryTempEndC: Float? = null,
    val batteryPctEnd: Int? = null,
    val chargingEnd: String = DeviceDiagnosticsCollector.UNKNOWN,
    val afterEndMic: String = DeviceDiagnosticsCollector.UNKNOWN,
    val afterEndSocket: String = DeviceDiagnosticsCollector.UNKNOWN,
    val afterEndWakeLock: String = DeviceDiagnosticsCollector.UNKNOWN,
    val afterEndBubbleAnim: String = DeviceDiagnosticsCollector.UNKNOWN,
    val queueOverflowed: Boolean = false,
    val queueOverflowBytes: Long = 0L,
    val catchUpSendMs: Long = 0L,
    val fullBackupStatus: String = DeviceDiagnosticsCollector.UNKNOWN,
    val piecesJoined: Int = 1,
    val frozenPiecesCount: Int = 0,
    val possibleGap: Boolean = false,
    val optionBUsed: String = "no",
    val optionBTrigger: String = "none",
    val optionBLiveWordCount: Int = -1,
    val optionBOfflineWordCount: Int = -1,
    val rawHeardText: String = "",
    val finalDeliveredText: String = "",
    val deliveryTarget: String = DeviceDiagnosticsCollector.UNKNOWN,
    val socketTimedOut: Boolean = false,
    val lastSpeechMs: Long = -1L,
    val lastWordMs: Long = -1L,
    val languageHint: String = "auto"
)

data class CombinedExportPackage(
    val logFile: File,
    val audioFile: File?,
    val clipCount: Int,
    val totalAudioDurationMs: Long
)

data class RetryTelemetryEvent(
    val timestampMs: Long,
    val appVersion: String = DeviceDiagnosticsCollector.currentAppVersionLabel,
    val triggerSource: String,
    val durationMs: Long,
    val outcome: String,
    val reason: String,
    val audioSec: Int = 0,
    val audioBytes: Int = 0,
    val uploadedBytes: Long = 0L,
    val uploadMs: Long = -1L,
    val serverWaitMs: Long = -1L,
    val speedKBps: Double = -1.0,
    val connectMs: Long = -1L,
    val netTransport: String = DeviceDiagnosticsCollector.UNKNOWN,
    val signalBars: Int? = null,
    val cellularGen: String = DeviceDiagnosticsCollector.UNKNOWN,
    val estUpKbps: Int? = null,
    val estDownKbps: Int? = null,
    val internetWorking: String = DeviceDiagnosticsCollector.UNKNOWN,
    val airplaneMode: String = DeviceDiagnosticsCollector.UNKNOWN,
    val httpCode: Int = 0
)

data class GlowStateLogEntry(
    val timestampMs: Long,
    val state: String,
    val level: Float,
    val noiseFloor: Float,
    val appVersion: String = DeviceDiagnosticsCollector.currentAppVersionLabel
)

data class GlowHeartbeatLogEntry(
    val timestampMs: Long,
    val state: String,
    val level: Float,
    val noiseFloorDb: Float,
    val energy: Float,
    val frameCount: Long,
    val minH5s: Float,
    val maxH5s: Float,
    val frozen: Boolean,
    val levelDb: Float = -96f,
    val timeSinceStartSec: Float = 0f,
    val firstReactionLatencyMs: Long = -1L,
    val fpsMode: String = "",
    val appVersion: String = DeviceDiagnosticsCollector.currentAppVersionLabel
)

data class TelescopeTelemetryEvent(
    val timestampMs: Long,
    val actionType: String,
    val outcome: String,
    val sourceLen: Int,
    val resultLen: Int,
    val ttftMs: Long,
    val totalMs: Long,
    val httpCode: Int,
    val chunkCount: Int,
    val finishReason: String,
    val detail: String = "",
    val appVersion: String = DeviceDiagnosticsCollector.currentAppVersionLabel
)

data class OnboardingTelemetryEvent(
    val timestampMs: Long,
    val stage: String,
    val outcome: String,
    val elapsedMs: Long,
    val detail: String = "",
    val appVersion: String = DeviceDiagnosticsCollector.currentAppVersionLabel
)

data class DictationTelemetrySnapshot(
    val totalSessions: Int = 0,
    val liveOkCount: Int = 0,
    val batchFallbackCount: Int = 0,
    val emergencyInterimCount: Int = 0,
    val silentSkippedCount: Int = 0,
    val emptyResultCount: Int = 0,
    val cancelledCount: Int = 0,
    val reasonCounts: Map<DictationFallbackReason, Int> = emptyMap(),
    val recentEvents: List<DictationTelemetryEvent> = emptyList(),
    val lastUpdatedMs: Long = 0L
)

/**
 * Release-safe, privacy-safe "black box flight recorder" for Rapcha dictation, retries,
 * Telescope, and onboarding key-setup telemetry.
 *
 * Persists strictly technical telemetry (timings, socket state, network/thermal snapshots,
 * RMS stats, reason codes, HTTP status codes, character counts) on a dedicated background
 * thread so UI/audio threads never serialize JSON or touch disk. Dictated transcript text,
 * voice audio, highlighted messages, emails, and API keys are NEVER recorded here.
 */
object DictationTelemetryRepository {
    private const val PREFS_NAME = "rapcha_dictation_telemetry_v1"
    private const val KEY_TOTAL = "total_sessions"
    private const val KEY_LIVE_OK = "live_ok_count"
    private const val KEY_BATCH_FALLBACK = "batch_fallback_count"
    private const val KEY_EMERGENCY_INTERIM = "emergency_interim_count"
    private const val KEY_SILENT_SKIPPED = "silent_skipped_count"
    private const val KEY_EMPTY_RESULT = "empty_result_count"
    private const val KEY_CANCELLED = "cancelled_count"
    private const val KEY_REASON_COUNTS = "reason_counts_json"
    private const val KEY_EVENTS = "events_ring_json"
    private const val KEY_LAST_UPDATED = "last_updated_ms"

    private const val KEY_RETRY_EVENTS = "retry_events_ring_json"
    private const val KEY_GLOW_STATES = "glow_states_ring_json"
    private const val KEY_GLOW_HEARTBEATS = "glow_heartbeats_ring_json"
    private const val KEY_TELESCOPE_EVENTS = "telescope_events_ring_json"
    private const val KEY_ONBOARDING_EVENTS = "onboarding_events_ring_json"

    const val MAX_EVENTS = 150
    const val MAX_RETRY_EVENTS = 60
    private const val MAX_TRANSCRIPT_LOG_CHARS = 6_000
    private const val MAX_TELESCOPE_EVENTS = 60
    private const val MAX_ONBOARDING_EVENTS = 40
    private const val MAX_NET_EVENTS_PER_SESSION = SessionNetworkTracker.MAX_EVENTS_PER_SESSION

    private val lock = Any()
    private val persistExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "rapcha-telemetry-io").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY + 1
        }
    }
    /** Optional test seam: records which thread executed the last persistence task. */
    @Volatile internal var lastPersistThreadName: String = ""
        private set

    private var prefs: SharedPreferences? = null
    private val retryEventRing = ArrayDeque<RetryTelemetryEvent>(MAX_RETRY_EVENTS)
    private val telescopeEventRing = ArrayDeque<TelescopeTelemetryEvent>(MAX_TELESCOPE_EVENTS)
    private val onboardingEventRing = ArrayDeque<OnboardingTelemetryEvent>(MAX_ONBOARDING_EVENTS)

    private val _snapshot = MutableStateFlow(DictationTelemetrySnapshot())
    val snapshot: StateFlow<DictationTelemetrySnapshot> = _snapshot.asStateFlow()

    fun init(context: Context) {
        runCatching {
            synchronized(lock) {
                if (prefs == null) {
                    prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    loadLocked()
                }
            }
        }
    }

    /** Blocks briefly until all queued background log writes finish (for deterministic unit tests). */
    internal fun flushPendingWritesForTest(timeoutMs: Long = 3_000L) {
        val latch = CountDownLatch(1)
        runCatching {
            persistExecutor.execute { latch.countDown() }
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        }
    }

    /** Resets cached SharedPreferences handle so a test can verify reload from disk cleanly. */
    internal fun reloadFromPrefsForTest(context: Context) {
        flushPendingWritesForTest()
        synchronized(lock) {
            prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            loadLocked()
        }
    }

    private fun enqueueBackgroundWrite(task: () -> Unit) {
        runCatching {
            persistExecutor.execute {
                lastPersistThreadName = Thread.currentThread().name
                runCatching { task() }
            }
        }
    }

    fun recordSession(context: Context?, event: DictationTelemetryEvent) {
        val nextSnapshot: DictationTelemetrySnapshot
        val sp: SharedPreferences?
        val boundedEvent = event.copy(
            netEvents = event.netEvents.take(MAX_NET_EVENTS_PER_SESSION)
                .map { it.take(SessionNetworkTracker.MAX_EVENT_LEN) },
            netOfflineMs = event.netOfflineMs.coerceAtLeast(0L),
            lateAudioBytes = event.lateAudioBytes.coerceAtLeast(0L),
            lostAudioBytes = event.lostAudioBytes.coerceAtLeast(0L),
            batchUploadedBytes = event.batchUploadedBytes.coerceAtLeast(0L),
            queueOverflowed = event.queueOverflowed || event.queueOverflowBytes > 0L,
            queueOverflowBytes = event.queueOverflowBytes.coerceAtLeast(0L),
            catchUpSendMs = event.catchUpSendMs.coerceAtLeast(0L),
            fullBackupStatus = event.fullBackupStatus.ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
            piecesJoined = event.piecesJoined.coerceAtLeast(0),
            frozenPiecesCount = event.frozenPiecesCount.coerceAtLeast(0),
            optionBUsed = event.optionBUsed.ifBlank { "no" },
            optionBTrigger = event.optionBTrigger.ifBlank { "none" },
            optionBLiveWordCount = if (event.optionBLiveWordCount >= 0) event.optionBLiveWordCount else -1,
            optionBOfflineWordCount = if (event.optionBOfflineWordCount >= 0) event.optionBOfflineWordCount else -1,
            rawHeardText = sanitizeTranscriptForLog(event.rawHeardText),
            finalDeliveredText = sanitizeTranscriptForLog(event.finalDeliveredText),
            deliveryTarget = event.deliveryTarget.ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
            socketTimedOut = event.socketTimedOut,
            lastSpeechMs = event.lastSpeechMs,
            lastWordMs = event.lastWordMs
        )
        synchronized(lock) {
            if (prefs == null && context != null) {
                prefs = runCatching {
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                }.getOrNull()
                loadLocked()
            }
            val current = _snapshot.value
            val updatedReasons = current.reasonCounts.toMutableMap()
            if (boundedEvent.outcome != DictationSessionOutcome.LIVE_OK &&
                boundedEvent.reason != DictationFallbackReason.NONE_LIVE_OK
            ) {
                updatedReasons[boundedEvent.reason] = (updatedReasons[boundedEvent.reason] ?: 0) + 1
            }

            val updatedEvents = ArrayList<DictationTelemetryEvent>(minOf(current.recentEvents.size + 1, MAX_EVENTS))
            updatedEvents.add(boundedEvent)
            val takeExisting = (MAX_EVENTS - 1).coerceAtLeast(0)
            if (current.recentEvents.isNotEmpty() && takeExisting > 0) {
                updatedEvents.addAll(current.recentEvents.take(takeExisting))
            }

            nextSnapshot = DictationTelemetrySnapshot(
                totalSessions = current.totalSessions + 1,
                liveOkCount = current.liveOkCount + if (boundedEvent.outcome == DictationSessionOutcome.LIVE_OK) 1 else 0,
                batchFallbackCount = current.batchFallbackCount + if (boundedEvent.outcome == DictationSessionOutcome.BATCH_FALLBACK) 1 else 0,
                emergencyInterimCount = current.emergencyInterimCount + if (boundedEvent.outcome == DictationSessionOutcome.EMERGENCY_INTERIM) 1 else 0,
                silentSkippedCount = current.silentSkippedCount + if (boundedEvent.outcome == DictationSessionOutcome.SILENT_SKIPPED) 1 else 0,
                emptyResultCount = current.emptyResultCount + if (boundedEvent.outcome == DictationSessionOutcome.EMPTY_RESULT) 1 else 0,
                cancelledCount = current.cancelledCount + if (boundedEvent.outcome == DictationSessionOutcome.CANCELLED) 1 else 0,
                reasonCounts = updatedReasons,
                recentEvents = updatedEvents,
                lastUpdatedMs = boundedEvent.timestampMs
            )
            _snapshot.value = nextSnapshot
            sp = prefs
        }
        if (sp != null) {
            enqueueBackgroundWrite { persistSnapshotToPrefs(sp, nextSnapshot) }
        }
    }

    /**
     * Updates the post-session resource check (`mic`, `socket`, `wakeLock`, `bubbleAnim`) on an
     * already-recorded session entry once teardown / exit animation has settled.
     */
    fun updateSessionPostEndCheck(
        context: Context?,
        eventTimestampMs: Long,
        micRunning: String,
        socketRunning: String,
        wakeLockHeld: String,
        bubbleAnimRunning: String
    ) {
        val nextSnapshot: DictationTelemetrySnapshot
        val sp: SharedPreferences?
        synchronized(lock) {
            if (prefs == null && context != null) {
                prefs = runCatching {
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                }.getOrNull()
                loadLocked()
            }
            val current = _snapshot.value
            val idx = current.recentEvents.indexOfFirst { it.timestampMs == eventTimestampMs }
            if (idx < 0) return
            val updatedList = current.recentEvents.toMutableList()
            val target = updatedList[idx]
            updatedList[idx] = target.copy(
                afterEndMic = micRunning,
                afterEndSocket = socketRunning,
                afterEndWakeLock = wakeLockHeld,
                afterEndBubbleAnim = bubbleAnimRunning
            )
            nextSnapshot = current.copy(recentEvents = updatedList)
            _snapshot.value = nextSnapshot
            sp = prefs
        }
        if (sp != null) {
            enqueueBackgroundWrite { persistSnapshotToPrefs(sp, nextSnapshot) }
        }
    }

    /**
     * Updates whether the full session audio backup was kept or deleted once final text delivery
     * settles (e.g. deleted after safe text injection/save, or kept if saving failed).
     */
    fun updateSessionBackupStatus(
        context: Context?,
        eventTimestampMs: Long,
        backupStatus: String
    ) {
        updateSessionDeliveryResult(
            context = context,
            eventTimestampMs = eventTimestampMs,
            finalDeliveredText = null,
            deliveryTarget = null,
            backupStatus = backupStatus
        )
    }

    /**
     * Updates final delivered text, delivery target (`text_field`, `clipboard`, `failed`), and/or
     * full backup status once text injection/copy finishes.
     */
    fun updateSessionDeliveryResult(
        context: Context?,
        eventTimestampMs: Long,
        finalDeliveredText: String?,
        deliveryTarget: String?,
        backupStatus: String? = null
    ) {
        if (eventTimestampMs <= 0L) return
        val nextSnapshot: DictationTelemetrySnapshot
        val sp: SharedPreferences?
        synchronized(lock) {
            if (prefs == null && context != null) {
                prefs = runCatching {
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                }.getOrNull()
                loadLocked()
            }
            val current = _snapshot.value
            val idx = current.recentEvents.indexOfFirst { it.timestampMs == eventTimestampMs }
            if (idx < 0) return
            val updatedList = current.recentEvents.toMutableList()
            val target = updatedList[idx]
            val newFinal = if (finalDeliveredText != null) sanitizeTranscriptForLog(finalDeliveredText) else target.finalDeliveredText
            val newDelivery = deliveryTarget?.ifBlank { DeviceDiagnosticsCollector.UNKNOWN } ?: target.deliveryTarget
            val newBackup = backupStatus?.ifBlank { DeviceDiagnosticsCollector.UNKNOWN } ?: target.fullBackupStatus
            if (target.finalDeliveredText == newFinal &&
                target.deliveryTarget == newDelivery &&
                target.fullBackupStatus == newBackup
            ) {
                return
            }
            updatedList[idx] = target.copy(
                finalDeliveredText = newFinal,
                deliveryTarget = newDelivery,
                fullBackupStatus = newBackup
            )
            nextSnapshot = current.copy(recentEvents = updatedList)
            _snapshot.value = nextSnapshot
            sp = prefs
        }
        if (sp != null) {
            enqueueBackgroundWrite { persistSnapshotToPrefs(sp, nextSnapshot) }
        }
    }

    private fun sanitizeTranscriptForLog(raw: String): String {
        val cleaned = raw.replace('\r', ' ').replace('\n', ' ').trim()
        return if (cleaned.length <= MAX_TRANSCRIPT_LOG_CHARS) {
            cleaned
        } else {
            cleaned.take(MAX_TRANSCRIPT_LOG_CHARS) + " [truncated]"
        }
    }

    fun recordRetryEvent(
        context: Context?,
        event: RetryTelemetryEvent
    ) {
        val copy: List<RetryTelemetryEvent>
        val sp: SharedPreferences?
        synchronized(lock) {
            if (prefs == null && context != null) {
                prefs = runCatching {
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                }.getOrNull()
                loadLocked()
            }
            retryEventRing.addFirst(event)
            while (retryEventRing.size > MAX_RETRY_EVENTS) {
                retryEventRing.removeLast()
            }
            copy = retryEventRing.toList()
            sp = prefs
        }
        if (sp != null) {
            enqueueBackgroundWrite { persistRetryEventsToPrefs(sp, copy) }
        }
    }

    fun recentRetryEvents(): List<RetryTelemetryEvent> =
        synchronized(lock) { retryEventRing.toList() }

    /** Glow visual animation logging intentionally disabled to keep diagnostics focused on Network + Accuracy. */
    @Suppress("UNUSED_PARAMETER")
    fun recordGlowState(
        context: Context?,
        state: String,
        level: Float,
        noiseFloor: Float,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        // No-op: visual glow transitions are excluded from logs.
    }

    /** Glow 1Hz heartbeat logging intentionally disabled to keep diagnostics focused on Network + Accuracy. */
    @Suppress("UNUSED_PARAMETER")
    fun recordGlowHeartbeat(
        context: Context?,
        entry: GlowHeartbeatLogEntry
    ) {
        // No-op: visual glow heartbeats are excluded from logs.
    }

    fun recordTelescopeEvent(
        context: Context?,
        event: TelescopeTelemetryEvent
    ) {
        val copy: List<TelescopeTelemetryEvent>
        val sp: SharedPreferences?
        synchronized(lock) {
            if (prefs == null && context != null) {
                prefs = runCatching {
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                }.getOrNull()
                loadLocked()
            }
            val stamped = if (event.appVersion.isBlank()) {
                event.copy(appVersion = DeviceDiagnosticsCollector.currentAppVersionLabel)
            } else {
                event
            }
            telescopeEventRing.addFirst(stamped)
            while (telescopeEventRing.size > MAX_TELESCOPE_EVENTS) {
                telescopeEventRing.removeLast()
            }
            copy = telescopeEventRing.toList()
            sp = prefs
        }
        if (sp != null) {
            enqueueBackgroundWrite { persistTelescopeEventsToPrefs(sp, copy) }
        }
    }

    fun recordOnboardingEvent(
        context: Context?,
        stage: String,
        outcome: String,
        elapsedMs: Long = 0L,
        detail: String = "",
        timestampMs: Long = System.currentTimeMillis()
    ) {
        val copy: List<OnboardingTelemetryEvent>
        val sp: SharedPreferences?
        synchronized(lock) {
            if (prefs == null && context != null) {
                prefs = runCatching {
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                }.getOrNull()
                loadLocked()
            }
            onboardingEventRing.addFirst(
                OnboardingTelemetryEvent(
                    timestampMs = timestampMs,
                    stage = stage,
                    outcome = outcome,
                    elapsedMs = elapsedMs.coerceAtLeast(0L),
                    detail = detail.take(120),
                    appVersion = DeviceDiagnosticsCollector.currentAppVersionLabel
                )
            )
            while (onboardingEventRing.size > MAX_ONBOARDING_EVENTS) {
                onboardingEventRing.removeLast()
            }
            copy = onboardingEventRing.toList()
            sp = prefs
        }
        if (sp != null) {
            enqueueBackgroundWrite { persistOnboardingEventsToPrefs(sp, copy) }
        }
    }

    fun recentTelescopeEvents(): List<TelescopeTelemetryEvent> =
        synchronized(lock) { telescopeEventRing.toList() }

    fun recentOnboardingEvents(): List<OnboardingTelemetryEvent> =
        synchronized(lock) { onboardingEventRing.toList() }

    fun clearAll(context: Context? = null) {
        val sp: SharedPreferences?
        synchronized(lock) {
            if (context != null) {
                prefs = runCatching {
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                }.getOrNull()
            }
            _snapshot.value = DictationTelemetrySnapshot()
            retryEventRing.clear()
            telescopeEventRing.clear()
            onboardingEventRing.clear()
            sp = prefs
        }
        if (sp != null) {
            enqueueBackgroundWrite { sp.edit().clear().apply() }
        }
        if (context != null) {
            AccuracyAudioVault.clearAll(context)
            enqueueBackgroundWrite { cleanupExportCache(context) }
        }
    }

    fun buildReportText(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        audioRangesBySession: Map<Long, CombinedClipRange>? = null
    ): String {
        init(context)
        runCatching { ApiUsageRepository.init(context) }
        runCatching { AccuracyAudioVault.init(context) }
        val snap = _snapshot.value
        val usage = ApiUsageRepository.usage.value
        val vaultSnap = AccuracyAudioVault.snapshot.value
        val effectiveAudioRanges: Map<Long, CombinedClipRange> = audioRangesBySession
            ?: AccuracyAudioVault.estimateCombinedRanges(context).associateBy { it.sessionTimestampMs }
        val tsFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

        return buildString {
            appendLine("=== RAPCHA NETWORK & ACCURACY DIAGNOSTIC REPORT ===")
            appendLine("Scope: Network + Dictation Accuracy only (glow & UI animation logs removed).")
            appendLine("Exported: ${tsFormat.format(Date(nowMs))}")
            appendLine("App: ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            val forceVr = runCatching {
                com.princeniithompson.rapcha.audio.AudioSourcePreference.isForceVoiceRecognitionEnabled(context)
            }.getOrDefault(false)
            appendLine("Audio source preference: ${if (forceVr) "VOICE_RECOGNITION (forced)" else "MIC (default)"}")
            appendLine(
                "Accuracy capture: ${if (vaultSnap.enabled) "ON" else "OFF"} | " +
                    "Audio vault=${vaultSnap.clipCount} talks, " +
                    "${AccuracyAudioVault.formatDurationShort(vaultSnap.totalDurationMs)} / 3h " +
                    "(${AccuracyAudioVault.formatSizeMb(vaultSnap.totalBytes)} / 30.0 MB)"
            )
            appendLine(
                "Quota snapshot: Offline=${usage.offlineUsed}/${if (usage.offlineUnlimited) "Unlimited" else usage.offlineLimit} " +
                    "| Modules=${usage.modulesUsed}/${if (usage.modulesUnlimited) "Unlimited" else usage.modulesLimit} " +
                    "| Tier=${usage.tierLabel}"
            )
            appendLine()

            appendLine("--- SUMMARY ---")
            appendLine("Total sessions recorded: ${snap.totalSessions}")
            appendLine("Live OK: ${snap.liveOkCount}")
            appendLine("Offline batch fallback: ${snap.batchFallbackCount}")
            appendLine("Emergency interim: ${snap.emergencyInterimCount}")
            appendLine("Silent skipped: ${snap.silentSkippedCount}")
            appendLine("Empty result: ${snap.emptyResultCount}")
            appendLine("Cancelled / abandoned: ${snap.cancelledCount}")
            val nonSilent = (snap.totalSessions - snap.silentSkippedCount - snap.cancelledCount).coerceAtLeast(0)
            if (nonSilent > 0) {
                val fallbackPct = (snap.batchFallbackCount * 100.0) / nonSilent
                appendLine(String.format(Locale.US, "Offline fallback rate (non-silent): %.1f%% (%d/%d)", fallbackPct, snap.batchFallbackCount, nonSilent))
            }
            val retriesCopy = synchronized(lock) { retryEventRing.toList() }
            val retriesWorked = retriesCopy.count { it.outcome == "worked" }
            val retriesFailed = retriesCopy.count { it.outcome != "worked" }
            appendLine("Retries logged: ${retriesCopy.size} (worked=$retriesWorked, failed=$retriesFailed)")
            val totalDrops = snap.recentEvents.sumOf { it.netDropCount }
            val totalOfflineMs = snap.recentEvents.sumOf { it.netOfflineMs.coerceAtLeast(0L) }
            val totalReconnOk = snap.recentEvents.sumOf { it.netReconnectOk }
            val totalReconnFail = snap.recentEvents.sumOf { it.netReconnectFail }
            val totalLateBytes = snap.recentEvents.sumOf { it.lateAudioBytes.coerceAtLeast(0L) }
            val totalLostBytes = snap.recentEvents.sumOf { it.lostAudioBytes.coerceAtLeast(0L) }
            appendLine(
                "Network in recent talks: drops=$totalDrops offline=${totalOfflineMs}ms " +
                    "reconn_ok=$totalReconnOk reconn_fail=$totalReconnFail " +
                    "late=${DeviceDiagnosticsCollector.formatPcmAudioAmount(totalLateBytes)} " +
                    "lost=${DeviceDiagnosticsCollector.formatPcmAudioAmount(totalLostBytes)}"
            )
            val overflowTalks = snap.recentEvents.count { it.queueOverflowed || it.queueOverflowBytes > 0L }
            val totalOverflowBytes = snap.recentEvents.sumOf { it.queueOverflowBytes.coerceAtLeast(0L) }
            val maxCatchUpMs = snap.recentEvents.maxOfOrNull { it.catchUpSendMs.coerceAtLeast(0L) } ?: 0L
            val keptBackups = snap.recentEvents.count { it.fullBackupStatus == "kept" }
            val deletedBackups = snap.recentEvents.count { it.fullBackupStatus == "deleted" }
            appendLine(
                "Queue & backup in recent talks: overflow_talks=$overflowTalks " +
                    "overflow=${DeviceDiagnosticsCollector.formatPcmAudioAmount(totalOverflowBytes)} " +
                    "catchup_max=${maxCatchUpMs}ms backup_kept=$keptBackups backup_deleted=$deletedBackups"
            )
            appendLine()

            appendLine("--- FALLBACK & NON-LIVE REASONS ---")
            if (snap.reasonCounts.isEmpty()) {
                appendLine("None recorded.")
            } else {
                snap.reasonCounts.entries
                    .sortedByDescending { it.value }
                    .forEach { (reason, count) ->
                        appendLine("  ${reason.name}: $count (${reason.shortLabel})")
                    }
            }
            appendLine()

            if (snap.recentEvents.isNotEmpty()) {
                val liveTimes = snap.recentEvents.filter { it.liveMs > 0 }.map { it.liveMs }.sorted()
                val batchTimes = snap.recentEvents.filter { it.batchMs > 0 }.map { it.batchMs }.sorted()
                val totalTimes = snap.recentEvents.filter { it.totalMs > 0 }.map { it.totalMs }.sorted()
                appendLine("--- TIMING STATS (LAST ${snap.recentEvents.size} EVENTS) ---")
                if (liveTimes.isNotEmpty()) {
                    appendLine("  live_ms: median=${median(liveTimes)}ms, max=${liveTimes.last()}ms")
                }
                if (batchTimes.isNotEmpty()) {
                    appendLine("  batch_ms: median=${median(batchTimes)}ms, max=${batchTimes.last()}ms")
                }
                if (totalTimes.isNotEmpty()) {
                    appendLine("  total_ms: median=${median(totalTimes)}ms, max=${totalTimes.last()}ms")
                }
                appendLine()
            }

            appendLine("--- TALKS (CHRONOLOGICAL ORDER, MATCHING COMBINED AUDIO) ---")
            if (snap.recentEvents.isEmpty()) {
                appendLine("No dictation sessions recorded yet.")
            } else {
                val chronologicalEvents = snap.recentEvents.sortedBy { it.timestampMs }
                chronologicalEvents.forEachIndexed { idx, e ->
                    val audioRange = effectiveAudioRanges[e.timestampMs]
                    val talkNum = audioRange?.talkIndex ?: (idx + 1)
                    appendSessionLine(
                        sb = this,
                        talkNumber = talkNum,
                        e = e,
                        tsFormat = tsFormat,
                        audioRange = audioRange
                    )
                }
            }

            appendLine()
            appendLine("--- RETRY LOG (NEWEST FIRST, MAX $MAX_RETRY_EVENTS) ---")
            if (retriesCopy.isEmpty()) {
                appendLine("No dictation retries recorded yet.")
            } else {
                retriesCopy.forEachIndexed { idx, r ->
                    val vLabel = r.appVersion.ifBlank { DeviceDiagnosticsCollector.UNKNOWN }
                    val durLabel = DeviceDiagnosticsCollector.formatMsOrUnknown(r.durationMs)
                    val sizeLabel = DeviceDiagnosticsCollector.formatAudioSizeOrUnknown(r.audioBytes)
                    val sentLabel = DeviceDiagnosticsCollector.formatBytesOrUnknown(r.uploadedBytes)
                    val uploadLabel = DeviceDiagnosticsCollector.formatMsOrUnknown(r.uploadMs)
                    val waitLabel = DeviceDiagnosticsCollector.formatMsOrUnknown(r.serverWaitMs)
                    val speedLabel = DeviceDiagnosticsCollector.formatSpeedKBpsOrUnknown(r.speedKBps)
                    val connLabel = DeviceDiagnosticsCollector.formatMsOrUnknown(r.connectMs)
                    val netLabel = normalizeTransportLabel(r.netTransport)
                    val cellPart = if (netLabel == "mobile") {
                        " cell=${normalizeCellGenLabel(r.cellularGen)}"
                    } else {
                        ""
                    }
                    val barsLabel = DeviceDiagnosticsCollector.formatSignalBarsOrUnknown(r.signalBars)
                    val upEstLabel = DeviceDiagnosticsCollector.formatKbpsOrUnknown(r.estUpKbps)
                    val downEstLabel = DeviceDiagnosticsCollector.formatKbpsOrUnknown(r.estDownKbps)
                    val inetLabel = r.internetWorking.ifBlank { DeviceDiagnosticsCollector.UNKNOWN }
                    val airLabel = r.airplaneMode.ifBlank { DeviceDiagnosticsCollector.UNKNOWN }
                    appendLine(
                        "[${idx + 1}] ${tsFormat.format(Date(r.timestampMs))} | v=$vLabel | ${r.outcome} | " +
                            "src=${r.triggerSource.ifBlank { DeviceDiagnosticsCollector.UNKNOWN }} | dur=$durLabel | reason=${r.reason} | " +
                            "audio=${r.audioSec}s size=$sizeLabel sent=$sentLabel | upload=$uploadLabel server_wait=$waitLabel speed=$speedLabel conn=$connLabel | " +
                            "net=$netLabel$cellPart bars=$barsLabel up_estimate=$upEstLabel down_estimate=$downEstLabel inet=$inetLabel air=$airLabel http=${r.httpCode}"
                    )
                }
            }
        }
    }

    private fun appendSessionLine(
        sb: StringBuilder,
        talkNumber: Int,
        e: DictationTelemetryEvent,
        tsFormat: SimpleDateFormat,
        audioRange: CombinedClipRange?
    ) {
        val mode = if (e.smartMode) "SMART" else "RAW"
        val srcLabel = e.audioSource.ifBlank { DeviceDiagnosticsCollector.UNKNOWN }
        val versionLabel = e.appVersion.ifBlank { DeviceDiagnosticsCollector.UNKNOWN }
        val netType = normalizeTransportLabel(e.networkType)
        val upKbps = e.estUpKbps ?: e.linkUpKbps.takeIf { it > 0 }
        val cellPart = if (netType == "mobile") {
            " cell=${normalizeCellGenLabel(e.cellularGen)}"
        } else {
            ""
        }
        val netBlock = "net[type=$netType$cellPart " +
            "bars=${DeviceDiagnosticsCollector.formatSignalBarsOrUnknown(e.signalBars)} " +
            "sig=${DeviceDiagnosticsCollector.formatDbmOrUnknown(e.signalStrengthDbm)} " +
            "up_estimate=${DeviceDiagnosticsCollector.formatKbpsOrUnknown(upKbps)} " +
            "down_estimate=${DeviceDiagnosticsCollector.formatKbpsOrUnknown(e.estDownKbps)} " +
            "inet=${e.internetWorking.ifBlank { DeviceDiagnosticsCollector.UNKNOWN }} " +
            "air=${e.airplaneMode.ifBlank { DeviceDiagnosticsCollector.UNKNOWN }} " +
            "conn=${DeviceDiagnosticsCollector.formatMsOrUnknown(e.connectMs)}]"
        val reconnTotal = maxOf(e.wsReconnects, e.netReconnectOk + e.netReconnectFail)
        val netTalkBlock = "net_talk[drops=${e.netDropCount} back=${e.netReturnCount} " +
            "offline=${e.netOfflineMs.coerceAtLeast(0L)}ms " +
            "reconn=$reconnTotal(ok=${e.netReconnectOk},fail=${e.netReconnectFail}) " +
            "late=${DeviceDiagnosticsCollector.formatPcmAudioAmount(e.lateAudioBytes)} " +
            "lost=${DeviceDiagnosticsCollector.formatPcmAudioAmount(e.lostAudioBytes)}]"
        val overflowYes = e.queueOverflowed || e.queueOverflowBytes > 0L
        val overflowSecStr = String.format(Locale.US, "%.1fs", e.queueOverflowBytes.coerceAtLeast(0L) / 32_000.0)
        val catchUpStr = "${e.catchUpSendMs.coerceAtLeast(0L)}ms"
        val backupStatusStr = e.fullBackupStatus.ifBlank { DeviceDiagnosticsCollector.UNKNOWN }
        val queueBackupBlock = "queue_backup[overflow=${if (overflowYes) "yes" else "no"}($overflowSecStr) " +
            "catchup=$catchUpStr backup=$backupStatusStr]"
        val triggerPart = if (e.possibleGap || (e.optionBTrigger.isNotBlank() && e.optionBTrigger != "none")) {
            " trigger=${e.optionBTrigger.ifBlank { "none" }}"
        } else {
            ""
        }
        val wordCountPart = if (e.optionBLiveWordCount >= 0 || e.optionBOfflineWordCount >= 0) {
            " live_word_count=${e.optionBLiveWordCount.coerceAtLeast(0)} " +
                "offline_word_count=${e.optionBOfflineWordCount.coerceAtLeast(0)}"
        } else {
            ""
        }
        val recheckBlock = "recheck[pieces=${e.piecesJoined.coerceAtLeast(0)} " +
            "frozen_pieces=${e.frozenPiecesCount.coerceAtLeast(0)} " +
            "reconn_fail=${e.netReconnectFail.coerceAtLeast(0)} " +
            "possible_gap=${if (e.possibleGap) "yes" else "no"} " +
            "opt_b=${e.optionBUsed.ifBlank { "no" }}$triggerPart$wordCountPart]"
        val netEventsSegment = if (e.netEvents.isNotEmpty()) {
            val overflowSuffix = if (e.netEventsOverflow > 0) ", +${e.netEventsOverflow}more" else ""
            " | net_events[${e.netEvents.joinToString(", ")}$overflowSuffix]"
        } else {
            ""
        }
        val audioAtSegment = if (audioRange != null) {
            " | audio_at=${AccuracyAudioVault.formatAudioRange(audioRange.startMs, audioRange.endMs)}"
        } else {
            ""
        }
        val deliveryLabel = e.deliveryTarget.ifBlank { DeviceDiagnosticsCollector.UNKNOWN }
        val sockTimeoutLabel = if (e.socketTimedOut ||
            e.reason == DictationFallbackReason.LIVE_TIMEOUT_WITH_PREVIEW ||
            e.reason == DictationFallbackReason.LIVE_TIMEOUT_NO_PREVIEW
        ) {
            "yes"
        } else {
            "no"
        }
        val lastSpeechStr = if (e.lastSpeechMs >= 0L) String.format(Locale.US, "%.1fs", e.lastSpeechMs / 1000.0) else DeviceDiagnosticsCollector.UNKNOWN
        val lastWordStr = if (e.lastWordMs >= 0L) String.format(Locale.US, "%.1fs", e.lastWordMs / 1000.0) else DeviceDiagnosticsCollector.UNKNOWN
        val cutoffGapSegment = if (e.lastSpeechMs >= 0L && e.lastWordMs >= 0L && (e.lastSpeechMs - e.lastWordMs) >= 2_500L) {
            String.format(Locale.US, " cutoff_gap=%.1fs", (e.lastSpeechMs - e.lastWordMs) / 1000.0)
        } else {
            ""
        }
        val accuracyBlock = "accuracy[delivery=$deliveryLabel sock_timeout=$sockTimeoutLabel last_speech=$lastSpeechStr last_word=$lastWordStr$cutoffGapSegment]"

        val offlineDetail = if (e.batchBytes > 0 || e.batchMs > 0L || e.offlineUploadMs >= 0L || e.batchUploadedBytes > 0L || e.reason == DictationFallbackReason.MANUAL_RETRY_OFFLINE) {
            val sizeLabel = DeviceDiagnosticsCollector.formatAudioSizeOrUnknown(e.batchBytes)
            val sentLabel = DeviceDiagnosticsCollector.formatBytesOrUnknown(e.batchUploadedBytes)
            val uploadLabel = DeviceDiagnosticsCollector.formatMsOrUnknown(e.offlineUploadMs)
            val serverWaitLabel = DeviceDiagnosticsCollector.formatMsOrUnknown(e.offlineServerWaitMs)
            val speedLabel = DeviceDiagnosticsCollector.formatSpeedKBpsOrUnknown(e.offlineSpeedKBps)
            " | offline[wait=${e.liveMs}ms enc=${e.encodeMs}ms sent=$sentLabel upload=$uploadLabel server_wait=$serverWaitLabel total=${e.totalMs}ms size=$sizeLabel speed=$speedLabel]"
        } else {
            ""
        }
        sb.appendLine(
            "${if (e.postEndFrames.startsWith("retry:")) "[Retry]" else "[Talk #$talkNumber]"} ${tsFormat.format(Date(e.timestampMs))}$audioAtSegment | v=$versionLabel | ${e.outcome.name} | ${e.reason.name} | " +
                "audio=${e.audioSec}s mode=$mode lang=${e.languageHint.ifBlank { "auto" }} src=$srcLabel sock=${e.socketState} reconn=$reconnTotal preview=${if (e.hadPreview) 1 else 0} | " +
                "$accuracyBlock | $netBlock | $netTalkBlock | $queueBackupBlock | $recheckBlock$netEventsSegment | " +
                "tail=${e.tailMs}ms live=${e.liveMs}ms(budget=${e.liveTimeoutBudgetMs}ms) enc=${e.encodeMs}ms batch=${e.batchMs}ms total=${e.totalMs}ms | " +
                "rms=${e.rmsMean}/${e.rmsMax} boost_rms=${e.boostedRmsMean}/${e.boostedRmsMax} | ws_q=${e.wsQueueAtEndBytes}->${e.wsQueueAtDoneBytes}B interim_age=${e.lastInterimAgeMs}ms post_end=${e.postEndFrames} | " +
                "batch_http=${e.batchHttpCode}(try=${e.batchAttempts}) mime=${e.batchMime} bytes=${e.batchBytes}$offlineDetail"
        )
        if (e.rawHeardText.isNotBlank() || e.finalDeliveredText.isNotBlank()) {
            val rawOut = e.rawHeardText.ifBlank { "(none)" }
            val finalOut = e.finalDeliveredText.ifBlank { "(none)" }
            sb.appendLine("  RAW: $rawOut")
            sb.appendLine("  FINAL ($deliveryLabel): $finalOut")
        }
    }

    /**
     * Builds the 2-file export package inside `cache/diagnostics/`:
     * 1. `rapcha_audio_<ts>.m4a` (all recorded talks combined chronologically with short pauses)
     * 2. `rapcha_log_<ts>.txt` (clean Network + Accuracy log with exact `audio_at=MM:SS - MM:SS` ranges)
     */
    fun exportCombinedPackage(context: Context, nowMs: Long = System.currentTimeMillis()): CombinedExportPackage {
        val dir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        cleanupExportCache(context)
        val fileTs = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMs))
        val audioDest = File(dir, "rapcha_audio_$fileTs.m4a")
        val combinedAudio = AccuracyAudioVault.exportCombinedAudio(context, audioDest)
        val rangeMap = combinedAudio?.clipRanges?.associateBy { it.sessionTimestampMs } ?: emptyMap()
        val logFile = File(dir, "rapcha_log_$fileTs.txt")
        logFile.writeText(buildReportText(context, nowMs, audioRangesBySession = rangeMap), Charsets.UTF_8)
        return CombinedExportPackage(
            logFile = logFile,
            audioFile = combinedAudio?.audioFile,
            clipCount = combinedAudio?.clipRanges?.size ?: 0,
            totalAudioDurationMs = combinedAudio?.totalDurationMs ?: 0L
        )
    }

    fun exportSingleTalkLogFile(
        context: Context,
        event: DictationTelemetryEvent,
        nowMs: Long = System.currentTimeMillis()
    ): File {
        val dir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        val fileTs = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(event.timestampMs.takeIf { it > 0L } ?: nowMs))
        val tsFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val text = buildString {
            appendLine("=== RAPCHA SINGLE TALK ACCURACY REPORT ===")
            appendLine("Exported: ${tsFormat.format(Date(nowMs))}")
            appendLine("App: ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            appendLine()
            appendSessionLine(
                sb = this,
                talkNumber = 1,
                e = event,
                tsFormat = tsFormat,
                audioRange = null
            )
        }
        val file = File(dir, "rapcha_talk_$fileTs.txt")
        file.writeText(text, Charsets.UTF_8)
        return file
    }

    fun writeReportToCacheFile(context: Context, nowMs: Long = System.currentTimeMillis()): File {
        val dir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        cleanupExportCache(context)
        val fileTs = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMs))
        val file = File(dir, "rapcha_log_$fileTs.txt")
        file.writeText(buildReportText(context, nowMs), Charsets.UTF_8)
        return file
    }

    fun suggestedFileName(nowMs: Long = System.currentTimeMillis()): String {
        val fileTs = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(nowMs))
        return "rapcha_log_$fileTs.txt"
    }

    private fun normalizeTransportLabel(raw: String?): String {
        return when (raw?.trim()?.lowercase(Locale.US)) {
            "wifi" -> "wifi"
            "mobile", "cellular" -> "mobile"
            "ethernet" -> "ethernet"
            "none" -> "none"
            "other" -> "other"
            "", "unknown", null -> DeviceDiagnosticsCollector.UNKNOWN
            else -> raw.trim().lowercase(Locale.US)
        }
    }

    private fun normalizeCellGenLabel(raw: String?): String {
        return when (raw?.trim()?.uppercase(Locale.US)) {
            "2G", "3G", "4G", "5G" -> raw.trim().uppercase(Locale.US)
            else -> DeviceDiagnosticsCollector.UNKNOWN
        }
    }

    private fun cleanupExportCache(context: Context) {
        runCatching {
            val dir = File(context.cacheDir, "diagnostics")
            if (dir.exists()) {
                dir.listFiles()?.forEach { runCatching { it.delete() } }
            }
        }
    }

    private fun median(sorted: List<Long>): Long {
        if (sorted.isEmpty()) return 0L
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2L
    }

    private fun JSONObject.optNullableInt(key: String): Int? =
        if (has(key) && !isNull(key)) runCatching { optInt(key) }.getOrNull() else null

    private fun JSONObject.optNullableFloat(key: String): Float? =
        if (has(key) && !isNull(key)) {
            runCatching { optDouble(key, Double.NaN).takeIf { it.isFinite() }?.toFloat() }.getOrNull()
        } else {
            null
        }

    private fun loadLocked() {
        val sp = prefs ?: return
        val reasonCounts = linkedMapOf<DictationFallbackReason, Int>()
        val rawReasons = runCatching { sp.getString(KEY_REASON_COUNTS, null) }.getOrNull()
        if (!rawReasons.isNullOrBlank()) {
            runCatching {
                val obj = JSONObject(rawReasons)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val reason = runCatching { DictationFallbackReason.valueOf(key) }.getOrNull()
                    val count = obj.optInt(key, 0)
                    if (reason != null && count > 0) {
                        reasonCounts[reason] = count
                    }
                }
            }
        }

        val events = mutableListOf<DictationTelemetryEvent>()
        val rawEvents = runCatching { sp.getString(KEY_EVENTS, null) }.getOrNull()
        if (!rawEvents.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(rawEvents)
                for (i in 0 until minOf(arr.length(), MAX_EVENTS)) {
                    val o = arr.optJSONObject(i) ?: continue
                    val outcome = runCatching {
                        DictationSessionOutcome.valueOf(o.optString("outcome"))
                    }.getOrNull() ?: continue
                    val reason = runCatching {
                        DictationFallbackReason.valueOf(o.optString("reason"))
                    }.getOrNull() ?: DictationFallbackReason.NONE_LIVE_OK
                    val rawSpeed = if (o.has("speedKBps") && !o.isNull("speedKBps")) {
                        o.optDouble("speedKBps", -1.0)
                    } else {
                        -1.0
                    }
                    val safeSpeed = if (rawSpeed.isFinite() && rawSpeed > 0.0) rawSpeed else -1.0
                    val legacyLinkUp = o.optInt("linkUpKbps", 0)
                    val parsedUp = o.optNullableInt("estUpKbps") ?: legacyLinkUp.takeIf { it > 0 }
                    val netEventsList = buildList {
                        val neArr = o.optJSONArray("netEv")
                        if (neArr != null) {
                            for (j in 0 until minOf(neArr.length(), MAX_NET_EVENTS_PER_SESSION)) {
                                val item = neArr.optString(j, "").trim()
                                if (item.isNotEmpty()) add(item.take(SessionNetworkTracker.MAX_EVENT_LEN))
                            }
                        }
                    }
                    events.add(
                        DictationTelemetryEvent(
                            timestampMs = o.optLong("ts", 0L),
                            outcome = outcome,
                            reason = reason,
                            audioSec = o.optInt("audioSec", 0),
                            smartMode = o.optBoolean("smart", true),
                            languageHint = o.optString("lang", "auto").ifBlank { "auto" },
                            tailMs = o.optLong("tailMs", 0L),
                            liveMs = o.optLong("liveMs", 0L),
                            liveTimeoutBudgetMs = o.optLong("budgetMs", 0L),
                            encodeMs = o.optLong("encMs", 0L),
                            batchMs = o.optLong("batchMs", 0L),
                            totalMs = o.optLong("totalMs", 0L),
                            hadPreview = o.optBoolean("preview", false),
                            socketState = o.optString("sock", DeviceDiagnosticsCollector.UNKNOWN),
                            wsReconnects = o.optInt("reconn", 0),
                            rmsMean = o.optInt("rmsMean", 0),
                            rmsMax = o.optInt("rmsMax", 0),
                            batchMime = o.optString("mime", "none"),
                            batchBytes = o.optInt("bytes", 0),
                            batchHttpCode = o.optInt("http", 0),
                            batchAttempts = o.optInt("tries", 0),
                            networkType = o.optString("net", DeviceDiagnosticsCollector.UNKNOWN),
                            wsQueueAtEndBytes = o.optLong("wsQEnd", 0L),
                            wsQueueAtDoneBytes = o.optLong("wsQDone", 0L),
                            lastInterimAgeMs = o.optLong("interimAgeMs", -1L),
                            postEndFrames = o.optString("postEnd", "none"),
                            boostedRmsMean = o.optInt("boostRmsMean", 0),
                            boostedRmsMax = o.optInt("boostRmsMax", 0),
                            audioSource = o.optString("src", "MIC"),
                            offlineSpeedKBps = safeSpeed,
                            linkUpKbps = legacyLinkUp,
                            appVersion = o.optString("ver", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            offlineUploadMs = o.optLong("offUpMs", -1L),
                            offlineServerWaitMs = o.optLong("offWaitMs", -1L),
                            signalStrengthDbm = o.optNullableInt("sigDbm"),
                            signalBars = o.optNullableInt("sigBars")?.takeIf { it in 0..4 },
                            cellularGen = o.optString("cellGen", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            estUpKbps = parsedUp,
                            estDownKbps = o.optNullableInt("estDownKbps"),
                            internetWorking = o.optString("inet", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            airplaneMode = o.optString("air", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            connectMs = o.optLong("connMs", -1L),
                            batchUploadedBytes = o.optLong("sentBytes", 0L).coerceAtLeast(0L),
                            netDropCount = o.optInt("netDrops", 0).coerceAtLeast(0),
                            netReturnCount = o.optInt("netBacks", 0).coerceAtLeast(0),
                            netAirplaneEvents = o.optInt("netAirEv", 0).coerceAtLeast(0),
                            netOfflineMs = o.optLong("netOffMs", 0L).coerceAtLeast(0L),
                            netReconnectOk = o.optInt("reconnOk", 0).coerceAtLeast(0),
                            netReconnectFail = o.optInt("reconnFail", 0).coerceAtLeast(0),
                            lateAudioBytes = o.optLong("lateBytes", 0L).coerceAtLeast(0L),
                            lostAudioBytes = o.optLong("lostBytes", 0L).coerceAtLeast(0L),
                            netEvents = netEventsList,
                            netEventsOverflow = o.optInt("netEvOv", 0).coerceAtLeast(0),
                            thermalStart = o.optString("thermStart", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            thermalEnd = o.optString("thermEnd", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            batteryTempStartC = o.optNullableFloat("tempStartC"),
                            batteryTempEndC = o.optNullableFloat("tempEndC"),
                            batteryPctEnd = o.optNullableInt("battPct"),
                            chargingEnd = o.optString("chg", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            afterEndMic = o.optString("aeMic", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            afterEndSocket = o.optString("aeSock", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            afterEndWakeLock = o.optString("aeWl", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            afterEndBubbleAnim = o.optString("aeAnim", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            queueOverflowed = o.optBoolean("qOv", false) || o.optLong("qOvB", 0L) > 0L,
                            queueOverflowBytes = o.optLong("qOvB", 0L).coerceAtLeast(0L),
                            catchUpSendMs = o.optLong("cuMs", 0L).coerceAtLeast(0L),
                            fullBackupStatus = o.optString("bkSt", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            piecesJoined = o.optInt("pieces", 1).coerceAtLeast(0),
                            frozenPiecesCount = o.optInt("frzPieces", 0).coerceAtLeast(0),
                            possibleGap = o.optBoolean("posGap", false),
                            optionBUsed = o.optString("optB", "no").ifBlank { "no" },
                            optionBTrigger = o.optString("optBTrig", "none").ifBlank { "none" },
                            optionBLiveWordCount = o.optInt("optBLiveW", -1),
                            optionBOfflineWordCount = o.optInt("optBOffW", -1),
                            rawHeardText = o.optString("rawTxt", ""),
                            finalDeliveredText = o.optString("finTxt", ""),
                            deliveryTarget = o.optString("deliv", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            socketTimedOut = o.optBoolean("sockTo", false),
                            lastSpeechMs = o.optLong("lastSpMs", -1L),
                            lastWordMs = o.optLong("lastWdMs", -1L)
                        )
                    )
                }
            }
        }

        retryEventRing.clear()
        val rawRetries = runCatching { sp.getString(KEY_RETRY_EVENTS, null) }.getOrNull()
        if (!rawRetries.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(rawRetries)
                for (i in 0 until minOf(arr.length(), MAX_RETRY_EVENTS)) {
                    val o = arr.optJSONObject(i) ?: continue
                    val rawSpeed = if (o.has("speedKBps") && !o.isNull("speedKBps")) {
                        o.optDouble("speedKBps", -1.0)
                    } else {
                        -1.0
                    }
                    retryEventRing.addLast(
                        RetryTelemetryEvent(
                            timestampMs = o.optLong("ts", 0L),
                            appVersion = o.optString("ver", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            triggerSource = o.optString("src", DeviceDiagnosticsCollector.UNKNOWN),
                            durationMs = o.optLong("durMs", -1L),
                            outcome = o.optString("outcome", "failed"),
                            reason = o.optString("reason", DeviceDiagnosticsCollector.UNKNOWN),
                            audioSec = o.optInt("audioSec", 0),
                            audioBytes = o.optInt("bytes", 0),
                            uploadedBytes = o.optLong("sentBytes", 0L).coerceAtLeast(0L),
                            uploadMs = o.optLong("upMs", -1L),
                            serverWaitMs = o.optLong("waitMs", -1L),
                            speedKBps = if (rawSpeed.isFinite() && rawSpeed > 0.0) rawSpeed else -1.0,
                            connectMs = o.optLong("connMs", -1L),
                            netTransport = o.optString("net", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            signalBars = o.optNullableInt("sigBars")?.takeIf { it in 0..4 },
                            cellularGen = o.optString("cellGen", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            estUpKbps = o.optNullableInt("estUpKbps"),
                            estDownKbps = o.optNullableInt("estDownKbps"),
                            internetWorking = o.optString("inet", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            airplaneMode = o.optString("air", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN },
                            httpCode = o.optInt("http", 0)
                        )
                    )
                }
            }
        }

        // Purge legacy glow keys from SharedPreferences so low-end storage stays lean.
        if (sp.contains(KEY_GLOW_STATES) || sp.contains(KEY_GLOW_HEARTBEATS)) {
            runCatching {
                sp.edit().remove(KEY_GLOW_STATES).remove(KEY_GLOW_HEARTBEATS).apply()
            }
        }

        telescopeEventRing.clear()
        val rawTelescope = runCatching { sp.getString(KEY_TELESCOPE_EVENTS, null) }.getOrNull()
        if (!rawTelescope.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(rawTelescope)
                for (i in 0 until minOf(arr.length(), MAX_TELESCOPE_EVENTS)) {
                    val o = arr.optJSONObject(i) ?: continue
                    val action = o.optString("action", "")
                    if (action.isNotEmpty()) {
                        telescopeEventRing.addLast(
                            TelescopeTelemetryEvent(
                                timestampMs = o.optLong("ts", 0L),
                                actionType = action,
                                outcome = o.optString("outcome", DeviceDiagnosticsCollector.UNKNOWN),
                                sourceLen = o.optInt("srcLen", 0),
                                resultLen = o.optInt("outLen", 0),
                                ttftMs = o.optLong("ttftMs", -1L),
                                totalMs = o.optLong("totalMs", 0L),
                                httpCode = o.optInt("http", 0),
                                chunkCount = o.optInt("chunks", 0),
                                finishReason = o.optString("finish", "NONE"),
                                detail = o.optString("detail", ""),
                                appVersion = o.optString("ver", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN }
                            )
                        )
                    }
                }
            }
        }

        onboardingEventRing.clear()
        val rawOnboarding = runCatching { sp.getString(KEY_ONBOARDING_EVENTS, null) }.getOrNull()
        if (!rawOnboarding.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(rawOnboarding)
                for (i in 0 until minOf(arr.length(), MAX_ONBOARDING_EVENTS)) {
                    val o = arr.optJSONObject(i) ?: continue
                    val stage = o.optString("stage", "")
                    if (stage.isNotEmpty()) {
                        onboardingEventRing.addLast(
                            OnboardingTelemetryEvent(
                                timestampMs = o.optLong("ts", 0L),
                                stage = stage,
                                outcome = o.optString("outcome", "INFO"),
                                elapsedMs = o.optLong("elapsedMs", 0L),
                                detail = o.optString("detail", ""),
                                appVersion = o.optString("ver", "").ifBlank { DeviceDiagnosticsCollector.UNKNOWN }
                            )
                        )
                    }
                }
            }
        }

        _snapshot.value = DictationTelemetrySnapshot(
            totalSessions = runCatching { sp.getInt(KEY_TOTAL, 0) }.getOrDefault(0),
            liveOkCount = runCatching { sp.getInt(KEY_LIVE_OK, 0) }.getOrDefault(0),
            batchFallbackCount = runCatching { sp.getInt(KEY_BATCH_FALLBACK, 0) }.getOrDefault(0),
            emergencyInterimCount = runCatching { sp.getInt(KEY_EMERGENCY_INTERIM, 0) }.getOrDefault(0),
            silentSkippedCount = runCatching { sp.getInt(KEY_SILENT_SKIPPED, 0) }.getOrDefault(0),
            emptyResultCount = runCatching { sp.getInt(KEY_EMPTY_RESULT, 0) }.getOrDefault(0),
            cancelledCount = runCatching { sp.getInt(KEY_CANCELLED, 0) }.getOrDefault(0),
            reasonCounts = reasonCounts,
            recentEvents = events,
            lastUpdatedMs = runCatching { sp.getLong(KEY_LAST_UPDATED, 0L) }.getOrDefault(0L)
        )
    }

    private fun persistRetryEventsToPrefs(sp: SharedPreferences, items: List<RetryTelemetryEvent>) {
        val arr = JSONArray()
        items.take(MAX_RETRY_EVENTS).forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("ts", r.timestampMs)
                    put("ver", r.appVersion)
                    put("src", r.triggerSource)
                    put("durMs", r.durationMs)
                    put("outcome", r.outcome)
                    put("reason", r.reason)
                    put("audioSec", r.audioSec)
                    put("bytes", r.audioBytes)
                    if (r.uploadedBytes > 0L) put("sentBytes", r.uploadedBytes)
                    put("upMs", r.uploadMs)
                    put("waitMs", r.serverWaitMs)
                    put("speedKBps", r.speedKBps)
                    put("connMs", r.connectMs)
                    put("net", r.netTransport)
                    if (r.signalBars != null && r.signalBars in 0..4) put("sigBars", r.signalBars)
                    if (r.cellularGen != DeviceDiagnosticsCollector.UNKNOWN && r.cellularGen != "none") {
                        put("cellGen", r.cellularGen)
                    }
                    if (r.estUpKbps != null && r.estUpKbps > 0) put("estUpKbps", r.estUpKbps)
                    if (r.estDownKbps != null && r.estDownKbps > 0) put("estDownKbps", r.estDownKbps)
                    put("inet", r.internetWorking)
                    if (r.airplaneMode != DeviceDiagnosticsCollector.UNKNOWN) put("air", r.airplaneMode)
                    put("http", r.httpCode)
                }
            )
        }
        sp.edit().putString(KEY_RETRY_EVENTS, arr.toString()).apply()
    }

    private fun persistTelescopeEventsToPrefs(sp: SharedPreferences, items: List<TelescopeTelemetryEvent>) {
        val arr = JSONArray()
        items.take(MAX_TELESCOPE_EVENTS).forEach { t ->
            arr.put(
                JSONObject().apply {
                    put("ts", t.timestampMs)
                    put("ver", t.appVersion)
                    put("action", t.actionType)
                    put("outcome", t.outcome)
                    put("srcLen", t.sourceLen)
                    put("outLen", t.resultLen)
                    put("ttftMs", t.ttftMs)
                    put("totalMs", t.totalMs)
                    put("http", t.httpCode)
                    put("chunks", t.chunkCount)
                    put("finish", t.finishReason)
                    put("detail", t.detail)
                }
            )
        }
        sp.edit().putString(KEY_TELESCOPE_EVENTS, arr.toString()).apply()
    }

    private fun persistOnboardingEventsToPrefs(sp: SharedPreferences, items: List<OnboardingTelemetryEvent>) {
        val arr = JSONArray()
        items.take(MAX_ONBOARDING_EVENTS).forEach { o ->
            arr.put(
                JSONObject().apply {
                    put("ts", o.timestampMs)
                    put("ver", o.appVersion)
                    put("stage", o.stage)
                    put("outcome", o.outcome)
                    put("elapsedMs", o.elapsedMs)
                    put("detail", o.detail)
                }
            )
        }
        sp.edit().putString(KEY_ONBOARDING_EVENTS, arr.toString()).apply()
    }

    private fun persistSnapshotToPrefs(sp: SharedPreferences, snapshot: DictationTelemetrySnapshot) {
        val reasonObj = JSONObject()
        snapshot.reasonCounts.forEach { (k, v) -> reasonObj.put(k.name, v) }

        val eventsArr = JSONArray()
        snapshot.recentEvents.take(MAX_EVENTS).forEach { e ->
            eventsArr.put(
                JSONObject().apply {
                    put("ts", e.timestampMs)
                    put("ver", e.appVersion)
                    put("outcome", e.outcome.name)
                    put("reason", e.reason.name)
                    put("audioSec", e.audioSec)
                    put("smart", e.smartMode)
                    put("lang", e.languageHint.ifBlank { "auto" })
                    put("tailMs", e.tailMs)
                    put("liveMs", e.liveMs)
                    put("budgetMs", e.liveTimeoutBudgetMs)
                    put("encMs", e.encodeMs)
                    put("batchMs", e.batchMs)
                    put("totalMs", e.totalMs)
                    put("preview", e.hadPreview)
                    put("sock", e.socketState)
                    put("reconn", e.wsReconnects)
                    put("rmsMean", e.rmsMean)
                    put("rmsMax", e.rmsMax)
                    put("mime", e.batchMime)
                    put("bytes", e.batchBytes)
                    put("http", e.batchHttpCode)
                    put("tries", e.batchAttempts)
                    put("net", e.networkType)
                    put("wsQEnd", e.wsQueueAtEndBytes)
                    put("wsQDone", e.wsQueueAtDoneBytes)
                    put("interimAgeMs", e.lastInterimAgeMs)
                    put("postEnd", e.postEndFrames)
                    put("boostRmsMean", e.boostedRmsMean)
                    put("boostRmsMax", e.boostedRmsMax)
                    put("src", e.audioSource)
                    put("speedKBps", e.offlineSpeedKBps)
                    put("linkUpKbps", e.linkUpKbps)
                    put("offUpMs", e.offlineUploadMs)
                    put("offWaitMs", e.offlineServerWaitMs)
                    if (e.signalStrengthDbm != null) put("sigDbm", e.signalStrengthDbm)
                    if (e.signalBars != null && e.signalBars in 0..4) put("sigBars", e.signalBars)
                    if (e.cellularGen != DeviceDiagnosticsCollector.UNKNOWN && e.cellularGen != "none") {
                        put("cellGen", e.cellularGen)
                    }
                    if (e.estUpKbps != null) put("estUpKbps", e.estUpKbps)
                    if (e.estDownKbps != null) put("estDownKbps", e.estDownKbps)
                    put("inet", e.internetWorking)
                    if (e.airplaneMode != DeviceDiagnosticsCollector.UNKNOWN) put("air", e.airplaneMode)
                    put("connMs", e.connectMs)
                    if (e.batchUploadedBytes > 0L) put("sentBytes", e.batchUploadedBytes)
                    if (e.netDropCount > 0) put("netDrops", e.netDropCount)
                    if (e.netReturnCount > 0) put("netBacks", e.netReturnCount)
                    if (e.netAirplaneEvents > 0) put("netAirEv", e.netAirplaneEvents)
                    if (e.netOfflineMs > 0L) put("netOffMs", e.netOfflineMs)
                    if (e.netReconnectOk > 0) put("reconnOk", e.netReconnectOk)
                    if (e.netReconnectFail > 0) put("reconnFail", e.netReconnectFail)
                    if (e.lateAudioBytes > 0L) put("lateBytes", e.lateAudioBytes)
                    if (e.lostAudioBytes > 0L) put("lostBytes", e.lostAudioBytes)
                    if (e.netEvents.isNotEmpty()) {
                        val neArr = JSONArray()
                        e.netEvents.take(MAX_NET_EVENTS_PER_SESSION).forEach {
                            neArr.put(it.take(SessionNetworkTracker.MAX_EVENT_LEN))
                        }
                        put("netEv", neArr)
                    }
                    if (e.netEventsOverflow > 0) put("netEvOv", e.netEventsOverflow)
                    put("thermStart", e.thermalStart)
                    put("thermEnd", e.thermalEnd)
                    if (e.batteryTempStartC != null) put("tempStartC", e.batteryTempStartC.toDouble())
                    if (e.batteryTempEndC != null) put("tempEndC", e.batteryTempEndC.toDouble())
                    if (e.batteryPctEnd != null) put("battPct", e.batteryPctEnd)
                    put("chg", e.chargingEnd)
                    put("aeMic", e.afterEndMic)
                    put("aeSock", e.afterEndSocket)
                    put("aeWl", e.afterEndWakeLock)
                    put("aeAnim", e.afterEndBubbleAnim)
                    if (e.queueOverflowed || e.queueOverflowBytes > 0L) put("qOv", true)
                    if (e.queueOverflowBytes > 0L) put("qOvB", e.queueOverflowBytes)
                    if (e.catchUpSendMs > 0L) put("cuMs", e.catchUpSendMs)
                    if (e.fullBackupStatus != DeviceDiagnosticsCollector.UNKNOWN) put("bkSt", e.fullBackupStatus)
                    if (e.piecesJoined != 1) put("pieces", e.piecesJoined.coerceAtLeast(0))
                    if (e.frozenPiecesCount > 0) put("frzPieces", e.frozenPiecesCount)
                    if (e.possibleGap) put("posGap", true)
                    if (e.optionBUsed != "no") put("optB", e.optionBUsed)
                    if (e.optionBTrigger != "none") put("optBTrig", e.optionBTrigger)
                    if (e.optionBLiveWordCount >= 0) put("optBLiveW", e.optionBLiveWordCount)
                    if (e.optionBOfflineWordCount >= 0) put("optBOffW", e.optionBOfflineWordCount)
                    if (e.rawHeardText.isNotBlank()) put("rawTxt", sanitizeTranscriptForLog(e.rawHeardText))
                    if (e.finalDeliveredText.isNotBlank()) put("finTxt", sanitizeTranscriptForLog(e.finalDeliveredText))
                    if (e.deliveryTarget != DeviceDiagnosticsCollector.UNKNOWN) put("deliv", e.deliveryTarget)
                    if (e.socketTimedOut) put("sockTo", true)
                    if (e.lastSpeechMs >= 0L) put("lastSpMs", e.lastSpeechMs)
                    if (e.lastWordMs >= 0L) put("lastWdMs", e.lastWordMs)
                }
            )
        }

        sp.edit()
            .putInt(KEY_TOTAL, snapshot.totalSessions)
            .putInt(KEY_LIVE_OK, snapshot.liveOkCount)
            .putInt(KEY_BATCH_FALLBACK, snapshot.batchFallbackCount)
            .putInt(KEY_EMERGENCY_INTERIM, snapshot.emergencyInterimCount)
            .putInt(KEY_SILENT_SKIPPED, snapshot.silentSkippedCount)
            .putInt(KEY_EMPTY_RESULT, snapshot.emptyResultCount)
            .putInt(KEY_CANCELLED, snapshot.cancelledCount)
            .putString(KEY_REASON_COUNTS, reasonObj.toString())
            .putString(KEY_EVENTS, eventsArr.toString())
            .putLong(KEY_LAST_UPDATED, snapshot.lastUpdatedMs)
            .apply()
    }
}
