package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.princeniithompson.rapcha.audio.AudioRecorder
import com.princeniithompson.rapcha.audio.AudioSourcePreference
import com.princeniithompson.rapcha.audio.SessionAudioBackup
import com.princeniithompson.rapcha.data.ConnectionState
import com.princeniithompson.rapcha.data.CustomVocabularyRepository
import com.princeniithompson.rapcha.data.DiagnosticSource
import com.princeniithompson.rapcha.diagnostics.DictationFallbackReason
import com.princeniithompson.rapcha.diagnostics.DictationSessionOutcome
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryEvent
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.websocket.DictationPiecePlanner
import com.princeniithompson.rapcha.websocket.DictationSessionClock
import com.princeniithompson.rapcha.websocket.GeminiBatchTranscribeClient
import com.princeniithompson.rapcha.websocket.GeminiLiveWebSocketClient
import com.princeniithompson.rapcha.websocket.InterimPreviewMonitor
import com.princeniithompson.rapcha.websocket.TranscriptSeam
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * One SMART Gemini Live session: mic -> ordered send queue -> WebSocket -> transcript.
 *
 * v25: no retry WAV, no Stage-2 polish hooks. Audio is sent strictly in capture order
 * under one lock (the old direct-send + delayed drain could reorder chunks around a
 * reconnect). Up to 15 s is held while the socket connects or reconnects. Complete keeps
 * reading the mic for a short tail and flushes the last partial packet before activityEnd.
 */
class FloatingDictationSessionManager(
    private val context: Context,
    private val onTranscriptUpdated: (fullText: String) -> Unit,
    private val onInterimReceived: (interim: String) -> Unit,
    private val onFinalSegmentReceived: (segment: String) -> Unit,
    private val onConnectionStateChanged: (state: ConnectionState) -> Unit,
    private val onAmplitudeChanged: (amplitude: Float) -> Unit,
    private val onError: (errorMsg: String) -> Unit,
    private val onDurationTicked: (seconds: Int) -> Unit,
    private val onSessionLimit: (message: String, finalizeNow: Boolean) -> Unit = { _, _ -> },
    private val onPreviewPhase: (InterimPreviewMonitor.Phase) -> Unit = {},
    private val onSpeechBandDbChanged: (db: Float) -> Unit = {}
) {
    companion object {
        private const val TAG = "FloatingDictationMgr"
        const val MIC_ERROR_PREFIX = "MICROPHONE_ERROR:"
        /** ~15 s of 50 ms chunks held while the socket connects or reconnects. */
        const val MAX_AUDIO_QUEUE_CHUNKS = 300
        /** Mic keeps reading this long after Complete so the last word is not clipped. */
        const val COMPLETE_TAIL_MS = 120L

        internal fun elapsedSeconds(startedAtElapsed: Long, nowElapsed: Long): Int {
            if (startedAtElapsed <= 0L) return 0
            return ((nowElapsed - startedAtElapsed).coerceAtLeast(0L) / 1000L).toInt()
        }

        internal fun reconcileFinalTranscript(accumulated: String, endpointFinal: String): String {
            return TranscriptSeam.appendDeduplicated(accumulated, endpointFinal)
        }
    }

    private var sessionStartedAtElapsed = 0L

    /** Ordered audio sender; see [OrderedAudioSender]. */
    private val sender = OrderedAudioSender(MAX_AUDIO_QUEUE_CHUNKS)
    /** Temporary local PCM backup deleted on session finish; feeds non-live fallback if Live drops/stalls. */
    private val audioBackup = SessionAudioBackup(context.applicationContext)

    @Volatile private var webSocketClient: GeminiLiveWebSocketClient? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var activeApiKey: String = ""
    @Volatile private var activeSmartMode: Boolean = true

    private var sessionJob: CompletableJob? = null
    private var durationJob: Job? = null
    private var stopJob: Job? = null

    private val activeSessionId = AtomicLong(0L)
    private val telemetryRecordedForSession = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var activeCallerScope: CoroutineScope? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    var durationSeconds: Int = 0
        private set

    @Volatile
    var isRecording: Boolean = false

    val sessionChunksSent: Int get() = sender.chunksSent
    val sessionBytesSent: Long get() = sender.bytesSent
    val localBackupBytes: Long get() = audioBackup.bytesWritten
    val hasLocalBackupSpeech: Boolean get() = audioBackup.hasSpeech

    /**
     * True if the session captured real speech or already received any transcript text.
     * Aligned with [com.princeniithompson.rapcha.websocket.TranscriptAcceptance.isNearSilent]
     * so silent sessions dismiss cleanly without a wasted finishing animation.
     */
    val hasSpeechToProcess: Boolean
        get() = getFullTranscriptText().isNotBlank() || hasLocalBackupSpeech

    /**
     * Dynamically estimates how long finalization & polishing will take based on real session
     * telemetry (uncommitted PCM length, total duration, live socket health, interim preview
     * readiness, and Smart Mode) so Pixel Glow's finishing glide adapts smartly to workload.
     */
    fun estimateFinishProcessingSec(): Float {
        refreshDurationFromClock()
        val uncommittedSec = (audioBackup.bytesWritten.toFloat() / 32_000f).coerceAtLeast(0f)
        val effectiveAudioSec = maxOf(uncommittedSec, durationSeconds.toFloat().coerceAtMost(600f) * 0.25f)
        val ws = webSocketClient
        val liveHealthy = ws != null && ws.isLiveStreamHealthyForFinalize && isNetworkAvailableNow()
        val hasPreview = (ws?.hasReceivedLivePreview == true) || interimTranscript.isNotBlank()
        val base = when {
            !liveHealthy -> 3.4f
            hasPreview -> 0.55f
            else -> 1.35f
        }
        val durationFactor = when {
            effectiveAudioSec <= 4f -> effectiveAudioSec * 0.06f
            effectiveAudioSec <= 30f -> 0.24f + (effectiveAudioSec - 4f) * 0.045f
            else -> 1.41f + ((effectiveAudioSec - 30f).coerceAtMost(300f)) * 0.014f
        }
        val smartFactor = if (activeSmartMode && effectiveAudioSec > 6f) 0.45f else 0f
        return (base + durationFactor + smartFactor).coerceIn(0.45f, 8.0f)
    }

    private val finalizedTranscript = StringBuilder()
    private var interimTranscript = ""
    private var sessionClock = DictationSessionClock()
    private var finishAtNextPause = false

    private val audioRecorder = AudioRecorder(
        onChunkReady = { chunk ->
            if (isRecording) {
                audioBackup.append(chunk)
                sender.submit(chunk, webSocketClient?.let(::LiveSink))
            }
        },
        onAmplitudeChanged = { amp -> onAmplitudeChanged(if (isRecording) amp.coerceIn(0f, 1f) else 0f) },
        onSpeechBandDbChanged = { db ->
            onSpeechBandDbChanged(if (isRecording) db else AudioRecorder.SILENCE_DB)
        },
        onError = { err ->
            Log.e(TAG, "AudioRecorder error: $err")
            val failedSessionId = activeSessionId.get()
            mainHandler.post {
                if (failedSessionId != activeSessionId.get() || !isRecording) return@post
                val cleanupScope = activeCallerScope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
                onError("$MIC_ERROR_PREFIX$err")
                if (failedSessionId == activeSessionId.get() && isRecording) {
                    stopSession(cleanupScope, "microphone_error")
                }
            }
        },
        forceVoiceRecognitionProvider = { AudioSourcePreference.isForceVoiceRecognitionEnabled(context) }
    )

    /** Adapts the Live client to the sender's sink interface. */
    private class LiveSink(private val ws: GeminiLiveWebSocketClient) : OrderedAudioSender.Sink {
        override val ready: Boolean get() = ws.setupComplete
        override fun send(chunk: ByteArray): Boolean = ws.sendAudioChunk(chunk)
    }

    fun startSession(
        context: Context,
        scope: CoroutineScope,
        apiKey: String,
        model: String,
        smartMode: Boolean
    ) {
        if (isRecording) return
        val sessionId = activeSessionId.incrementAndGet()
        isRecording = true
        activeCallerScope = scope

        sessionJob?.cancel()
        val sJob = SupervisorJob()
        sessionJob = sJob
        val sessionScope = CoroutineScope(Dispatchers.Main + sJob)

        FloatingBubbleManager.setNetworkProblem(false)

        finalizedTranscript.clear()
        interimTranscript = ""
        sessionClock = DictationSessionClock()
        finishAtNextPause = false
        sessionStartedAtElapsed = SystemClock.elapsedRealtime()
        telemetryRecordedForSession.set(false)
        durationSeconds = 0
        activeApiKey = apiKey
        activeSmartMode = smartMode
        sender.reset()
        audioBackup.startNewSession()
        registerNetworkCallback()

        try {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (wakeLock?.isHeld == true) {
                try { wakeLock?.release() } catch (_: Exception) {}
            }
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "voxstream:floating_dictation_wakelock"
            ).apply { acquire(30 * 60 * 1000L) }
        } catch (e: Exception) {
            Log.w(TAG, "Could not acquire WakeLock", e)
        }

        audioRecorder.start()

        val client = GeminiLiveWebSocketClient(
            onSetupComplete = {
                if (sessionId != activeSessionId.get()) return@GeminiLiveWebSocketClient
                com.princeniithompson.rapcha.core.ApiKeyVault.markApiKeyVerified(context, apiKey)
                FloatingBubbleManager.setNetworkProblem(false)
                val ws = webSocketClient
                if (ws != null && ws.setupComplete) {
                    ws.signalActivityStart()
                    sessionScope.launch(Dispatchers.IO) { sender.flush(LiveSink(ws)) }
                }
            },
            onInterimTranscription = { text ->
                if (sessionId != activeSessionId.get()) return@GeminiLiveWebSocketClient
                interimTranscript = text
                onInterimReceived(text)
                onTranscriptUpdated(getFullTranscriptText())
            },
            onPieceCommitted = { piece ->
                if (sessionId != activeSessionId.get()) return@GeminiLiveWebSocketClient
                appendPiece(piece)
                if (piece.isNotBlank()) {
                    audioBackup.resetForCommittedPiece()
                }
                interimTranscript = ""
                onTranscriptUpdated(getFullTranscriptText())
            },
            onGoAway = {
                if (sessionId != activeSessionId.get()) return@GeminiLiveWebSocketClient
                refreshDurationFromClock()
                if (sessionClock.shouldSplitOnGoAway(durationSeconds * 1000L)) {
                    webSocketClient?.requestFreshConnectionSplit()
                } else if (isRecording) {
                    onSessionLimit("Session ended at 10 minutes.", true)
                }
            },
            onAudiblePause = {
                if (sessionId != activeSessionId.get()) return@GeminiLiveWebSocketClient
                if (finishAtNextPause && isRecording) {
                    onSessionLimit("Session ended at 10 minutes.", true)
                }
            },
            onFinalizedTranscription = { text ->
                if (sessionId != activeSessionId.get()) return@GeminiLiveWebSocketClient
                val trimmed = text.trim()
                appendPiece(trimmed)
                interimTranscript = ""
                onFinalSegmentReceived(trimmed)
                onTranscriptUpdated(getFullTranscriptText())
            },
            onStateChanged = { state ->
                if (sessionId != activeSessionId.get()) return@GeminiLiveWebSocketClient
                val isProblem = (state is ConnectionState.Error) ||
                    (state is ConnectionState.Connecting && (webSocketClient?.isReconnecting == true))
                FloatingBubbleManager.setNetworkProblem(isProblem)
                onConnectionStateChanged(state)
            },
            onLog = { _, _, _, _ -> },
            onError = { err ->
                if (sessionId != activeSessionId.get()) return@GeminiLiveWebSocketClient
                Log.e(TAG, "WebSocket error: $err")
                FloatingBubbleManager.setNetworkProblem(true)
                onError(err)
            },
            onStructuredError = { structured ->
                if (sessionId != activeSessionId.get()) return@GeminiLiveWebSocketClient
                if (structured is com.princeniithompson.rapcha.websocket.GeminiLiveError.MissingApiKey) {
                    com.princeniithompson.rapcha.core.ApiKeyVault.markApiKeyInvalid(
                        context = context,
                        reason = structured.message
                    )
                }
            },
            isSessionActive = { isRecording && sessionId == activeSessionId.get() },
            diagnosticSource = DiagnosticSource.BUBBLE,
            onPreviewPhase = { phase ->
                if (sessionId == activeSessionId.get()) {
                    onPreviewPhase(phase)
                }
            },
            isNetworkAvailable = { isNetworkAvailableNow() }
        )
        webSocketClient = client

        val customVocab = CustomVocabularyRepository.getTopVocabularyForGemini()
        try {
            client.connect(apiKey = apiKey, model = model, smartMode = smartMode, customVocabulary = customVocab)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to connect WebSocket: ${e.message}")
            FloatingBubbleManager.setNetworkProblem(true)
            onError(e.message ?: "Connection error")
            if (sessionId == activeSessionId.get() && isRecording) {
                stopSession(scope, "connect_exception")
            }
            return
        }

        if (sessionId != activeSessionId.get() || !isRecording) return

        durationJob?.cancel()
        durationJob = sessionScope.launch {
            while (isActive && isRecording && sessionId == activeSessionId.get()) {
                delay(1000)
                refreshDurationFromClock()
                webSocketClient?.pollInterimPreview()
                onSessionClockTick()
                onDurationTicked(durationSeconds)
            }
        }
    }

    private fun refreshDurationFromClock() {
        durationSeconds = elapsedSeconds(sessionStartedAtElapsed, SystemClock.elapsedRealtime())
    }

    /** Cancel path: drop the mic and the socket without waiting for a transcript. */
    fun stopSession(scope: CoroutineScope, endedReason: String = "completed") {
        if (!isRecording && webSocketClient == null && wakeLock == null && sessionJob == null) return
        val wsSnapshot = webSocketClient
        val startedAtSnapshot = sessionStartedAtElapsed
        val hadPreviewSnapshot = (wsSnapshot?.hasReceivedLivePreview == true) || interimTranscript.isNotBlank()
        val socketStateSnapshot = wsSnapshot?.currentSocketStateLabel ?: "null"
        val reconnectsSnapshot = wsSnapshot?.totalReconnectAttemptsInSession ?: 0
        val rmsMeanSnapshot = audioBackup.rmsMean.toInt()
        val rmsMaxSnapshot = audioBackup.rmsMax.toInt()
        val boostedRmsMeanSnapshot = audioBackup.boostedRmsMean.toInt()
        val boostedRmsMaxSnapshot = audioBackup.boostedRmsMax.toInt()
        val audioSourceSnapshot = audioRecorder.activeSourceTag
        val networkTypeSnapshot = currentNetworkTypeLabel()
        refreshDurationFromClock()
        val audioSecSnapshot = durationSeconds

        if (startedAtSnapshot > 0L &&
            endedReason != "completed" &&
            !endedReason.startsWith("sandbox") &&
            telemetryRecordedForSession.compareAndSet(false, true)
        ) {
            recordCancelledOrSkippedTelemetry(
                endedReason = endedReason,
                audioSec = audioSecSnapshot,
                hadPreview = hadPreviewSnapshot,
                socketState = socketStateSnapshot,
                wsReconnects = reconnectsSnapshot,
                rmsMean = rmsMeanSnapshot,
                rmsMax = rmsMaxSnapshot,
                boostedRmsMean = boostedRmsMeanSnapshot,
                boostedRmsMax = boostedRmsMaxSnapshot,
                audioSource = audioSourceSnapshot,
                networkType = networkTypeSnapshot
            )
        }

        activeSessionId.incrementAndGet()
        isRecording = false
        activeCallerScope = null
        unregisterNetworkCallback()
        FloatingBubbleManager.setNetworkProblem(false)
        durationJob?.cancel()
        durationJob = null

        val ws = webSocketClient
        webSocketClient = null
        val wl = wakeLock
        wakeLock = null
        sessionJob?.cancel()
        sessionJob = null
        sender.reset()

        stopJob = scope.launch(Dispatchers.IO) {
            try {
                audioRecorder.stopAndJoin()
                audioBackup.cleanup()
                ws?.disconnect()
            } catch (e: Exception) {
                Log.e(TAG, "Error stopping audio/websocket ($endedReason)", e)
            } finally {
                try {
                    if (wl?.isHeld == true) wl.release()
                } catch (e: Exception) {
                    Log.w(TAG, "Error releasing WakeLock", e)
                }
            }
        }
    }

    private fun recordCancelledOrSkippedTelemetry(
        endedReason: String,
        audioSec: Int,
        hadPreview: Boolean,
        socketState: String,
        wsReconnects: Int,
        rmsMean: Int,
        rmsMax: Int,
        boostedRmsMean: Int,
        boostedRmsMax: Int,
        audioSource: String,
        networkType: String
    ) {
        val (outcome, reason) = when (endedReason) {
            "silent_complete" -> DictationSessionOutcome.SILENT_SKIPPED to DictationFallbackReason.NO_SPEECH_IN_BACKUP
            "user_cancelled" -> DictationSessionOutcome.CANCELLED to DictationFallbackReason.CANCELLED_BY_USER
            "microphone_error", "microphone_foreground_denied" ->
                DictationSessionOutcome.CANCELLED to DictationFallbackReason.CANCELLED_MIC_ERROR
            "connect_exception", "error" ->
                DictationSessionOutcome.CANCELLED to DictationFallbackReason.CANCELLED_CONNECT_ERROR
            "service_destroyed" ->
                DictationSessionOutcome.CANCELLED to DictationFallbackReason.CANCELLED_SERVICE_STOPPED
            "task_removed" ->
                DictationSessionOutcome.CANCELLED to DictationFallbackReason.CANCELLED_TASK_REMOVED
            else -> DictationSessionOutcome.CANCELLED to DictationFallbackReason.CANCELLED_ABANDONED
        }
        DictationTelemetryRepository.recordSession(
            context = context,
            event = DictationTelemetryEvent(
                timestampMs = System.currentTimeMillis(),
                outcome = outcome,
                reason = reason,
                audioSec = audioSec,
                smartMode = activeSmartMode,
                tailMs = 0L,
                liveMs = 0L,
                liveTimeoutBudgetMs = 0L,
                encodeMs = 0L,
                batchMs = 0L,
                totalMs = 0L,
                hadPreview = hadPreview,
                socketState = socketState,
                wsReconnects = wsReconnects,
                rmsMean = rmsMean,
                rmsMax = rmsMax,
                batchMime = "none",
                batchBytes = 0,
                batchHttpCode = 0,
                batchAttempts = 0,
                networkType = networkType,
                wsQueueAtEndBytes = 0L,
                wsQueueAtDoneBytes = 0L,
                lastInterimAgeMs = -1L,
                postEndFrames = endedReason,
                boostedRmsMean = boostedRmsMean,
                boostedRmsMax = boostedRmsMax,
                audioSource = audioSource
            )
        )
    }

    /**
     * Stop the microphone. With [tailMs] the recorder reads a little longer and flushes its
     * last partial packet through the normal send path before the mic is released.
     */
    suspend fun releaseMicrophoneNow(tailMs: Long = 0L) {
        durationJob?.cancel()
        durationJob = null
        audioRecorder.stopAndJoin(tailMs)
        isRecording = false
    }

    /**
     * User pressed Complete. Capture the tail, flush every queued chunk in order, send
     * activityEnd, and wait for the authoritative transcript.
     */
    suspend fun finishActivityAndAwaitTranscript(
        onBatchFallbackStarted: () -> Unit = {}
    ): String {
        if (!isRecording && webSocketClient == null) {
            return getFullTranscriptText()
        }
        val finishStartedAt = SystemClock.elapsedRealtime()
        releaseMicrophoneNow(COMPLETE_TAIL_MS)
        val afterTailAt = SystemClock.elapsedRealtime()

        val ws = webSocketClient
        val wl = wakeLock
        wakeLock = null

        // Snapshot only pieces genuinely committed BEFORE Complete (e.g. >2:30 piece splits).
        // audioBackup holds the audio spoken since that snapshot, so a batch fallback replaces
        // the uncommitted open piece rather than appending onto timed-out raw interim text.
        val committedBeforeFinish = finalizedTranscript.toString().trim()
        val interimSnapshot = interimTranscript.trim()

        val preEncodeCancelFlag = AtomicBoolean(false)
        var preEncodeDeferred: Deferred<SessionAudioBackup.ExportedAudio?>? = null

        return try {
            val backupHasSpeech = audioBackup.hasSpeech
            val backupRmsMean = audioBackup.rmsMean.toInt()
            val backupRmsMax = audioBackup.rmsMax.toInt()
            val backupBoostedRmsMean = audioBackup.boostedRmsMean.toInt()
            val backupBoostedRmsMax = audioBackup.boostedRmsMax.toInt()
            val audioSourceAtComplete = audioRecorder.activeSourceTag
            val networkUp = isNetworkAvailableNow()
            val networkType = currentNetworkTypeLabel()
            val socketStateAtComplete = ws?.currentSocketStateLabel ?: "null"
            val splitInProgressAtComplete = ws?.isSplittingNow == true
            val wsReconnectingAtComplete = ws?.isReconnecting == true
            val wsReconnectCount = ws?.totalReconnectAttemptsInSession ?: 0
            var liveText = ""
            var liveHealthy = false
            var hadPreviewAtComplete = (ws?.hasReceivedLivePreview == true) || interimSnapshot.isNotEmpty()
            var liveTimeoutBudgetMs = 0L
            val liveEligible = ws != null && ws.isLiveStreamHealthyForFinalize && networkUp &&
                (backupHasSpeech || hadPreviewAtComplete || committedBeforeFinish.isNotEmpty())

            com.princeniithompson.rapcha.data.ApiUsageRepository.refreshIfDayRolledOver()
            val offlineQuotaExhaustedInitially =
                com.princeniithompson.rapcha.data.ApiUsageRepository.usage.value.offlineRateLimited
            val shouldSpeculativelyEncode = backupHasSpeech && networkUp &&
                !(offlineQuotaExhaustedInitially && hadPreviewAtComplete)
            if (shouldSpeculativelyEncode) {
                // Start AAC encoding immediately on Done while waiting for Live.
                // If Live succeeds, we cancel & discard it; if fallback is needed, the file is ready.
                preEncodeDeferred = CoroutineScope(SupervisorJob() + Dispatchers.IO).async {
                    audioBackup.exportForFallback(isCancelled = { preEncodeCancelFlag.get() })
                }
            }

            if (liveEligible) {
                withContext(Dispatchers.IO) { sender.flush(LiveSink(ws)) }
                hadPreviewAtComplete = ws.hasReceivedLivePreview || interimSnapshot.isNotEmpty()
                val finalTimeout = GeminiLiveWebSocketClient.computeLiveFinalizeTimeoutMs(
                    recordingSeconds = durationSeconds,
                    smartMode = activeSmartMode,
                    hasLivePreview = hadPreviewAtComplete,
                    hasLocalBackup = backupHasSpeech,
                    lastInterimAgeMs = ws.currentLastInterimAgeMs()
                )
                liveTimeoutBudgetMs = finalTimeout
                liveText = ws.endActivityAndAwaitFinal(
                    timeoutMs = finalTimeout,
                    hasLocalBackup = backupHasSpeech
                ).trim()
                liveHealthy = !ws.endpointTimedOut && ws.finalSettledFromServer && liveText.isNotEmpty()
            } else if (ws != null && backupHasSpeech) {
                Log.i(
                    TAG,
                    "Skipping Live finalize wait (healthy=${ws.isLiveStreamHealthyForFinalize}, networkUp=$networkUp); jumping directly to batch fallback"
                )
            }
            if (liveHealthy) {
                preEncodeCancelFlag.set(true)
                preEncodeDeferred?.cancel()
            }
            val afterLiveAt = SystemClock.elapsedRealtime()
            // Snapshot Live finalize flags BEFORE ws.disconnect() so explicit cleanup can never
            // alter disconnect/timeout/queue telemetry.
            val wsDroppedAsNearSilent = ws?.lastPieceDroppedAsNearSilent == true
            val wsDisconnectedDuringFinalize = ws?.wasDisconnectedDuringFinalize == true
            val wsEndpointTimedOut = ws?.endpointTimedOut == true
            val wsServerConfirmedEmpty = ws?.serverConfirmedEmptyAfterEnd == true
            val wsQueueAtEndBytes = ws?.wsQueueBytesAtActivityEnd ?: 0L
            val wsQueueAtDoneBytes = ws?.wsQueueBytesAtFinalizeDone ?: 0L
            val wsLastInterimAgeMs = ws?.lastInterimAgeAtEndMs ?: -1L
            val wsPostEndFrames = ws?.postEndFramesSummary ?: "none"

            var finalText = liveText
            var usedBatchFallback = false
            var encodeMs = 0L
            var batchMs = 0L
            var batchMime = "none"
            var batchBytes = 0
            var batchHttpCode = 0
            var batchAttempts = 0
            val skipBatchBecauseLiveConfirmedEmpty = wsServerConfirmedEmpty &&
                liveText.isEmpty() &&
                interimSnapshot.isEmpty()
            com.princeniithompson.rapcha.data.ApiUsageRepository.refreshIfDayRolledOver()
            val offlineQuotaExhausted = com.princeniithompson.rapcha.data.ApiUsageRepository.usage.value.offlineRateLimited
            val skipBatchBecauseQuotaExhaustedWithPreview = offlineQuotaExhausted &&
                (liveText.isNotBlank() || interimSnapshot.isNotBlank())
            if (skipBatchBecauseQuotaExhaustedWithPreview) {
                Log.i(TAG, "Skipping batch fallback: daily offline quota already rate-limited (429); delivering live preview immediately")
            }
            if (!liveHealthy && !skipBatchBecauseLiveConfirmedEmpty && !skipBatchBecauseQuotaExhaustedWithPreview && backupHasSpeech && networkUp) {
                onBatchFallbackStarted()
                Log.i(
                    TAG,
                    "Live stream did not settle cleanly (setup=${ws?.setupComplete}, timedOut=${ws?.endpointTimedOut}); falling back to ${GeminiBatchTranscribeClient.MODEL}"
                )
                try {
                    ws?.disconnect()
                } catch (_: Exception) {
                }
                val encodeStartAt = SystemClock.elapsedRealtime()
                val exported = preEncodeDeferred?.await()
                    ?: withContext(Dispatchers.IO) { audioBackup.exportForFallback() }
                encodeMs = (SystemClock.elapsedRealtime() - encodeStartAt).coerceAtLeast(0L)
                if (exported != null) {
                    batchMime = exported.mimeType
                    batchBytes = exported.bytes.size
                    val topVocab = CustomVocabularyRepository.getTopVocabularyForGemini()
                    val batchStartAt = SystemClock.elapsedRealtime()
                    val batchResult = GeminiBatchTranscribeClient.transcribeDetailed(
                        apiKey = activeApiKey,
                        audioBytes = exported.bytes,
                        mimeType = exported.mimeType,
                        smartMode = activeSmartMode,
                        customVocabulary = topVocab
                    )
                    batchMs = (SystemClock.elapsedRealtime() - batchStartAt).coerceAtLeast(0L)
                    batchHttpCode = batchResult.lastHttpCode
                    batchAttempts = batchResult.attempts
                    val fallbackText = batchResult.text?.trim().orEmpty()
                    if (fallbackText.isNotEmpty()) {
                        finalText = fallbackText
                        usedBatchFallback = true
                    }
                }
            } else {
                preEncodeCancelFlag.set(true)
                preEncodeDeferred?.cancel()
            }
            val afterFallbackAt = SystemClock.elapsedRealtime()

            val reconciled = when {
                usedBatchFallback -> {
                    // Join batch output strictly with pre-Complete committed pieces (never raw timed-out interim).
                    reconcileFinalTranscript(committedBeforeFinish, finalText)
                }
                liveHealthy -> {
                    reconcileFinalTranscript(finalizedTranscript.toString(), finalText)
                }
                else -> {
                    // Emergency offline/error fallback: preserve best available live/interim words once.
                    val bestEmergency = finalText.ifBlank { interimSnapshot }
                    reconcileFinalTranscript(committedBeforeFinish, bestEmergency)
                }
            }
            if (reconciled.isNotEmpty()) {
                finalizedTranscript.clear()
                finalizedTranscript.append(reconciled)
            }
            interimTranscript = ""
            val text = getFullTranscriptText().ifBlank { finalText }

            val outcome = when {
                liveHealthy -> DictationSessionOutcome.LIVE_OK
                usedBatchFallback -> DictationSessionOutcome.BATCH_FALLBACK
                text.isNotEmpty() -> DictationSessionOutcome.EMERGENCY_INTERIM
                !backupHasSpeech -> DictationSessionOutcome.SILENT_SKIPPED
                else -> DictationSessionOutcome.EMPTY_RESULT
            }
            val reason = when {
                liveHealthy -> DictationFallbackReason.NONE_LIVE_OK
                !backupHasSpeech && text.isEmpty() -> DictationFallbackReason.NO_SPEECH_IN_BACKUP
                !networkUp -> DictationFallbackReason.NETWORK_OFFLINE_AT_COMPLETE
                !liveEligible -> when {
                    wsReconnectingAtComplete -> DictationFallbackReason.SOCKET_RECONNECTING_AT_COMPLETE
                    else -> DictationFallbackReason.SOCKET_NOT_READY_AT_COMPLETE
                }
                wsDroppedAsNearSilent -> DictationFallbackReason.LIVE_SILENCE_GATE_DROPPED
                wsDisconnectedDuringFinalize -> DictationFallbackReason.LIVE_DISCONNECTED_DURING_FINALIZE
                splitInProgressAtComplete && wsEndpointTimedOut -> DictationFallbackReason.SPLIT_COLLISION_AT_COMPLETE
                wsEndpointTimedOut && hadPreviewAtComplete -> DictationFallbackReason.LIVE_TIMEOUT_WITH_PREVIEW
                wsEndpointTimedOut -> DictationFallbackReason.LIVE_TIMEOUT_NO_PREVIEW
                else -> DictationFallbackReason.LIVE_EMPTY_SERVER_RESPONSE
            }
            if (telemetryRecordedForSession.compareAndSet(false, true)) {
                DictationTelemetryRepository.recordSession(
                    context = context,
                    event = DictationTelemetryEvent(
                        timestampMs = System.currentTimeMillis(),
                        outcome = outcome,
                        reason = reason,
                        audioSec = durationSeconds,
                        smartMode = activeSmartMode,
                        tailMs = (afterTailAt - finishStartedAt).coerceAtLeast(0L),
                        liveMs = (afterLiveAt - afterTailAt).coerceAtLeast(0L),
                        liveTimeoutBudgetMs = liveTimeoutBudgetMs,
                        encodeMs = encodeMs,
                        batchMs = batchMs,
                        totalMs = (afterFallbackAt - finishStartedAt).coerceAtLeast(0L),
                        hadPreview = hadPreviewAtComplete,
                        socketState = socketStateAtComplete,
                        wsReconnects = wsReconnectCount,
                        rmsMean = backupRmsMean,
                        rmsMax = backupRmsMax,
                        batchMime = batchMime,
                        batchBytes = batchBytes,
                        batchHttpCode = batchHttpCode,
                        batchAttempts = batchAttempts,
                        networkType = networkType,
                        wsQueueAtEndBytes = wsQueueAtEndBytes,
                        wsQueueAtDoneBytes = wsQueueAtDoneBytes,
                        lastInterimAgeMs = wsLastInterimAgeMs,
                        postEndFrames = wsPostEndFrames,
                        boostedRmsMean = backupBoostedRmsMean,
                        boostedRmsMax = backupBoostedRmsMax,
                        audioSource = audioSourceAtComplete
                    )
                )
            }

            Log.i(
                TAG,
                "Complete timing: tail_ms=${afterTailAt - finishStartedAt} live_ms=${afterLiveAt - afterTailAt} " +
                    "fallback_ms=${afterFallbackAt - afterLiveAt} total_ms=${afterFallbackAt - finishStartedAt} " +
                    "path=${when { liveHealthy -> "live"; usedBatchFallback -> "batch_fallback"; else -> "emergency_interim" }}"
            )
            onTranscriptUpdated(text)
            text
        } catch (e: Exception) {
            Log.e(TAG, "Error finishing manual activity", e)
            getFullTranscriptText()
        } finally {
            preEncodeCancelFlag.set(true)
            runCatching { preEncodeDeferred?.cancelAndJoin() }
            activeSessionId.incrementAndGet()
            isRecording = false
            activeCallerScope = null
            unregisterNetworkCallback()
            audioBackup.cleanup()
            try {
                ws?.disconnect()
            } catch (e: Exception) {
                Log.e(TAG, "Error disconnecting after activityEnd", e)
            }
            webSocketClient = null
            sessionJob?.cancel()
            sessionJob = null
            sender.reset()
            try {
                if (wl?.isHeld == true) wl.release()
            } catch (e: Exception) {
                Log.w(TAG, "Error releasing WakeLock", e)
            }
        }
    }

    private fun onSessionClockTick() {
        val client = webSocketClient
        val tick = sessionClock.onTick(
            sessionMs = durationSeconds * 1000L,
            singleConnection = client?.isSingleConnection() != false
        )
        if (tick.warn) {
            onSessionLimit("1 minute left in this session", false)
        }
        if (tick.armFinishAtPause) {
            finishAtNextPause = true
            if ((client?.currentPauseMs() ?: 0L) >= DictationPiecePlanner.PAUSE_MS) {
                onSessionLimit("Session ended at 10 minutes.", true)
            }
        }
        if (tick.hardStop) {
            onSessionLimit("Session ended at 10 minutes.", true)
        }
    }

    private fun appendPiece(piece: String) {
        val trimmed = piece.trim()
        if (trimmed.isEmpty()) return
        val current = finalizedTranscript.toString().trim()
        if (current == trimmed || current.endsWith(" $trimmed")) return
        val merged = TranscriptSeam.appendDeduplicated(current, trimmed)
        finalizedTranscript.clear()
        finalizedTranscript.append(merged)
    }

    fun getFullTranscriptText(): String {
        val finalized = finalizedTranscript.toString().trim()
        val interim = interimTranscript.trim()
        if (interim.isEmpty()) return finalized
        if (finalized.isEmpty()) return interim
        return TranscriptSeam.appendDeduplicated(finalized, interim)
    }

    fun clearTranscripts() {
        finalizedTranscript.clear()
        interimTranscript = ""
        onTranscriptUpdated("")
    }

    fun release() {
        val wasActive = isRecording || webSocketClient != null
        val wsSnapshot = webSocketClient
        if (wasActive &&
            sessionStartedAtElapsed > 0L &&
            telemetryRecordedForSession.compareAndSet(false, true)
        ) {
            refreshDurationFromClock()
            recordCancelledOrSkippedTelemetry(
                endedReason = "abandoned_release",
                audioSec = durationSeconds,
                hadPreview = (wsSnapshot?.hasReceivedLivePreview == true) || interimTranscript.isNotBlank(),
                socketState = wsSnapshot?.currentSocketStateLabel ?: "null",
                wsReconnects = wsSnapshot?.totalReconnectAttemptsInSession ?: 0,
                rmsMean = audioBackup.rmsMean.toInt(),
                rmsMax = audioBackup.rmsMax.toInt(),
                boostedRmsMean = audioBackup.boostedRmsMean.toInt(),
                boostedRmsMax = audioBackup.boostedRmsMax.toInt(),
                audioSource = audioRecorder.activeSourceTag,
                networkType = currentNetworkTypeLabel()
            )
        }
        activeSessionId.incrementAndGet()
        isRecording = false
        activeCallerScope = null
        unregisterNetworkCallback()
        FloatingBubbleManager.setNetworkProblem(false)
        durationJob?.cancel()
        durationJob = null
        sessionJob?.cancel()
        sessionJob = null
        sender.reset()
        audioBackup.cleanup()
        try {
            audioRecorder.stop()
            webSocketClient?.disconnect()
            webSocketClient = null
            if (wakeLock?.isHeld == true) wakeLock?.release()
            wakeLock = null
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing session manager", e)
        }
    }

    private fun isNetworkAvailableNow(): Boolean {
        return try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(network) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.isConnected == true
            }
        } catch (_: Throwable) {
            true
        }
    }

    private fun currentNetworkTypeLabel(): String {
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
                if (info == null || !info.isConnected) "NONE" else info.typeName.uppercase(java.util.Locale.US)
            }
        } catch (_: Throwable) {
            "UNKNOWN"
        }
    }

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (isRecording) {
                        webSocketClient?.notifyNetworkAvailable()
                    }
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    if (isRecording && networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        webSocketClient?.notifyNetworkAvailable()
                    }
                }
            }
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        } catch (_: Throwable) {
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.unregisterNetworkCallback(cb)
        } catch (_: Throwable) {
        }
    }
}

/**
 * Sends audio chunks strictly in capture order. A chunk goes straight out only when the
 * socket is ready and nothing is waiting; otherwise it joins the queue, and the queue is
 * flushed in order under the same lock. When the queue is full the oldest chunk is dropped.
 */
class OrderedAudioSender(private val capacity: Int) {
    interface Sink {
        val ready: Boolean
        fun send(chunk: ByteArray): Boolean
    }

    private val lock = Any()
    private val queue = ArrayDeque<ByteArray>()

    @Volatile var chunksSent: Int = 0
        private set
    @Volatile var bytesSent: Long = 0L
        private set
    @Volatile var dropped: Int = 0
        private set

    val queued: Int get() = synchronized(lock) { queue.size }

    fun reset() = synchronized(lock) {
        queue.clear()
        chunksSent = 0
        bytesSent = 0L
        dropped = 0
    }

    fun submit(chunk: ByteArray, sink: Sink?) = synchronized(lock) {
        if (sink != null && sink.ready) {
            drainLocked(sink)
            if (queue.isEmpty() && sink.send(chunk)) {
                chunksSent++
                bytesSent += chunk.size
                return@synchronized
            }
        }
        enqueueLocked(chunk)
    }

    fun flush(sink: Sink) = synchronized(lock) {
        if (sink.ready) drainLocked(sink)
    }

    private fun enqueueLocked(chunk: ByteArray) {
        while (queue.size >= capacity) {
            queue.pollFirst()
            dropped++
        }
        queue.addLast(chunk)
    }

    private fun drainLocked(sink: Sink) {
        while (true) {
            val next = queue.peekFirst() ?: return
            if (!sink.send(next)) return
            queue.pollFirst()
            chunksSent++
            bytesSent += next.size
        }
    }
}
