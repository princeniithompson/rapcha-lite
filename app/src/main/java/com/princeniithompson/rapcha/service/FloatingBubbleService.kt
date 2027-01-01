package com.princeniithompson.rapcha.service

import android.Manifest
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.princeniithompson.rapcha.MainActivity
import com.princeniithompson.rapcha.core.ApiConfig
import com.princeniithompson.rapcha.data.ConnectionState
import com.princeniithompson.rapcha.data.CustomVocabularyRepository
import com.princeniithompson.rapcha.data.DiagnosticType
import com.princeniithompson.rapcha.service.floating.BubbleChromeStyle
import com.princeniithompson.rapcha.service.floating.DictationAlerts
import com.princeniithompson.rapcha.service.floating.FailedDictationRetryManager
import com.princeniithompson.rapcha.service.floating.FailedTalkRunner
import com.princeniithompson.rapcha.service.floating.FloatingDictationSessionManager
import com.princeniithompson.rapcha.service.floating.FloatingNotificationManager
import com.princeniithompson.rapcha.service.floating.FloatingOverlayWindowManager
import com.princeniithompson.rapcha.service.floating.FloatingTextInjector
import com.princeniithompson.rapcha.service.floating.InternetWatch
import com.princeniithompson.rapcha.service.floating.RapchaTextInserter
import com.princeniithompson.rapcha.service.floating.RingRules
import com.princeniithompson.rapcha.ui.components.overlay.PixelGlowFinishSignal
import com.princeniithompson.rapcha.ui.components.overlay.PixelGlowFinishStage
import com.princeniithompson.rapcha.websocket.GeminiLiveWebSocketClient
import com.princeniithompson.rapcha.websocket.InterimPreviewMonitor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Coordinator service for the floating voice bubble.
 *
 * v25 lean path: bubble tap -> 16 kHz mic -> one SMART Gemini Live socket -> Complete ->
 * finishActivityAndAwaitTranscript -> FloatingTextInjector.injectReporting -> collapse.
 * No app detection, no polish stages, no Safe Mode, no retry clips, no history.
 */
class FloatingBubbleService : Service() {

    enum class RingTap { HIDE, CONTINUE }

    companion object {
        private const val TAG = "FloatingBubbleService"
        const val ACTION_SHOW = "com.princeniithompson.rapcha.action.SHOW_BUBBLE"
        const val ACTION_RESTORE = "com.princeniithompson.rapcha.action.RESTORE_BUBBLE"
        const val ACTION_REPAIR_A11Y = "com.princeniithompson.rapcha.action.REPAIR_A11Y"
        const val EXTRA_START_SOURCE = "start_source"

        var instance: FloatingBubbleService? = null
            private set

        @Suppress("UNUSED_PARAMETER")
        internal fun decideRingTap(
            recording: Boolean,
            keyboardVisible: Boolean,
            fieldFocused: Boolean,
            alwaysOnScreen: Boolean = false
        ): RingTap {
            if (alwaysOnScreen) return RingTap.CONTINUE
            // A blinking cursor with no keyboard is the same as nothing focused: hide, don't start.
            return if (!recording && !keyboardVisible) RingTap.HIDE else RingTap.CONTINUE
        }

        /** Field focus alone does not start a session unless Always on Screen is active. */
        internal fun startsRecordingOnTap(
            recording: Boolean,
            keyboardVisible: Boolean,
            fieldFocused: Boolean,
            alwaysOnScreen: Boolean = false
        ): Boolean {
            if (alwaysOnScreen) return !recording
            return !recording && keyboardVisible &&
                decideRingTap(recording, keyboardVisible, fieldFocused) == RingTap.CONTINUE
        }

        /** The field-focus path may reveal the bubble only when the IME window is already up. */
        internal fun fieldFocusRevealsBubble(keyboardVisible: Boolean): Boolean = keyboardVisible

        /**
         * The short keyboard re-check hides the bubble whenever the IME window is gone,
         * unless Always on Screen is enabled or an active session is running.
         */
        internal fun keyboardRecheckShouldHide(
            imeVisible: Boolean,
            sessionActive: Boolean,
            alwaysOnScreen: Boolean = false
        ): Boolean {
            return !alwaysOnScreen && !imeVisible && !sessionActive
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var overlayWindowManager: FloatingOverlayWindowManager
    private lateinit var sessionManager: FloatingDictationSessionManager
    private var internetWatch: InternetWatch? = null

    /** True while the standing notification says "Internet is off". */
    private var notificationSaysOff = false

    @Volatile
    private var sessionLimitAutoFinish = false
    private var pendingCompletionTimeoutJob: Job? = null
    private var pixelGlowCollapseJob: Job? = null
    private var pixelGlowExitDeferred: CompletableDeferred<Unit>? = null
    private var fgsDowngradeJob: Job? = null
    private var connectionLostAlertSent = false
    private var watchdogJob: Job? = null
    private var detachedRecoverTicks = 0
    private var watchdogState = VisibilityWatchdogDecision.WatchdogState()
    private var screenInteractive = true
    private var screenReceiverRegistered = false
    private var displayManager: DisplayManager? = null
    private var displayListenerRegistered = false
    @Volatile
    private var watchdogBackedOff = false

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (::overlayWindowManager.isInitialized) {
                overlayWindowManager.onDisplayBoundsChanged("display_changed_$displayId")
            }
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenInteractive = false
                    watchdogState = VisibilityWatchdogDecision.WatchdogState(0)
                    watchdogBackedOff = false
                    watchdogJob?.cancel()
                    watchdogJob = null
                    if (componentsReady() && RingRules.leavesWithTheScreen(
                            internetOff = FloatingBubbleManager.isInternetOff.value,
                            hideWhenOff = FloatingBubbleManager.hideWhenOffline.value,
                            busy = isRingBusy()
                        )
                    ) {
                        overlayWindowManager.hideOverlayImmediately(
                            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.HIDE_INTERNET_OFF
                        )
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenInteractive = true
                    if (FloatingBubbleManager.isBubbleEnabledSync(this@FloatingBubbleService)) {
                        startWatchdogs()
                    }
                }
            }
        }
    }

    /**
     * RapchaAccessibilityService binds here (BIND_AUTO_CREATE). A bound service created by
     * our running accessibility service is not a background foreground-service start, so Android
     * 12+ cannot refuse it, and the bubble lives as long as the accessibility binding.
     */
    inner class LocalBinder : android.os.Binder() {
        val service: FloatingBubbleService get() = this@FloatingBubbleService
    }

    private val localBinder = LocalBinder()

    /** True once startForeground succeeded at least once for this service instance. */
    @Volatile
    private var promotedToForeground = false

    override fun onBind(intent: Intent?): IBinder = localBinder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!FloatingBubbleManager.isBubbleEnabledSync(this) ||
            !FloatingBubbleManager.canDrawOverlays(this)
        ) {
            val reason = if (!FloatingBubbleManager.isBubbleEnabledSync(this)) {
                com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.HIDE_USER_HIDDEN
            } else {
                com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.HIDE_OVERLAY_PERMISSION_MISSING
            }
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.recordLastStopReason(
                this,
                com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.STOP_INTENTIONAL
            )
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.recordHideReason(this, reason)
            // v23: a bound service survives stopSelf(); drop the accessibility binding too.
            RapchaAccessibilityService.instance?.unbindBubbleService("disabled_or_no_overlay")
            stopSelf()
            return START_NOT_STICKY
        }

        val currentlyRecording = ::sessionManager.isInitialized && sessionManager.isRecording
        if (currentlyRecording) {
            startMicrophoneForeground()
        } else if (!enterSpecialUseForeground()) {
            // v23: Android 12+ refused the foreground promotion (background start). The overlay
            // window does not need a foreground service while we hold SYSTEM_ALERT_WINDOW, so keep
            // running unpromoted and stay START_STICKY instead of stopping ourselves. The recovery
            // job retries the promotion later; the user can also tap the restore notification.
            BubbleRecoveryJobScheduler.schedule(this, RecoveryJobPolicy.DEFAULT_DELAY_MS)
            if (!RapchaAccessibilityService.isBubbleBound()) {
                FloatingNotificationManager.postRestoreNotification(this)
            }
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.record(
                context = this,
                type = DiagnosticType.FGS_FALLBACK,
                message = "site=start_command action=continue_unpromoted bound=${RapchaAccessibilityService.isBubbleBound()}"
            )
        }
        scheduleRecoveryIfNeeded()

        val startSource = intent?.getStringExtra(EXTRA_START_SOURCE)
        if (intent == null) {
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.recordLastRestartReason(
                this,
                "System START_STICKY restart"
            )
            rebuildOverlayIfNeeded("sticky_restart")
        } else {
            if (!startSource.isNullOrBlank()) {
                com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.recordLastRestartReason(
                    this,
                    "Started ($startSource)"
                )
            }
            when (intent.action) {
                ACTION_SHOW -> {
                    FloatingNotificationManager.cancelRestoreNotification(this)
                    rebuildOverlayIfNeeded("action_show")
                    if (FloatingBubbleManager.isKeyboardVisible.value || overlayWindowManager.repairWantsRing()) {
                        overlayWindowManager.showImmediately("action_show")
                    }
                }
                ACTION_RESTORE -> {
                    FloatingNotificationManager.cancelRestoreNotification(this)
                    rebuildOverlayIfNeeded("action_restore")
                    // v23: no main-thread getWindows() binder call here; use the state the
                    // accessibility worker thread already computed, and ask it to re-evaluate.
                    val access = RapchaAccessibilityService.instance
                    access?.requestEvaluation()
                    val imeUp = FloatingBubbleManager.isKeyboardVisible.value ||
                        access?.isImeVisibleCached() == true
                    if (imeUp) {
                        FloatingBubbleManager.notifyKeyboardVisibility(true)
                    }
                    overlayWindowManager.restoreOverlayVisibility(
                        isKeyboardOpen = imeUp || overlayWindowManager.repairWantsRing()
                    )
                }
                ACTION_REPAIR_A11Y -> {
                    openRepairDestination()
                }
            }
        }
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        com.princeniithompson.rapcha.RapchaApplication.ensureBackgroundInit(this)
        com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.markServiceRunning(this, true)
        if (!enterSpecialUseForeground()) {
            // Keep running unpromoted (overlay works with SYSTEM_ALERT_WINDOW alone).
            BubbleRecoveryJobScheduler.schedule(this, RecoveryJobPolicy.DEFAULT_DELAY_MS)
        }
        scheduleRecoveryIfNeeded()
        serviceScope.launch(Dispatchers.IO) {
            try {
                CustomVocabularyRepository.init(this@FloatingBubbleService)
                com.princeniithompson.rapcha.data.ToneRepository.init(this@FloatingBubbleService)
                com.princeniithompson.rapcha.data.RecentDictations.load(this@FloatingBubbleService)
            } catch (t: Throwable) {
                Log.w(TAG, "Background service init failed: ${t.javaClass.simpleName}")
            }
        }

        FloatingBubbleManager.loadBubbleChrome(this)
        FloatingBubbleManager.isAlwaysOnScreenSync(this)
        FloatingBubbleManager.loadRingSwitches(this)
        internetWatch = InternetWatch(this) { off -> onInternetChanged(off) }.also {
            it.start()
            FloatingBubbleManager.setInternetOff(it.isOff)
        }
        overlayWindowManager = FloatingOverlayWindowManager(this)
        sessionManager = FloatingDictationSessionManager(
            context = this,
            onTranscriptUpdated = { text ->
                // v26: the Words bubble shows the live transcript again (memory only).
                if (::overlayWindowManager.isInitialized) {
                    overlayWindowManager.overlayTranscript.value = text
                }
            },
            onInterimReceived = { _ -> },
            onFinalSegmentReceived = { _ -> },
            onConnectionStateChanged = { _: ConnectionState -> },
            onAmplitudeChanged = { amp ->
                if (::overlayWindowManager.isInitialized) {
                    overlayWindowManager.overlayAudioAmplitude.value = amp
                }
            },
            onError = { err -> onSessionError(err) },
            onDurationTicked = { seconds ->
                if (::overlayWindowManager.isInitialized) {
                    overlayWindowManager.overlayElapsedSeconds.value = seconds
                }
            },
            onSessionLimit = { _, finalizeNow ->
                serviceScope.launch(Dispatchers.Main) {
                    if (!finalizeNow) {
                        DictationAlerts.endingSoon(this@FloatingBubbleService)
                    } else if (sessionManager.isRecording) {
                        sessionLimitAutoFinish = true
                        onConfirmClicked()
                    }
                }
            },
            onPreviewPhase = { phase ->
                if (phase == InterimPreviewMonitor.Phase.CONNECTION_LOST) {
                    if (!connectionLostAlertSent) {
                        connectionLostAlertSent = true
                        DictationAlerts.connectionDropped(this@FloatingBubbleService)
                    }
                } else if (phase != InterimPreviewMonitor.Phase.PREVIEW_DELAYED) {
                    connectionLostAlertSent = false
                }
            },
            onSpeechBandDbChanged = { db ->
                if (::overlayWindowManager.isInitialized) {
                    overlayWindowManager.overlaySpeechBandDb.value = db
                }
            }
        )

        try {
            initOverlayWindow()
        } catch (e: Exception) {
            Log.e(TAG, "Error initializing overlay window", e)
        }
        registerDisplayListener()
        registerScreenReceiver()
        if (screenInteractive) {
            startWatchdogs()
        }
        if (FloatingBubbleManager.isInternetOff.value) {
            // The first notification went out before we knew about the internet.
            serviceScope.launch {
                delay(1_500L)
                refreshStandingNotification()
            }
        }
    }

    private fun registerDisplayListener() {
        if (displayListenerRegistered) return
        val dm = (getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager) ?: return
        displayManager = dm
        try {
            dm.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
            displayListenerRegistered = true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed registering display listener: ${t.javaClass.simpleName}")
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlayWindowManager.isInitialized) {
            overlayWindowManager.onDisplayBoundsChanged("config_changed")
        }
    }

    private fun scheduleRecoveryIfNeeded() {
        val successes = com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.getConsecutiveJobSuccesses(this)
        val healthyAndBound = promotedToForeground && RapchaAccessibilityService.isBubbleBound()
        if (!healthyAndBound || successes < RecoveryJobPolicy.MAX_CONSECUTIVE_SUCCESSES) {
            BubbleRecoveryJobScheduler.scheduleIfMissing(this, RecoveryJobPolicy.REPEAT_LATENCY_MS)
        }
    }

    private fun initOverlayWindow() {
        overlayWindowManager.onRingShownChanged = { refreshStandingNotification() }
        overlayWindowManager.initOverlay(
            onRingClick = { onRingClicked() },
            onCancelClick = { onCancelClicked() },
            onCompleteClick = { onConfirmClicked() },
            onRepairClick = { openRepairDestination() },
            onTelescopeInsertText = { generatedText -> onTelescopeInsertText(generatedText) },
            onPixelGlowFinishExitComplete = { pixelGlowExitDeferred?.complete(Unit) }
        )
    }

    private fun onTelescopeInsertText(generatedText: String) {
        val text = generatedText.trim()
        if (text.isEmpty()) return
        serviceScope.launch {
            when (
                val outcome = com.princeniithompson.rapcha.service.floating.TelescopeReplaceUndoManager
                    .insertOrReplaceForTelescope(this@FloatingBubbleService, text)
            ) {
                is com.princeniithompson.rapcha.service.floating.TelescopeReplaceUndoManager.TelescopeInsertOutcome.ReplacedWithUndo -> {
                    if (::overlayWindowManager.isInitialized) {
                        overlayWindowManager.showTelescopeUndoPill(
                            snapshot = outcome.snapshot,
                            onUndoClicked = { snapshotId -> handleTelescopeUndoClicked(snapshotId) },
                            onDismissedWithoutUndo = { snapshotId ->
                                com.princeniithompson.rapcha.service.floating.TelescopeReplaceUndoManager
                                    .expireSnapshotIfMatching(snapshotId)
                            }
                        )
                    }
                }
                com.princeniithompson.rapcha.service.floating.TelescopeReplaceUndoManager.TelescopeInsertOutcome.InsertedIntoEmptyField -> {
                    if (::overlayWindowManager.isInitialized) {
                        overlayWindowManager.dismissTelescopeUndoPill()
                    }
                }
                com.princeniithompson.rapcha.service.floating.TelescopeReplaceUndoManager.TelescopeInsertOutcome.CopiedToClipboardFallback -> {
                    Toast.makeText(
                        this@FloatingBubbleService,
                        "Copied to clipboard (no active text field)",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                is com.princeniithompson.rapcha.service.floating.TelescopeReplaceUndoManager.TelescopeInsertOutcome.ReplaceFailedCopiedToClipboard -> {
                    Toast.makeText(
                        this@FloatingBubbleService,
                        "Could not replace text — copied to clipboard",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                com.princeniithompson.rapcha.service.floating.TelescopeReplaceUndoManager.TelescopeInsertOutcome.Failed -> {
                    Toast.makeText(
                        this@FloatingBubbleService,
                        "Could not insert text",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun handleTelescopeUndoClicked(snapshotId: String) {
        serviceScope.launch {
            val outcome = com.princeniithompson.rapcha.service.floating.TelescopeReplaceUndoManager
                .undoReplacement(this@FloatingBubbleService, snapshotId)
            val toastMsg = when (outcome) {
                is com.princeniithompson.rapcha.service.floating.TelescopeReplaceUndoManager.TelescopeUndoOutcome.RestoredAndCopiedNew ->
                    "Original text restored • New version copied"
                is com.princeniithompson.rapcha.service.floating.TelescopeReplaceUndoManager.TelescopeUndoOutcome.BlockedWrongApp ->
                    "Switched apps — new version copied to clipboard"
                is com.princeniithompson.rapcha.service.floating.TelescopeReplaceUndoManager.TelescopeUndoOutcome.FieldUnavailableCopiedNew ->
                    "Text field closed — new version copied to clipboard"
                com.princeniithompson.rapcha.service.floating.TelescopeReplaceUndoManager.TelescopeUndoOutcome.NothingToUndo -> null
            }
            if (toastMsg != null) {
                Toast.makeText(this@FloatingBubbleService, toastMsg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun onAlwaysOnScreenChanged(enabled: Boolean) {
        if (!componentsReady()) return
        overlayWindowManager.onAlwaysOnScreenChanged(
            enabled = enabled && FloatingBubbleManager.mayRestOnScreen(),
            isSessionActive = isBubbleSessionActive()
        )
    }

    private fun isRingBusy(): Boolean =
        isBubbleSessionActive() || overlayWindowManager.overlayExpanded.value || overlayWindowManager.isTelescopeOverlayActive()

    fun isInternetReallyOff(): Boolean = internetWatch?.isReallyOff() ?: false

    /** Off: a ring that is here stays. On: the ring comes by itself, also when the keyboard is already open. */
    private fun onInternetChanged(off: Boolean) {
        FloatingBubbleManager.setInternetOff(off)
        if (!off) onRingRulesChanged()
        refreshStandingNotification()
    }

    /** "Hide in landscape" was changed, the phone was turned, or the internet came back. */
    fun onRingRulesChanged() {
        if (componentsReady()) overlayWindowManager.onRingRulesChanged()
    }

    /** The user turned the switch himself, so he sees at once what it does. */
    fun onHideWhenOfflineChanged(enabled: Boolean) {
        if (!componentsReady()) return
        if (enabled && FloatingBubbleManager.isInternetOff.value && !isRingBusy()) {
            overlayWindowManager.hideOverlayImmediately(
                com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.HIDE_INTERNET_OFF
            )
        } else {
            overlayWindowManager.onRingRulesChanged()
        }
        refreshStandingNotification()
    }

    /** The ring is hidden because the internet is off. The standing notification says so. */
    private fun isHiddenByInternet(): Boolean = FloatingBubbleManager.isInternetOff.value &&
        FloatingBubbleManager.hideWhenOffline.value &&
        ::overlayWindowManager.isInitialized && !overlayWindowManager.isWindowVisible()

    private fun idleNotification(): android.app.Notification {
        notificationSaysOff = isHiddenByInternet()
        return if (notificationSaysOff) {
            FloatingNotificationManager.buildInternetOffNotification(this)
        } else {
            FloatingNotificationManager.buildNotification(this, "Floating voice bubble is active")
        }
    }

    /** Changes the words of the notification that is always there. Never shows a new one, never makes a sound. */
    private fun refreshStandingNotification() {
        if (isHiddenByInternet() == notificationSaysOff || isBubbleSessionActive()) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager ?: return
        val isThere = runCatching {
            nm.activeNotifications.any { it.id == FloatingNotificationManager.NOTIFICATION_ID }
        }.getOrDefault(false)
        if (isThere) runCatching { nm.notify(FloatingNotificationManager.NOTIFICATION_ID, idleNotification()) }
    }

    private fun rebuildOverlayIfNeeded(reason: String) {
        if (!::overlayWindowManager.isInitialized) {
            overlayWindowManager = FloatingOverlayWindowManager(this)
        }
        if (overlayWindowManager.overlayView == null) {
            try {
                initOverlayWindow()
            } catch (e: Exception) {
                Log.e(TAG, "Failed rebuilding overlay window ($reason)", e)
            }
        } else if (!overlayWindowManager.isAttached()) {
            overlayWindowManager.attachWithRetry(reason)
        }
    }

    fun onRecoveryJobPing() {
        if (!FloatingBubbleManager.isBubbleEnabledSync(this) ||
            !FloatingBubbleManager.canDrawOverlays(this)
        ) {
            return
        }
        serviceScope.launch(Dispatchers.Main) {
            rebuildOverlayIfNeeded("recovery_job_ping")
            A11yWatchdog.check(this@FloatingBubbleService)
        }
    }

    private fun openRepairDestination() {
        val destination = if (A11yWatchdog.repairKind.value == A11yRepairKind.PERMISSION_REVOKED) {
            FloatingNotificationManager.DEST_ACCESSIBILITY_GUIDE
        } else {
            FloatingNotificationManager.DEST_KEEP_AWAKE
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(FloatingNotificationManager.EXTRA_OPEN_DESTINATION, destination)
        }
        try {
            startActivity(intent)
        } catch (e: Throwable) {
            Log.w(TAG, "Falling back to system accessibility settings", e)
            com.princeniithompson.rapcha.ui.protection.DeviceProtectionManager.openAccessibilitySettings(this)
        }
    }

    private fun registerScreenReceiver() {
        if (screenReceiverRegistered) return
        screenInteractive = (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive ?: true
        try {
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                addAction(Intent.ACTION_SCREEN_ON)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenReceiver, filter, RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenReceiver, filter)
            }
            screenReceiverRegistered = true
        } catch (t: Throwable) {
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.record(
                context = this,
                type = DiagnosticType.WARNING,
                message = "bubble_screen_receiver_failed kind=${t.javaClass.simpleName}"
            )
        }
    }

    private fun startWatchdogs() {
        if (!screenInteractive) return
        watchdogJob?.cancel()
        watchdogBackedOff = false
        watchdogJob = serviceScope.launch {
            var tickCounter = 0
            var healthyIdleTicks = 0
            while (isActive && screenInteractive) {
                val activeFastMode = isBubbleSessionActive() ||
                    FloatingBubbleManager.isKeyboardVisible.value ||
                    A11yWatchdog.repairKind.value != A11yRepairKind.NONE ||
                    RapchaAccessibilityService.instance == null ||
                    (::overlayWindowManager.isInitialized && !overlayWindowManager.isAttached()) ||
                    healthyIdleTicks < 2
                val sleepMs = if (activeFastMode) {
                    watchdogBackedOff = false
                    VisibilityWatchdogDecision.WATCHDOG_INTERVAL_MS
                } else {
                    watchdogBackedOff = true
                    VisibilityWatchdogDecision.IDLE_HEALTHY_WATCHDOG_INTERVAL_MS
                }
                delay(sleepMs)
                if (!screenInteractive) break
                tickCounter++

                var tickHealthy = true
                if (::overlayWindowManager.isInitialized) {
                    val (nextState, action) = VisibilityWatchdogDecision.onTick(
                        state = watchdogState,
                        screenOn = screenInteractive,
                        bubbleEnabled = FloatingBubbleManager.isBubbleEnabledSync(this@FloatingBubbleService),
                        componentsInitialized = componentsReady(),
                        hasOverlayPermission = FloatingBubbleManager.canDrawOverlays(this@FloatingBubbleService),
                        shouldBeVisible = overlayWindowManager.shouldBeVisible(),
                        sessionActive = isBubbleSessionActive(),
                        isAttached = overlayWindowManager.isAttached(),
                        windowVisibilityVisible = overlayWindowManager.isWindowVisible(),
                        keyboardVisible = FloatingBubbleManager.isKeyboardVisible.value
                    )
                    watchdogState = nextState
                    if (action != VisibilityWatchdogDecision.TickAction.OK || watchdogState.consecutiveViolations > 0) {
                        tickHealthy = false
                    }
                    if (action == VisibilityWatchdogDecision.TickAction.RECOVER) {
                        val recoverReason = if (!overlayWindowManager.isAttached()) {
                            "detached_while_needed"
                        } else {
                            "invisible_while_keyboard_up"
                        }
                        com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.record(
                            context = this@FloatingBubbleService,
                            type = DiagnosticType.WATCHDOG_RECOVER,
                            message = "reason=$recoverReason session_active=${isBubbleSessionActive()}"
                        )
                        if (isBubbleSessionActive()) {
                            overlayWindowManager.attachWithRetry("watchdog_session")
                            overlayWindowManager.updateOverlayVisibility(isSessionActive = true)
                        } else {
                            if (overlayWindowManager.overlayView == null) {
                                initOverlayWindow()
                            } else if (!overlayWindowManager.isAttached()) {
                                overlayWindowManager.attachWithRetry("watchdog_recover")
                            }
                            // v23: rebuilding the whole Compose overlay is expensive on low-end
                            // phones. Only do it when the window has really been dead for more
                            // than two watchdog ticks in a row, not on every visibility mismatch.
                            if (!overlayWindowManager.isAttached()) {
                                detachedRecoverTicks++
                                if (detachedRecoverTicks > 2) {
                                    detachedRecoverTicks = 0
                                    overlayWindowManager.onDestroy()
                                    overlayWindowManager = FloatingOverlayWindowManager(this@FloatingBubbleService)
                                    initOverlayWindow()
                                }
                            } else {
                                detachedRecoverTicks = 0
                            }
                            overlayWindowManager.restoreOverlayVisibility(
                                FloatingBubbleManager.isKeyboardVisible.value ||
                                    overlayWindowManager.repairWantsRing()
                            )
                        }
                    }
                }

                if (tickCounter % 2 == 0 || !activeFastMode) {
                    A11yWatchdog.check(this@FloatingBubbleService)
                }

                if (tickHealthy &&
                    !isBubbleSessionActive() &&
                    !FloatingBubbleManager.isKeyboardVisible.value &&
                    A11yWatchdog.repairKind.value == A11yRepairKind.NONE &&
                    RapchaAccessibilityService.instance != null
                ) {
                    healthyIdleTicks++
                } else {
                    healthyIdleTicks = 0
                }
            }
        }
    }

    private fun componentsReady(): Boolean {
        return ::overlayWindowManager.isInitialized && ::sessionManager.isInitialized
    }

    /** Read-only diagnostic check for post-session leak logging. */
    fun isBubbleAnimationRunning(): Boolean {
        val glowLoopRunning = com.princeniithompson.rapcha.ui.components.overlay.PixelGlowAnimationTracker.isRunning
        val overlayAnimating = ::overlayWindowManager.isInitialized && (
            overlayWindowManager.overlayExpanded.value ||
                overlayWindowManager.overlayPendingFinalizing.value ||
                overlayWindowManager.overlayRecording.value
            )
        return glowLoopRunning || overlayAnimating
    }

    private fun startForegroundForPlan(notification: android.app.Notification, plan: FgsStartupDecision.FgsPlan) {
        when (plan) {
            FgsStartupDecision.FgsPlan.LEGACY_NO_TYPE -> {
                startForeground(FloatingNotificationManager.NOTIFICATION_ID, notification)
            }
            FgsStartupDecision.FgsPlan.TYPE_ZERO -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(FloatingNotificationManager.NOTIFICATION_ID, notification, 0)
                } else {
                    startForeground(FloatingNotificationManager.NOTIFICATION_ID, notification)
                }
            }
            FgsStartupDecision.FgsPlan.MICROPHONE_ONLY -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        FloatingNotificationManager.NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    )
                } else {
                    startForeground(FloatingNotificationManager.NOTIFICATION_ID, notification)
                }
            }
            FgsStartupDecision.FgsPlan.SPECIAL_USE_ONLY -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(
                        FloatingNotificationManager.NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(FloatingNotificationManager.NOTIFICATION_ID, notification, 0)
                } else {
                    startForeground(FloatingNotificationManager.NOTIFICATION_ID, notification)
                }
            }
            FgsStartupDecision.FgsPlan.SPECIAL_USE_AND_MICROPHONE -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(
                        FloatingNotificationManager.NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        FloatingNotificationManager.NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    )
                } else {
                    startForeground(FloatingNotificationManager.NOTIFICATION_ID, notification)
                }
            }
        }
    }

    fun ensureForegroundPromoted(): Boolean {
        if (promotedToForeground) return true
        val recording = ::sessionManager.isInitialized && sessionManager.isRecording
        return if (recording) {
            startMicrophoneForeground()
        } else {
            enterSpecialUseForeground()
        }
    }

    /**
     * Must run before any other service work. A late or failed startForeground
     * is what produces ForegroundServiceDidNotStartInTime after an update.
     */
    private fun enterSpecialUseForeground(): Boolean {
        FloatingNotificationManager.createChannel(this)
        val notification = idleNotification()
        val plan = FgsStartupDecision.evaluatePlan(
            sdkInt = Build.VERSION.SDK_INT,
            isRecordingStarting = false,
            hasRecordAudioPermission = false,
            allowMicrophoneInCurrentState = false
        )
        return try {
            startForegroundForPlan(notification, plan)
            promotedToForeground = true
            true
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to startForeground(plan=$plan)", e)
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.record(
                context = this,
                type = DiagnosticType.FGS_REFUSED,
                message = "site=special_use plan=$plan kind=${e.javaClass.simpleName} detail=${e.message?.take(140)}"
            )
            false
        }
    }

    private fun startMicrophoneForeground(): Boolean {
        val hasMicPerm = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val overlayActiveWithA11y = RapchaAccessibilityService.isBubbleBound() &&
            ::overlayWindowManager.isInitialized &&
            overlayWindowManager.isWindowVisible()
        val allowedState = MicrophoneForegroundPolicy.isAllowed(this) || overlayActiveWithA11y
        if (!hasMicPerm || !allowedState) {
            Log.w(TAG, "microphone startForeground skipped: perm=$hasMicPerm allowed=$allowedState")
            return false
        }
        val plan = FgsStartupDecision.evaluatePlan(
            sdkInt = Build.VERSION.SDK_INT,
            isRecordingStarting = true,
            hasRecordAudioPermission = hasMicPerm,
            allowMicrophoneInCurrentState = allowedState
        )
        val notification = FloatingNotificationManager.buildNotification(this, "Listening...")
        return try {
            startForegroundForPlan(notification, plan)
            true
        } catch (e: Throwable) {
            Log.e(TAG, "microphone startForeground failed(plan=$plan)", e)
            val fallback = FgsStartupDecision.fallbackPlan(Build.VERSION.SDK_INT, plan)
            if (fallback != null) {
                com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.record(
                    context = this,
                    type = DiagnosticType.FGS_FALLBACK,
                    message = "from=$plan to=$fallback kind=${e.javaClass.simpleName} detail=${e.message?.take(120)}"
                )
                try {
                    val activeNotif = idleNotification()
                    startForegroundForPlan(activeNotif, fallback)
                } catch (fallbackEx: Throwable) {
                    com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.record(
                        context = this,
                        type = DiagnosticType.FGS_REFUSED,
                        message = "site=mic_fallback plan=$fallback kind=${fallbackEx.javaClass.simpleName}"
                    )
                }
            }
            false
        }
    }

    private fun onRingClicked() {
        if (::overlayWindowManager.isInitialized && overlayWindowManager.overlayPendingFinalizing.value) {
            return
        }
        val access = RapchaAccessibilityService.instance
        val keyboard = access?.isImeVisibleNow() == true
        val field = access?.hasFocusedEditableField() == true
        val recording = ::sessionManager.isInitialized && sessionManager.isRecording
        val alwaysOn = FloatingBubbleManager.restsOnScreen()
        if (decideRingTap(recording, keyboard, field, alwaysOn) == RingTap.HIDE) {
            FloatingBubbleManager.noteBubbleHideSignal()
            overlayWindowManager.onKeyboardVisibilityChanged(isVisible = false, isSessionActive = false)
            return
        }
        if (startsRecordingOnTap(recording, keyboard, field, alwaysOn)) {
            startVoiceTyping()
        }
    }

    internal fun onMicrophonePermissionGranted() {
        startVoiceTyping()
    }

    private fun startVoiceTyping() {
        fgsDowngradeJob?.cancel()
        fgsDowngradeJob = null

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            if (::overlayWindowManager.isInitialized && overlayWindowManager.overlayExpanded.value) {
                overlayWindowManager.collapsePanel()
            }
            runCatching {
                startActivity(MicPermissionPromptActivity.createIntent(this))
            }.onFailure {
                Toast.makeText(this, "Microphone permission required. Please grant it in Rapcha.", Toast.LENGTH_LONG).show()
            }
            return
        }

        val apiKey = getEffectiveApiKey()
        if (ApiConfig.isPlaceholder(apiKey)) {
            Toast.makeText(this, "Gemini API key is required. Please set it in Rapcha app first.", Toast.LENGTH_LONG).show()
            if (::overlayWindowManager.isInitialized && overlayWindowManager.overlayExpanded.value) {
                overlayWindowManager.collapsePanel()
            }
            return
        }

        if (!startMicrophoneForeground()) {
            DictationAlerts.microphoneFailed(this)
            if (::sessionManager.isInitialized && sessionManager.isRecording) {
                stopVoiceTyping(endedReason = "microphone_foreground_denied")
            } else if (::overlayWindowManager.isInitialized && overlayWindowManager.overlayExpanded.value) {
                overlayWindowManager.collapsePanel()
            }
            return
        }

        overlayWindowManager.dismissDictationRetryPill()
        FailedDictationRetryManager.noteTalkStarted(
            RapchaAccessibilityService.instance?.getActivePackageName()
        )
        overlayWindowManager.expandToFullSize()
        FloatingBubbleManager.setRecordingState(true)
        overlayWindowManager.expandPanel()

        overlayWindowManager.overlayPendingFinalizing.value = false
        overlayWindowManager.overlayRecheckingRoughTalk.value = false
        overlayWindowManager.overlayFinishSignal.value = PixelGlowFinishSignal()
        pendingCompletionTimeoutJob?.cancel()
        pendingCompletionTimeoutJob = null
        pixelGlowCollapseJob?.cancel()
        pixelGlowCollapseJob = null
        pixelGlowExitDeferred?.cancel()
        pixelGlowExitDeferred = null
        overlayWindowManager.overlayRecording.value = true
        overlayWindowManager.overlayTranscript.value = ""
        overlayWindowManager.overlayAudioAmplitude.value = 0f
        overlayWindowManager.overlaySpeechBandDb.value = null

        val prefs = getSharedPreferences("voxstream_settings", Context.MODE_PRIVATE)
        val selectedModel = prefs.getString("selected_model", GeminiLiveWebSocketClient.DEFAULT_MODEL)
            ?: GeminiLiveWebSocketClient.DEFAULT_MODEL

        RapchaAccessibilityService.instance?.armInputConnectionKeepAlive()
        sessionManager.startSession(
            context = this,
            scope = serviceScope,
            apiKey = apiKey,
            model = selectedModel,
            smartMode = com.princeniithompson.rapcha.core.SmartModeSetting.isEnabled(this),
            languageHint = com.princeniithompson.rapcha.core.LanguageHintSetting.getSelected(this)
        )
    }

    private fun stopVoiceTyping(endedReason: String = "completed") {
        val isFinalizing = ::overlayWindowManager.isInitialized && overlayWindowManager.overlayPendingFinalizing.value
        if (!sessionManager.isRecording && !isFinalizing) return
        RapchaAccessibilityService.instance?.disarmInputConnectionKeepAlive()
        FloatingBubbleManager.setRecordingState(false)
        overlayWindowManager.overlayRecording.value = false
        overlayWindowManager.resetInactivityTimer()

        sessionManager.stopSession(serviceScope, endedReason)
        downgradeMicrophoneForeground()
    }

    private fun downgradeMicrophoneForeground() {
        fgsDowngradeJob?.cancel()
        fgsDowngradeJob = serviceScope.launch {
            delay(450L)
            dropMicrophoneForegroundType()
        }
    }

    private fun dropMicrophoneForegroundType() {
        if (::sessionManager.isInitialized && sessionManager.isRecording) return
        enterSpecialUseForeground()
    }

    /**
     * A Live error while recording.
     * - Microphone or invalid API key errors abort immediately (cannot recover).
     * - Network/WebSocket drops stay alive while recording continues into [SessionAudioBackup];
     *   tapping Complete automatically falls back to non-live `gemini-3.5-transcribe`.
     */
    private fun onSessionError(err: String) {
        Log.w(TAG, "Session error: $err")
        if (!sessionManager.isRecording) return
        val isMicError = err.startsWith(FloatingDictationSessionManager.MIC_ERROR_PREFIX)
        val isKeyFailure = !isMicError &&
            com.princeniithompson.rapcha.data.DictationEndedReason.fromMessage(err) ==
            com.princeniithompson.rapcha.data.DictationEndedReason.MISSING_API_KEY

        if (!isMicError && !isKeyFailure) {
            Log.i(TAG, "Keeping recording alive on local backup for non-live fallback on Complete")
            FloatingBubbleManager.setNetworkProblem(true)
            return
        }

        val partial = sessionManager.getFullTranscriptText()
        if (partial.isNotBlank()) {
            if (isMicError) {
                DictationAlerts.microphoneFailed(this)
            }
            overlayWindowManager.overlayPendingFinalizing.value = true
            if (FloatingBubbleManager.bubbleChrome.value == BubbleChromeStyle.PIXEL_GLOW) {
                overlayWindowManager.overlayFinishSignal.value = PixelGlowFinishSignal(
                    stage = PixelGlowFinishStage.INJECTING,
                    estimatedProcessingSec = 0.55f
                )
            }
            performInjectionAndClose(partial)
        } else {
            stopVoiceTyping(endedReason = if (isMicError) "microphone_error" else "error")
            when {
                isMicError -> DictationAlerts.microphoneFailed(this)
                isKeyFailure -> DictationAlerts.apiKeyInvalid(this)
                else -> DictationAlerts.connectionDropped(this)
            }
            resetAndCollapse(skipFinishAnimation = true)
        }
    }

    /** Complete: finish the SMART Live session, then inject. */
    private fun onConfirmClicked() {
        if (overlayWindowManager.overlayPendingFinalizing.value) return

        // If the user hasn't said anything (no captured speech and no transcript), dismiss immediately
        // with NO finishing animation instead of running a pointless finalize wait or swipe.
        if (!sessionManager.hasSpeechToProcess) {
            stopVoiceTyping(endedReason = "silent_complete")
            resetAndCollapse(skipFinishAnimation = true)
            return
        }

        val estimatedProcessingSec = sessionManager.estimateFinishProcessingSec()
        overlayWindowManager.overlayRecheckingRoughTalk.value = false
        overlayWindowManager.overlayPendingFinalizing.value = true
        FloatingBubbleManager.setRecordingState(false)
        overlayWindowManager.overlayRecording.value = false

        // Smart adaptive Pixel Glow finish: closing wings -> workload-paced glide -> wraps cleanly
        // if wait is long -> ONLY swipes out & collapses AFTER text injection has actually landed.
        if (FloatingBubbleManager.bubbleChrome.value == BubbleChromeStyle.PIXEL_GLOW) {
            pixelGlowCollapseJob?.cancel()
            pixelGlowCollapseJob = null
            pixelGlowExitDeferred?.cancel()
            pixelGlowExitDeferred = null
            overlayWindowManager.overlayFinishSignal.value = PixelGlowFinishSignal(
                stage = PixelGlowFinishStage.FINALIZING_LIVE,
                estimatedProcessingSec = estimatedProcessingSec
            )
        }

        pendingCompletionTimeoutJob?.cancel()
        pendingCompletionTimeoutJob = serviceScope.launch {
            var savedRetryForSession: FailedDictationRetryManager.PendingRetryDictation? = null
            val textToInject = sessionManager.finishActivityAndAwaitTranscript(
                onBatchFallbackStarted = {
                    if (FloatingBubbleManager.bubbleChrome.value == BubbleChromeStyle.PIXEL_GLOW &&
                        overlayWindowManager.overlayPendingFinalizing.value
                    ) {
                        overlayWindowManager.overlayFinishSignal.value = PixelGlowFinishSignal(
                            stage = PixelGlowFinishStage.FINALIZING_BATCH,
                            estimatedProcessingSec = maxOf(estimatedProcessingSec, 3.6f)
                        )
                    }
                },
                onRecheckStarted = {
                    if (overlayWindowManager.overlayPendingFinalizing.value) {
                        overlayWindowManager.overlayRecheckingRoughTalk.value = true
                        if (FloatingBubbleManager.bubbleChrome.value == BubbleChromeStyle.PIXEL_GLOW) {
                            overlayWindowManager.overlayFinishSignal.value = PixelGlowFinishSignal(
                                stage = PixelGlowFinishStage.FINALIZING_BATCH,
                                estimatedProcessingSec = maxOf(estimatedProcessingSec, 4.0f)
                            )
                        }
                    }
                },
                onFailedDictationSaved = { saved ->
                    savedRetryForSession = saved
                }
            )
            overlayWindowManager.overlayRecheckingRoughTalk.value = false
            downgradeMicrophoneForeground()
            if (!isActive) return@launch
            performInjectionAndClose(textToInject, savedRetryForSession)
        }
    }

    fun dismissDictationRetryPill() {
        if (::overlayWindowManager.isInitialized) {
            overlayWindowManager.dismissDictationRetryPill()
        }
    }

    internal fun isBubbleSessionActive(): Boolean {
        if (!::sessionManager.isInitialized || !::overlayWindowManager.isInitialized) return false
        return sessionManager.isRecording ||
            overlayWindowManager.overlayPendingFinalizing.value ||
            false
    }

    private fun performInjectionAndClose(
        textOverride: String? = null,
        savedRetryForSession: FailedDictationRetryManager.PendingRetryDictation? = null
    ) {
        val rawTranscript = textOverride?.trim().takeUnless { it.isNullOrEmpty() }
            ?: sessionManager.getFullTranscriptText()
        if (sessionManager.isRecording) {
            stopVoiceTyping()
        }

        if (rawTranscript.isBlank()) {
            sessionLimitAutoFinish = false
            resetAndCollapse(skipFinishAnimation = true)
            if (savedRetryForSession != null) {
                showFailedDictationRetryPill(savedRetryForSession)
            } else if (sessionManager.sessionBytesSent > 32_000L || sessionManager.localBackupBytes > 32_000L) {
                sessionManager.confirmFinalTextSaved(saved = false)
                DictationAlerts.finalTextLost(this)
            } else {
                sessionManager.confirmFinalTextSaved(saved = true)
            }
            return
        }

        com.princeniithompson.rapcha.data.CustomVocabularyRepository.init(this)
        val textToInject = com.princeniithompson.rapcha.data.CustomVocabularyRepository
            .expandShortcutsInTranscript(rawTranscript)

        // Signal INJECTING right as text injection starts so the glowing orb accelerates smoothly
        // toward the right exit as text is about to land.
        if (FloatingBubbleManager.bubbleChrome.value == BubbleChromeStyle.PIXEL_GLOW &&
            overlayWindowManager.overlayPendingFinalizing.value
        ) {
            val prev = overlayWindowManager.overlayFinishSignal.value
            overlayWindowManager.overlayFinishSignal.value = prev.copy(
                stage = PixelGlowFinishStage.INJECTING
            )
        }

        val spokenSeconds = overlayWindowManager.overlayElapsedSeconds.value
        // Injection verifies off the main thread. Collapse only after it returns.
        serviceScope.launch {
            try {
                val placed = FloatingTextInjector.injectReporting(this@FloatingBubbleService, textToInject)
                // v26 Home: word/time counters and the memory-only recent list. Runs after
                // injection and can never change what was typed.
                val deliveryTarget = when (placed) {
                    is RapchaTextInserter.InsertionResult.SuccessDirect -> "text_field"
                    is RapchaTextInserter.InsertionResult.SuccessClipboardFallback -> "clipboard"
                    is RapchaTextInserter.InsertionResult.Failed -> "failed"
                }
                if (placed !is RapchaTextInserter.InsertionResult.Failed) {
                    runCatching {
                        com.princeniithompson.rapcha.data.DictationStats.record(this@FloatingBubbleService, textToInject, spokenSeconds)
                        com.princeniithompson.rapcha.data.RecentDictations.load(this@FloatingBubbleService)
                        com.princeniithompson.rapcha.data.RecentDictations.add(textToInject)
                    }
                    // Final text is safely injected/copied and recorded; archive audio & clean temp backup.
                    sessionManager.confirmFinalTextSaved(
                        saved = true,
                        finalDeliveredText = textToInject,
                        deliveryTarget = deliveryTarget
                    )
                    // Update local manual-dictionary usage timestamps only (zero network calls)
                    serviceScope.launch(Dispatchers.Default) {
                        runCatching {
                            com.princeniithompson.rapcha.data.CustomVocabularyRepository.recordUsageFromTranscript(rawTranscript)
                        }
                    }
                } else {
                    // Final text could not be saved/injected; keep the full audio backup on disk.
                    sessionManager.confirmFinalTextSaved(
                        saved = false,
                        finalDeliveredText = textToInject,
                        deliveryTarget = deliveryTarget
                    )
                }
                if (sessionLimitAutoFinish) {
                    when (placed) {
                        is RapchaTextInserter.InsertionResult.SuccessClipboardFallback ->
                            DictationAlerts.sessionEnded(this@FloatingBubbleService, copied = true)
                        is RapchaTextInserter.InsertionResult.SuccessDirect ->
                            DictationAlerts.sessionEnded(this@FloatingBubbleService, copied = false)
                        is RapchaTextInserter.InsertionResult.Failed -> Unit
                    }
                }
                sessionLimitAutoFinish = false
            } finally {
                resetAndCollapse(skipFinishAnimation = false)
            }
        }
    }

    /**
     * Signals Pixel Glow that text has actually landed (`INJECTED`), awaits the exact frame the
     * glowing rainbow finishes swiping out the right edge and fading to alpha 0, then collapses
     * the overlay window.
     */
    private fun triggerPixelGlowSwipeOutAndCollapse() {
        if (pixelGlowCollapseJob?.isActive == true) return
        overlayWindowManager.overlayPendingFinalizing.value = true
        val exitDone = CompletableDeferred<Unit>()
        pixelGlowExitDeferred = exitDone
        val prev = overlayWindowManager.overlayFinishSignal.value
        overlayWindowManager.overlayFinishSignal.value = prev.copy(
            stage = PixelGlowFinishStage.INJECTED
        )
        pixelGlowCollapseJob = serviceScope.launch {
            withTimeoutOrNull(900L) {
                exitDone.await()
            }
            if (pixelGlowExitDeferred === exitDone) {
                pixelGlowExitDeferred = null
            }
            overlayWindowManager.overlayFinishSignal.value = PixelGlowFinishSignal()
            overlayWindowManager.overlayPendingFinalizing.value = false
            if (overlayWindowManager.overlayExpanded.value &&
                FloatingBubbleManager.bubbleChrome.value == BubbleChromeStyle.PIXEL_GLOW &&
                !overlayWindowManager.overlayRecording.value
            ) {
                overlayWindowManager.collapsePanel()
            }
            overlayWindowManager.updateOverlayVisibility(isSessionActive = false)
            RapchaAccessibilityService.instance?.requestEvaluation()
        }
    }

    private fun showFailedDictationRetryPill(
        pending: FailedDictationRetryManager.PendingRetryDictation
    ) {
        if (!::overlayWindowManager.isInitialized) {
            FloatingNotificationManager.postDictationRetryNotification(
                this,
                FailedDictationRetryManager.talks.value
            )
            return
        }
        overlayWindowManager.showDictationRetryPill(pending.id)
    }

    /** An automatic retry worked. Shows Paste, but never in the middle of a new talk. */
    internal fun showDictationRetryReady(talkId: String) {
        if (!::overlayWindowManager.isInitialized || isBubbleSessionActive()) return
        overlayWindowManager.showDictationRetryReady(talkId)
    }

    /** The Retry button on the notification. Returns false when the box cannot be shown. */
    internal fun openDictationRetry(): Boolean {
        val talks = FailedDictationRetryManager.talks.value
        if (!::overlayWindowManager.isInitialized || talks.isEmpty()) return false
        if (!android.provider.Settings.canDrawOverlays(this) || isBubbleSessionActive()) return false
        FloatingNotificationManager.cancelDictationRetryNotification(this)
        if (talks.size > 1) {
            overlayWindowManager.showDictationRetryList()
        } else {
            overlayWindowManager.showDictationRetryPill(talks.first().id)
            FailedTalkRunner.retry(this, talks.first().id, "notification", copy = true)
        }
        return true
    }

    private fun onCancelClicked() {
        pendingCompletionTimeoutJob?.cancel()
        pendingCompletionTimeoutJob = null
        stopVoiceTyping(endedReason = "user_cancelled")
        Toast.makeText(this, "Voice typing cancelled", Toast.LENGTH_SHORT).show()
        resetAndCollapse(skipFinishAnimation = true)
    }

    private fun resetAndCollapse(skipFinishAnimation: Boolean = false) {
        RapchaAccessibilityService.instance?.disarmInputConnectionKeepAlive()
        overlayWindowManager.overlayRecording.value = false
        pendingCompletionTimeoutJob?.cancel()
        pendingCompletionTimeoutJob = null

        sessionManager.clearTranscripts()
        connectionLostAlertSent = false
        sessionLimitAutoFinish = false

        val isPixelGlowExpanded = FloatingBubbleManager.bubbleChrome.value == BubbleChromeStyle.PIXEL_GLOW &&
            overlayWindowManager.overlayExpanded.value
        if (!skipFinishAnimation && isPixelGlowExpanded) {
            triggerPixelGlowSwipeOutAndCollapse()
            return
        }

        pixelGlowCollapseJob?.cancel()
        pixelGlowCollapseJob = null
        pixelGlowExitDeferred?.cancel()
        pixelGlowExitDeferred = null
        overlayWindowManager.overlayFinishSignal.value = PixelGlowFinishSignal()
        overlayWindowManager.overlayRecheckingRoughTalk.value = false
        overlayWindowManager.overlayPendingFinalizing.value = false
        overlayWindowManager.collapsePanel()
        overlayWindowManager.updateOverlayVisibility(isSessionActive = false)
        RapchaAccessibilityService.instance?.requestEvaluation()
    }

    fun onKeyboardVisibilityChanged(isVisible: Boolean) {
        if (!componentsReady()) return
        if (isVisible) {
            ApiConfig.prewarmGeminiConnection()
            if (watchdogBackedOff && screenInteractive) {
                startWatchdogs()
            }
        }
        overlayWindowManager.onKeyboardVisibilityChanged(isVisible, isBubbleSessionActive())
    }

    fun onScreenOffOrLocked() {
        if (!componentsReady()) return
        if (!isBubbleSessionActive()) {
            overlayWindowManager.onKeyboardVisibilityChanged(isVisible = false, isSessionActive = false)
        }
    }

    fun onFieldFocusChanged(isFocused: Boolean) {
        if (!componentsReady()) return
        if (isFocused) {
            ApiConfig.prewarmGeminiConnection()
            if (fieldFocusRevealsBubble(FloatingBubbleManager.isKeyboardVisible.value)) {
                overlayWindowManager.showImmediately()
            }
            return
        }
        if (keyboardRecheckShouldHide(
                FloatingBubbleManager.isKeyboardVisible.value,
                isBubbleSessionActive(),
                FloatingBubbleManager.restsOnScreen()
            )
        ) {
            overlayWindowManager.onKeyboardVisibilityChanged(isVisible = false, isSessionActive = false)
        }
    }

    /**
     * Fired by the ~300ms keyboard re-check. A focused field is not a reason to stay visible.
     */
    fun onKeyboardWatch(imeVisible: Boolean) {
        if (!componentsReady()) return
        if (keyboardRecheckShouldHide(
                imeVisible,
                isBubbleSessionActive(),
                FloatingBubbleManager.restsOnScreen()
            )
        ) {
            FloatingBubbleManager.noteBubbleHideSignal()
            overlayWindowManager.onKeyboardVisibilityChanged(isVisible = false, isSessionActive = false)
        }
    }

    private fun getEffectiveApiKey(): String {
        return ApiConfig.resolveApiKey(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.markUncleanShutdownPossible(this, true)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "FloatingBubbleService onDestroy")

        watchdogJob?.cancel()
        watchdogJob = null
        if (screenReceiverRegistered) {
            try { unregisterReceiver(screenReceiver) } catch (_: Throwable) {}
            screenReceiverRegistered = false
        }
        if (displayListenerRegistered) {
            try { displayManager?.unregisterDisplayListener(displayListener) } catch (_: Throwable) {}
            displayListenerRegistered = false
        }

        com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.markServiceRunning(this, false)
        val stillEnabled = FloatingBubbleManager.isBubbleEnabledSync(this) &&
            FloatingBubbleManager.canDrawOverlays(this)
        if (stillEnabled) {
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.recordLastStopReason(
                this,
                com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.STOP_UNEXPECTED
            )
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.recordHideReason(
                this,
                com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.HIDE_SERVICE_DESTROYED
            )
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.resetJobSuccessStreak(this)
            BubbleRecoveryJobScheduler.schedule(this, RecoveryJobPolicy.MIN_LATENCY_MS)
        } else {
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.recordLastStopReason(
                this,
                com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.STOP_INTENTIONAL
            )
        }

        pendingCompletionTimeoutJob?.cancel()
        pendingCompletionTimeoutJob = null
        fgsDowngradeJob?.cancel()
        fgsDowngradeJob = null

        if (::sessionManager.isInitialized) {
            stopVoiceTyping(endedReason = "service_destroyed")
            sessionManager.release()
        }
        FloatingBubbleManager.setNetworkProblem(false)
        internetWatch?.stop()
        internetWatch = null
        FloatingBubbleManager.setInternetOff(false)
        if (::overlayWindowManager.isInitialized) {
            overlayWindowManager.onRingShownChanged = null
            overlayWindowManager.onDestroy()
        }
        serviceScope.cancel()

        if (instance == this) {
            instance = null
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val enabled = FloatingBubbleManager.isBubbleEnabledSync(this)
        val hasOverlay = FloatingBubbleManager.canDrawOverlays(this)
        val recording = ::sessionManager.isInitialized && sessionManager.isRecording
        Log.d(TAG, "FloatingBubbleService onTaskRemoved: enabled=$enabled recording=$recording")
        com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.record(
            context = this,
            type = DiagnosticType.TASK_REMOVED,
            message = "was_recording=$recording keep_alive=$enabled"
        )
        if (TaskRemovalPolicy.shouldReleaseSessionOnTaskRemoved(enabled)) {
            if (::sessionManager.isInitialized) {
                stopVoiceTyping(endedReason = "task_removed")
                sessionManager.release()
            }
            FloatingBubbleManager.setNetworkProblem(false)
            return
        }
        if (!recording) {
            enterSpecialUseForeground()
        }
        if (TaskRemovalPolicy.shouldRebuildOverlayOnTaskRemoved(enabled, hasOverlay)) {
            rebuildOverlayIfNeeded("task_removed")
            serviceScope.launch(Dispatchers.Main) {
                delay(300L)
                if (FloatingBubbleManager.isBubbleEnabledSync(this@FloatingBubbleService) &&
                    FloatingBubbleManager.canDrawOverlays(this@FloatingBubbleService)
                ) {
                    rebuildOverlayIfNeeded("task_removed_settled")
                }
            }
        }
        com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.resetJobSuccessStreak(this)
        BubbleRecoveryJobScheduler.schedule(this, RecoveryJobPolicy.DEFAULT_DELAY_MS)
        if (!recording && hasOverlay) {
            FloatingBubbleManager.startBubbleService(this, source = "task_removed_keepalive")
        }
    }
}
