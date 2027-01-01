package com.princeniithompson.rapcha.service

import androidx.annotation.RequiresApi
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.princeniithompson.rapcha.data.DiagnosticSource
import com.princeniithompson.rapcha.data.DiagnosticType
import com.princeniithompson.rapcha.diagnostics.BubbleHealthLog
import com.princeniithompson.rapcha.service.floating.FloatingTextInjector
import com.princeniithompson.rapcha.service.floating.TextFieldPlace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

open class RapchaAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "RapchaAccessService"
        /**
         * v24 fell back to the locked session label (never a real package) when no foreground
         * package was known, which made the window search prefer the focused/active window.
         * This sentinel keeps that exact behaviour without the session label.
         */
        private const val NO_ACTIVE_PACKAGE = "<no-active-package>"
        const val VERIFICATION_ATTEMPTS = 2
        const val VERIFY_WAIT_MS = 50L
        /** Verification may poll, but a slow read must not be treated as a failed insert. */
        const val VERIFY_POLL_BUDGET_MS = 600L
        private const val IME_KEEP_ALIVE_FIRST_TICK_MS = 1_000L
        private const val IME_KEEP_ALIVE_INTERVAL_MS = 8_000L
        private const val IME_KEEP_ALIVE_RETRY_MS = 1_000L
        private const val IME_KEEP_ALIVE_MAX_TTL_MS = 15L * 60L * 1000L
        /** The keyboard needs a moment to slide back in. Until then it counts as open. */
        private const val KEYBOARD_RETURN_MS = 1_200L

        /** A moment for the phone before the text field is asked for the keyboard. */
        private const val KEYBOARD_ASK_MS = 110L
        const val KEYBOARD_WATCH_MS = KeyboardSettleStateMachine.KEYBOARD_WATCH_MS
        const val EVAL_THROTTLE_MS = 40L
        var instance: RapchaAccessibilityService? = null
            internal set

        @Volatile
        var lastConnectedElapsedMs: Long = 0L
            internal set

        @Volatile
        var lastEventElapsedMs: Long = 0L
            internal set

        @Volatile
        private var bubbleBound = false

        /** v23: true while this accessibility service holds a binding to FloatingBubbleService. */
        fun isBubbleBound(): Boolean = bubbleBound
    }

    private var bubbleConnection: android.content.ServiceConnection? = null

    /**
     * v23: bind FloatingBubbleService from this (running, system-bound) accessibility service.
     * Unlike startForegroundService from the background, Android 12+ never refuses this, and the
     * bubble service then lives as long as this binding. Idempotent; main thread.
     */
    fun bindBubbleService(source: String): Boolean {
        if (bubbleConnection != null) return true
        if (!FloatingBubbleManager.isBubbleEnabledSync(this) || !FloatingBubbleManager.canDrawOverlays(this)) {
            return false
        }
        val connection = object : android.content.ServiceConnection {
            override fun onServiceConnected(name: android.content.ComponentName?, service: android.os.IBinder?) {
                Log.d(TAG, "Bubble service bound ($source)")
            }

            override fun onServiceDisconnected(name: android.content.ComponentName?) {
                Log.w(TAG, "Bubble service disconnected")
            }

            override fun onBindingDied(name: android.content.ComponentName?) {
                // The binding cannot recover by itself; drop it and bind again shortly.
                BubbleHealthLog.record(this@RapchaAccessibilityService, DiagnosticType.WARNING, "bubble_binding_died")
                mainHandler.post {
                    unbindBubbleService("binding_died")
                    if (instance === this@RapchaAccessibilityService) {
                        bindBubbleService("rebind_after_death")
                    }
                }
            }
        }
        val ok = try {
            bindService(
                Intent(this, FloatingBubbleService::class.java),
                connection,
                Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT
            )
        } catch (t: Throwable) {
            BubbleHealthLog.record(
                this,
                DiagnosticType.FGS_REFUSED,
                "site=a11y_bind source=$source kind=${t.javaClass.simpleName} detail=${t.message?.take(120)}"
            )
            false
        }
        if (ok) {
            bubbleConnection = connection
            bubbleBound = true
        } else {
            try { unbindService(connection) } catch (_: Throwable) {}
        }
        return ok
    }

    fun unbindBubbleService(reason: String) {
        val connection = bubbleConnection ?: return
        bubbleConnection = null
        bubbleBound = false
        try {
            unbindService(connection)
        } catch (t: Throwable) {
            Log.w(TAG, "unbindBubbleService($reason) failed: ${t.javaClass.simpleName}")
        }
    }

    /** v23: keyboard state already computed on the eval thread; no binder call on the caller. */
    fun isImeVisibleCached(): Boolean = lastImeWindowPresent || lastReportedKeyboardVisible == true

    @Volatile
    private var keyboardReturnsUntilMs = 0L

    /**
     * Puts the keyboard away while the user talks, or brings it back. The text field stays open, so the
     * words still land in it. Android brings the keyboard back by itself when this service stops.
     */
    fun setKeyboardAway(away: Boolean): Boolean {
        val mode = if (away) SHOW_MODE_HIDDEN else SHOW_MODE_AUTO
        val done = try {
            val keyboard = softKeyboardController
            keyboard.showMode == mode || keyboard.setShowMode(mode)
        } catch (t: Throwable) {
            Log.w(TAG, "The keyboard could not be moved: ${t.javaClass.simpleName}")
            false
        }
        if (away) {
            keyboardReturnsUntilMs = 0L
        } else if (done) {
            // Without this the ring would leave and come back while the keyboard slides in.
            keyboardReturnsUntilMs = SystemClock.elapsedRealtime() + KEYBOARD_RETURN_MS
            mainHandler.postDelayed({ requestEvaluation() }, KEYBOARD_RETURN_MS + 50L)
            mainHandler.postDelayed({ askFieldForKeyboard(again = true) }, KEYBOARD_ASK_MS)
        }
        return done
    }

    /**
     * Many apps do not open the keyboard again by themselves. So the text field is tapped once, like a
     * finger would do it, and the cursor goes back to the place where it was.
     */
    private fun askFieldForKeyboard(again: Boolean) {
        if (isImeVisibleNow() || !hasFocusedEditableField()) return
        val field = lastFocusedEditableNode ?: return
        try {
            // The user put it away again in the meantime.
            if (softKeyboardController.showMode == SHOW_MODE_HIDDEN) return
            val from = field.textSelectionStart
            val to = field.textSelectionEnd
            val length = field.text?.length ?: 0
            field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (from in 0..length && to in from..length) {
                mainHandler.postDelayed({ putCursorBack(field, from, to, length) }, KEYBOARD_ASK_MS)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "The text field could not be tapped: ${t.javaClass.simpleName}")
        }
        if (again) mainHandler.postDelayed({ askFieldForKeyboard(again = false) }, KEYBOARD_ASK_MS * 4)
    }

    private fun putCursorBack(field: AccessibilityNodeInfo, from: Int, to: Int, length: Int) {
        try {
            // New words came in the meantime: the cursor is right where it is.
            if (!field.refresh() || (field.text?.length ?: 0) != length) return
            if (field.textSelectionStart == from && field.textSelectionEnd == to) return
            field.performAction(
                AccessibilityNodeInfo.ACTION_SET_SELECTION,
                Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, from)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, to)
                }
            )
        } catch (_: Throwable) {
        }
    }

    /** A talk that was cut off must never leave the phone without a keyboard. */
    private fun makeSureKeyboardIsBack() {
        try {
            val keyboard = softKeyboardController
            if (keyboard.showMode == SHOW_MODE_HIDDEN) keyboard.setShowMode(SHOW_MODE_AUTO)
        } catch (_: Throwable) {
        }
    }

    /** v23: ask the eval thread for a fresh keyboard/focus evaluation (non-blocking). */
    fun requestEvaluation() {
        scheduleCoalescedEvaluation(delayMs = 0L)
    }

    @Volatile
    private var lastFocusedEditableNode: AccessibilityNodeInfo? = null

    @Volatile
    private var lastEditableFocusElapsedMs: Long = 0L

    @Volatile
    var lastSeenClassName: String? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val keyboardSettle = KeyboardSettleStateMachine()
    private val evalLock = Any()
    private val evalQueued = AtomicBoolean(false)
    private var evalThread: HandlerThread? = null
    private var evalHandler: Handler? = null
    private var lastEvalCompletedElapsedMs = 0L

    private var pendingHasWindowEvent = false
    private var pendingWindowEventType = 0
    private var pendingWindowPkg: String? = null
    private var pendingWindowClass: String? = null
    private var pendingWindowTitle: String? = null
    private var pendingFocusedNode: AccessibilityNodeInfo? = null

    private val evalRunnable = Runnable { runCoalescedEvaluation() }
    @Volatile
    private var watchRecheckPending = false
    private val keyboardWatchRunnable = Runnable {
        watchRecheckPending = false
        scheduleCoalescedEvaluation(delayMs = 0L)
    }

    private var receiversRegistered = false

    private var screenInteractive = true

    /** Last non-system app in front (only used to scope the injection target search). */
    @Volatile
    private var lastForegroundPackage: String? = null
    @Volatile
    private var lastImeWindowPresent = false
    private var lastReportedImeTopPx = 0
    private val screenReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenInteractive = false
                    lastFocusedEditableNode = null
                    lastEditableFocusElapsedMs = 0L
                    lastImeWindowPresent = false
                    lastReportedImeWindowPresent = false
                    lastReportedImeWindowState = ImeWindowState()
                    keyboardSettle.reset(false)
                    FloatingBubbleManager.notifyImeWindowState(ImeWindowState())
                    if (lastReportedKeyboardVisible != false) {
                        lastReportedKeyboardVisible = false
                        FloatingBubbleManager.notifyKeyboardVisibility(false)
                        FloatingBubbleManager.notifyFieldFocus(false)
                    }
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    screenInteractive = isScreenInteractive()
                    scheduleCoalescedEvaluation(delayMs = 0L)
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        setupServiceConnection(reason = "onServiceConnected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Log.w(TAG, "RapchaAccessibilityService onUnbind")
        teardownConnectionState(clearEvalWorker = true)
        A11yWatchdog.onServiceUnbound(this)
        return true
    }

    override fun onRebind(intent: Intent?) {
        super.onRebind(intent)
        Log.d(TAG, "RapchaAccessibilityService onRebind")
        setupServiceConnection(reason = "onRebind")
    }

    private fun setupServiceConnection(reason: String) {
        instance = this
        lastConnectedElapsedMs = SystemClock.elapsedRealtime()
        FloatingBubbleManager.setAccessibilityConnected(true)
        A11yWatchdog.onServiceBound(this)
        Log.d(TAG, "RapchaAccessibilityService active ($reason)")

        ensureEvalWorker()
        registerServiceReceivers()
        makeSureKeyboardIsBack()

        if (serviceInfo == null) {
            val info = AccessibilityServiceInfo()
            val targetEventTypes = AccessibilityEvent.TYPE_VIEW_FOCUSED or
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOWS_CHANGED

            var targetFlags = AccessibilityServiceInfo.DEFAULT or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                targetFlags = targetFlags or AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
            }

            info.eventTypes = targetEventTypes
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            info.flags = targetFlags
            info.notificationTimeout = 50
            serviceInfo = info
        }

        screenInteractive = isScreenInteractive()
        scheduleCoalescedEvaluation(delayMs = 0L)

        // Start or recover bubble service without swapping its WindowManager
        if (FloatingBubbleManager.isBubbleEnabledSync(this)) {
            if (FloatingBubbleService.instance == null &&
                BubbleHealthLog.lastStopReason(this) == BubbleHealthLog.STOP_UNEXPECTED
            ) {
                FloatingBubbleManager.startBubbleService(this, source = "a11y_recover_$reason")
            } else {
                FloatingBubbleManager.startEnabledBubble(this, source = reason)
            }
        }
    }

    private fun ensureEvalWorker() {
        synchronized(evalLock) {
            if (evalThread == null || evalThread?.isAlive != true) {
                val thread = HandlerThread("rapcha-a11y-eval", Process.THREAD_PRIORITY_DEFAULT).apply {
                    isDaemon = true
                    start()
                }
                evalThread = thread
                evalHandler = Handler(thread.looper)
            }
        }
    }

    private fun registerServiceReceivers() {
        if (receiversRegistered) return
        try {
            val screenFilter = android.content.IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenReceiver, screenFilter, RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenReceiver, screenFilter)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error registering screen receiver: ${e.message}")
            BubbleHealthLog.record(this, DiagnosticType.WARNING, "a11y_screen_receiver_failed kind=${e.javaClass.simpleName}")
        }
        receiversRegistered = true
    }

    private var lastReportedKeyboardVisible: Boolean? = null
    private var lastReportedImeWindowPresent: Boolean? = null
    private var lastReportedImeWindowState: ImeWindowState? = null
    private var enabledImePackages: Set<String> = emptySet()
    private var enabledImePackagesAt = 0L

    @Volatile
    private var multiSelectScrollListener: (() -> Unit)? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val type = event.eventType
        if (type == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            multiSelectScrollListener?.invoke()
            return
        }
        lastEventElapsedMs = SystemClock.elapsedRealtime()
        val pkg = event.packageName?.toString()
        val cls = event.className?.toString()
        val title = if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            event.text?.firstOrNull()?.toString()
        } else {
            null
        }
        val focusSource = if (type == AccessibilityEvent.TYPE_VIEW_FOCUSED) {
            try {
                event.source
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }

        synchronized(evalLock) {
            if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
            ) {
                pendingHasWindowEvent = true
                pendingWindowEventType = type
                pendingWindowPkg = pkg
                if (cls != null) pendingWindowClass = cls
                if (title != null) pendingWindowTitle = title
            }
            if (focusSource != null) {
                val prevPending = pendingFocusedNode
                pendingFocusedNode = focusSource
                if (prevPending != null && prevPending !== focusSource) {
                    safeRecycle(prevPending)
                }
            }
        }

        val elapsedSinceLast = lastEventElapsedMs - lastEvalCompletedElapsedMs
        val delayMs = if (elapsedSinceLast in 0L until EVAL_THROTTLE_MS) {
            EVAL_THROTTLE_MS - elapsedSinceLast
        } else {
            0L
        }
        scheduleCoalescedEvaluation(delayMs)
    }

    private fun scheduleCoalescedEvaluation(delayMs: Long) {
        if (!evalQueued.compareAndSet(false, true)) return
        ensureEvalWorker()
        val handler = evalHandler
        if (handler != null) {
            handler.postDelayed(evalRunnable, delayMs)
        } else {
            evalQueued.set(false)
        }
    }

    private fun runCoalescedEvaluation() {
        evalQueued.set(false)
        val started = SystemClock.elapsedRealtime()
        val hasWindowEvent: Boolean
        val windowEventType: Int
        val windowPkg: String?
        val windowClass: String?
        val windowTitle: String?
        val focusCandidate: AccessibilityNodeInfo?

        synchronized(evalLock) {
            hasWindowEvent = pendingHasWindowEvent
            windowEventType = pendingWindowEventType
            windowPkg = pendingWindowPkg
            windowClass = pendingWindowClass
            windowTitle = pendingWindowTitle
            focusCandidate = pendingFocusedNode

            pendingHasWindowEvent = false
            pendingWindowEventType = 0
            pendingWindowPkg = null
            pendingWindowClass = null
            pendingWindowTitle = null
            pendingFocusedNode = null
        }

        try {
            val sessionProtected = FloatingBubbleService.instance?.isBubbleSessionActive() == true ||
                FloatingBubbleManager.isRecording.value ||
                started < keyboardReturnsUntilMs
            screenInteractive = isScreenInteractive()
            val deviceLocked = isDeviceLocked()
            if (KeyboardVisibilityGuard.shouldSuppressForDeviceState(screenInteractive, deviceLocked) &&
                !sessionProtected
            ) {
                safeRecycle(focusCandidate)
                lastFocusedEditableNode = null
                lastEditableFocusElapsedMs = 0L
                lastImeWindowPresent = false
                lastReportedImeWindowPresent = false
                lastReportedImeWindowState = ImeWindowState()
                lastReportedImeTopPx = 0
                keyboardSettle.reset(false)
                mainHandler.post {
                    FloatingBubbleManager.notifyImeWindowState(ImeWindowState())
                }
                if (lastReportedKeyboardVisible != false) {
                    lastReportedKeyboardVisible = false
                    mainHandler.post {
                        FloatingBubbleManager.notifyKeyboardBounds(0)
                        FloatingBubbleManager.notifyKeyboardVisibility(false)
                        FloatingBubbleManager.notifyFieldFocus(false)
                    }
                }
                return
            }

            if (hasWindowEvent && windowEventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && windowClass != null) {
                lastSeenClassName = windowClass
            }

            // 1. Single getWindows() binder call for IME presence, IME bounds, app windows, and foreground resolution
            val currentWindows = try {
                windows ?: emptyList()
            } catch (_: Throwable) {
                emptyList()
            }

            val minImeSizePx = (com.princeniithompson.rapcha.service.floating.BubbleChromeGeometry.PIXEL_GLOW_COMPACT_IME_MIN_HEIGHT_DP *
                resources.displayMetrics.density).toInt().coerceAtLeast(1)
            var isImeWindowPresent = false
            var imeWindowEntryPresent = false
            var hasValidPixelGlowImeRect = false
            var imeTopPx = 0
            var pgImeLeftPx = Int.MAX_VALUE
            var pgImeTopPx = Int.MAX_VALUE
            var pgImeRightPx = 0
            var pgImeBottomPx = 0
            val appWindows = ArrayList<ForegroundAppPicker.AppWindow>(currentWindows.size)
            for (window in currentWindows) {
                val wType = try {
                    window.type
                } catch (_: Throwable) {
                    continue
                }
                if (wType == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    imeWindowEntryPresent = true
                    val bounds = Rect()
                    val imeVisible = try {
                        window.getBoundsInScreen(bounds)
                        bounds.width() > 0 && bounds.height() > 0
                    } catch (_: Throwable) {
                        false
                    }
                    if (imeVisible) {
                        isImeWindowPresent = true
                        if (bounds.top > 0 && (imeTopPx == 0 || bounds.top < imeTopPx)) {
                            imeTopPx = bounds.top
                        }
                        if (bounds.width() >= minImeSizePx && bounds.height() >= minImeSizePx) {
                            hasValidPixelGlowImeRect = true
                            if (bounds.left < pgImeLeftPx) pgImeLeftPx = bounds.left
                            if (bounds.top < pgImeTopPx) pgImeTopPx = bounds.top
                            if (bounds.right > pgImeRightPx) pgImeRightPx = bounds.right
                            if (bounds.bottom > pgImeBottomPx) pgImeBottomPx = bounds.bottom
                        }
                    }
                    continue
                }
                if (wType != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val isActiveOrFocused = try {
                    window.isActive || window.isFocused
                } catch (_: Throwable) {
                    false
                }
                if (!isActiveOrFocused) continue
                val rootNode = try {
                    window.root
                } catch (_: Throwable) {
                    null
                }
                val rootPkg = try {
                    rootNode?.packageName?.toString()
                } catch (_: Throwable) {
                    null
                } finally {
                    safeRecycle(rootNode)
                }
                if (rootPkg == null) continue
                appWindows.add(
                    ForegroundAppPicker.AppWindow(
                        packageName = rootPkg,
                        active = window.isActive,
                        focused = window.isFocused,
                        typeApplication = true
                    )
                )
            }

            val activeWindowIsLauncherOrIgnored = appWindows.none {
                !isForegroundNoise(it.packageName) && !ForegroundAppPicker.isLauncherPackage(it.packageName)
            }
            val wasImePresent = lastImeWindowPresent
            lastImeWindowPresent = isImeWindowPresent

            // 2. Focus candidate evaluation off the main thread (preserves editable node for FloatingTextInjector)
            var focusedEditableConfirmed = false
            if (focusCandidate != null) {
                val focusPkg = try {
                    focusCandidate.packageName?.toString()
                } catch (_: Throwable) {
                    null
                }
                val visibleToUser = try {
                    focusCandidate.isVisibleToUser
                } catch (_: Throwable) {
                    true
                }
                val ignoredFocus = !focusPkg.isNullOrBlank() && (
                    isForegroundNoise(focusPkg) ||
                        (!isImeWindowPresent && ForegroundAppPicker.isLauncherPackage(focusPkg))
                    )
                val editable = visibleToUser && !ignoredFocus && try {
                    isEditableNode(focusCandidate)
                } catch (_: Throwable) {
                    false
                }
                if (editable) {
                    lastFocusedEditableNode = focusCandidate
                    lastEditableFocusElapsedMs = started
                    focusedEditableConfirmed = true
                    val focusRect = Rect()
                    val hasValidBounds = try {
                        focusCandidate.getBoundsInScreen(focusRect)
                        focusRect.width() > 0 && focusRect.height() > 0
                    } catch (_: Throwable) {
                        false
                    }
                    mainHandler.post {
                        FloatingBubbleManager.notifyFieldFocus(true)
                        if (hasValidBounds) {
                            FloatingBubbleManager.notifyFocusedFieldBounds(focusRect)
                        }
                    }
                } else {
                    safeRecycle(focusCandidate)
                }
            }

            // Refresh bounds of the active focused editable node (e.g. after rotation or keyboard resize)
            if (!focusedEditableConfirmed) {
                val trackedNode = lastFocusedEditableNode
                if (trackedNode != null) {
                    val refreshedRect = try {
                        if (trackedNode.refresh() && trackedNode.isVisibleToUser) {
                            Rect().also { trackedNode.getBoundsInScreen(it) }
                                .takeIf { it.width() > 0 && it.height() > 0 }
                        } else {
                            null
                        }
                    } catch (_: Throwable) {
                        null
                    }
                    if (refreshedRect != null) {
                        mainHandler.post {
                            FloatingBubbleManager.notifyFocusedFieldBounds(refreshedRect)
                        }
                    }
                }
            }

            // 3. Foreground package resolution & immediate package Safe Mode hold
            var resolvedPkgForGuard: String? = null
            if (hasWindowEvent || windowPkg != null) {
                if (windowPkg != null && windowPkg != packageName && !isForegroundNoise(windowPkg)) {
                    try {
                        if (lastFocusedEditableNode?.refresh() == false) {
                            lastFocusedEditableNode = null
                        }
                    } catch (_: Throwable) {
                        lastFocusedEditableNode = null
                    }
                }
                val resolvedPkg = ForegroundAppPicker.resolve(
                    windows = appWindows,
                    eventPackage = windowPkg,
                    heldPackage = lastForegroundPackage,
                    ignored = ::isForegroundNoise,
                    packageSensitive = { false }
                )
                resolvedPkgForGuard = resolvedPkg
                if (resolvedPkg != null && !IgnoredPackages.isIgnoredPackage(this, resolvedPkg)) {
                    lastForegroundPackage = resolvedPkg
                }
            } else {
                resolvedPkgForGuard = ForegroundAppPicker.pick(
                    appWindows,
                    ::isForegroundNoise,
                    { false }
                ) ?: lastForegroundPackage
            }

            val focusNodePkg = try {
                lastFocusedEditableNode?.packageName?.toString()
            } catch (_: Throwable) {
                null
            }
            if (KeyboardVisibilityGuard.shouldClearFallbackFocusOnTransition(
                    wasImeVisible = wasImePresent,
                    isImeVisible = isImeWindowPresent,
                    focusEventJustConfirmed = focusedEditableConfirmed,
                    activeWindowIsLauncherOrIgnored = activeWindowIsLauncherOrIgnored,
                    focusNodePackage = focusNodePkg,
                    activePackage = resolvedPkgForGuard
                )
            ) {
                // Decoupled from text injection: clear visibility fallback timers only,
                // never discard lastFocusedEditableNode which FloatingTextInjector P3 relies on.
                lastEditableFocusElapsedMs = 0L
                focusedEditableConfirmed = false
            }

            if (isImeWindowPresent) {
                lastEditableFocusElapsedMs = started
            }

            // 4. Settling state machine for keyboard show/hide
            val settledVisible = keyboardSettle.evaluate(
                imeWindowPresent = isImeWindowPresent,
                focusedEditableActive = focusedEditableConfirmed,
                lastTypingOrFocusElapsedMs = lastEditableFocusElapsedMs,
                sessionProtected = sessionProtected,
                nowMs = started
            )

            val resolvedImeTopPx = when {
                isImeWindowPresent && imeTopPx > 0 -> imeTopPx
                !settledVisible -> 0
                else -> lastReportedImeTopPx
            }
            val boundsChanged = resolvedImeTopPx != lastReportedImeTopPx
            if (boundsChanged) {
                lastReportedImeTopPx = resolvedImeTopPx
            }

            val currentImeWindowState = if (
                hasValidPixelGlowImeRect &&
                pgImeTopPx != Int.MAX_VALUE &&
                pgImeBottomPx > pgImeTopPx
            ) {
                ImeWindowState(
                    isVisible = true,
                    leftPx = if (pgImeLeftPx == Int.MAX_VALUE) 0 else pgImeLeftPx.coerceAtLeast(0),
                    topPx = pgImeTopPx.coerceAtLeast(0),
                    rightPx = pgImeRightPx.coerceAtLeast(0),
                    bottomPx = pgImeBottomPx.coerceAtLeast(0)
                )
            } else {
                ImeWindowState()
            }
            val imeStateChanged = lastReportedImeWindowState != currentImeWindowState
            if (imeStateChanged) {
                lastReportedImeWindowState = currentImeWindowState
            }
            val imeWindowChanged = lastReportedImeWindowPresent != isImeWindowPresent
            if (imeWindowChanged) {
                lastReportedImeWindowPresent = isImeWindowPresent
            }

            val previousVisible = lastReportedKeyboardVisible
            val visibilityChanged = previousVisible != settledVisible
            if (visibilityChanged) {
                lastReportedKeyboardVisible = settledVisible
                Log.d(
                    TAG,
                    "Keyboard visibility settled -> $settledVisible (ime=$isImeWindowPresent top=$resolvedImeTopPx h=${currentImeWindowState.heightPx})"
                )
                if (settledVisible) {
                    BubbleHealthLog.recordShowOpportunity(
                        context = this,
                        trigger = "ime_window"
                    )
                }
            }
            if (visibilityChanged || boundsChanged || imeWindowChanged || imeStateChanged) {
                mainHandler.post {
                    if (boundsChanged) {
                        FloatingBubbleManager.notifyKeyboardBounds(resolvedImeTopPx)
                    }
                    if (imeStateChanged) {
                        FloatingBubbleManager.notifyImeWindowState(currentImeWindowState)
                    }
                    if (imeWindowChanged) {
                        FloatingBubbleManager.notifyImeWindowPresent(isImeWindowPresent)
                    }
                    if (visibilityChanged) {
                        FloatingBubbleManager.notifyKeyboardVisibility(settledVisible)
                        if (settledVisible &&
                            FloatingBubbleService.instance == null &&
                            FloatingBubbleManager.isBubbleEnabledSync(this) &&
                            FloatingBubbleManager.canDrawOverlays(this)
                        ) {
                            FloatingBubbleManager.startBubbleService(this, source = "a11y_ime_recover")
                        }
                        if (!settledVisible && !focusedEditableConfirmed) {
                            FloatingBubbleManager.notifyFieldFocus(false)
                        }
                    }
                }
            }

            val watchDelayMs = KeyboardWatchPolicy.recheckDelayMs(
                hasWindowEvent = hasWindowEvent,
                isWindowsChangedEvent = hasWindowEvent && windowEventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED,
                imeWindowEntryPresent = imeWindowEntryPresent,
                isImeWindowPresent = isImeWindowPresent,
                wasImePresent = wasImePresent,
                focusedEditableConfirmed = focusedEditableConfirmed,
                previousVisible = previousVisible,
                settledVisible = settledVisible,
                imeWindowChanged = imeWindowChanged,
                imeStateChanged = imeStateChanged
            )
            if (watchDelayMs != null) {
                mainHandler.post {
                    scheduleKeyboardWatch(watchDelayMs)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Worker accessibility evaluation failed cleanly", t)
        } finally {
            lastEvalCompletedElapsedMs = SystemClock.elapsedRealtime()
        }
    }

    /** System UI, Rapcha, name-heuristic IMEs, and the device's enabled IME list. */
    private fun isForegroundNoise(pkg: String): Boolean {
        if (IgnoredPackages.isIgnoredPackage(this, pkg)) return true
        return enabledImePackages().contains(pkg.lowercase())
    }

    private fun safeRecycle(node: AccessibilityNodeInfo?) {
        if (node == null) return
        try {
            @Suppress("DEPRECATION")
            node.recycle()
        } catch (_: Throwable) {
        }
    }

    private fun enabledImePackages(): Set<String> {
        val now = SystemClock.uptimeMillis()
        if (enabledImePackagesAt != 0L && now - enabledImePackagesAt < 60_000L) return enabledImePackages
        enabledImePackages = try {
            EnabledImePackages.load(this)
        } catch (_: Throwable) {
            emptySet()
        }
        enabledImePackagesAt = now
        return enabledImePackages
    }

    private fun readAppWindows(): List<ForegroundAppPicker.AppWindow> {
        val current = try {
            getWindows()
        } catch (_: Throwable) {
            null
        } ?: return emptyList()
        val windows = ArrayList<ForegroundAppPicker.AppWindow>(current.size)
        for (window in current) {
            val isApp = try { window.type == AccessibilityWindowInfo.TYPE_APPLICATION } catch (_: Throwable) { false }
            if (!isApp) continue
            val activeOrFocused = try { window.isActive || window.isFocused } catch (_: Throwable) { false }
            if (!activeOrFocused) continue
            val rootNode = try {
                window.root
            } catch (_: Throwable) {
                null
            }
            val pkg = try {
                rootNode?.packageName?.toString()
            } catch (_: Throwable) {
                null
            } finally {
                safeRecycle(rootNode)
            }
            if (pkg == null) continue
            val isActiveWin = try { window.isActive } catch (_: Throwable) { false }
            val isFocusedWin = try { window.isFocused } catch (_: Throwable) { false }
            windows.add(
                ForegroundAppPicker.AppWindow(
                    packageName = pkg,
                    active = isActiveWin,
                    focused = isFocusedWin,
                    typeApplication = true
                )
            )
        }
        return windows
    }

    /**
     * App detection and the Safe Mode tree walk run off the main thread.
     * A thrown node query falls back to the package list so a banking app
     * still hides the bubble. Screen titles are not a trigger.
     */
    private fun isScreenInteractive(): Boolean {
        val power = getSystemService(POWER_SERVICE) as? PowerManager ?: return true
        return power.isInteractive
    }

    private fun isDeviceLocked(): Boolean {
        val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return try {
            km.isKeyguardLocked || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && km.isDeviceLocked)
        } catch (_: Throwable) {
            false
        }
    }

    private fun scheduleKeyboardWatch(delayMs: Long = KEYBOARD_WATCH_MS) {
        if (watchRecheckPending) return
        watchRecheckPending = true
        mainHandler.removeCallbacks(keyboardWatchRunnable)
        mainHandler.postDelayed(keyboardWatchRunnable, delayMs.coerceAtLeast(50L))
    }

    fun isImeVisibleNow(): Boolean {
        if (KeyboardVisibilityGuard.shouldSuppressForDeviceState(isScreenInteractive(), isDeviceLocked())) {
            return false
        }
        val currentWindows = try {
            getWindows() ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
        return currentWindows.any { window ->
            try {
                if (window.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) return@any false
                val bounds = Rect()
                window.getBoundsInScreen(bounds)
                bounds.width() > 0 && bounds.height() > 0
            } catch (_: Throwable) {
                false
            }
        }
    }

    fun hasFocusedEditableField(): Boolean {
        val node = lastFocusedEditableNode ?: return false
        return try {
            node.refresh() && node.isFocused && node.isVisibleToUser && isEditableNode(node)
        } catch (_: Throwable) {
            false
        }
    }

    private fun isEditableNode(node: AccessibilityNodeInfo): Boolean {
        val className = node.className?.toString()
        val viewId = try { node.viewIdResourceName } catch (_: Throwable) { null }
        return EditableNodePolicy.isEditableCandidate(
            isEditable = node.isEditable,
            className = className,
            viewIdResourceName = viewId,
            supportsActionSetText = FloatingTextInjector.supportsActionSetText(node)
        )
    }

    override fun onInterrupt() {
        Log.w(TAG, "RapchaAccessibilityService interrupted")
    }

    private fun teardownConnectionState(clearEvalWorker: Boolean) {
        mainHandler.removeCallbacksAndMessages(null)
        if (clearEvalWorker) {
            synchronized(evalLock) {
                evalHandler?.removeCallbacksAndMessages(null)
                evalThread?.quitSafely()
                evalThread = null
                evalHandler = null
                evalQueued.set(false)
            }
        }
        if (instance == this) {
            instance = null
            FloatingBubbleManager.setAccessibilityConnected(false)
        }
        unbindBubbleService("a11y_teardown")
        if (receiversRegistered) {
            try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
            receiversRegistered = false
        }
        disarmInputConnectionKeepAlive()
    }

    override fun onDestroy() {
        super.onDestroy()
        multiSelectScrollListener = null
        teardownConnectionState(clearEvalWorker = true)
        lastFocusedEditableNode = null
        Log.d(TAG, "RapchaAccessibilityService destroyed")
    }

    private val imeKeepAliveHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var imeKeepAliveRunnable: Runnable? = null
    private var imeKeepAliveDeadlineMs: Long = 0L

    /**
     * Keeps Android 13+ Accessibility InputMethod's [AccessibilityInputConnection] awake while
     * the user dictates so P1 `commitText` fires immediately on Complete instead of going stale
     * and falling back to P3 `ACTION_SET_TEXT`. Purely read-only (never edits or clears fields).
     */
    fun armInputConnectionKeepAlive() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        imeKeepAliveHandler.post {
            disarmInputConnectionKeepAliveOnMain()
            imeKeepAliveDeadlineMs = android.os.SystemClock.elapsedRealtime() + IME_KEEP_ALIVE_MAX_TTL_MS
            val tick = object : Runnable {
                override fun run() {
                    if (imeKeepAliveRunnable !== this) return
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now >= imeKeepAliveDeadlineMs) {
                        disarmInputConnectionKeepAliveOnMain()
                        return
                    }
                    val ok = probeInputConnectionKeepAliveOnMain()
                    val nextDelay = if (ok) IME_KEEP_ALIVE_INTERVAL_MS else IME_KEEP_ALIVE_RETRY_MS
                    imeKeepAliveHandler.postDelayed(this, nextDelay)
                }
            }
            imeKeepAliveRunnable = tick
            imeKeepAliveHandler.postDelayed(tick, IME_KEEP_ALIVE_FIRST_TICK_MS)
        }
    }

    fun disarmInputConnectionKeepAlive() {
        imeKeepAliveHandler.post { disarmInputConnectionKeepAliveOnMain() }
    }

    private fun disarmInputConnectionKeepAliveOnMain() {
        imeKeepAliveRunnable?.let { imeKeepAliveHandler.removeCallbacks(it) }
        imeKeepAliveRunnable = null
        imeKeepAliveDeadlineMs = 0L
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun probeInputConnectionKeepAliveOnMain(): Boolean {
        return try {
            val connection = inputMethod?.currentInputConnection
            if (connection != null) {
                // Lightweight read-only probe keeps the IPC input connection warm without mutating text.
                connection.getSurroundingText(1, 1, 0)
                true
            } else {
                // Gentle focus check only if the previously tracked editable node is still attached.
                val node = lastFocusedEditableNode
                if (node != null) {
                    try {
                        node.refresh()
                        if (!node.isFocused && isEditableNode(node)) {
                            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                        }
                    } catch (_: Throwable) {
                    }
                }
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Determines whether the given node contains real, genuine user text versus an empty
     * field or a placeholder/hint string.
     * Safety check: Ignores isShowingHintText when content length exceeds 15 characters,
     * ensuring that long text in apps like Chrome or WhatsApp is never identified as a hint and overwritten.
     */
    fun extractGenuineText(node: AccessibilityNodeInfo): String {
        return com.princeniithompson.rapcha.service.floating.FloatingTextInjector.extractGenuineText(node)
    }

    fun injectTextSafely(node: AccessibilityNodeInfo, dictatedText: String): Boolean {
        return com.princeniithompson.rapcha.service.floating.FloatingTextInjector.injectTextSafely(node, dictatedText)
    }

    /**
     * Injects transcribed text. The clipboard is never written here.
     *
     * P1, API 33+: the accessibility service input connection `commitText`. No clipboard.
     * P2: the headless companion IME [RapchaInputMethodService.commitText], when it is active.
     * P3: caret-aware [injectTextSafely], only when P1 and P2 are both unavailable.
     * [injectionMethod] is `NO_TARGET_NODE` only when none of those targets exist. The caller
     * may copy to the clipboard in that case alone.
     */
    open suspend fun injectTextDetailed(newText: String): com.princeniithompson.rapcha.data.InjectionEvent {
        val startTime = android.os.SystemClock.elapsedRealtime()
        val wordCount = newText.trim().split("\\s+".toRegex()).count { it.isNotBlank() }
        val rawPreview = newText.take(40)

        if (newText.isEmpty()) {
            return com.princeniithompson.rapcha.data.InjectionEvent(
                textLength = 0,
                wordCount = 0,
                rawTextPreview = "",
                finalOutcome = "FAILED",
                injectionMethod = "NONE",
                resultDetails = "SKIPPED: Text is empty"
            )
        }

        val p1 = commitWithAccessibilityInputConnection(newText)
        val p2 = if (p1 == null) commitWithCompanionIme(newText) else null

        var targetNode: AccessibilityNodeInfo? = null
        val (finalOutcome, injectionMethod, resultDetails) = when {
            p1 == true -> {
                Log.i(TAG, "Injection priority P1: accessibility InputConnection.commitText succeeded")
                Triple("SUCCESS", "ACCESSIBILITY_INPUT_CONNECTION", "SUCCESS: P1 accessibility input connection commitText")
            }
            p1 == false -> {
                Log.w(TAG, "Injection priority P1: commitText did not complete. Clipboard suppressed.")
                Triple("FAILED", "ACCESSIBILITY_INPUT_CONNECTION", "FAILED: P1 commitText did not complete")
            }
            p2 == true -> {
                Log.i(TAG, "Injection priority P2: companion IME commitText succeeded")
                Triple("SUCCESS", "COMPANION_IME", "SUCCESS: P2 companion IME commitText")
            }
            p2 == false -> {
                Log.w(TAG, "Injection priority P2: commitText returned false. Clipboard suppressed.")
                Triple("FAILED", "COMPANION_IME", "FAILED: P2 commitText returned false")
            }
            else -> {
                Log.i(TAG, "Injection priority P3: P1 and P2 unavailable, trying caret-aware node write")
                targetNode = getActiveEditableNode()
                if (targetNode != null) {
                    try {
                        targetNode.refresh()
                    } catch (e: Throwable) {
                        Log.w(TAG, "Pre-write node refresh threw: ${e.message}")
                    }
                    try {
                        if (!targetNode.isFocused) {
                            targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                        }
                    } catch (_: Throwable) {}

                    val writeResult = writeRangeAndVerify(targetNode, newText, replaceRange = false, attempts = 2)
                    if (writeResult.outcome == AxWriteOutcome.SUCCESS) {
                        Log.i(TAG, "Injection priority P3: caret-aware ACTION_SET_TEXT succeeded")
                        Triple("SUCCESS", "DIRECT_ACTION_SET_TEXT", "SUCCESS: ${writeResult.details}")
                    } else {
                        Log.w(TAG, "Injection priority P3 failed (${writeResult.details}). Clipboard suppressed.")
                        Triple("FAILED", "DIRECT_ACTION_SET_TEXT", "FAILED: ${writeResult.details}")
                    }
                } else {
                    Log.i(TAG, "Injection priority: no target field. Clipboard fallback is allowed.")
                    Triple("FAILED", "NO_TARGET_NODE", "FAILED: No active editable node found")
                }
            }
        }

        val elapsed = android.os.SystemClock.elapsedRealtime() - startTime
        val nodeToInspect = targetNode ?: lastFocusedEditableNode
        val nodePkg = try { nodeToInspect?.packageName?.toString() ?: getActivePackageName() ?: "Unknown" } catch (_: Throwable) { "Unknown" }
        val appName = "App"

        return com.princeniithompson.rapcha.data.InjectionEvent(
            targetPackage = nodePkg,
            targetAppName = appName,
            targetNodeClass = nodeToInspect?.className?.toString(),
            isFocused = nodeToInspect?.isFocused ?: false,
            isEditable = nodeToInspect?.let { isEditableNode(it) } ?: false,
            windowId = nodeToInspect?.windowId ?: -1,
            textLength = newText.length,
            wordCount = wordCount,
            injectionMethod = injectionMethod,
            resultDetails = resultDetails,
            finalOutcome = finalOutcome,
            durationMs = elapsed,
            rawTextPreview = rawPreview
        )
    }

    /**
     * P1. On API 33+, commits on the main looper through
     * [android.accessibilityservice.InputMethod.AccessibilityInputConnection].
     * That `commitText` returns void, so a call that does not throw is success.
     * Returns null when the connection is unavailable, and false when the call throws.
     * A non-null connection means an editor still holds input focus.
     */
    protected open suspend fun commitWithAccessibilityInputConnection(text: String): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Log.d(TAG, "P1 unavailable: accessibility input connection requires API 33")
            return null
        }
        return withContext(Dispatchers.Main.immediate) {
            commitAccessibilityInputConnectionOnMain(text)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU) // only called after the SDK_INT >= 33 check above
    private fun commitAccessibilityInputConnectionOnMain(text: String): Boolean? {
        var connectionBound = false
        return try {
            val method = inputMethod
            if (method == null) {
                Log.d(TAG, "P1 unavailable: accessibility inputMethod is null")
                null
            } else {
                val connection = method.currentInputConnection
                if (connection == null) {
                    Log.d(TAG, "P1 unavailable: currentInputConnection is null (editor focus was lost)")
                    null
                } else {
                    connectionBound = true
                    val focusedNode = try {
                        findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { isEditableNode(it) } == true
                    } catch (_: Throwable) {
                        false
                    }
                    if (!focusedNode) {
                        Log.w(TAG, "P1: committing while no editable FOCUS_INPUT node is visible; input connection is still bound")
                    }
                    connection.commitText(text, 1, null)
                    Log.i(TAG, "P1 commitText invoked focusedNode=$focusedNode len=${text.length}")
                    true
                }
            }
        } catch (e: Throwable) {
            if (connectionBound) {
                Log.w(TAG, "P1 commitText threw: ${e.message}", e)
                false
            } else {
                Log.w(TAG, "P1 unavailable: ${e.message}", e)
                null
            }
        }
    }

    /**
     * Replaces a previous commitText of [previousLength] characters with [newText].
     * commitText appends, so a streamed polish update must delete that earlier
     * paste before writing the revised sentence. Returns null when neither the
     * accessibility input connection nor the companion IME is available.
     */
    open suspend fun rewriteLastCommit(previousLength: Int, newText: String): Boolean? {
        if (newText.isEmpty()) return false
        val p1 = rewriteWithAccessibilityInputConnection(previousLength, newText)
        if (p1 != null) return p1
        return rewriteWithCompanionIme(previousLength, newText)
    }

    private suspend fun rewriteWithAccessibilityInputConnection(previousLength: Int, newText: String): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return withContext(Dispatchers.Main.immediate) {
            var connectionBound = false
            try {
                val connection = inputMethod?.currentInputConnection ?: return@withContext null
                connectionBound = true
                if (previousLength > 0) connection.deleteSurroundingText(previousLength, 0)
                connection.commitText(newText, 1, null)
                true
            } catch (e: Throwable) {
                if (connectionBound) {
                    Log.w(TAG, "P1 rewrite failed: ${e.message}", e)
                    false
                } else {
                    null
                }
            }
        }
    }

    private suspend fun rewriteWithCompanionIme(previousLength: Int, newText: String): Boolean? {
        if (!RapchaInputMethodService.isServiceActive) return null
        return withContext(Dispatchers.Main.immediate) {
            RapchaInputMethodService.rewriteText(previousLength, newText)
        }
    }

    /**
     * P2. Commits through the headless companion IME when that keyboard is the active one.
     * Returns null when it is not active. Runs on the main looper.
     */
    protected open suspend fun commitWithCompanionIme(text: String): Boolean? {
        if (!RapchaInputMethodService.isServiceActive) {
            Log.d(TAG, "P2 unavailable: companion IME is not active")
            return null
        }
        return withContext(Dispatchers.Main.immediate) {
            val committed = RapchaInputMethodService.commitText(text)
            Log.i(TAG, "P2 companion IME commitText result=$committed len=${text.length}")
            committed
        }
    }

    /**
     * Checks if there is an active focused editable node on screen.
     */
    fun hasActiveEditableNode(): Boolean {
        return getActiveEditableNode() != null
    }

    /**
     * Inserts [textToInsert] into [targetNode] with cursor-aware ACTION_SET_TEXT,
     * ACTION_SET_SELECTION, and a two-step edit nudge. Never touches the clipboard.
     * A focused field that fails to accept the write does not copy to the clipboard.
     */
    suspend fun writeRangeAndVerify(
        targetNode: AccessibilityNodeInfo,
        textToInsert: String,
        replaceRange: Boolean = false,
        attempts: Int = VERIFICATION_ATTEMPTS
    ): NodeWriteResult {
        if (textToInsert.isBlank()) {
            Log.w(TAG, "writeRangeAndVerify: textToInsert is blank, aborting to prevent empty note discard")
            return NodeWriteResult(
                outcome = AxWriteOutcome.FAILED,
                details = "Skipped: text to insert is blank",
                writtenText = textToInsert
            )
        }

        if (replaceRange) {
            Log.d(TAG, "replaceRange requested; text is still merged at the caret")
        }

        if (FloatingTextInjector.isRichField(targetNode)) {
            Log.w(TAG, "Rich field: ACTION_SET_TEXT keeps surrounding text. Spans, mention pills, and child chips may be flattened.")
        }

        return writeWithSetText(targetNode, textToInsert, attempts)
    }

    /**
     * Cursor-aware ACTION_SET_TEXT. Retries the merge only when the action returns false
     * and the node text is unchanged. A partial nudge that already changed the field is not
     * merged again, because that would insert the transcript twice.
     * A successful write is not repeated.
     */
    private suspend fun writeWithSetText(
        targetNode: AccessibilityNodeInfo,
        textToInsert: String,
        attempts: Int
    ): NodeWriteResult {
        try {
            targetNode.refresh()
        } catch (e: Throwable) {
            Log.w(TAG, "Error refreshing targetNode before write: ${e.message}")
        }

        val textBefore = try { targetNode.text?.toString() ?: "" } catch (_: Throwable) { "" }
        val initialText = extractGenuineText(targetNode)
        val initialLen = initialText.length

        var attemptsUsed = 1
        var wrote = injectTextSafely(targetNode, textToInsert)
        if (!wrote && attempts > 1) {
            try {
                targetNode.refresh()
            } catch (_: Throwable) {}
            val textAfter = try { targetNode.text?.toString() ?: "" } catch (_: Throwable) { "" }
            if (textAfter == textBefore) {
                Log.w(TAG, "ACTION_SET_TEXT returned false and the field is unchanged. Retrying the merge once.")
                attemptsUsed = 2
                wrote = injectTextSafely(targetNode, textToInsert)
            } else {
                Log.w(TAG, "ACTION_SET_TEXT changed the field before failing. Not merging the transcript again.")
            }
        }
        if (!wrote) {
            return NodeWriteResult(
                outcome = AxWriteOutcome.FAILED,
                details = "injectTextSafely returned false",
                writtenText = textToInsert,
                initialTextLength = initialLen,
                verificationAttemptsUsed = attemptsUsed
            )
        }

        val observed = pollTextLanded(targetNode, initialText, textToInsert)
        if (!observed) {
            Log.w(TAG, "ACTION_SET_TEXT returned true but text was not observed within ${VERIFY_POLL_BUDGET_MS}ms. Not writing again.")
            return NodeWriteResult(
                outcome = AxWriteOutcome.FAILED,
                details = "Verification failed after ACTION_SET_TEXT; write was not repeated",
                writtenText = textToInsert,
                initialTextLength = initialLen,
                verificationAttemptsUsed = attemptsUsed
            )
        }
        val details = if (attemptsUsed > 1) {
            "Verified on retry attempt: text landed"
        } else {
            "Verified on attempt 1: text landed"
        }
        return NodeWriteResult(
            outcome = AxWriteOutcome.SUCCESS,
            details = details,
            writtenText = textToInsert,
            initialTextLength = initialLen,
            finalTextLength = initialLen + textToInsert.trim().length,
            verificationAttemptsUsed = attemptsUsed
        )
    }

    private suspend fun pollTextLanded(
        targetNode: AccessibilityNodeInfo,
        initialText: String,
        insertedText: String
    ): Boolean {
        val deadline = android.os.SystemClock.elapsedRealtime() + VERIFY_POLL_BUDGET_MS
        while (true) {
            try {
                targetNode.refresh()
            } catch (e: Throwable) {
                Log.w(TAG, "Post-write refresh failed: ${e.message}")
            }
            val refreshedRaw = try { targetNode.text?.toString() ?: "" } catch (_: Throwable) { "" }
            val refreshedGenuine = try { extractGenuineText(targetNode) } catch (_: Throwable) { "" }
            if (verifyTextLanded(
                    initialText = initialText,
                    insertedText = insertedText,
                    refreshedRaw = refreshedRaw,
                    refreshedGenuine = refreshedGenuine,
                    targetNode = targetNode
                )
            ) {
                return true
            }
            val now = android.os.SystemClock.elapsedRealtime()
            if (now >= deadline) return false
            val slice = minOf(VERIFY_WAIT_MS, deadline - now)
            delay(slice)
        }
    }

    private fun verifyTextLanded(
        initialText: String,
        insertedText: String,
        refreshedRaw: String,
        refreshedGenuine: String,
        targetNode: AccessibilityNodeInfo? = null
    ): Boolean {
        val trimmedInsert = insertedText.trim()
        if (trimmedInsert.isEmpty()) return true

        // 1. Check if raw text or genuine text contains the inserted text
        if (refreshedRaw.contains(trimmedInsert) || refreshedGenuine.contains(trimmedInsert)) {
            return true
        }

        // 2. Check if length grew reasonably
        if (refreshedGenuine.length >= (initialText.length + trimmedInsert.length - 1) && refreshedGenuine.isNotBlank()) {
            return true
        }

        // 3. For longer transcripts, check head / tail snippet
        if (trimmedInsert.length > 20) {
            val head = trimmedInsert.take(15)
            val tail = trimmedInsert.takeLast(15)
            if (refreshedRaw.contains(head) || refreshedGenuine.contains(head) ||
                refreshedRaw.contains(tail) || refreshedGenuine.contains(tail)) {
                return true
            }
        }

        // 4. In rich text nodes or containers with child nodes, inspect children
        if (targetNode != null && targetNode.childCount > 0) {
            if (searchNodeText(targetNode, trimmedInsert)) {
                return true
            }
        }

        return false
    }

    private fun searchNodeText(node: AccessibilityNodeInfo, target: String): Boolean {
        if (node.text?.toString()?.contains(target) == true) return true
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = searchNodeText(child, target)
            try { child.recycle() } catch (_: Throwable) {}
            if (found) return true
        }
        return false
    }

    sealed interface TelescopeReplaceResult {
        data class Replaced(
            val originalText: String,
            val injectedText: String,
            val targetPackage: String
        ) : TelescopeReplaceResult
        object FieldWasEmpty : TelescopeReplaceResult
        object NoTargetField : TelescopeReplaceResult
        data class Failed(val reason: String) : TelescopeReplaceResult
    }

    sealed interface TelescopeRestoreResult {
        /** [replacedText] = what was in the field a moment ago, so it can be brought back too. */
        data class Restored(val replacedText: String? = null) : TelescopeRestoreResult
        data class WrongApp(val expectedPackage: String, val actualPackage: String) : TelescopeRestoreResult
        object NoTargetField : TelescopeRestoreResult
        data class Failed(val reason: String) : TelescopeRestoreResult
    }

    /**
     * Magnifier (Telescope)-only atomic field replacement using the exact same Method ABC keyboard
     * pipeline as voice typing (P1 AccessibilityInputConnection -> P2 Companion IME -> P3 node write):
     * - Snapshots the live text in the focused field first (for Undo).
     * - Selects all existing text and replaces it in a single keyboard `commitText` (never clearing
     *   to empty first!), so Google Keep and Samsung Notes mark the note dirty/saved permanently
     *   and never revert on Back or trigger "Empty note discarded".
     * - If the active field is empty, returns [TelescopeReplaceResult.FieldWasEmpty] so callers
     *   delegate cleanly to the normal insert path.
     */
    open suspend fun replaceFocusedFieldForTelescope(newText: String): TelescopeReplaceResult {
        val cleaned = newText.trim()
        if (cleaned.isEmpty()) {
            return TelescopeReplaceResult.Failed("Replacement text is blank")
        }

        val targetNode = getActiveEditableNode()
        if (targetNode != null) {
            try {
                targetNode.refresh()
            } catch (e: Throwable) {
                Log.w(TAG, "Telescope replace refresh threw: ${e.message}")
            }
        }

        val nodeOriginalText = targetNode?.let { extractGenuineText(it) }.orEmpty()
        val liveInputText = readLiveTextFromAccessibilityInputConnection()
        val originalText = when {
            !liveInputText.isNullOrBlank() -> liveInputText
            nodeOriginalText.isNotBlank() -> nodeOriginalText
            else -> ""
        }
        val targetPkg = try {
            targetNode?.packageName?.toString()
                ?: getActivePackageName()
                ?: ""
        } catch (_: Throwable) {
            ""
        }

        if (targetNode == null && liveInputText == null) {
            return TelescopeReplaceResult.NoTargetField
        }
        if (originalText.isEmpty()) {
            return TelescopeReplaceResult.FieldWasEmpty
        }

        // Priority 1 (Method ABC): API 33+ AccessibilityInputConnection atomic select + commitText
        val p1 = replaceWithAccessibilityInputConnection(
            newText = cleaned,
            knownFullLength = originalText.length
        )
        if (p1 == true) {
            Log.i(TAG, "Telescope P1 replace succeeded (pkg=$targetPkg, oldLen=${originalText.length}, newLen=${cleaned.length})")
            return TelescopeReplaceResult.Replaced(
                originalText = originalText,
                injectedText = cleaned,
                targetPackage = targetPkg
            )
        }

        // Priority 2 (Method ABC): Companion IME atomic selectAll + commitText
        val p2 = if (p1 == null) replaceWithCompanionIme(cleaned) else null
        if (p2 == true) {
            Log.i(TAG, "Telescope P2 replace succeeded (pkg=$targetPkg, oldLen=${originalText.length}, newLen=${cleaned.length})")
            return TelescopeReplaceResult.Replaced(
                originalText = originalText,
                injectedText = cleaned,
                targetPackage = targetPkg
            )
        }

        // Priority 3 (Android <= 12 fallback): Non-empty two-step ACTION_SET_TEXT
        if (targetNode != null) {
            val replaced = writeReplacementAndVerify(targetNode, cleaned)
            if (replaced) {
                Log.i(TAG, "Telescope P3 replace succeeded (pkg=$targetPkg, oldLen=${originalText.length}, newLen=${cleaned.length})")
                return TelescopeReplaceResult.Replaced(
                    originalText = originalText,
                    injectedText = cleaned,
                    targetPackage = targetPkg
                )
            }
        }

        Log.w(TAG, "Telescope replace failed across P1/P2/P3 (pkg=$targetPkg)")
        return TelescopeReplaceResult.Failed("Focused field did not accept replacement text")
    }

    /**
     * Magnifier (Telescope)-only Undo restoration using the exact same Method ABC keyboard pipeline
     * (P1 -> P2 -> P3) so Google Keep / Samsung Notes also persist the restored original text.
     * Verifies the user is still in [expectedPackage] so Undo can never overwrite another app.
     * An empty [originalText] makes the field empty again: that is what was there before.
     */
    open suspend fun restoreOriginalTextForTelescope(
        originalText: String,
        expectedPackage: String
    ): TelescopeRestoreResult {
        val targetNode = getActiveEditableNode()
        if (targetNode != null) {
            try {
                targetNode.refresh()
            } catch (e: Throwable) {
                Log.w(TAG, "Telescope undo refresh threw: ${e.message}")
            }
        }

        val currentPkg = try {
            targetNode?.packageName?.toString()
                ?: getActivePackageName()
                ?: ""
        } catch (_: Throwable) {
            ""
        }
        if (expectedPackage.isNotBlank() && currentPkg.isNotBlank() && currentPkg != expectedPackage) {
            Log.w(TAG, "Telescope undo blocked: switched app from $expectedPackage to $currentPkg")
            return TelescopeRestoreResult.WrongApp(
                expectedPackage = expectedPackage,
                actualPackage = currentPkg
            )
        }

        val liveCurrentText = readLiveTextFromAccessibilityInputConnection()
        val nodeCurrentText = targetNode?.let { extractGenuineText(it) }.orEmpty()
        if (targetNode == null && liveCurrentText == null) {
            return TelescopeRestoreResult.NoTargetField
        }
        val replaced = liveCurrentText ?: nodeCurrentText
        if (originalText.isBlank()) return emptyFieldAgain(targetNode, replaced)
        val currentLen = replaced.length

        // Priority 1 (Method ABC): API 33+ AccessibilityInputConnection
        val p1 = replaceWithAccessibilityInputConnection(
            newText = originalText,
            knownFullLength = currentLen
        )
        if (p1 == true) {
            Log.i(TAG, "Telescope P1 undo restored original text (pkg=$currentPkg, len=${originalText.length})")
            return TelescopeRestoreResult.Restored(replaced)
        }

        // Priority 2 (Method ABC): Companion IME
        val p2 = if (p1 == null) replaceWithCompanionIme(originalText) else null
        if (p2 == true) {
            Log.i(TAG, "Telescope P2 undo restored original text (pkg=$currentPkg, len=${originalText.length})")
            return TelescopeRestoreResult.Restored(replaced)
        }

        // Priority 3: Non-empty two-step ACTION_SET_TEXT fallback
        if (targetNode != null) {
            val restored = writeReplacementAndVerify(targetNode, originalText)
            if (restored) {
                Log.i(TAG, "Telescope P3 undo restored original text (pkg=$currentPkg, len=${originalText.length})")
                return TelescopeRestoreResult.Restored(replaced)
            }
        }

        Log.w(TAG, "Telescope undo restore failed across P1/P2/P3 (pkg=$currentPkg)")
        return TelescopeRestoreResult.Failed("Could not restore original text into field")
    }

    /** Undo of an answer that went into an empty field: the field gets empty again. */
    private suspend fun emptyFieldAgain(node: AccessibilityNodeInfo?, replaced: String): TelescopeRestoreResult {
        if (replaced.isEmpty()) return TelescopeRestoreResult.Restored(replaced)
        if (replaceWithAccessibilityInputConnection(newText = "", knownFullLength = replaced.length) == true) {
            return TelescopeRestoreResult.Restored(replaced)
        }
        val nothing = android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
        }
        val done = try {
            node?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, nothing) == true
        } catch (_: Throwable) {
            false
        }
        return if (done) {
            TelescopeRestoreResult.Restored(replaced)
        } else {
            TelescopeRestoreResult.Failed("The field could not be emptied")
        }
    }

    /**
     * Reads the live text currently inside the active editor via P1 [AccessibilityInputConnection]
     * (API 33+). Returns null when no input connection is bound.
     */
    protected open suspend fun readLiveTextFromAccessibilityInputConnection(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return withContext(Dispatchers.Main.immediate) {
            try {
                val connection = inputMethod?.currentInputConnection ?: return@withContext null
                val surrounding = connection.getSurroundingText(8192, 8192, 0)
                surrounding?.text?.toString()
            } catch (e: Throwable) {
                Log.w(TAG, "Telescope P1 getSurroundingText failed: ${e.message}")
                null
            }
        }
    }

    /**
     * P1 (API 33+) atomic replacement through [AccessibilityInputConnection]:
     * Selects the full existing range and replaces it in one keyboard `commitText(newText, 1, null)`
     * call without ever clearing the field to empty. Returns null when P1 is unavailable.
     */
    protected open suspend fun replaceWithAccessibilityInputConnection(
        newText: String,
        knownFullLength: Int
    ): Boolean? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return withContext(Dispatchers.Main.immediate) {
            var connectionBound = false
            try {
                val connection = inputMethod?.currentInputConnection ?: return@withContext null
                connectionBound = true
                // Prefer exact length from live surrounding text so setSelection(0, len) selects
                // silently without flashing the OEM text-selection toolbar; fall back to selectAll
                // if surrounding text was unavailable or truncated.
                val surrounding = try {
                    connection.getSurroundingText(8192, 8192, 0)
                } catch (_: Throwable) {
                    null
                }
                val liveLen = surrounding?.text?.length ?: -1
                if (surrounding != null && surrounding.offset == 0 && liveLen in 1..15_999) {
                    connection.setSelection(0, liveLen)
                } else {
                    connection.performContextMenuAction(android.R.id.selectAll)
                }
                connection.commitText(newText, 1, null)
                Log.i(TAG, "Telescope P1 commitText replace invoked liveLen=$liveLen knownLen=$knownFullLength newLen=${newText.length}")
                true
            } catch (e: Throwable) {
                if (connectionBound) {
                    Log.w(TAG, "Telescope P1 replace threw: ${e.message}", e)
                    false
                } else {
                    null
                }
            }
        }
    }

    protected open suspend fun replaceWithCompanionIme(newText: String): Boolean? {
        if (!RapchaInputMethodService.isServiceActive) return null
        return withContext(Dispatchers.Main.immediate) {
            RapchaInputMethodService.replaceAllText(newText)
        }
    }

    private suspend fun writeReplacementAndVerify(
        targetNode: AccessibilityNodeInfo,
        targetText: String
    ): Boolean {
        val textBefore = try { targetNode.text?.toString() ?: "" } catch (_: Throwable) { "" }
        var wrote = FloatingTextInjector.replaceTextSafely(targetNode, targetText)
        if (!wrote) {
            try { targetNode.refresh() } catch (_: Throwable) {}
            val textAfter = try { targetNode.text?.toString() ?: "" } catch (_: Throwable) {}
            if (textAfter == textBefore) {
                wrote = FloatingTextInjector.replaceTextSafely(targetNode, targetText)
            }
        }
        if (!wrote) return false

        val deadline = android.os.SystemClock.elapsedRealtime() + VERIFY_POLL_BUDGET_MS
        while (true) {
            try { targetNode.refresh() } catch (_: Throwable) {}
            val refreshedRaw = try { targetNode.text?.toString() ?: "" } catch (_: Throwable) { "" }
            val refreshedGenuine = try { extractGenuineText(targetNode) } catch (_: Throwable) { "" }
            if (verifyReplacedTextLanded(targetText, refreshedRaw, refreshedGenuine, targetNode)) {
                return true
            }
            val now = android.os.SystemClock.elapsedRealtime()
            if (now >= deadline) return false
            delay(minOf(VERIFY_WAIT_MS, deadline - now))
        }
    }

    private fun verifyReplacedTextLanded(
        expectedText: String,
        refreshedRaw: String,
        refreshedGenuine: String,
        targetNode: AccessibilityNodeInfo?
    ): Boolean {
        val trimmedExpected = expectedText.trim()
        if (trimmedExpected.isEmpty()) return false
        if (refreshedRaw == expectedText || refreshedGenuine == expectedText) return true
        if (refreshedRaw.contains(trimmedExpected) || refreshedGenuine.contains(trimmedExpected)) return true
        if (trimmedExpected.length > 20) {
            val head = trimmedExpected.take(15)
            val tail = trimmedExpected.takeLast(15)
            if (refreshedRaw.contains(head) || refreshedGenuine.contains(head) ||
                refreshedRaw.contains(tail) || refreshedGenuine.contains(tail)
            ) {
                return true
            }
        }
        if (targetNode != null && targetNode.childCount > 0) {
            if (searchNodeText(targetNode, trimmedExpected)) return true
        }
        return false
    }

    /**
     * Whisperflow's core commit method extracted from smali:
     * - Falls back to findFocus(FOCUS_INPUT) if accessibilityNodeInfo is null.
     * - Dispatches writeRangeAndVerify with VERIFICATION_ATTEMPTS.
     * - Recycles the internally retrieved node safely to prevent binder exhaustion.
     */
    suspend fun commitViaActionSetText(
        str: String,
        accessibilityNodeInfo: AccessibilityNodeInfo? = null,
        verificationAttempts: Int = VERIFICATION_ATTEMPTS
    ): NodeWriteResult {
        val needsRecycle = accessibilityNodeInfo == null
        val targetNode = accessibilityNodeInfo ?: try {
            findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: run {
                Log.d(TAG, "commitViaActionSetText: no focused input node")
                return NodeWriteResult(AxWriteOutcome.FAILED, details = "No focused input node")
            }
        } catch (e: Exception) {
            Log.w(TAG, "commitViaActionSetText: findFocus threw: ${e.message}")
            return NodeWriteResult(AxWriteOutcome.FAILED, details = "findFocus threw: ${e.message}")
        }

        try {
            if (!isEditableNode(targetNode)) {
                Log.d(TAG, "commitViaActionSetText: target node is not editable")
                return NodeWriteResult(AxWriteOutcome.FAILED, details = "Node not editable")
            }

            return writeRangeAndVerify(
                targetNode = targetNode,
                textToInsert = str,
                replaceRange = false,
                attempts = verificationAttempts
            )
        } finally {
            if (needsRecycle) {
                try {
                    targetNode.recycle()
                } catch (_: Throwable) {}
            }
        }
    }

    /**
     * P1 accessibility input connection, then P2 companion IME, then P3 caret-aware node write.
     * See [injectTextDetailed].
     */
    suspend fun injectText(newText: String): Boolean {
        val trace = injectTextDetailed(newText)
        return trace.finalOutcome == "SUCCESS"
    }

    @androidx.annotation.VisibleForTesting(otherwise = androidx.annotation.VisibleForTesting.PRIVATE)
    internal fun commitTextViaInputMethod(text: String): Boolean {
        return RapchaInputMethodService.commitText(text)
    }

    private fun getActiveEditableNode(): AccessibilityNodeInfo? {
        // 1. Try system input focus directly
        try {
            val inputFocused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (inputFocused != null && isEditableNode(inputFocused)) {
                Log.d(TAG, "Found target editable via findFocus(FOCUS_INPUT)")
                lastFocusedEditableNode = inputFocused
                return inputFocused
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error finding FOCUS_INPUT: ${e.message}")
        }

        // 2. Try rootInActiveWindow
        try {
            val root = rootInActiveWindow
            if (root != null) {
                val rootFocused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                if (rootFocused != null && isEditableNode(rootFocused)) {
                    Log.d(TAG, "Found target editable via rootInActiveWindow FOCUS_INPUT")
                    lastFocusedEditableNode = rootFocused
                    return rootFocused
                }
                val found = findFocusedEditableInTree(root)
                if (found != null) {
                    Log.d(TAG, "Found target editable via rootInActiveWindow tree scan")
                    lastFocusedEditableNode = found
                    return found
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error checking rootInActiveWindow: ${e.message}")
        }

        // 3. Search across getWindows() scoped strictly to the active supported package
        try {
            val currentWindows = try { getWindows() } catch (e: Throwable) { null }
            if (!currentWindows.isNullOrEmpty()) {
                val activePkg = getActivePackageName()
                    ?: lastForegroundPackage
                    ?: NO_ACTIVE_PACKAGE
                // Pass A: Look for focused editable in application windows belonging to active package
                for (w in currentWindows) {
                    if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                        val wRoot = w.root ?: continue
                        val pkg = wRoot.packageName?.toString()
                        if (activePkg != null && pkg != activePkg && !IgnoredPackages.isIgnoredPackage(this, pkg)) {
                            // Only skip if activePkg was specifically established and doesn't match
                            if (w.isFocused || w.isActive) {
                                // Active or focused window should still be checked
                            } else {
                                continue
                            }
                        }
                        val inputF = wRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                        if (inputF != null && isEditableNode(inputF)) {
                            Log.d(TAG, "Found target editable in APP window via FOCUS_INPUT")
                            lastFocusedEditableNode = inputF
                            return inputF
                        }
                        val focusedInTree = findFocusedEditableInTree(wRoot)
                        if (focusedInTree != null) {
                            Log.d(TAG, "Found target editable in APP window tree scan (focused)")
                            lastFocusedEditableNode = focusedInTree
                            return focusedInTree
                        }
                    }
                }

                // Pass B: If floating overlay held focus, look for any active visible editable node in APP windows
                for (w in currentWindows) {
                    if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                        val wRoot = w.root ?: continue
                        val pkg = wRoot.packageName?.toString()
                        if (IgnoredPackages.isIgnoredPackage(this, pkg)) continue
                        if (activePkg != null && pkg != activePkg && !w.isFocused && !w.isActive) continue
                        val anyEditable = findBestEditableInTree(wRoot)
                        if (anyEditable != null) {
                            Log.d(TAG, "Found target editable in APP window tree scan (active editable fallback)")
                            lastFocusedEditableNode = anyEditable
                            return anyEditable
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error searching interactive windows: ${e.message}")
        }

        // 4. Fallback to last recorded node if still valid and editable
        val last = lastFocusedEditableNode
        if (last != null) {
            try {
                if (last.refresh() && isEditableNode(last)) {
                    Log.d(TAG, "Found target editable via refreshed lastFocusedEditableNode")
                    return last
                } else {
                    lastFocusedEditableNode = null
                }
            } catch (e: Exception) {
                Log.w(TAG, "Last focused node refresh failed", e)
                lastFocusedEditableNode = null
            }
        }
        return null
    }

    private fun findFocusedEditableInTree(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isFocused && isEditableNode(node)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val result = findFocusedEditableInTree(child)
            if (result != null) return result
        }
        return null
    }

    private fun findBestEditableInTree(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (isEditableNode(node) && (node.isVisibleToUser || node.isFocused || node.isFocusable)) {
            val viewId = try { node.viewIdResourceName?.lowercase() ?: "" } catch (_: Throwable) { "" }
            if (viewId.contains("edit_note_text") || viewId.contains("note_text") || viewId.contains("content") || node.isFocused) {
                return node
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val result = findBestEditableInTree(child)
            if (result != null) return result
        }
        if (isEditableNode(node) && (node.isVisibleToUser || node.isFocused || node.isFocusable)) {
            return node
        }
        return null
    }

    fun getActiveApplicationWindow(): AccessibilityWindowInfo? {
        val currentWindows = try { getWindows() } catch (e: Throwable) { null }
        if (!currentWindows.isNullOrEmpty()) {
            val activePkg = getActivePackageName()
            for (window in currentWindows) {
                if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION && (window.isFocused || window.isActive)) {
                    val root = window.root
                    val pkg = root?.packageName?.toString()
                    safeRecycle(root)
                    if (activePkg == null || pkg == activePkg) {
                        return window
                    }
                }
            }
            for (window in currentWindows) {
                if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    val root = window.root
                    val pkg = root?.packageName?.toString()
                    safeRecycle(root)
                    if (activePkg == null || pkg == activePkg) {
                        return window
                    }
                }
            }
        }
        return null
    }

    fun getActivePackageName(): String? {
        // The window list beats a focused IME or a mislabeled event package.
        try {
            val picked = ForegroundAppPicker.pick(
                readAppWindows(),
                ::isForegroundNoise,
                { false }
            )
            if (!picked.isNullOrBlank()) return picked
        } catch (e: Exception) {
            Log.w(TAG, "Error picking foreground window: ${e.message}")
        }

        // 1. Check direct input focus first
        try {
            val focusedNode = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            val focusedPkg = focusedNode?.packageName?.toString()
            safeRecycle(focusedNode)
            if (!focusedPkg.isNullOrEmpty() && !isForegroundNoise(focusedPkg) &&
                !ForegroundAppPicker.isLauncherPackage(focusedPkg)
            ) {
                return focusedPkg
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error checking focus for active package: ${e.message}")
        }

        // 2. Check root in active window
        val activeRoot = try { rootInActiveWindow } catch (_: Throwable) { null }
        val rootPkg = activeRoot?.packageName?.toString()
        safeRecycle(activeRoot)
        if (!IgnoredPackages.isIgnoredPackage(this, rootPkg)) {
            return rootPkg
        }

        // 3. Check last focused editable node if it belongs to a valid target app
        val last = lastFocusedEditableNode
        if (last != null) {
            try {
                if (last.refresh()) {
                    val lastNodePkg = last.packageName?.toString()
                    if (!IgnoredPackages.isIgnoredPackage(this, lastNodePkg)) {
                        return lastNodePkg
                    }
                } else {
                    lastFocusedEditableNode = null
                }
            } catch (_: Exception) {
                lastFocusedEditableNode = null
            }
        }

        // 4. Inspect getWindows() for TYPE_APPLICATION window
        val currentWindows = try { getWindows() } catch (e: Throwable) { null }
        if (!currentWindows.isNullOrEmpty()) {
            // Check focused or active application window first
            for (window in currentWindows) {
                if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION && (window.isFocused || window.isActive)) {
                    val root = window.root
                    val pkg = root?.packageName?.toString()
                    safeRecycle(root)
                    if (!IgnoredPackages.isIgnoredPackage(this, pkg)) {
                        return pkg
                    }
                }
            }
            // Check any application window in z-order
            for (window in currentWindows) {
                if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    val root = window.root
                    val pkg = root?.packageName?.toString()
                    safeRecycle(root)
                    if (!IgnoredPackages.isIgnoredPackage(this, pkg)) {
                        return pkg
                    }
                }
            }
        }

        return null
    }

    /**
     * Returns true when a soft keyboard (IME) window is currently visible on screen.
     */
    fun hasVisibleImeWindow(): Boolean {
        return try {
            getWindows()?.any { w ->
                w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD
            } == true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Enables or disables temporary `TYPE_VIEW_SCROLLED` observation strictly while Telescope
     * Multi-Select is in Scroll mode. Strips the flag back out immediately on disable so normal
     * phone usage has zero extra Accessibility wakeups on low-end devices.
     */
    fun setMultiSelectScrollListener(listener: (() -> Unit)?) {
        multiSelectScrollListener = listener
        try {
            val info = serviceInfo ?: return
            val currentTypes = info.eventTypes
            val nextTypes = if (listener != null) {
                currentTypes or AccessibilityEvent.TYPE_VIEW_SCROLLED
            } else {
                currentTypes and AccessibilityEvent.TYPE_VIEW_SCROLLED.inv()
            }
            if (nextTypes != currentTypes) {
                info.eventTypes = nextTypes
                serviceInfo = info
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * Dismisses the soft keyboard cleanly when (and ONLY when) an IME window is currently visible,
     * so entering Telescope Multi-Select opens up the full chat without navigating away from the app.
     */
    fun dismissSoftKeyboardIfVisible(): Boolean {
        if (!hasVisibleImeWindow()) return false
        return try {
            performGlobalAction(GLOBAL_ACTION_BACK)
        } catch (_: Throwable) {
            false
        }
    }

    private fun resolveRealScreenDimensions(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val wm = getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager
                val bounds = wm?.currentWindowMetrics?.bounds
                if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width() to bounds.height()
                }
            } catch (_: Throwable) {
            }
        }
        val dm = resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    /** Where the text field was when [captureVisibleTextNodes] looked at the screen last. */
    @Volatile
    internal var textField: TextFieldPlace? = null
        private set

    private fun rememberTextField(bounds: Rect?) {
        val keyboard = FloatingBubbleManager.imeWindowState.value
        textField = bounds?.let {
            TextFieldPlace(
                bounds = Rect(it),
                keyboardTopPx = if (keyboard.isVisible && hasVisibleImeWindow()) keyboard.topPx else 0,
                seenAtMs = SystemClock.elapsedRealtime()
            )
        }
    }

    /** The phone was turned: the old place counts no more. */
    fun forgetTextField() {
        textField = null
    }

    /** An answer went in, so the text field may have more lines now. Looks where it is. */
    suspend fun lookAtTextFieldAgain() = withContext(Dispatchers.Default) {
        try {
            val place = Rect()
            getActiveEditableNode()?.let { node ->
                node.refresh()
                node.getBoundsInScreen(place)
            }
            if (!place.isEmpty) rememberTextField(place)
        } catch (t: Throwable) {
            Log.w(TAG, "The text field could not be read: ${t.javaClass.simpleName}")
        }
    }

    /**
     * Single-shot snapshot of visible text nodes in active application window(s) for
     * Telescope drag-to-select and Multi-Select modes.
     *
     * Allows TYPE_APPLICATION windows (including Rapcha's own Activity screens) while skipping
     * floating overlays (TYPE_ACCESSIBILITY_OVERLAY, TYPE_SYSTEM) and keyboards (TYPE_INPUT_METHOD).
     */
    fun captureVisibleTextNodes(): List<com.princeniithompson.rapcha.service.floating.ScreenTextNode> {
        val (screenW, screenH) = resolveRealScreenDimensions()
        val roots = ArrayList<AccessibilityNodeInfo>(2)
        try {
            val currentWindows = try { getWindows() } catch (_: Throwable) { null }
            if (!currentWindows.isNullOrEmpty()) {
                // Active/focused application window first, then other visible application windows
                val ordered = currentWindows
                    .filter {
                        try {
                            com.princeniithompson.rapcha.service.floating.ScreenTextSnapshot
                                .isAllowedWindowType(it.type)
                        } catch (_: Throwable) {
                            false
                        }
                    }
                    .sortedByDescending {
                        try {
                            (if (it.isActive) 2 else 0) + (if (it.isFocused) 1 else 0)
                        } catch (_: Throwable) {
                            0
                        }
                    }
                for (w in ordered) {
                    val root = try { w.root } catch (_: Throwable) { null } ?: continue
                    roots.add(root)
                    if (roots.size >= 2) break
                }
            }
            if (roots.isEmpty()) {
                val activeRoot = try { rootInActiveWindow } catch (_: Throwable) { null }
                if (activeRoot != null) {
                    val winType = try { activeRoot.window?.type } catch (_: Throwable) { null }
                    if (winType != null && !com.princeniithompson.rapcha.service.floating.ScreenTextSnapshot.isAllowedWindowType(winType)) {
                        safeRecycle(activeRoot)
                    } else {
                        roots.add(activeRoot)
                    }
                }
            }
            val fields = ArrayList<Rect>(2)
            val nodes = com.princeniithompson.rapcha.service.floating.ScreenTextSnapshot.extractFromRoots(
                roots = roots,
                ignoredPackage = null,
                screenWidth = screenW,
                screenHeight = screenH,
                onTextField = { fields.add(it) }
            )
            rememberTextField(
                com.princeniithompson.rapcha.service.floating.ScreenTextSnapshot.lowestTextField(fields, screenH)
            )
            return nodes
        } catch (t: Throwable) {
            Log.w(TAG, "captureVisibleTextNodes failed cleanly: ${t.javaClass.simpleName}")
            return emptyList()
        } finally {
            for (root in roots) {
                safeRecycle(root)
            }
        }
    }

    /**
     * Captures a bounded snapshot of visible semantic nodes from the active external browser
     * window for Automatic (Beta) Gemini API key setup. Never touches non-browser apps.
     */
    fun captureActiveBrowserNodes(): com.princeniithompson.rapcha.service.autokey.BrowserWindowDump? {
        val root = obtainActiveBrowserRoot() ?: return null
        return try {
            val pkg = root.packageName?.toString().orEmpty()
            val snapshots = ArrayList<com.princeniithompson.rapcha.service.autokey.BrowserNodeSnapshot>(96)
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            val visited = ArrayList<AccessibilityNodeInfo>(240)
            var index = 0
            while (queue.isNotEmpty() && index < 240) {
                val node = queue.removeFirst()
                val text = try { node.text?.toString()?.trim().orEmpty() } catch (_: Throwable) { "" }
                val desc = try { node.contentDescription?.toString()?.trim().orEmpty() } catch (_: Throwable) { "" }
                val viewId = try { node.viewIdResourceName?.trim().orEmpty() } catch (_: Throwable) { "" }
                val cls = try { node.className?.toString().orEmpty() } catch (_: Throwable) { "" }
                val clickable = try { node.isClickable } catch (_: Throwable) { false }
                val editable = try { node.isEditable } catch (_: Throwable) { false }
                if (text.isNotEmpty() || desc.isNotEmpty() || clickable) {
                    snapshots.add(
                        com.princeniithompson.rapcha.service.autokey.BrowserNodeSnapshot(
                            nodeIndex = index,
                            text = text,
                            contentDescription = desc,
                            viewId = viewId,
                            className = cls,
                            clickable = clickable,
                            editable = editable
                        )
                    )
                }
                index += 1
                val childCount = try { node.childCount } catch (_: Throwable) { 0 }
                for (i in 0 until childCount) {
                    val child = try { node.getChild(i) } catch (_: Throwable) { null } ?: continue
                    visited.add(child)
                    queue.add(child)
                }
            }
            for (child in visited) {
                safeRecycle(child)
            }
            com.princeniithompson.rapcha.service.autokey.BrowserWindowDump(
                packageName = pkg,
                nodes = snapshots
            )
        } catch (t: Throwable) {
            Log.w(TAG, "captureActiveBrowserNodes failed: ${t.javaClass.simpleName}")
            null
        } finally {
            safeRecycle(root)
        }
    }

    /**
     * Executes ACTION_CLICK on the node at [targetIndex] (or its nearest clickable ancestor)
     * inside the active external browser window.
     */
    fun clickBrowserNodeByIndex(targetIndex: Int): Boolean {
        if (targetIndex < 0) return false
        val root = obtainActiveBrowserRoot() ?: return false
        val visited = ArrayList<AccessibilityNodeInfo>(240)
        return try {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var index = 0
            var target: AccessibilityNodeInfo? = null
            while (queue.isNotEmpty() && index < 240) {
                val node = queue.removeFirst()
                if (index == targetIndex) {
                    target = node
                    break
                }
                index += 1
                val childCount = try { node.childCount } catch (_: Throwable) { 0 }
                for (i in 0 until childCount) {
                    val child = try { node.getChild(i) } catch (_: Throwable) { null } ?: continue
                    visited.add(child)
                    queue.add(child)
                }
            }
            val found = target ?: return false
            var current: AccessibilityNodeInfo? = found
            var depth = 0
            var clicked = false
            while (current != null && depth < 6) {
                val canClick = try { current.isClickable && current.isEnabled } catch (_: Throwable) { false }
                if (canClick) {
                    clicked = try {
                        current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    } catch (_: Throwable) {
                        false
                    }
                    if (clicked) break
                }
                val parent = try { current.parent } catch (_: Throwable) { null }
                if (parent != null && parent !== root && !visited.contains(parent)) {
                    visited.add(parent)
                }
                current = parent
                depth += 1
            }
            if (!clicked) {
                clicked = try {
                    found.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } catch (_: Throwable) {
                    false
                }
            }
            clicked
        } catch (t: Throwable) {
            Log.w(TAG, "clickBrowserNodeByIndex failed: ${t.javaClass.simpleName}")
            false
        } finally {
            for (node in visited) {
                safeRecycle(node)
            }
            safeRecycle(root)
        }
    }

    private fun obtainActiveBrowserRoot(): AccessibilityNodeInfo? {
        val currentWindows = try { getWindows() } catch (_: Throwable) { null }
        if (!currentWindows.isNullOrEmpty()) {
            val ordered = currentWindows
                .filter {
                    try {
                        it.type == AccessibilityWindowInfo.TYPE_APPLICATION
                    } catch (_: Throwable) {
                        false
                    }
                }
                .sortedByDescending {
                    try {
                        (if (it.isActive) 2 else 0) + (if (it.isFocused) 1 else 0)
                    } catch (_: Throwable) {
                        0
                    }
                }
            for (w in ordered) {
                val root = try { w.root } catch (_: Throwable) { null } ?: continue
                val pkg = try { root.packageName?.toString() } catch (_: Throwable) { null }
                if (com.princeniithompson.rapcha.service.autokey.BrowserPageAnalyzer.isSupportedBrowserPackage(pkg)) {
                    return root
                }
                safeRecycle(root)
            }
        }
        val activeRoot = try { rootInActiveWindow } catch (_: Throwable) { null }
        if (activeRoot != null) {
            val pkg = try { activeRoot.packageName?.toString() } catch (_: Throwable) { null }
            if (com.princeniithompson.rapcha.service.autokey.BrowserPageAnalyzer.isSupportedBrowserPackage(pkg)) {
                return activeRoot
            }
            safeRecycle(activeRoot)
        }
        return null
    }
}


