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
import com.princeniithompson.rapcha.diagnostics.DeviceDiagnosticsCollector
import com.princeniithompson.rapcha.diagnostics.DictationFallbackReason
import com.princeniithompson.rapcha.diagnostics.DictationSessionOutcome
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryEvent
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository
import com.princeniithompson.rapcha.diagnostics.SessionNetworkTracker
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
        /** A talk shorter than this that has no words was a tap, a cough or a noise. */
        internal const val SHORT_TALK_MS = 5_000L

        /** True when Google itself says that a short talk has no words. Then a retry cannot help. */
        internal fun hadNoWords(totalMs: Long, liveSaidEmpty: Boolean, offlineHttpCode: Int): Boolean =
            totalMs < SHORT_TALK_MS && (liveSaidEmpty || offlineHttpCode in 200..299)

        private const val TAG = "FloatingDictationMgr"
        const val MIC_ERROR_PREFIX = "MICROPHONE_ERROR:"
        /** ~60 s of 50 ms chunks held while the socket connects or reconnects (spills to disk past ~5s). */
        const val MAX_AUDIO_QUEUE_CHUNKS = 1200
        /** Mic keeps reading this long after Complete so the last word is not clipped. */
        const val COMPLETE_TAIL_MS = 120L
        /** Free-tier soft reserve: at 22/25 or more offline uses, skip Option (b) recheck and keep audio for Retry. */
        const val OPTION_B_OFFLINE_QUOTA_GUARD = 22

        internal fun elapsedSeconds(startedAtElapsed: Long, nowElapsed: Long): Int {
            if (startedAtElapsed <= 0L) return 0
            return ((nowElapsed - startedAtElapsed).coerceAtLeast(0L) / 1000L).toInt()
        }

        internal fun reconcileFinalTranscript(
            accumulated: String,
            endpointFinal: String,
            afterReconnect: Boolean = false
        ): String {
            return TranscriptSeam.appendDeduplicated(
                existing = accumulated,
                next = endpointFinal,
                allowSingleWordOverlap = afterReconnect,
                allowFuzzySeam = afterReconnect
            )
        }

        internal fun shouldProtectOfflineQuotaForRecheck(
            usage: com.princeniithompson.rapcha.data.ApiUsageSnapshot
        ): Boolean {
            if (usage.offlineUnlimited || usage.offlinePaidOverflow) return false
            if (usage.offlineRateLimited) return true
            return usage.offlineUsed >= OPTION_B_OFFLINE_QUOTA_GUARD
        }

        internal fun hasPossibleTranscriptGap(
            hadUnconfirmedFailedReconnect: Boolean,
            queueOverflowed: Boolean,
            hadReplayNoOverlap: Boolean
        ): Boolean = hadUnconfirmedFailedReconnect || queueOverflowed || hadReplayNoOverlap

        internal fun determinePossibleGapTrigger(
            hadUnconfirmedFailedReconnect: Boolean,
            queueOverflowed: Boolean,
            hadReplayNoOverlap: Boolean
        ): String {
            val triggers = ArrayList<String>(3)
            if (hadUnconfirmedFailedReconnect) triggers.add("reconn_fail")
            if (queueOverflowed) triggers.add("overflow")
            if (hadReplayNoOverlap) triggers.add("no_overlap")
            return if (triggers.isEmpty()) "none" else triggers.joinToString("+")
        }
    }

    private var sessionStartedAtElapsed = 0L

    /** Ordered audio sender with 60s disk-spilled queue, disk rollback, gentle 5x catch-up, and 80% offline vibration. */
    private val sender = OrderedAudioSender(
        capacity = MAX_AUDIO_QUEUE_CHUNKS,
        spoolDir = context.applicationContext.cacheDir,
        onOfflineQueueNearFull = {
            if (isRecording) {
                triggerQuietQueueNearFullVibration()
            }
        }
    )
    /** Complete local PCM backup kept until final text is confirmed saved; feeds disk rollback and non-live fallback. */
    private val audioBackup = SessionAudioBackup(context.applicationContext)

    @Volatile private var webSocketClient: GeminiLiveWebSocketClient? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var activeApiKey: String = ""
    @Volatile private var activeSmartMode: Boolean = true
    @Volatile private var activeLanguageHint: com.princeniithompson.rapcha.core.DictationLanguageHint =
        com.princeniithompson.rapcha.core.DictationLanguageHint.AUTO

    private var sessionJob: CompletableJob? = null
    private var durationJob: Job? = null
    private var stopJob: Job? = null

    private val activeSessionId = AtomicLong(0L)
    private val telemetryRecordedForSession = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var activeCallerScope: CoroutineScope? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var sessionNetworkTracker: SessionNetworkTracker? = null
    @Volatile private var sessionStartHealth: DeviceDiagnosticsCollector.ThermalBatterySnapshot =
        DeviceDiagnosticsCollector.ThermalBatterySnapshot()
    @Volatile private var pendingBackupEventTs: Long = 0L
    @Volatile private var pendingBackupSessionGen: Long = 0L
    @Volatile private var pendingBackupPreservedForRetry: Boolean = false
    @Volatile private var pendingVaultEncodedM4aBytes: ByteArray? = null
    @Volatile private var pendingVaultAudioDurationMs: Long = 0L
    @Volatile private var hadReconnectInSession: Boolean = false
    @Volatile private var hadSuccessfulReconnectInSession: Boolean = false
    @Volatile private var failedReconnectUnconfirmedUntilOffset: Long = 0L
    @Volatile private var hadReplayNoOverlapAfterReconnect: Boolean = false
    @Volatile private var lastWordReceivedAtElapsedMs: Long = 0L
    @Volatile private var lastDisconnectVibrationAtElapsedMs: Long = 0L
    private val accumulatedRawHeard = StringBuilder()
    @Volatile private var currentPieceRawInterim: String = ""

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
     * so silent sessions dismiss cleanly. A quick tap on the ring is not a talk either.
     */
    val hasSpeechToProcess: Boolean
        get() = getFullTranscriptText().isNotBlank() || (hasLocalBackupSpeech && !audioBackup.isJustATap)

    /**
     * Google listened to the last short talk and found no words in it. Then nothing was lost, so there
     * is no warning and no Retry.
     */
    @Volatile
    var lastTalkHadNoWords: Boolean = false
        private set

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
                val offsetBefore = audioBackup.bytesWritten
                audioBackup.append(chunk)
                sender.submit(chunk, webSocketClient?.let(::LiveSink), audioByteOffset = offsetBefore)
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
        override val outboundQueueBytes: Long get() = ws.currentOutboundQueueBytes
        override fun send(chunk: ByteArray): Boolean = ws.sendAudioChunk(chunk, preBoosted = false)
        override fun send(chunk: ByteArray, preBoosted: Boolean): Boolean =
            ws.sendAudioChunk(chunk, preBoosted = preBoosted)
    }

    /**
     * Strong, slightly longer double-pulse vibration whenever the Live socket unexpectedly
     * disconnects mid-talk so the user immediately feels that Live dropped without looking.
     */
    private fun triggerSocketDisconnectVibration() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastDisconnectVibrationAtElapsedMs < 4_000L) return
        lastDisconnectVibrationAtElapsedMs = now
        try {
            val vibrator: android.os.Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.applicationContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? android.os.VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.applicationContext.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val timings = longArrayOf(0L, 180L, 90L, 220L)
                    val amplitudes = intArrayOf(0, 255, 0, 255)
                    vibrator.vibrate(
                        android.os.VibrationEffect.createWaveform(timings, amplitudes, -1)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(400L)
                }
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * One short, quiet vibration when the offline audio queue reaches ~80% full so the user
     * knows to wait for internet. Strictly no sound and no popup.
     */
    private fun triggerQuietQueueNearFullVibration() {
        try {
            val vibrator: android.os.Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.applicationContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? android.os.VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.applicationContext.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(
                        android.os.VibrationEffect.createOneShot(
                            45L,
                            android.os.VibrationEffect.DEFAULT_AMPLITUDE
                        )
                    )
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(45L)
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun startSession(
        context: Context,
        scope: CoroutineScope,
        apiKey: String,
        model: String,
        smartMode: Boolean,
        languageHint: com.princeniithompson.rapcha.core.DictationLanguageHint =
            com.princeniithompson.rapcha.core.DictationLanguageHint.AUTO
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
        accumulatedRawHeard.clear()
        currentPieceRawInterim = ""
        lastWordReceivedAtElapsedMs = 0L
        lastDisconnectVibrationAtElapsedMs = 0L
        pendingVaultEncodedM4aBytes = null
        pendingVaultAudioDurationMs = 0L
        sessionClock = DictationSessionClock()
        finishAtNextPause = false
        sessionStartedAtElapsed = SystemClock.elapsedRealtime()
        sessionStartHealth = DeviceDiagnosticsCollector.captureThermalAndBattery(context)
        telemetryRecordedForSession.set(false)
        durationSeconds = 0
        activeApiKey = apiKey
        activeSmartMode = smartMode
        activeLanguageHint = languageHint
        hadReconnectInSession = false
        hadSuccessfulReconnectInSession = false
        failedReconnectUnconfirmedUntilOffset = 0L
        hadReplayNoOverlapAfterReconnect = false
        pendingBackupPreservedForRetry = false
        sender.reset()
        if (pendingBackupEventTs != 0L) {
            // Preserve any unconfirmed backup from an earlier talk before starting a fresh file.
            audioBackup.keepAndDetachFile()
            pendingBackupEventTs = 0L
            pendingBackupSessionGen = 0L
        }
        audioBackup.startNewSession()
        lastTalkHadNoWords = false
        runCatching { sessionNetworkTracker?.finishAndSnapshot() }
        val tracker = SessionNetworkTracker(context.applicationContext)
        sessionNetworkTracker = tracker
        tracker.start()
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
                    sessionScope.launch(Dispatchers.IO) {
                        ws.setCatchUpInProgress(true)
                        try {
                            sender.flushPaced(
                                sink = LiveSink(ws),
                                onProgress = { ws.notifyCatchUpProgress() }
                            )
                        } finally {
                            ws.setCatchUpInProgress(false)
                        }
                    }
                }
            },
            onInterimTranscription = { text ->
                if (sessionId != activeSessionId.get()) return@GeminiLiveWebSocketClient
                val trimmed = text.trim()
                if (trimmed.isNotEmpty() && trimmed != interimTranscript.trim()) {
                    lastWordReceivedAtElapsedMs = SystemClock.elapsedRealtime()
                }
                if (trimmed.isNotEmpty()) {
                    currentPieceRawInterim = trimmed
                }
                interimTranscript = text
                onInterimReceived(text)
                onTranscriptUpdated(getFullTranscriptText())
            },
            onPieceCommitted = { piece ->
                if (sessionId != activeSessionId.get()) return@GeminiLiveWebSocketClient
                val rawPiece = currentPieceRawInterim.ifBlank { piece.trim() }
                appendRawHeardPiece(rawPiece)
                currentPieceRawInterim = ""
                if (piece.isNotBlank()) {
                    lastWordReceivedAtElapsedMs = SystemClock.elapsedRealtime()
                }
                appendPiece(piece)
                // Keep one complete recording for the entire talk (up to 10 minutes); never wipe
                // the full backup on mid-talk drops or piece commits.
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
                if (trimmed.isNotEmpty()) {
                    lastWordReceivedAtElapsedMs = SystemClock.elapsedRealtime()
                }
                val rawPiece = currentPieceRawInterim.ifBlank { trimmed }
                appendRawHeardPiece(rawPiece)
                currentPieceRawInterim = ""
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
            isNetworkAvailable = { isNetworkAvailableNow() },
            onNetReconnectEvent = { event, detail ->
                if (sessionId != activeSessionId.get()) return@GeminiLiveWebSocketClient
                val t = sessionNetworkTracker ?: return@GeminiLiveWebSocketClient
                when (event) {
                    "sock_drop" -> {
                        t.onSocketDropped(detail)
                        if (isRecording) {
                            triggerSocketDisconnectVibration()
                        }
                    }
                    "reconn_start" -> {
                        val sep = detail.indexOf(':')
                        val attempt = if (sep > 0) detail.substring(0, sep).toIntOrNull() ?: 1 else 1
                        val trigger = if (sep > 0) detail.substring(sep + 1) else detail
                        t.onReconnectStarted(attempt, trigger)
                    }
                    "reconn_ok" -> {
                        hadSuccessfulReconnectInSession = true
                        t.onReconnectSucceeded(detail.toLongOrNull() ?: -1L)
                    }
                    "reconn_fail" -> {
                        t.onReconnectFailed(detail)
                        if (sender.hasUnconfirmedAudio) {
                            val unconfirmedMark = maxOf(sender.sentAudioOffset, sender.submittedAudioOffset)
                            if (unconfirmedMark > failedReconnectUnconfirmedUntilOffset) {
                                failedReconnectUnconfirmedUntilOffset = unconfirmedMark
                            }
                        }
                    }
                }
            },
            onUnexpectedDisconnectDetailed = { socketReceivedText, pieceFrozen ->
                if (sessionId == activeSessionId.get() && isRecording) {
                    hadReconnectInSession = true
                    val preRollbackMark = maxOf(sender.sentAudioOffset, sender.submittedAudioOffset)
                    val rollback = sender.prepareRollbackAfterDrop(
                        socketReceivedText = socketReceivedText,
                        readFromDisk = { startByte, endByte -> audioBackup.readPcmSlice(startByte, endByte) }
                    )
                    if (!socketReceivedText && rollback.hadUnconfirmedAudio && preRollbackMark > failedReconnectUnconfirmedUntilOffset) {
                        failedReconnectUnconfirmedUntilOffset = preRollbackMark
                    }
                    sessionNetworkTracker?.onReconnectDetail(
                        replaySec = rollback.replayedSec,
                        dedupWords = 0,
                        frozen = pieceFrozen
                    )
                }
            },
            onConfirmedTextReceived = {
                if (sessionId == activeSessionId.get()) {
                    sender.onTextConfirmed()
                }
            },
            onSeamWordsDeduplicated = { removedWords ->
                if (sessionId == activeSessionId.get()) {
                    sessionNetworkTracker?.updateLastReconnectDedup(removedWords)
                    if (removedWords == 0 && hadSuccessfulReconnectInSession) {
                        hadReplayNoOverlapAfterReconnect = true
                    }
                }
            }
        )
        webSocketClient = client

        val customVocab = CustomVocabularyRepository.getTopVocabularyForGemini()
        try {
            client.connect(
                apiKey = apiKey,
                model = model,
                smartMode = smartMode,
                customVocabulary = customVocab,
                languageCodes = languageHint.toLanguageCodes()
            )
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
        val connectMsSnapshot = wsSnapshot?.lastConnectMs ?: -1L
        val rmsMeanSnapshot = audioBackup.rmsMean.toInt()
        val rmsMaxSnapshot = audioBackup.rmsMax.toInt()
        val boostedRmsMeanSnapshot = audioBackup.boostedRmsMean.toInt()
        val boostedRmsMaxSnapshot = audioBackup.boostedRmsMax.toInt()
        val audioSourceSnapshot = audioRecorder.activeSourceTag
        val trackerSnapshot = sessionNetworkTracker
        sessionNetworkTracker = null
        val is5gActive = trackerSnapshot?.is5gOverrideActive == true
        val netSnap = DeviceDiagnosticsCollector.captureNetwork(context, is5gOverrideActive = is5gActive)
        val netSummarySnapshot = trackerSnapshot?.finishAndSnapshot() ?: SessionNetworkTracker.Summary()
        val lateAudioBytesSnapshot = sender.lateBytesSent + (wsSnapshot?.heldAudioFlushedBytes ?: 0L)
        val lostAudioBytesSnapshot = sender.droppedBytes + sender.queuedBytes + (wsSnapshot?.heldAudioDiscardedBytes ?: 0L)
        val queueOverflowedSnapshot = sender.queueOverflowed
        val queueOverflowBytesSnapshot = sender.queueOverflowBytes
        val catchUpSendMsSnapshot = sender.catchUpSendMs
        val startHealthSnap = sessionStartHealth
        val endHealthSnap = DeviceDiagnosticsCollector.captureThermalAndBattery(context)
        refreshDurationFromClock()
        val audioSecSnapshot = durationSeconds

        var recordedEventTs = 0L
        if (startedAtSnapshot > 0L &&
            endedReason != "completed" &&
            !endedReason.startsWith("sandbox") &&
            telemetryRecordedForSession.compareAndSet(false, true)
        ) {
            recordedEventTs = recordCancelledOrSkippedTelemetry(
                endedReason = endedReason,
                audioSec = audioSecSnapshot,
                hadPreview = hadPreviewSnapshot,
                socketState = socketStateSnapshot,
                wsReconnects = maxOf(reconnectsSnapshot, netSummarySnapshot.reconnectAttempts),
                rmsMean = rmsMeanSnapshot,
                rmsMax = rmsMaxSnapshot,
                boostedRmsMean = boostedRmsMeanSnapshot,
                boostedRmsMax = boostedRmsMaxSnapshot,
                audioSource = audioSourceSnapshot,
                netSnap = netSnap,
                connectMs = connectMsSnapshot,
                startHealth = startHealthSnap,
                endHealth = endHealthSnap,
                netSummary = netSummarySnapshot,
                lateAudioBytes = lateAudioBytesSnapshot,
                lostAudioBytes = lostAudioBytesSnapshot,
                queueOverflowed = queueOverflowedSnapshot,
                queueOverflowBytes = queueOverflowBytesSnapshot,
                catchUpSendMs = catchUpSendMsSnapshot,
                fullBackupStatus = "deleted"
            )
        }

        val endedSessionGeneration = activeSessionId.incrementAndGet()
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
                if (recordedEventTs > 0L) {
                    recordAndSchedulePostEndCheck(recordedEventTs, endedSessionGeneration, ws, wl)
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
        netSnap: DeviceDiagnosticsCollector.NetworkSnapshot,
        connectMs: Long,
        startHealth: DeviceDiagnosticsCollector.ThermalBatterySnapshot,
        endHealth: DeviceDiagnosticsCollector.ThermalBatterySnapshot,
        netSummary: SessionNetworkTracker.Summary = SessionNetworkTracker.Summary(),
        lateAudioBytes: Long = 0L,
        lostAudioBytes: Long = 0L,
        queueOverflowed: Boolean = false,
        queueOverflowBytes: Long = 0L,
        catchUpSendMs: Long = 0L,
        fullBackupStatus: String = DeviceDiagnosticsCollector.UNKNOWN
    ): Long {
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
        val eventTs = System.currentTimeMillis()
        DictationTelemetryRepository.recordSession(
            context = context,
            event = DictationTelemetryEvent(
                timestampMs = eventTs,
                outcome = outcome,
                reason = reason,
                audioSec = audioSec,
                smartMode = activeSmartMode,
                languageHint = activeLanguageHint.shortTag,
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
                networkType = netSnap.transport,
                wsQueueAtEndBytes = 0L,
                wsQueueAtDoneBytes = 0L,
                lastInterimAgeMs = -1L,
                postEndFrames = endedReason,
                boostedRmsMean = boostedRmsMean,
                boostedRmsMax = boostedRmsMax,
                audioSource = audioSource,
                offlineSpeedKBps = -1.0,
                linkUpKbps = netSnap.estUpKbps ?: 0,
                signalStrengthDbm = netSnap.signalStrengthDbm,
                signalBars = netSnap.signalBars,
                cellularGen = netSnap.cellularGen,
                estUpKbps = netSnap.estUpKbps,
                estDownKbps = netSnap.estDownKbps,
                internetWorking = netSnap.internetWorking,
                airplaneMode = netSnap.airplaneMode,
                connectMs = connectMs,
                netDropCount = netSummary.dropCount,
                netReturnCount = netSummary.returnCount,
                netAirplaneEvents = netSummary.airplaneEvents,
                netOfflineMs = netSummary.offlineMs,
                netReconnectOk = netSummary.reconnectSuccesses,
                netReconnectFail = netSummary.reconnectFailures,
                lateAudioBytes = lateAudioBytes,
                lostAudioBytes = lostAudioBytes,
                netEvents = netSummary.events,
                netEventsOverflow = netSummary.overflowCount,
                thermalStart = startHealth.thermalStatus,
                thermalEnd = endHealth.thermalStatus,
                batteryTempStartC = startHealth.batteryTempC,
                batteryTempEndC = endHealth.batteryTempC,
                batteryPctEnd = endHealth.batteryPct,
                chargingEnd = endHealth.charging,
                queueOverflowed = queueOverflowed,
                queueOverflowBytes = queueOverflowBytes,
                catchUpSendMs = catchUpSendMs,
                fullBackupStatus = fullBackupStatus
            )
        )
        return eventTs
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
        onBatchFallbackStarted: () -> Unit = {},
        onRecheckStarted: () -> Unit = {},
        onFailedDictationSaved: (FailedDictationRetryManager.PendingRetryDictation) -> Unit = {}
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
        var recordedEventTimestampMs = 0L
        var deferBackupCleanupUntilSaved = false

        return try {
            val backupHasSpeech = audioBackup.hasSpeech
            val backupTotalMs = audioBackup.totalDurationMs
            val backupRmsMean = audioBackup.rmsMean.toInt()
            val backupRmsMax = audioBackup.rmsMax.toInt()
            val backupBoostedRmsMean = audioBackup.boostedRmsMean.toInt()
            val backupBoostedRmsMax = audioBackup.boostedRmsMax.toInt()
            val audioSourceAtComplete = audioRecorder.activeSourceTag
            val networkUp = isNetworkAvailableNow()
            val activeTracker = sessionNetworkTracker
            val netSnap = DeviceDiagnosticsCollector.captureNetwork(
                context = context,
                is5gOverrideActive = activeTracker?.is5gOverrideActive == true
            )
            val wsConnectMs = ws?.lastConnectMs ?: -1L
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
                withContext(Dispatchers.IO) {
                    ws.setCatchUpInProgress(true)
                    try {
                        sender.flushPaced(
                            sink = LiveSink(ws),
                            onProgress = { ws.notifyCatchUpProgress() }
                        )
                    } finally {
                        ws.setCatchUpInProgress(false)
                    }
                }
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
            val frozenPiecesAtFinish = ws?.frozenPiecesCount ?: 0
            val queueOverflowedNow = sender.queueOverflowed
            val hadUnconfirmedFailedReconnectNow = failedReconnectUnconfirmedUntilOffset > 0L &&
                sender.confirmedAudioOffset < failedReconnectUnconfirmedUntilOffset
            val hadReplayNoOverlapNow = hadReplayNoOverlapAfterReconnect
            val possibleGapTrigger = determinePossibleGapTrigger(
                hadUnconfirmedFailedReconnect = hadUnconfirmedFailedReconnectNow,
                queueOverflowed = queueOverflowedNow,
                hadReplayNoOverlap = hadReplayNoOverlapNow
            )
            val possibleGap = hasPossibleTranscriptGap(
                hadUnconfirmedFailedReconnect = hadUnconfirmedFailedReconnectNow,
                queueOverflowed = queueOverflowedNow,
                hadReplayNoOverlap = hadReplayNoOverlapNow
            )
            if (liveHealthy && !possibleGap) {
                preEncodeCancelFlag.set(true)
                preEncodeDeferred?.cancel()
            }
            val afterLiveAt = SystemClock.elapsedRealtime()
            // Snapshot Live finalize flags BEFORE ws.disconnect() so explicit cleanup can never
            // alter disconnect/timeout/queue telemetry.
            val wsDroppedAsNearSilent = ws?.lastPieceDroppedAsNearSilent == true
            val wsDisconnectedDuringFinalize = ws?.wasDisconnectedDuringFinalize == true
            val wsEndpointTimedOut = ws?.endpointTimedOut == true
            val wsStalledNoNewText = ws?.stalledNoNewTextAfterEnd == true
            val wsServerConfirmedEmpty = ws?.serverConfirmedEmptyAfterEnd == true
            val wsQueueAtEndBytes = ws?.wsQueueBytesAtActivityEnd ?: 0L
            val wsQueueAtDoneBytes = ws?.wsQueueBytesAtFinalizeDone ?: 0L
            val wsLastInterimAgeMs = ws?.lastInterimAgeAtEndMs ?: -1L
            val wsPostEndFrames = ws?.postEndFramesSummary ?: "none"
            val wsPiecesJoined = maxOf(1, ws?.committedPiecesCount ?: 0)

            var finalText = liveText
            var usedBatchFallback = false
            var usedOptionBRecheck = false
            var optionBUsedStatus = "no"
            var optionBLiveWordCount = -1
            var optionBOfflineWordCount = -1
            var saveAudioForRetryDueToQuota = false
            var encodeMs = 0L
            var batchMs = 0L
            var offlineUploadMs = -1L
            var offlineServerWaitMs = -1L
            var batchConnectMs = -1L
            var batchMime = "none"
            var batchBytes = 0
            var batchUploadedBytes = 0L
            var batchHttpCode = 0
            var batchErrorName = ""
            var batchAttempts = 0
            var offlineSpeedKBps = -1.0
            var exportedForFallback: SessionAudioBackup.ExportedAudio? = null
            val skipBatchBecauseLiveConfirmedEmpty = wsServerConfirmedEmpty &&
                liveText.isEmpty() &&
                interimSnapshot.isEmpty()
            com.princeniithompson.rapcha.data.ApiUsageRepository.refreshIfDayRolledOver()
            val usageAtFinish = com.princeniithompson.rapcha.data.ApiUsageRepository.usage.value
            val offlineQuotaExhausted = usageAtFinish.offlineRateLimited
            val skipBatchBecauseQuotaExhaustedWithPreview = offlineQuotaExhausted &&
                (liveText.isNotBlank() || interimSnapshot.isNotBlank())
            if (skipBatchBecauseQuotaExhaustedWithPreview) {
                Log.i(TAG, "Skipping batch fallback: daily offline quota already rate-limited (429); delivering live preview immediately")
            }
            if (!liveHealthy && !skipBatchBecauseLiveConfirmedEmpty && !skipBatchBecauseQuotaExhaustedWithPreview && backupHasSpeech && networkUp) {
                onBatchFallbackStarted()
                Log.i(
                    TAG,
                    "Live stream did not settle cleanly (setup=${ws?.setupComplete}, timedOut=${ws?.endpointTimedOut}, stall=$wsStalledNoNewText); falling back to ${GeminiBatchTranscribeClient.MODEL}"
                )
                try {
                    ws?.disconnect()
                } catch (_: Exception) {
                }
                val encodeStartAt = SystemClock.elapsedRealtime()
                val exported = preEncodeDeferred?.await()
                    ?: withContext(Dispatchers.IO) { audioBackup.exportForFallback() }
                encodeMs = (SystemClock.elapsedRealtime() - encodeStartAt).coerceAtLeast(0L)
                exportedForFallback = exported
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
                        customVocabulary = topVocab,
                        languageCodes = activeLanguageHint.toLanguageCodes()
                    )
                    batchMs = if (batchResult.totalCallMs > 0L) {
                        batchResult.totalCallMs
                    } else {
                        (SystemClock.elapsedRealtime() - batchStartAt).coerceAtLeast(0L)
                    }
                    offlineUploadMs = batchResult.uploadMs
                    offlineServerWaitMs = batchResult.serverWaitMs
                    batchConnectMs = batchResult.connectMs
                    batchUploadedBytes = batchResult.uploadedBytes
                    batchHttpCode = batchResult.lastHttpCode
                    batchErrorName = batchResult.errorName
                    batchAttempts = batchResult.attempts
                    offlineSpeedKBps = batchResult.uploadSpeedKBps
                    val fallbackText = batchResult.text?.trim().orEmpty()
                    if (fallbackText.isNotEmpty()) {
                        finalText = fallbackText
                        usedBatchFallback = true
                    }
                }
            } else if (liveHealthy && possibleGap && backupHasSpeech && !usedBatchFallback) {
                // Option (b) last resort: at most 1 offline recheck per rough talk when a possible
                // gap occurred (unconfirmed failed reconnect, queue overflow, or 0-word replay overlap).
                val quotaProtected = shouldProtectOfflineQuotaForRecheck(usageAtFinish)
                if (quotaProtected) {
                    // Rule #3: Offline uses >= 22/25 -> deliver Live text and keep full audio for Retry.
                    optionBUsedStatus = "skipped_quota"
                    saveAudioForRetryDueToQuota = true
                    Log.i(
                        TAG,
                        "Skipping Option (b) recheck due to quota guard (${usageAtFinish.offlineUsed}/${usageAtFinish.offlineLimit}, trigger=$possibleGapTrigger); delivering Live text and keeping audio for Retry"
                    )
                } else if (networkUp) {
                    onRecheckStarted()
                    val liveReconciledPreview = reconcileFinalTranscript(
                        accumulated = finalizedTranscript.toString(),
                        endpointFinal = liveText,
                        afterReconnect = hadReconnectInSession
                    )
                    optionBLiveWordCount = com.princeniithompson.rapcha.data.TranscriptPrivacy.wordCount(liveReconciledPreview)
                    optionBOfflineWordCount = 0
                    Log.i(
                        TAG,
                        "Rough talk had possible_gap (trigger=$possibleGapTrigger, live_word_count=$optionBLiveWordCount); running single Option (b) recheck"
                    )
                    try {
                        ws?.disconnect()
                    } catch (_: Exception) {
                    }
                    val encodeStartAt = SystemClock.elapsedRealtime()
                    val exported = preEncodeDeferred?.await()
                        ?: withContext(Dispatchers.IO) { audioBackup.exportForFallback() }
                    encodeMs = (SystemClock.elapsedRealtime() - encodeStartAt).coerceAtLeast(0L)
                    exportedForFallback = exported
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
                            customVocabulary = topVocab,
                            languageCodes = activeLanguageHint.toLanguageCodes()
                        )
                        batchMs = if (batchResult.totalCallMs > 0L) {
                            batchResult.totalCallMs
                        } else {
                            (SystemClock.elapsedRealtime() - batchStartAt).coerceAtLeast(0L)
                        }
                        offlineUploadMs = batchResult.uploadMs
                        offlineServerWaitMs = batchResult.serverWaitMs
                        batchConnectMs = batchResult.connectMs
                        batchUploadedBytes = batchResult.uploadedBytes
                        batchHttpCode = batchResult.lastHttpCode
                        batchErrorName = batchResult.errorName
                        batchAttempts = batchResult.attempts
                        offlineSpeedKBps = batchResult.uploadSpeedKBps
                        val recheckText = batchResult.text?.trim().orEmpty()
                        optionBOfflineWordCount = com.princeniithompson.rapcha.data.TranscriptPrivacy.wordCount(recheckText)
                        if (recheckText.isNotEmpty()) {
                            finalText = recheckText
                            usedBatchFallback = true
                            usedOptionBRecheck = true
                            optionBUsedStatus = "yes"
                        } else {
                            optionBUsedStatus = "failed"
                        }
                    } else {
                        optionBUsedStatus = "failed"
                    }
                } else {
                    preEncodeCancelFlag.set(true)
                    preEncodeDeferred?.cancel()
                }
            } else {
                preEncodeCancelFlag.set(true)
                preEncodeDeferred?.cancel()
            }
            val afterFallbackAt = SystemClock.elapsedRealtime()

            val reconciled = when {
                usedBatchFallback -> {
                    // Full session audio backup is never wiped mid-talk, so batch fallback /
                    // Option (b) recheck already transcribed the complete recording from start to finish.
                    finalText
                }
                liveHealthy -> {
                    reconcileFinalTranscript(
                        accumulated = finalizedTranscript.toString(),
                        endpointFinal = finalText,
                        afterReconnect = hadReconnectInSession
                    )
                }
                else -> {
                    // Emergency offline/error fallback: preserve best available live/interim words once.
                    val bestEmergency = finalText.ifBlank { interimSnapshot }
                    reconcileFinalTranscript(
                        accumulated = committedBeforeFinish,
                        endpointFinal = bestEmergency,
                        afterReconnect = hadReconnectInSession
                    )
                }
            }
            if (reconciled.isNotEmpty()) {
                finalizedTranscript.clear()
                finalizedTranscript.append(reconciled)
            }
            interimTranscript = ""
            val text = getFullTranscriptText().ifBlank { finalText }

            val outcome = when {
                usedOptionBRecheck -> DictationSessionOutcome.BATCH_FALLBACK
                liveHealthy -> DictationSessionOutcome.LIVE_OK
                usedBatchFallback -> DictationSessionOutcome.BATCH_FALLBACK
                text.isNotEmpty() -> DictationSessionOutcome.EMERGENCY_INTERIM
                !backupHasSpeech -> DictationSessionOutcome.SILENT_SKIPPED
                else -> DictationSessionOutcome.EMPTY_RESULT
            }
            val reason = when {
                usedOptionBRecheck -> DictationFallbackReason.OPTION_B_GAP_RECHECK
                liveHealthy -> DictationFallbackReason.NONE_LIVE_OK
                !backupHasSpeech && text.isEmpty() -> DictationFallbackReason.NO_SPEECH_IN_BACKUP
                !networkUp -> DictationFallbackReason.NETWORK_OFFLINE_AT_COMPLETE
                !liveEligible -> when {
                    wsReconnectingAtComplete -> DictationFallbackReason.SOCKET_RECONNECTING_AT_COMPLETE
                    else -> DictationFallbackReason.SOCKET_NOT_READY_AT_COMPLETE
                }
                wsDroppedAsNearSilent -> DictationFallbackReason.LIVE_SILENCE_GATE_DROPPED
                wsDisconnectedDuringFinalize -> DictationFallbackReason.LIVE_DISCONNECTED_DURING_FINALIZE
                wsStalledNoNewText -> DictationFallbackReason.LIVE_STALLED_2S_AFTER_COMPLETE
                splitInProgressAtComplete && wsEndpointTimedOut -> DictationFallbackReason.SPLIT_COLLISION_AT_COMPLETE
                wsEndpointTimedOut && hadPreviewAtComplete -> DictationFallbackReason.LIVE_TIMEOUT_WITH_PREVIEW
                wsEndpointTimedOut -> DictationFallbackReason.LIVE_TIMEOUT_NO_PREVIEW
                else -> DictationFallbackReason.LIVE_EMPTY_SERVER_RESPONSE
            }

            var savedRetryAudio = false
            val googleFoundNoWords = text.isBlank() && hadNoWords(
                totalMs = backupTotalMs,
                liveSaidEmpty = skipBatchBecauseLiveConfirmedEmpty,
                offlineHttpCode = batchHttpCode
            )
            lastTalkHadNoWords = googleFoundNoWords
            // Keep audio in FailedDictationRetryManager when:
            // (a) genuinely failed dictation (EMPTY_RESULT with speech), OR
            // (b) Option (b) recheck was skipped due to the >=22/25 offline quota guard so the
            //     user gets Live text now AND still has the complete audio saved for Retry.
            val shouldSaveRetryAudio = (outcome == DictationSessionOutcome.EMPTY_RESULT &&
                backupHasSpeech &&
                !googleFoundNoWords &&
                !skipBatchBecauseLiveConfirmedEmpty) ||
                (saveAudioForRetryDueToQuota && backupHasSpeech)
            if (shouldSaveRetryAudio) {
                val encodeForSaveStart = SystemClock.elapsedRealtime()
                val audioToKeep = exportedForFallback
                    ?: preEncodeDeferred?.await()
                    ?: withContext(Dispatchers.IO) { audioBackup.exportForFallback() }
                if (exportedForFallback == null && audioToKeep != null) {
                    encodeMs = (SystemClock.elapsedRealtime() - encodeForSaveStart).coerceAtLeast(0L)
                    batchMime = audioToKeep.mimeType
                    batchBytes = audioToKeep.bytes.size
                }
                if (audioToKeep != null) {
                    val saved = FailedDictationRetryManager.saveFailedAudio(
                        context = context,
                        exported = audioToKeep,
                        audioSec = durationSeconds,
                        smartMode = activeSmartMode,
                        encodeMs = encodeMs,
                        waitMs = (afterLiveAt - afterTailAt).coerceAtLeast(0L),
                        rawRmsMean = backupRmsMean,
                        rawRmsMax = backupRmsMax,
                        boostedRmsMean = backupBoostedRmsMean,
                        boostedRmsMax = backupBoostedRmsMax,
                        audioSource = audioSourceAtComplete
                    )
                    if (saved != null) {
                        savedRetryAudio = true
                        onFailedDictationSaved(saved)
                    }
                }
            }

            // Full audio backup lifecycle: NEVER delete audio before the final text is safely saved.
            val fullBackupStatusAtFinish = when {
                outcome == DictationSessionOutcome.SILENT_SKIPPED -> {
                    audioBackup.cleanup()
                    "deleted"
                }
                outcome == DictationSessionOutcome.EMPTY_RESULT -> {
                    if (savedRetryAudio) {
                        // Full audio was persisted into FailedDictationRetryManager; remove temp PCM.
                        audioBackup.cleanup()
                        "kept"
                    } else if (googleFoundNoWords) {
                        audioBackup.cleanup()
                        "deleted"
                    } else if (audioBackup.hasBackupFileOnDisk()) {
                        audioBackup.keepAndDetachFile()
                        "kept"
                    } else {
                        audioBackup.cleanup()
                        "deleted"
                    }
                }
                audioBackup.hasBackupFileOnDisk() -> {
                    audioBackup.sealWithoutDeleting()
                    deferBackupCleanupUntilSaved = true
                    pendingBackupPreservedForRetry = savedRetryAudio
                    "kept"
                }
                else -> {
                    audioBackup.cleanup()
                    if (savedRetryAudio) "kept" else "deleted"
                }
            }

            val waitingMs = (afterLiveAt - afterTailAt).coerceAtLeast(0L)
            val totalFinalizeMs = (afterFallbackAt - finishStartedAt).coerceAtLeast(0L)
            val endHealth = DeviceDiagnosticsCollector.captureThermalAndBattery(context)
            val sessionConnectMs = when {
                wsConnectMs >= 0L -> wsConnectMs
                batchConnectMs >= 0L -> batchConnectMs
                else -> -1L
            }
            val trackerAtFinish = sessionNetworkTracker
            sessionNetworkTracker = null
            val netSummary = trackerAtFinish?.finishAndSnapshot() ?: SessionNetworkTracker.Summary()
            val lateAudioBytes = sender.lateBytesSent + (ws?.heldAudioFlushedBytes ?: 0L)
            val unsentQueuedBytes = sender.queuedBytes
            val lostAudioBytes = sender.droppedBytes +
                (ws?.heldAudioDiscardedBytes ?: 0L) +
                if (!liveHealthy && !usedBatchFallback) unsentQueuedBytes else 0L
            val queueOverflowed = sender.queueOverflowed
            val queueOverflowBytes = sender.queueOverflowBytes
            val catchUpSendMs = sender.catchUpSendMs
            val totalReconnects = maxOf(wsReconnectCount, netSummary.reconnectAttempts)
            val sessionLastSpeechMs = audioBackup.lastSpeechMs
            val sessionTotalAudioMs = audioBackup.totalDurationMs.takeIf { it > 0L } ?: (durationSeconds * 1000L)
            val sessionLastWordMs = if (lastWordReceivedAtElapsedMs > 0L && sessionStartedAtElapsed > 0L) {
                (lastWordReceivedAtElapsedMs - sessionStartedAtElapsed).coerceAtLeast(0L)
            } else {
                -1L
            }
            val accuracyCaptureEnabled = com.princeniithompson.rapcha.diagnostics.AccuracyAudioVault.isEnabled(context)
            val rawHeardForLog = if (accuracyCaptureEnabled) {
                buildFullRawHeardText(fallbackText = interimSnapshot.ifBlank { liveText })
            } else {
                ""
            }
            val finalOutputForLog = if (accuracyCaptureEnabled) text else ""
            val initialDeliveryTarget = if (text.isBlank()) "none" else "pending"
            val exportedM4aForVault = exportedForFallback?.takeIf { it.mimeType == "audio/mp4" }?.bytes
            if (deferBackupCleanupUntilSaved) {
                pendingVaultEncodedM4aBytes = exportedM4aForVault
                pendingVaultAudioDurationMs = sessionTotalAudioMs
            }

            if (telemetryRecordedForSession.compareAndSet(false, true)) {
                val eventTs = System.currentTimeMillis()
                recordedEventTimestampMs = eventTs
                // If session failed with speech and isn't deferred to confirmFinalTextSaved, archive M4A now.
                if (!deferBackupCleanupUntilSaved && accuracyCaptureEnabled && backupHasSpeech && exportedM4aForVault != null) {
                    com.princeniithompson.rapcha.diagnostics.AccuracyAudioVault.enqueueCaptureFromPcm(
                        context = context,
                        sessionTimestampMs = eventTs,
                        pcmFile = null,
                        durationMs = sessionTotalAudioMs,
                        alreadyEncodedM4aBytes = exportedM4aForVault,
                        onNearFullTriggered = { DictationAlerts.accuracyLogNearFull(context) }
                    )
                }
                DictationTelemetryRepository.recordSession(
                    context = context,
                    event = DictationTelemetryEvent(
                        timestampMs = eventTs,
                        outcome = outcome,
                        reason = reason,
                        audioSec = durationSeconds,
                        smartMode = activeSmartMode,
                        languageHint = activeLanguageHint.shortTag,
                        tailMs = (afterTailAt - finishStartedAt).coerceAtLeast(0L),
                        liveMs = waitingMs,
                        liveTimeoutBudgetMs = liveTimeoutBudgetMs,
                        encodeMs = encodeMs,
                        batchMs = batchMs,
                        totalMs = totalFinalizeMs,
                        hadPreview = hadPreviewAtComplete,
                        socketState = socketStateAtComplete,
                        wsReconnects = totalReconnects,
                        rmsMean = backupRmsMean,
                        rmsMax = backupRmsMax,
                        batchMime = batchMime,
                        batchBytes = batchBytes,
                        batchHttpCode = batchHttpCode,
                        batchAttempts = batchAttempts,
                        networkType = netSnap.transport,
                        wsQueueAtEndBytes = wsQueueAtEndBytes,
                        wsQueueAtDoneBytes = wsQueueAtDoneBytes,
                        lastInterimAgeMs = wsLastInterimAgeMs,
                        postEndFrames = if (batchErrorName.isBlank()) {
                            wsPostEndFrames
                        } else {
                            "$wsPostEndFrames,error=$batchErrorName"
                        },
                        boostedRmsMean = backupBoostedRmsMean,
                        boostedRmsMax = backupBoostedRmsMax,
                        audioSource = audioSourceAtComplete,
                        offlineSpeedKBps = offlineSpeedKBps,
                        linkUpKbps = netSnap.estUpKbps ?: 0,
                        offlineUploadMs = offlineUploadMs,
                        offlineServerWaitMs = offlineServerWaitMs,
                        signalStrengthDbm = netSnap.signalStrengthDbm,
                        signalBars = netSnap.signalBars,
                        cellularGen = netSnap.cellularGen,
                        estUpKbps = netSnap.estUpKbps,
                        estDownKbps = netSnap.estDownKbps,
                        internetWorking = netSnap.internetWorking,
                        airplaneMode = netSnap.airplaneMode,
                        connectMs = sessionConnectMs,
                        batchUploadedBytes = batchUploadedBytes,
                        netDropCount = netSummary.dropCount,
                        netReturnCount = netSummary.returnCount,
                        netAirplaneEvents = netSummary.airplaneEvents,
                        netOfflineMs = netSummary.offlineMs,
                        netReconnectOk = netSummary.reconnectSuccesses,
                        netReconnectFail = netSummary.reconnectFailures,
                        lateAudioBytes = lateAudioBytes,
                        lostAudioBytes = lostAudioBytes,
                        netEvents = netSummary.events,
                        netEventsOverflow = netSummary.overflowCount,
                        thermalStart = sessionStartHealth.thermalStatus,
                        thermalEnd = endHealth.thermalStatus,
                        batteryTempStartC = sessionStartHealth.batteryTempC,
                        batteryTempEndC = endHealth.batteryTempC,
                        batteryPctEnd = endHealth.batteryPct,
                        chargingEnd = endHealth.charging,
                        queueOverflowed = queueOverflowed,
                        queueOverflowBytes = queueOverflowBytes,
                        catchUpSendMs = catchUpSendMs,
                        fullBackupStatus = fullBackupStatusAtFinish,
                        piecesJoined = wsPiecesJoined,
                        frozenPiecesCount = frozenPiecesAtFinish,
                        possibleGap = possibleGap,
                        optionBUsed = optionBUsedStatus,
                        optionBTrigger = possibleGapTrigger,
                        optionBLiveWordCount = optionBLiveWordCount,
                        optionBOfflineWordCount = optionBOfflineWordCount,
                        rawHeardText = rawHeardForLog,
                        finalDeliveredText = finalOutputForLog,
                        deliveryTarget = initialDeliveryTarget,
                        socketTimedOut = wsEndpointTimedOut,
                        lastSpeechMs = sessionLastSpeechMs,
                        lastWordMs = sessionLastWordMs
                    )
                )
            }

            Log.i(
                TAG,
                "Complete timing: tail_ms=${afterTailAt - finishStartedAt} waiting_ms=$waitingMs " +
                    "encode_ms=$encodeMs upload=${DeviceDiagnosticsCollector.formatMsOrUnknown(offlineUploadMs)} " +
                    "server_wait=${DeviceDiagnosticsCollector.formatMsOrUnknown(offlineServerWaitMs)} " +
                    "total_ms=$totalFinalizeMs size=${DeviceDiagnosticsCollector.formatAudioSizeOrUnknown(batchBytes)} " +
                    "speed=${DeviceDiagnosticsCollector.formatSpeedKBpsOrUnknown(offlineSpeedKBps)} " +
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
            val endedSessionGeneration = activeSessionId.incrementAndGet()
            isRecording = false
            activeCallerScope = null
            runCatching { sessionNetworkTracker?.finishAndSnapshot() }
            sessionNetworkTracker = null
            unregisterNetworkCallback()
            if (deferBackupCleanupUntilSaved) {
                pendingBackupEventTs = recordedEventTimestampMs
                pendingBackupSessionGen = endedSessionGeneration
            } else {
                pendingBackupEventTs = 0L
                pendingBackupSessionGen = 0L
                audioBackup.cleanup()
            }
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
            if (recordedEventTimestampMs > 0L) {
                recordAndSchedulePostEndCheck(recordedEventTimestampMs, endedSessionGeneration, ws, wl)
            }
        }
    }

    /**
     * Confirms whether the final transcript from the last completed talk was safely saved/injected.
     * Archives the full session audio into [com.princeniithompson.rapcha.diagnostics.AccuracyAudioVault]
     * in the background when Accuracy Capture is ON, then deletes the temporary PCM backup ONLY
     * after [saved] is true; otherwise keeps the full recording on disk so it is not lost.
     */
    fun confirmFinalTextSaved(
        saved: Boolean,
        finalDeliveredText: String? = null,
        deliveryTarget: String? = null
    ) {
        val eventTs = pendingBackupEventTs
        val expectedGen = pendingBackupSessionGen
        val preservedForRetry = pendingBackupPreservedForRetry
        val encodedM4a = pendingVaultEncodedM4aBytes
        val audioDurationMs = pendingVaultAudioDurationMs
        pendingBackupEventTs = 0L
        pendingBackupSessionGen = 0L
        pendingBackupPreservedForRetry = false
        pendingVaultEncodedM4aBytes = null
        pendingVaultAudioDurationMs = 0L
        if (expectedGen == 0L || expectedGen != activeSessionId.get()) {
            return
        }
        val accuracyEnabled = com.princeniithompson.rapcha.diagnostics.AccuracyAudioVault.isEnabled(context)
        val loggedFinalText = if (accuracyEnabled) finalDeliveredText else null
        if (saved) {
            if (accuracyEnabled && eventTs > 0L) {
                val detachedPcm = if (expectedGen == activeSessionId.get() && !isRecording) {
                    audioBackup.keepAndDetachFile()
                } else {
                    null
                }
                if (detachedPcm != null || encodedM4a != null) {
                    com.princeniithompson.rapcha.diagnostics.AccuracyAudioVault.enqueueCaptureFromPcm(
                        context = context,
                        sessionTimestampMs = eventTs,
                        pcmFile = detachedPcm,
                        durationMs = audioDurationMs,
                        alreadyEncodedM4aBytes = encodedM4a,
                        onNearFullTriggered = { DictationAlerts.accuracyLogNearFull(context) }
                    )
                }
            } else {
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    if (expectedGen == activeSessionId.get() && !isRecording) {
                        audioBackup.cleanup()
                    }
                }
            }
            if (eventTs > 0L) {
                DictationTelemetryRepository.updateSessionDeliveryResult(
                    context = context,
                    eventTimestampMs = eventTs,
                    finalDeliveredText = loggedFinalText,
                    deliveryTarget = deliveryTarget,
                    backupStatus = if (preservedForRetry) null else "deleted"
                )
            }
        } else {
            audioBackup.keepAndDetachFile()
            if (eventTs > 0L) {
                DictationTelemetryRepository.updateSessionDeliveryResult(
                    context = context,
                    eventTimestampMs = eventTs,
                    finalDeliveredText = loggedFinalText,
                    deliveryTarget = deliveryTarget ?: "failed",
                    backupStatus = "kept"
                )
            }
        }
    }

    private fun appendRawHeardPiece(piece: String) {
        val trimmed = piece.trim()
        if (trimmed.isEmpty()) return
        val current = accumulatedRawHeard.toString().trim()
        if (current == trimmed || current.endsWith(" $trimmed")) return
        val merged = TranscriptSeam.appendDeduplicated(
            existing = current,
            next = trimmed,
            allowSingleWordOverlap = hadReconnectInSession,
            allowFuzzySeam = hadReconnectInSession
        )
        accumulatedRawHeard.clear()
        accumulatedRawHeard.append(merged)
    }

    private fun buildFullRawHeardText(fallbackText: String): String {
        val acc = accumulatedRawHeard.toString().trim()
        val cur = currentPieceRawInterim.trim()
        val combined = when {
            acc.isEmpty() -> cur
            cur.isEmpty() -> acc
            acc == cur || acc.endsWith(" $cur") -> acc
            else -> TranscriptSeam.appendDeduplicated(
                existing = acc,
                next = cur,
                allowSingleWordOverlap = hadReconnectInSession,
                allowFuzzySeam = hadReconnectInSession
            )
        }
        return combined.ifBlank { fallbackText.trim() }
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
        val merged = TranscriptSeam.appendDeduplicated(
            existing = current,
            next = trimmed,
            allowSingleWordOverlap = hadReconnectInSession,
            allowFuzzySeam = hadReconnectInSession
        )
        finalizedTranscript.clear()
        finalizedTranscript.append(merged)
    }

    fun getFullTranscriptText(): String {
        val finalized = finalizedTranscript.toString().trim()
        val interim = interimTranscript.trim()
        if (interim.isEmpty()) return finalized
        if (finalized.isEmpty()) return interim
        return TranscriptSeam.appendDeduplicated(
            existing = finalized,
            next = interim,
            allowSingleWordOverlap = hadReconnectInSession,
            allowFuzzySeam = hadReconnectInSession
        )
    }

    fun clearTranscripts() {
        finalizedTranscript.clear()
        interimTranscript = ""
        onTranscriptUpdated("")
    }

    fun release() {
        val wasActive = isRecording || webSocketClient != null
        val wsSnapshot = webSocketClient
        val wlSnapshot = wakeLock
        val trackerAtRelease = sessionNetworkTracker
        sessionNetworkTracker = null
        val is5gRelease = trackerAtRelease?.is5gOverrideActive == true
        val netSummaryRelease = trackerAtRelease?.finishAndSnapshot() ?: SessionNetworkTracker.Summary()
        val lateReleaseBytes = sender.lateBytesSent + (wsSnapshot?.heldAudioFlushedBytes ?: 0L)
        val lostReleaseBytes = sender.droppedBytes + sender.queuedBytes + (wsSnapshot?.heldAudioDiscardedBytes ?: 0L)
        var recordedEventTs = 0L
        if (wasActive &&
            sessionStartedAtElapsed > 0L &&
            telemetryRecordedForSession.compareAndSet(false, true)
        ) {
            refreshDurationFromClock()
            recordedEventTs = recordCancelledOrSkippedTelemetry(
                endedReason = "abandoned_release",
                audioSec = durationSeconds,
                hadPreview = (wsSnapshot?.hasReceivedLivePreview == true) || interimTranscript.isNotBlank(),
                socketState = wsSnapshot?.currentSocketStateLabel ?: "null",
                wsReconnects = maxOf(wsSnapshot?.totalReconnectAttemptsInSession ?: 0, netSummaryRelease.reconnectAttempts),
                rmsMean = audioBackup.rmsMean.toInt(),
                rmsMax = audioBackup.rmsMax.toInt(),
                boostedRmsMean = audioBackup.boostedRmsMean.toInt(),
                boostedRmsMax = audioBackup.boostedRmsMax.toInt(),
                audioSource = audioRecorder.activeSourceTag,
                netSnap = DeviceDiagnosticsCollector.captureNetwork(context, is5gOverrideActive = is5gRelease),
                connectMs = wsSnapshot?.lastConnectMs ?: -1L,
                startHealth = sessionStartHealth,
                endHealth = DeviceDiagnosticsCollector.captureThermalAndBattery(context),
                netSummary = netSummaryRelease,
                lateAudioBytes = lateReleaseBytes,
                lostAudioBytes = lostReleaseBytes,
                queueOverflowed = sender.queueOverflowed,
                queueOverflowBytes = sender.queueOverflowBytes,
                catchUpSendMs = sender.catchUpSendMs,
                fullBackupStatus = if (pendingBackupEventTs != 0L) "kept" else "deleted"
            )
        }
        val endedSessionGeneration = activeSessionId.incrementAndGet()
        isRecording = false
        activeCallerScope = null
        unregisterNetworkCallback()
        FloatingBubbleManager.setNetworkProblem(false)
        durationJob?.cancel()
        durationJob = null
        sessionJob?.cancel()
        sessionJob = null
        sender.reset()
        if (pendingBackupEventTs != 0L) {
            audioBackup.keepAndDetachFile()
            pendingBackupEventTs = 0L
            pendingBackupSessionGen = 0L
        } else {
            audioBackup.cleanup()
        }
        try {
            audioRecorder.stop()
            webSocketClient?.disconnect()
            webSocketClient = null
            if (wakeLock?.isHeld == true) wakeLock?.release()
            wakeLock = null
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing session manager", e)
        }
        if (recordedEventTs > 0L) {
            recordAndSchedulePostEndCheck(recordedEventTs, endedSessionGeneration, wsSnapshot, wlSnapshot)
        }
    }

    private data class PostEndResourceCheck(
        val mic: String,
        val socket: String,
        val wakeLock: String,
        val bubbleAnim: String
    )

    private fun capturePostEndResources(
        wsRef: GeminiLiveWebSocketClient?,
        wlRef: PowerManager.WakeLock?
    ): PostEndResourceCheck {
        val micRunning = if (audioRecorder.isMicRunning) "yes" else "no"
        val socketRunning = if (wsRef?.isSocketStillOpen == true || webSocketClient?.isSocketStillOpen == true) {
            "yes"
        } else {
            "no"
        }
        val wakeLockHeld = if (wlRef?.isHeld == true || wakeLock?.isHeld == true) "yes" else "no"
        val svc = com.princeniithompson.rapcha.service.FloatingBubbleService.instance
        val bubbleAnimRunning = when {
            svc != null -> if (svc.isBubbleAnimationRunning()) "yes" else "no"
            com.princeniithompson.rapcha.ui.components.overlay.PixelGlowAnimationTracker.isRunning -> "yes"
            else -> DeviceDiagnosticsCollector.UNKNOWN
        }
        return PostEndResourceCheck(
            mic = micRunning,
            socket = socketRunning,
            wakeLock = wakeLockHeld,
            bubbleAnim = bubbleAnimRunning
        )
    }

    private fun recordAndSchedulePostEndCheck(
        eventTimestampMs: Long,
        endedSessionGeneration: Long,
        wsRef: GeminiLiveWebSocketClient?,
        wlRef: PowerManager.WakeLock?
    ) {
        if (eventTimestampMs <= 0L) return
        val immediate = capturePostEndResources(wsRef, wlRef)
        DictationTelemetryRepository.updateSessionPostEndCheck(
            context = context,
            eventTimestampMs = eventTimestampMs,
            micRunning = immediate.mic,
            socketRunning = immediate.socket,
            wakeLockHeld = immediate.wakeLock,
            bubbleAnimRunning = immediate.bubbleAnim
        )
        mainHandler.postDelayed({
            if (activeSessionId.get() != endedSessionGeneration) return@postDelayed
            val settled = capturePostEndResources(wsRef, wlRef)
            DictationTelemetryRepository.updateSessionPostEndCheck(
                context = context,
                eventTimestampMs = eventTimestampMs,
                micRunning = settled.mic,
                socketRunning = settled.socket,
                wakeLockHeld = settled.wakeLock,
                bubbleAnimRunning = settled.bubbleAnim
            )
        }, 1200L)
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
