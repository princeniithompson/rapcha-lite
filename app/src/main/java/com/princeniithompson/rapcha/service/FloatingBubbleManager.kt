package com.princeniithompson.rapcha.service

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.princeniithompson.rapcha.data.DiagnosticType
import com.princeniithompson.rapcha.service.floating.RingRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Atomic live snapshot of the system `TYPE_INPUT_METHOD` window bounds on screen.
 * Unlike [FloatingBubbleManager.isKeyboardVisible], this is never held true by an active
 * recording session when the keyboard hides or switches into a compact floating toolbar.
 */
data class ImeWindowState(
    val isVisible: Boolean = false,
    val leftPx: Int = 0,
    val topPx: Int = 0,
    val rightPx: Int = 0,
    val bottomPx: Int = 0
) {
    val widthPx: Int get() = (rightPx - leftPx).coerceAtLeast(0)
    val heightPx: Int get() = (bottomPx - topPx).coerceAtLeast(0)
}

/**
 * Coordinates communication between:
 * - The UI / Settings
 * - RapchaAccessibilityService (detects text field focus & injects text)
 * - FloatingBubbleService (renders the floating overlay & handles dictation)
 */
object FloatingBubbleManager {
    private const val TAG = "FloatingBubbleManager"
    private const val PREFS_NAME = "voxstream_bubble_prefs"
    /** Saved activeContainer: "words" (original bubble) or "mini" (compact pill). Same key as v24. */
    const val KEY_BUBBLE_CHROME = "bubble_chrome_style"
    private const val KEY_BUBBLE_ENABLED = "bubble_enabled"
    private const val KEY_ALWAYS_ON_SCREEN = "bubble_always_on_screen"
    private const val KEY_HIDE_IN_LANDSCAPE = "bubble_hide_in_landscape"
    private const val KEY_HIDE_WHEN_OFFLINE = "bubble_hide_when_offline"
    private const val KEY_PIXEL_GLOW_START_ABOVE_KEYBOARD = "pixel_glow_start_above_keyboard"

    private val _isBubbleEnabled = MutableStateFlow(false)
    val isBubbleEnabled: StateFlow<Boolean> = _isBubbleEnabled.asStateFlow()

    private val _isAlwaysOnScreen = MutableStateFlow(false)
    val isAlwaysOnScreen: StateFlow<Boolean> = _isAlwaysOnScreen.asStateFlow()

    private val _hideInLandscape = MutableStateFlow(true)
    /** Sideways the ring does not rest on the screen. The keyboard still brings it. On from the start. */
    val hideInLandscape: StateFlow<Boolean> = _hideInLandscape.asStateFlow()

    private val _hideWhenOffline = MutableStateFlow(true)
    /** Without mobile data and Wi-Fi the ring does not come. On from the start. */
    val hideWhenOffline: StateFlow<Boolean> = _hideWhenOffline.asStateFlow()

    private val _isSideways = MutableStateFlow(false)
    val isSideways: StateFlow<Boolean> = _isSideways.asStateFlow()

    private val _isInternetOff = MutableStateFlow(false)
    /** True when the bubble runs and the phone has no connection at all. */
    val isInternetOff: StateFlow<Boolean> = _isInternetOff.asStateFlow()
    @Volatile
    private var ringSwitchesLoaded = false

    /** False when the phone is sideways and "Hide in landscape" is on. */
    fun mayRestOnScreen(): Boolean = RingRules.mayRest(_isSideways.value, _hideInLandscape.value)

    /** "Always on", the way the ring feels it right now: sideways it takes a break. */
    fun restsOnScreen(): Boolean = _isAlwaysOnScreen.value && mayRestOnScreen()

    /** Returns true when the phone was really turned. */
    internal fun setSideways(sideways: Boolean): Boolean {
        val turned = _isSideways.value != sideways
        _isSideways.value = sideways
        return turned
    }

    /** Asks Android one more time. Without a running bubble there is nothing to hold back. */
    internal fun isInternetReallyOff(): Boolean = FloatingBubbleService.instance?.isInternetReallyOff() ?: _isInternetOff.value

    internal fun setInternetOff(off: Boolean) {
        _isInternetOff.value = off
    }

    fun loadRingSwitches(context: Context) {
        if (ringSwitchesLoaded) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _hideInLandscape.value = prefs.getBoolean(KEY_HIDE_IN_LANDSCAPE, true)
        _hideWhenOffline.value = prefs.getBoolean(KEY_HIDE_WHEN_OFFLINE, true)
        ringSwitchesLoaded = true
    }

    fun setHideInLandscape(context: Context, enabled: Boolean) {
        ringSwitchesLoaded = true
        _hideInLandscape.value = enabled
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_HIDE_IN_LANDSCAPE, enabled).apply()
        FloatingBubbleService.instance?.onRingRulesChanged()
    }

    fun setHideWhenOffline(context: Context, enabled: Boolean) {
        ringSwitchesLoaded = true
        _hideWhenOffline.value = enabled
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_HIDE_WHEN_OFFLINE, enabled).apply()
        FloatingBubbleService.instance?.onHideWhenOfflineChanged(enabled)
    }

    private val _pixelGlowStartAboveKeyboard = MutableStateFlow(true)
    /**
     * Pixel Glow only: when ON (default), every new dictation session opens Pixel Glow
     * centered directly above the keyboard regardless of where it was dragged previously.
     * When OFF, Pixel Glow reopens at the exact position where the user last left it.
     */
    val pixelGlowStartAboveKeyboard: StateFlow<Boolean> = _pixelGlowStartAboveKeyboard.asStateFlow()
    @Volatile
    private var pixelGlowStartAboveKeyboardLoaded = false

    private val _isAccessibilityConnected = MutableStateFlow(false)
    val isAccessibilityConnected: StateFlow<Boolean> = _isAccessibilityConnected.asStateFlow()

    private val _hasOverlayPermission = MutableStateFlow(false)
    val hasOverlayPermission: StateFlow<Boolean> = _hasOverlayPermission.asStateFlow()

    private val _isFieldActive = MutableStateFlow(false)
    val isFieldActive: StateFlow<Boolean> = _isFieldActive.asStateFlow()

    private val _isKeyboardVisible = MutableStateFlow(false)
    val isKeyboardVisible: StateFlow<Boolean> = _isKeyboardVisible.asStateFlow()

    private val _isImeActuallyVisible = MutableStateFlow(false)
    /**
     * True strictly while an actual system IME window (`TYPE_INPUT_METHOD`) is visible on screen.
     * Unlike [isKeyboardVisible], this is never held true by an active recording session when
     * the user dismisses the keyboard or switches to another app.
     */
    val isImeActuallyVisible: StateFlow<Boolean> = _isImeActuallyVisible.asStateFlow()

    private val _imeWindowState = MutableStateFlow(ImeWindowState())
    /**
     * Atomic live IME window bounds (`isVisible`, `leftPx`, `topPx`, `rightPx`, `bottomPx`).
     * Always updated in a single emission so full-keyboard docking and compact-IME avoidance
     * never race between visibility and bounds.
     */
    val imeWindowState: StateFlow<ImeWindowState> = _imeWindowState.asStateFlow()

    private val _imeTopPx = MutableStateFlow(0)
    val imeTopPx: StateFlow<Int> = _imeTopPx.asStateFlow()

    private val _focusedFieldBounds = MutableStateFlow<Rect?>(null)
    /**
     * Screen-coordinate bounds of the currently focused editable field reported by
     * [RapchaAccessibilityService], used to keep Compact (Mini) clear of send/mic buttons.
     */
    val focusedFieldBounds: StateFlow<Rect?> = _focusedFieldBounds.asStateFlow()

    @Volatile
    var lastKnownKeyboardTopPx: Int = 0
        private set

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _isNetworkProblem = MutableStateFlow(false)
    val isNetworkProblem: StateFlow<Boolean> = _isNetworkProblem.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val _isClipboardFallbackIndicator = MutableStateFlow(false)
    val isClipboardFallbackIndicator: StateFlow<Boolean> = _isClipboardFallbackIndicator.asStateFlow()

    fun triggerClipboardFallbackIndicator() {
        _isClipboardFallbackIndicator.value = true
        mainHandler.postDelayed({
            _isClipboardFallbackIndicator.value = false
        }, 2500L)
    }

    fun resetClipboardFallbackIndicator() {
        _isClipboardFallbackIndicator.value = false
    }

    fun setNetworkProblem(hasProblem: Boolean) {
        _isNetworkProblem.value = hasProblem
    }

    private val _bubbleChrome = MutableStateFlow(com.princeniithompson.rapcha.service.floating.BubbleChromeStyle.ORIGINAL)
    /** The active floating bubble. Drives the live overlay and the Active chip on Home. */
    val bubbleChrome: StateFlow<com.princeniithompson.rapcha.service.floating.BubbleChromeStyle> = _bubbleChrome.asStateFlow()
    private var chromeLoaded = false

    /** Loads the saved bubble once per process. Called by the UI and by the bubble service. */
    fun loadBubbleChrome(context: Context) {
        if (chromeLoaded) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _bubbleChrome.value = com.princeniithompson.rapcha.service.floating.BubbleChromeStyle.fromStored(
            prefs.getString(KEY_BUBBLE_CHROME, null)
        )
        chromeLoaded = true
    }

    /** Only an explicit choice on Home calls this. Swiping or auto-scroll never does. */
    fun setBubbleChrome(context: Context, style: com.princeniithompson.rapcha.service.floating.BubbleChromeStyle) {
        chromeLoaded = true
        _bubbleChrome.value = style
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_BUBBLE_CHROME, style.stored()).apply()
    }

    @Volatile
    private var initialized = false

    /**
     * Suppresses background/accessibility auto-starts of the system FloatingBubbleService while
     * the user is inside Onboarding (so granting Overlay + Accessibility before interactive
     * practice never spawns a second bubble on top of the practice UI).
     */
    @Volatile
    var isOnboardingActive: Boolean = false

    private val EXPLICIT_START_SOURCES = setOf("user_enable", "action_show", "action_restore")

    fun init(context: Context) {
        if (initialized) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _isBubbleEnabled.value = prefs.getBoolean(KEY_BUBBLE_ENABLED, false)
        _isAlwaysOnScreen.value = prefs.getBoolean(KEY_ALWAYS_ON_SCREEN, false)
        _pixelGlowStartAboveKeyboard.value = prefs.getBoolean(KEY_PIXEL_GLOW_START_ABOVE_KEYBOARD, true)
        pixelGlowStartAboveKeyboardLoaded = true
        loadRingSwitches(context)
        loadBubbleChrome(context)
        initialized = true
        checkPermissions(context)

        if (shouldAutoStartBubbleFromInit(
                enabled = _isBubbleEnabled.value,
                canOverlay = canDrawOverlays(context),
                uiForeground = isUiForeground(context)
            )
        ) {
            startBubbleService(context, source = "init")
        } else if (_isBubbleEnabled.value &&
            canDrawOverlays(context) &&
            FloatingBubbleService.instance == null &&
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.lastStopReason(context) ==
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.STOP_UNEXPECTED
        ) {
            startBubbleService(context, source = "init_recover")
        }
    }

    /**
     * Background init must not call startForegroundService. The accessibility
     * service starts the bubble when it reconnects after an update.
     */
    internal fun shouldAutoStartBubbleFromInit(
        enabled: Boolean,
        canOverlay: Boolean,
        uiForeground: Boolean
    ): Boolean = enabled && canOverlay && uiForeground

    internal fun isUiForeground(context: Context): Boolean {
        if (context is Activity) return true
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val mine = activityManager.runningAppProcesses?.firstOrNull { it.pid == android.os.Process.myPid() }
        return mine?.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    fun isBubbleEnabledSync(context: Context): Boolean {
        if (initialized) return _isBubbleEnabled.value
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getBoolean(KEY_BUBBLE_ENABLED, _isBubbleEnabled.value)
        } catch (_: Throwable) {
            _isBubbleEnabled.value
        }
    }

    fun isAlwaysOnScreenSync(context: Context): Boolean {
        if (initialized) return _isAlwaysOnScreen.value
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val stored = prefs.getBoolean(KEY_ALWAYS_ON_SCREEN, false)
            _isAlwaysOnScreen.value = stored
            stored
        } catch (_: Throwable) {
            _isAlwaysOnScreen.value
        }
    }

    fun setAlwaysOnScreen(context: Context, enabled: Boolean) {
        loadRingSwitches(context)
        // Turning on "Always on" also turns on "Hide in landscape". The user can turn it off again.
        if (enabled && !_isAlwaysOnScreen.value && !_hideInLandscape.value) setHideInLandscape(context, true)
        _isAlwaysOnScreen.value = enabled
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ALWAYS_ON_SCREEN, enabled)
            .apply()
        FloatingBubbleService.instance?.onAlwaysOnScreenChanged(enabled)
    }

    fun isPixelGlowStartAboveKeyboardSync(context: Context): Boolean {
        if (pixelGlowStartAboveKeyboardLoaded) return _pixelGlowStartAboveKeyboard.value
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val stored = prefs.getBoolean(KEY_PIXEL_GLOW_START_ABOVE_KEYBOARD, true)
            _pixelGlowStartAboveKeyboard.value = stored
            pixelGlowStartAboveKeyboardLoaded = true
            stored
        } catch (_: Throwable) {
            _pixelGlowStartAboveKeyboard.value
        }
    }

    fun setPixelGlowStartAboveKeyboard(context: Context, enabled: Boolean) {
        pixelGlowStartAboveKeyboardLoaded = true
        _pixelGlowStartAboveKeyboard.value = enabled
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PIXEL_GLOW_START_ABOVE_KEYBOARD, enabled)
            .apply()
    }

    fun startEnabledBubble(context: Context, source: String = "start_enabled") {
        if (!initialized) {
            init(context)
        }
        if (_isBubbleEnabled.value && canDrawOverlays(context)) {
            startBubbleService(context, source = source)
        }
    }

    fun canDrawOverlays(context: Context): Boolean {
        return Settings.canDrawOverlays(context)
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        return try {
            val expectedClass = RapchaAccessibilityService::class.java.name
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val colonSplitter = android.text.TextUtils.SimpleStringSplitter(':')
            colonSplitter.setString(enabledServices)
            while (colonSplitter.hasNext()) {
                val componentName = colonSplitter.next()
                if (componentName.startsWith("${context.packageName}/") && componentName.contains("AccessibilityService")) {
                    return true
                }
            }
            false
        } catch (e: Exception) {
            false
        }
    }

    fun checkPermissions(context: Context) {
        val overlay = canDrawOverlays(context)
        _hasOverlayPermission.value = overlay
        val a11y = isAccessibilityServiceEnabled(context) || RapchaAccessibilityService.instance != null
        if (a11y) {
            _isAccessibilityConnected.value = true
        }
        if (_isBubbleEnabled.value && overlay && isUiForeground(context)) {
            FloatingBubbleService.instance?.ensureForegroundPromoted()
        }
    }

    fun ensureBubbleRunningAndPromoted(context: Context, source: String = "user_resume") {
        if (!initialized) {
            init(context)
        }
        if (!_isBubbleEnabled.value || !canDrawOverlays(context)) return
        val runningService = FloatingBubbleService.instance
        if (runningService != null) {
            if (!runningService.ensureForegroundPromoted()) {
                startBubbleService(context, source = source, bypassThrottle = true)
            }
        } else {
            startBubbleService(context, source = source, bypassThrottle = true)
        }
    }

    private val respawnThrottle = RespawnThrottle()

    fun setBubbleEnabled(context: Context, enabled: Boolean) {
        _isBubbleEnabled.value = enabled
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_BUBBLE_ENABLED, enabled).apply()

        if (enabled) {
            respawnThrottle.reset()
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.resetJobSuccessStreak(context)
            if (canDrawOverlays(context)) {
                startBubbleService(context, source = "user_enable")
            }
        } else {
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.recordLastStopReason(
                context,
                com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.STOP_INTENTIONAL
            )
            BubbleRecoveryJobScheduler.cancel(context)
            com.princeniithompson.rapcha.service.floating.FloatingNotificationManager.cancelRestoreNotification(context)
            stopBubbleService(context)
        }
    }

    fun startBubbleService(context: Context, source: String = "manual", bypassThrottle: Boolean = false): Boolean {
        val app = context.applicationContext ?: context
        if (isOnboardingActive && source != "user_enable") {
            Log.d(TAG, "Suppressing startBubbleService(source=$source) while onboarding is active")
            return false
        }
        if (!canDrawOverlays(app)) {
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.recordHideReason(
                app,
                com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.HIDE_OVERLAY_PERMISSION_MISSING
            )
            return false
        }
        val runningService = FloatingBubbleService.instance
        if (runningService != null &&
            !bypassThrottle &&
            source !in EXPLICIT_START_SOURCES &&
            runningService.ensureForegroundPromoted() &&
            RapchaAccessibilityService.isBubbleBound()
        ) {
            return true
        }
        // v23 (Android 12+ background-start fix): when our accessibility service is connected,
        // bind the bubble service from it first. A bind from a running accessibility service is not
        // a background foreground-service start, so it cannot be refused, and the bubble then lives
        // as long as the accessibility binding. The foreground promotion below is a bonus.
        val bound = RapchaAccessibilityService.instance?.bindBubbleService(source) == true
        val uiForeground = isUiForeground(app)
        val decision = FgsStartupDecision.startRoute(
            sdkInt = Build.VERSION.SDK_INT,
            boundByAccessibility = bound,
            uiForeground = uiForeground,
            exemptSource = FgsStartupDecision.isExemptSource(source)
        )
        if (decision != FgsStartupDecision.StartRoute.START_FOREGROUND) {
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.record(
                context = app,
                type = DiagnosticType.FGS_FALLBACK,
                message = "source=$source route=$decision bound=$bound ui_foreground=$uiForeground"
            )
        }
        if (decision == FgsStartupDecision.StartRoute.BIND_ONLY) {
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.recordLastRestartReason(app, "Bound ($source)")
            return true
        }
        if (!bound && !bypassThrottle && FloatingBubbleService.instance == null && !respawnThrottle.tryAcquire()) {
            Log.d(TAG, "Throttled duplicate startBubbleService(source=$source)")
            return false
        }
        return try {
            val intent = Intent(app, FloatingBubbleService::class.java).apply {
                putExtra(FloatingBubbleService.EXTRA_START_SOURCE, source)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                app.startForegroundService(intent)
            } else {
                app.startService(intent)
            }
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.recordLastRestartReason(app, "Started ($source)")
            true
        } catch (e: Throwable) {
            if (bound) {
                // The bubble is alive through the accessibility binding; nothing to recover.
                com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.record(
                    context = app,
                    type = DiagnosticType.FGS_FALLBACK,
                    message = "source=$source route=bound_unpromoted kind=${e.javaClass.simpleName}"
                )
                return true
            }
            val refusalClass = e.javaClass.simpleName
            val kind = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is android.app.ForegroundServiceStartNotAllowedException -> "ForegroundServiceStartNotAllowedException"
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    e is android.app.BackgroundServiceStartNotAllowedException -> "BackgroundServiceStartNotAllowedException"
                e is IllegalStateException -> "IllegalStateException"
                e is SecurityException -> "SecurityException"
                else -> refusalClass
            }
            Log.e(TAG, "Failed to start FloatingBubbleService(source=$source, kind=$kind)", e)
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.record(
                context = app,
                type = DiagnosticType.FGS_REFUSED,
                message = "source=$source kind=$kind detail=${e.message?.take(140)}"
            )
            BubbleRecoveryJobScheduler.schedule(app, RecoveryJobPolicy.DEFAULT_DELAY_MS)
            com.princeniithompson.rapcha.service.floating.FloatingNotificationManager.postRestoreNotification(app)
            false
        }
    }

    fun stopBubbleService(context: Context) {
        try {
            com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.recordLastStopReason(
                context,
                com.princeniithompson.rapcha.diagnostics.BubbleHealthLog.STOP_INTENTIONAL
            )
            // v23: also drop the accessibility binding, otherwise stopService() leaves the
            // bound service (and the bubble) alive.
            RapchaAccessibilityService.instance?.unbindBubbleService("stop_bubble_service")
            val intent = Intent(context, FloatingBubbleService::class.java)
            context.stopService(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to stop FloatingBubbleService", e)
        }
    }

    fun setAccessibilityConnected(connected: Boolean) {
        _isAccessibilityConnected.value = connected
    }

    @Volatile
    var bubbleSignalAtElapsed: Long = 0L
        private set

    @Volatile
    var bubbleHideSignalAtElapsed: Long = 0L
        private set


    fun noteBubbleHideSignal() {
        bubbleHideSignalAtElapsed = SystemClock.elapsedRealtime()
    }

    fun notifyFieldFocus(isFocused: Boolean) {
        val keyboardUp = _isKeyboardVisible.value
        if (isFocused && !_isFieldActive.value && keyboardUp) {
            bubbleSignalAtElapsed = SystemClock.elapsedRealtime()
        } else if (!isFocused && _isFieldActive.value && !keyboardUp) {
            noteBubbleHideSignal()
        }
        _isFieldActive.value = isFocused
        if (!isFocused) {
            _focusedFieldBounds.value = null
        }
        FloatingBubbleService.instance?.onFieldFocusChanged(isFocused)
    }

    /** When somebody looked at [focusedFieldBounds] last. */
    @Volatile
    var focusedFieldSeenAtMs: Long = 0L
        private set

    fun notifyFocusedFieldBounds(bounds: Rect?) {
        focusedFieldSeenAtMs = SystemClock.elapsedRealtime()
        val sanitized = if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
            Rect(bounds)
        } else {
            null
        }
        if (_focusedFieldBounds.value != sanitized) {
            _focusedFieldBounds.value = sanitized
        }
    }

    /**
     * Clears stale portrait/landscape keyboard and focus coordinates whenever the display
     * changes orientation or dimensions so overlays never anchor to the prior orientation's IME.
     */
    fun onDisplayBoundsChanged(newScreenWidthPx: Int, newScreenHeightPx: Int) {
        lastKnownKeyboardTopPx = 0
        val currentIme = _imeWindowState.value
        if (currentIme.isVisible &&
            (currentIme.rightPx > newScreenWidthPx + 64 ||
                currentIme.bottomPx > newScreenHeightPx + 64 ||
                currentIme.topPx >= newScreenHeightPx)
        ) {
            _imeWindowState.value = ImeWindowState()
        }
        if (_imeTopPx.value >= newScreenHeightPx) {
            _imeTopPx.value = 0
        }
        val focus = _focusedFieldBounds.value
        if (focus != null &&
            (focus.right > newScreenWidthPx + 64 ||
                focus.bottom > newScreenHeightPx + 64 ||
                focus.top >= newScreenHeightPx)
        ) {
            _focusedFieldBounds.value = null
        }
    }

    fun notifyKeyboardBounds(imeTopPx: Int) {
        val sanitized = imeTopPx.coerceAtLeast(0)
        if (sanitized > 0) {
            lastKnownKeyboardTopPx = sanitized
        }
        if (_imeTopPx.value != sanitized) {
            _imeTopPx.value = sanitized
        }
    }

    fun notifyImeWindowState(state: ImeWindowState) {
        if (state.isVisible && state.topPx > 0 && state.bottomPx > state.topPx &&
            state.heightPx >= (state.bottomPx * 0.20f).toInt()
        ) {
            lastKnownKeyboardTopPx = state.topPx
        }
        if (_imeWindowState.value != state) {
            _imeWindowState.value = state
            Log.d(
                TAG,
                "notifyImeWindowState: visible=${state.isVisible} rect=[${state.leftPx},${state.topPx},${state.rightPx},${state.bottomPx}] h=${state.heightPx}"
            )
        }
        if (_isImeActuallyVisible.value != state.isVisible) {
            _isImeActuallyVisible.value = state.isVisible
        }
    }

    fun notifyImeWindowPresent(present: Boolean) {
        if (!present && _imeWindowState.value.isVisible) {
            _imeWindowState.value = ImeWindowState()
        }
        if (_isImeActuallyVisible.value != present) {
            _isImeActuallyVisible.value = present
            Log.d(TAG, "notifyImeWindowPresent: $present")
        }
    }

    fun notifyKeyboardVisibility(visible: Boolean) {
        if (visible && !_isKeyboardVisible.value) {
            bubbleSignalAtElapsed = SystemClock.elapsedRealtime()
        } else if (!visible && _isKeyboardVisible.value) {
            noteBubbleHideSignal()
            _imeTopPx.value = 0
            _isImeActuallyVisible.value = false
            _imeWindowState.value = ImeWindowState()
            _focusedFieldBounds.value = null
        }
        _isKeyboardVisible.value = visible
        Log.d(TAG, "notifyKeyboardVisibility: $visible")
        FloatingBubbleService.instance?.onKeyboardVisibilityChanged(visible)
    }

    fun setRecordingState(recording: Boolean) {
        _isRecording.value = recording
    }

    /**
     * Injects text into the focused field. Copies to the clipboard only when no focused
     * editable field exists.
     */
    suspend fun injectOrFallbackToClipboard(context: Context, text: String): Boolean {
        return com.princeniithompson.rapcha.service.floating.FloatingTextInjector.injectOrFallbackToClipboard(context, text)
    }
}
