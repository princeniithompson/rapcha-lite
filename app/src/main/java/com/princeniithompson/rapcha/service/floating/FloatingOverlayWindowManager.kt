package com.princeniithompson.rapcha.service.floating

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import kotlin.math.hypot
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.compositionContext
import com.princeniithompson.rapcha.data.DiagnosticType
import com.princeniithompson.rapcha.diagnostics.BubbleHealthLog
import com.princeniithompson.rapcha.diagnostics.BubbleHealthRateLimiter
import com.princeniithompson.rapcha.service.A11yRepairKind
import com.princeniithompson.rapcha.service.A11yWatchdog
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.ui.components.overlay.PixelGlowFinishSignal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal object BubbleInteractionPolicy {
    /**
     * Unified 2-step tap from hidden half-ring state (applies whether Always on Screen is OFF or ON):
     * - 1st tap while hidden/tucked -> wake bubble only (do NOT start voice typing).
     * - Tap while already awake -> start voice typing immediately.
     */
    fun shouldConsumeTapToWake(wasHiddenOnTouchDown: Boolean): Boolean = wasHiddenOnTouchDown

    /**
     * When the keyboard closes while Always on Screen is ON, an already-hidden bubble must stay
     * peacefully tucked in the bezel instead of popping awake for 3 seconds.
     */
    fun shouldWakeOnKeyboardHide(alwaysOnScreen: Boolean, alreadyHidden: Boolean): Boolean = false

    /**
     * When Always on Screen is ON and the keyboard closes before the 3-second idle timer finishes
     * (with no active recording or Telescope overlay), glide & fade immediately back into the
     * side bezel half-ring instead of waiting out the countdown.
     */
    fun shouldTuckImmediatelyOnKeyboardHide(
        alwaysOnScreen: Boolean,
        alreadyHidden: Boolean,
        isSessionOrTelescopeActive: Boolean
    ): Boolean = alwaysOnScreen && !alreadyHidden && !isSessionOrTelescopeActive
}

/**
 * Manages the overlay WindowManager, layout parameters, lifecycle, and view composition
 * for the floating voice bubble.
 *
 * Uses a lightweight native [IdleBubbleNativeView] while collapsed so idle background
 * RAM stays minimal on 3 GB devices, and lazily creates/disposes the expanded [ComposeView]
 * only during an active dictation session.
 */
class FloatingOverlayWindowManager(private val context: Context) {

    companion object {
        private const val TAG = "FloatingOverlayWinMgr"
        private const val SHRINK_TIMEOUT_MS = 3000L
        const val BUBBLE_ANIM_MS = 150L
        private const val BUBBLE_CONCEAL_MS = 115L

        private val ATTACH_BACKOFF_MS = longArrayOf(250L, 1_000L, 3_000L, 10_000L)

        /**
         * The bubble and the expanded compact pill share one window.
         * NOT_FOCUSABLE keeps a tap on Complete from taking input focus, so the editor's
         * input connection stays bound. NOT_TOUCH_MODAL lets touches outside the overlay
         * through. LAYOUT_NO_LIMITS + LAYOUT_IN_SCREEN + HARDWARE_ACCELERATED match reliable
         * overlay hosts on One UI and Android 12-16.
         */
        const val OVERLAY_WINDOW_FLAGS: Int =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        /**
         * Adds Android's built-in [WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON] only while
         * a voice typing session is active so 10-minute sessions stay awake without extra
         * permissions or idle battery drain.
         */
        fun resolveOverlayFlags(keepScreenOn: Boolean): Int {
            return if (keepScreenOn) {
                OVERLAY_WINDOW_FLAGS or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            } else {
                OVERLAY_WINDOW_FLAGS
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    val lifecycleOwner = FloatingOverlayLifecycleOwner()
    val dragSnapHandler = FloatingDragSnapHandler(context)

    private var overlayScope: CoroutineScope? = null
    private var windowManager: WindowManager? = null
    var overlayView: View? = null
        private set
    var layoutParams: WindowManager.LayoutParams? = null
        private set

    private var overlayRoot: FrameLayout? = null
    private var idleBubbleView: IdleBubbleNativeView? = null
    private var expandedComposeView: ComposeView? = null

    private var onRingClickCallback: () -> Unit = {}
    private var onCancelClickCallback: () -> Unit = {}
    private var onCompleteClickCallback: () -> Unit = {}
    private var onLongPressBubbleCallback: () -> Unit = {}
    private var onRepairClickCallback: () -> Unit = {}
    private var onTelescopeInsertTextCallback: (String) -> Unit = {}
    private var onPixelGlowFinishExitCompleteCallback: () -> Unit = {}

    private data class PendingTelescopeRestore(
        val snapshot: TelescopeActionRestoreSnapshot,
        val highlightBounds: Rect?
    )

    private val telescopeHighlightOverlay = TelescopeHighlightOverlay(context)
    private var telescopeActionOverlay: TelescopeActionOverlay? = null
    private var telescopeMultiSelectOverlay: TelescopeMultiSelectOverlay? = null
    private var telescopeUndoPillOverlay: TelescopeUndoPillOverlay? = null
    private var dictationRetryPillOverlay: DictationRetryPillOverlay? = null
    private var activeUndoPillKind: TelescopeReplaceUndoManager.UndoKind? = null
    private var pendingTelescopeRestore: PendingTelescopeRestore? = null
    private var activeHighlightBounds: Rect? = null
    private var lastDismissedHighlightBounds: Rect? = null
    @Volatile
    private var telescopeSnapshotNodes: List<ScreenTextNode> = emptyList()
    @Volatile
    private var lastTelescopeSnapshotNodes: List<ScreenTextNode> = emptyList()
    private val telescopeFocusTracker = TelescopeFocusTracker()
    private val telescopeDwellRunnable = Runnable { handleTelescopeDwellElapsed() }
    private var isMultiSelectScrollAutoWakeArmed = false
    private val multiSelectAutoWakeRunnable = Runnable {
        if (!isMultiSelectScrollAutoWakeArmed) return@Runnable
        disarmMultiSelectScrollAutoWake()
        rescanScreenForMultiSelect()
    }
    private var currentHighlightedNode: ScreenTextNode? = null
    private var isTelescopeDragging = false
    @Volatile
    private var isEnteringMultiSelect = false
    private var overlayHalfTucked = false
    private var wasHalfTuckedAtTouchDown = false
    @Volatile
    private var isRevealing = false
    private var visibilityAnimToken = 0

    @Volatile
    var lastHideReason: String? = null
        private set

    private val attachRateLimiter = BubbleHealthRateLimiter(capPerWindow = 6, windowMs = 60_000L)
    private var attachRetryAttempt = 0
    private var pendingRetryRunnable: Runnable? = null

    val overlayRecording = MutableStateFlow(false)
    val overlayElapsedSeconds = MutableStateFlow(0)
    val overlayPendingFinalizing = MutableStateFlow(false)
    val overlayRecheckingRoughTalk = MutableStateFlow(false)
    val overlayFinishSignal = MutableStateFlow(PixelGlowFinishSignal())
    val overlayExpanded = MutableStateFlow(false)
    val overlayShrunk = MutableStateFlow(false)
    val overlayBubbleVisible = MutableStateFlow(false)
    /** Live transcript for the Words bubble. */
    val overlayTranscript = MutableStateFlow("")
    /** 0..1 voice level that drives the glow. */
    val overlayAudioAmplitude = MutableStateFlow(0f)
    /** 20 ms speech-band (200 Hz - 4 kHz) dB level read directly at 60 fps without extra Compose recompositions. */
    val overlaySpeechBandDb = MutableStateFlow<Float?>(null)
    private var isDraggingExpandedOverlay: Boolean = false

    private val shrinkRunnable = Runnable { applyShrink() }

    val isSnappedToRight: Boolean
        get() = dragSnapHandler.isSnappedToRight

    fun isAttached(): Boolean = overlayView?.isAttachedToWindow == true

    fun isWindowVisible(): Boolean = overlayView?.visibility == View.VISIBLE

    fun isTelescopeOverlayActive(): Boolean {
        return isTelescopeDragging ||
            isEnteringMultiSelect ||
            (telescopeActionOverlay?.isShowing == true) ||
            (telescopeMultiSelectOverlay?.isShowing == true)
    }

    fun shouldBeVisible(): Boolean {
        return overlayRecording.value ||
            overlayExpanded.value ||
            overlayPendingFinalizing.value ||
            FloatingBubbleManager.isKeyboardVisible.value ||
            FloatingBubbleManager.isAlwaysOnScreen.value ||
            A11yWatchdog.repairKind.value != A11yRepairKind.NONE
    }

    private fun createFontWeightSafeContext(base: Context): Context {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return base
        return try {
            val config = Configuration(base.resources.configuration)
            config.fontWeightAdjustment = 0
            base.createConfigurationContext(config)
        } catch (_: Throwable) {
            base
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun initOverlay(
        onRingClick: () -> Unit,
        onCancelClick: () -> Unit,
        onCompleteClick: () -> Unit,
        onLongPressBubble: () -> Unit = {},
        onRepairClick: () -> Unit = {},
        onTelescopeInsertText: (String) -> Unit = {},
        onPixelGlowFinishExitComplete: () -> Unit = {}
    ) {
        onRingClickCallback = onRingClick
        onCancelClickCallback = onCancelClick
        onCompleteClickCallback = onCompleteClick
        onLongPressBubbleCallback = onLongPressBubble
        onRepairClickCallback = onRepairClick
        onTelescopeInsertTextCallback = onTelescopeInsertText
        onPixelGlowFinishExitCompleteCallback = onPixelGlowFinishExitComplete

        telescopeMultiSelectOverlay = TelescopeMultiSelectOverlay(
            context = context,
            onSelectionChanged = { combinedText, count ->
                telescopeActionOverlay?.setMultiSelectState(
                    active = true,
                    combinedText = combinedText,
                    selectedCount = count
                )
            },
            onRequestScreenRescan = {
                disarmMultiSelectScrollAutoWake()
                rescanScreenForMultiSelect()
            },
            onScrollModeChanged = { isScrollMode, enteredBySwipe ->
                if (isScrollMode) {
                    armMultiSelectScrollAutoWake(enteredBySwipe = enteredBySwipe)
                } else {
                    disarmMultiSelectScrollAutoWake()
                }
            },
            onClosed = {
                isEnteringMultiSelect = false
                disarmMultiSelectScrollAutoWake()
                telescopeActionOverlay?.dismiss(notifyCaller = false)
                currentHighlightedNode = null
                activeHighlightBounds = null
                lastTelescopeSnapshotNodes = emptyList()
                telescopeHighlightOverlay.hideAndDetach()
                resetInactivityTimer(keepShrunk = false)
                updateOverlayVisibility(isSessionActive = overlayRecording.value || overlayExpanded.value)
            }
        )

        telescopeActionOverlay = TelescopeActionOverlay(
            context = context,
            onInsertText = { text -> onTelescopeInsertTextCallback(text) },
            onEnterMultiSelect = { enterTelescopeMultiSelectMode() },
            onUnhandledResultDismissed = { snapshot -> handleTelescopeUnhandledDismiss(snapshot) },
            onDismissed = {
                isEnteringMultiSelect = false
                disarmMultiSelectScrollAutoWake()
                telescopeMultiSelectOverlay?.dismiss(notifyCaller = false)
                lastDismissedHighlightBounds = (currentHighlightedNode?.bounds ?: activeHighlightBounds)?.let { Rect(it) }
                currentHighlightedNode = null
                activeHighlightBounds = null
                lastTelescopeSnapshotNodes = emptyList()
                telescopeHighlightOverlay.hideAndDetach()
                resetInactivityTimer(keepShrunk = false)
                updateOverlayVisibility(isSessionActive = overlayRecording.value || overlayExpanded.value)
            }
        )

        lifecycleOwner.onCreate()
        lifecycleOwner.onStart()
        lifecycleOwner.onPause()

        windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        dragSnapHandler.loadPreferences()
        dragSnapHandler.updateImeTopPx(FloatingBubbleManager.imeTopPx.value)

        val displayMetrics = context.resources.displayMetrics
        val density = displayMetrics.density
        val screenWidth = displayMetrics.widthPixels
        val windowSize = (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * density).toInt()
        val windowPaddingPx = (BubbleChromeGeometry.WINDOW_PADDING_DP * density).toInt()
        val edgeMarginPx = (BubbleChromeGeometry.EDGE_MARGIN_DP * density).toInt()

        val initialY = dragSnapHandler.resolveYForWindow(
            windowHeightPx = windowSize,
            isExpanded = false
        )
        val initialX = if (dragSnapHandler.isSnappedToRight) {
            (screenWidth - windowSize - edgeMarginPx + windowPaddingPx).coerceAtLeast(0)
        } else {
            (edgeMarginPx - windowPaddingPx).coerceAtLeast(0)
        }

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        layoutParams = WindowManager.LayoutParams(
            windowSize,
            windowSize,
            windowType,
            OVERLAY_WINDOW_FLAGS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
            windowAnimations = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val safeContext = createFontWeightSafeContext(context)
        val rootContainer = ExpandedOverlayDragFrameLayout(safeContext).apply {
            isFocusable = false
            isFocusableInTouchMode = false
            isHapticFeedbackEnabled = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        lifecycleOwner.attachToView(rootContainer)
        rootContainer.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                // WindowRecomposer cancels the root's Recomposer on detach; clear the reference
                // so a subsequent re-attach & expand creates a fresh active Recomposer.
                try {
                    v.compositionContext = null
                } catch (_: Throwable) {
                }
            }
        })

        val nativeIdle = IdleBubbleNativeView(
            context = safeContext,
            liveThemeContext = context,
            onRingClick = {
                if (BubbleInteractionPolicy.shouldConsumeTapToWake(wasHalfTuckedAtTouchDown)) {
                    wasHalfTuckedAtTouchDown = false
                    wakeFromHalfTuck(animatePosition = true)
                    resetInactivityTimer(keepShrunk = false)
                } else {
                    wasHalfTuckedAtTouchDown = false
                    dismissTelescopeWorkspace()
                    onRingClickCallback()
                }
            },
            onRepairClick = {
                wasHalfTuckedAtTouchDown = false
                wakeFromHalfTuck(animatePosition = true)
                onRepairClickCallback()
            },
            onLongPressBubble = {
                wasHalfTuckedAtTouchDown = false
                wakeFromHalfTuck(animatePosition = true)
                onLongPressBubbleCallback()
            },
            onTouchDown = {
                wasHalfTuckedAtTouchDown = overlayHalfTucked
                mainHandler.removeCallbacks(shrinkRunnable)
                dismissTelescopeWorkspace()
                // Single lightweight Accessibility text snapshot on ACTION_DOWN (never on ACTION_MOVE)
                telescopeSnapshotNodes = emptyList()
                currentHighlightedNode = null
                telescopeFocusTracker.reset()
                overlayScope?.launch(Dispatchers.Default) {
                    val nodes = com.princeniithompson.rapcha.service.RapchaAccessibilityService.instance
                        ?.captureVisibleTextNodes()
                        .orEmpty()
                    telescopeSnapshotNodes = nodes
                }
            },
            onDragStart = { rawX, rawY ->
                wasHalfTuckedAtTouchDown = false
                mainHandler.removeCallbacks(shrinkRunnable)
                mainHandler.removeCallbacks(telescopeDwellRunnable)
                dragSnapHandler.cancel()
                telescopeFocusTracker.reset()
                currentHighlightedNode = null
                isTelescopeDragging = true
                overlayHalfTucked = false
                overlayShrunk.value = false
                idleBubbleView?.setTuckProgress(0f)
                idleBubbleView?.refreshDynamicMagnifierColors()
                syncIdleBubbleState()
                moveTelescopeMagnifierTo(rawX, rawY)
            },
            onDrag = { dx, dy ->
                // Collapsed telescope drag uses rigid 1:1 raw placement in onDragMoveRaw (zero drift/flip).
                if (isTelescopeDragging && !overlayExpanded.value) return@IdleBubbleNativeView
                val lp = layoutParams ?: return@IdleBubbleNativeView
                dragSnapHandler.handleOverlayDrag(
                    dx = dx,
                    dy = dy,
                    isExpanded = overlayExpanded.value,
                    lp = lp,
                    windowManager = windowManager,
                    overlayView = overlayView,
                    freeVerticalDrag = !overlayExpanded.value
                )
            },
            onDragMoveRaw = { rawX, rawY ->
                if (!isTelescopeDragging) return@IdleBubbleNativeView
                moveTelescopeMagnifierTo(rawX, rawY)
            },
            onDragEnd = { lastRawX, lastRawY ->
                val lp = layoutParams ?: return@IdleBubbleNativeView
                mainHandler.removeCallbacks(telescopeDwellRunnable)
                isTelescopeDragging = false
                val selectedNode = currentHighlightedNode
                val snapshotForMultiSelect = telescopeSnapshotNodes
                telescopeFocusTracker.reset()
                telescopeSnapshotNodes = emptyList()
                syncIdleBubbleState()

                if (selectedNode != null) {
                    lastTelescopeSnapshotNodes = snapshotForMultiSelect
                    activeHighlightBounds = Rect(selectedNode.bounds)
                    // Keep highlight on text, return lifesaver ring to resting position, open Action Bar
                    telescopeHighlightOverlay.showHighlight(selectedNode.bounds)
                    dragSnapHandler.animateReturnToRestingPosition(
                        lp = lp,
                        windowManager = windowManager,
                        overlayView = overlayView,
                        onComplete = {
                            syncIdleBubbleState()
                        }
                    )
                    telescopeActionOverlay?.show(selectedNode.text, selectedNode.bounds)
                } else {
                    lastTelescopeSnapshotNodes = emptyList()
                    // Clean bubble move: no text node locked -> snap to nearest edge, do NOT open Action Bar.
                    telescopeHighlightOverlay.hideAndDetach()
                    dragSnapHandler.handleOverlayDragEnd(
                        isExpanded = overlayExpanded.value,
                        lp = lp,
                        windowManager = windowManager,
                        overlayView = overlayView,
                        releaseRawX = lastRawX,
                        releaseRawY = lastRawY,
                        onComplete = {
                            syncIdleBubbleState()
                            resetInactivityTimer(keepShrunk = false)
                        }
                    )
                }
            }
        )
        rootContainer.addView(
            nativeIdle,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        overlayRoot = rootContainer
        idleBubbleView = nativeIdle
        overlayView = rootContainer
        syncIdleBubbleState()

        val showNow = shouldBeVisible()
        setViewVisibilityImmediate(
            rootContainer,
            showNow,
            reason = if (showNow) null else BubbleHealthLog.HIDE_NO_IME_AFTER_SETTLE
        )

        attachWithRetry("init")

        overlayScope?.cancel()
        val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        overlayScope = scope

        scope.launch {
            FloatingBubbleManager.bubbleChrome.collect {
                if (overlayExpanded.value) {
                    expandPanel()
                }
            }
        }
        scope.launch {
            FloatingBubbleManager.imeTopPx.collect { imeTop ->
                dragSnapHandler.updateImeTopPx(imeTop)
            }
        }
        scope.launch {
            FloatingBubbleManager.isNetworkProblem.collect { syncIdleBubbleState() }
        }
        scope.launch {
            FloatingBubbleManager.isClipboardFallbackIndicator.collect { syncIdleBubbleState() }
        }
        scope.launch {
            overlayRecording.collect { recording ->
                syncIdleBubbleState()
                updateKeepScreenOnFlag(recording || overlayPendingFinalizing.value)
            }
        }
        scope.launch {
            overlayPendingFinalizing.collect { finalizing ->
                updateKeepScreenOnFlag(overlayRecording.value || finalizing)
            }
        }
        scope.launch {
            overlayShrunk.collect { syncIdleBubbleState() }
        }
        scope.launch {
            var previousRepairKind = A11yWatchdog.repairKind.value
            A11yWatchdog.repairKind.collect { kind ->
                val wasRepairing = previousRepairKind != A11yRepairKind.NONE
                previousRepairKind = kind
                syncIdleBubbleState()
                if (kind != A11yRepairKind.NONE) {
                    val root = overlayView ?: return@collect
                    if (!root.isAttachedToWindow) {
                        attachWithRetry("a11y_repair")
                    }
                    if (!overlayExpanded.value && (root.visibility != View.VISIBLE || isConcealing)) {
                        prepareCollapsedAwakeLayout(commitLayout = false)
                    }
                    revealBubble(root)
                } else if (wasRepairing &&
                    !FloatingBubbleManager.isKeyboardVisible.value &&
                    !FloatingBubbleManager.isAlwaysOnScreen.value &&
                    !overlayRecording.value &&
                    !overlayExpanded.value
                ) {
                    overlayView?.let { concealBubble(it, BubbleHealthLog.HIDE_NO_IME_AFTER_SETTLE) }
                }
            }
        }

        resetInactivityTimer()
    }

    private fun updateKeepScreenOnFlag(keepScreenOn: Boolean) {
        val lp = layoutParams ?: return
        val nextFlags = resolveOverlayFlags(keepScreenOn)
        if (lp.flags == nextFlags) return
        lp.flags = nextFlags
        val view = overlayView ?: return
        if (view.isAttachedToWindow) {
            try {
                windowManager?.updateViewLayout(view, lp)
            } catch (e: Exception) {
                Log.w(TAG, "Failed updating FLAG_KEEP_SCREEN_ON=$keepScreenOn", e)
            }
        }
    }

    private fun syncIdleBubbleState() {
        idleBubbleView?.updateState(
            recording = overlayRecording.value,
            shrunk = overlayShrunk.value,
            snappedToRight = dragSnapHandler.isSnappedToRight,
            networkProblem = FloatingBubbleManager.isNetworkProblem.value,
            clipboardFallback = FloatingBubbleManager.isClipboardFallbackIndicator.value,
            repairKind = A11yWatchdog.repairKind.value,
            halfTucked = overlayHalfTucked,
            telescopeMode = isTelescopeDragging
        )
    }

    private fun moveTelescopeMagnifierTo(rawX: Float, rawY: Float) {
        val lp = layoutParams ?: return
        val displayMetrics = context.resources.displayMetrics
        val density = displayMetrics.density
        val windowSize = if (lp.width > 0) lp.width else (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * density).toInt()
        val placement = TelescopeMagnifierGeometry.computePlacement(
            rawFingerX = rawX,
            rawFingerY = rawY,
            windowSizePx = windowSize,
            density = density,
            screenWidth = displayMetrics.widthPixels,
            screenHeight = displayMetrics.heightPixels
        )
        if (lp.x != placement.windowX || lp.y != placement.windowY) {
            lp.x = placement.windowX
            lp.y = placement.windowY
            val view = overlayView
            if (view?.isAttachedToWindow == true) {
                try {
                    windowManager?.updateViewLayout(view, lp)
                } catch (e: Exception) {
                    Log.w(TAG, "Error updating magnifier position during drag", e)
                }
            }
        }

        when (telescopeFocusTracker.onLensMoved(
            lensX = placement.lensCenterX,
            lensY = placement.lensCenterY,
            density = density,
            sortedNodes = telescopeSnapshotNodes
        )) {
            TelescopeFocusTracker.MoveEffect.KEEP_LOCKED,
            TelescopeFocusTracker.MoveEffect.KEEP_DWELLING -> Unit
            TelescopeFocusTracker.MoveEffect.RESTART_DWELL -> {
                if (currentHighlightedNode != null) {
                    currentHighlightedNode = null
                    telescopeHighlightOverlay.clearHighlight()
                }
                mainHandler.removeCallbacks(telescopeDwellRunnable)
                mainHandler.postDelayed(telescopeDwellRunnable, TelescopeFocusTracker.FOCUS_DWELL_MS)
            }
        }
    }

    private fun handleTelescopeDwellElapsed() {
        if (!isTelescopeDragging) return
        val hit = telescopeFocusTracker.onDwellElapsed(telescopeSnapshotNodes)
        if (hit != null) {
            val isNewLock = hit !== currentHighlightedNode
            currentHighlightedNode = hit
            telescopeHighlightOverlay.showHighlight(hit.bounds)
            if (isNewLock) {
                idleBubbleView?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        } else if (currentHighlightedNode != null) {
            currentHighlightedNode = null
            telescopeHighlightOverlay.clearHighlight()
        }
    }

    private fun enterTelescopeMultiSelectMode() {
        val multiOverlay = telescopeMultiSelectOverlay ?: return
        val actionOverlay = telescopeActionOverlay ?: return
        if (!actionOverlay.isShowing || multiOverlay.isShowing || isEnteringMultiSelect) return

        isEnteringMultiSelect = true
        val initialNode = currentHighlightedNode
        val fallbackNodes = lastTelescopeSnapshotNodes
        val topBarClearancePx = (
            TelescopeOverlayLayoutMath.MULTI_SELECT_TOP_BAR_CLEARANCE_DP *
                context.resources.displayMetrics.density
            ).toInt()
        telescopeHighlightOverlay.hideAndDetach()
        actionOverlay.dockForMultiSelect(
            targetBounds = initialNode?.bounds,
            topBarClearancePx = topBarClearancePx
        )

        val scope = overlayScope
        if (scope != null) {
            scope.launch(Dispatchers.Default) {
                val a11y = com.princeniithompson.rapcha.service.RapchaAccessibilityService.instance
                // Auto-dismiss soft keyboard if open, then wait for IME hide + chat layout settle
                // so message bounding boxes are 100% aligned (never captured mid-slide).
                val dismissedIme = a11y?.dismissSoftKeyboardIfVisible() == true
                if (dismissedIme) {
                    var waitedMs = 0L
                    while (waitedMs < 360L && a11y?.hasVisibleImeWindow() == true) {
                        kotlinx.coroutines.delay(40L)
                        waitedMs += 40L
                    }
                    // Give RecyclerView / chat list a brief beat to finish settling after IME closes
                    kotlinx.coroutines.delay(150L)
                }

                val liveNodes = a11y?.captureVisibleTextNodes().orEmpty()
                val resolvedNodes = if (liveNodes.isNotEmpty()) liveNodes else fallbackNodes
                mainHandler.post {
                    isEnteringMultiSelect = false
                    if (!actionOverlay.isShowing) return@post
                    // Strict once-only Z-order:
                    // 1. MultiSelectCanvasView (bottom)
                    // 2. Freshly mounted TelescopeActionOverlay in smart TOP/BOTTOM dock (middle)
                    // 3. MultiSelectTopBar (top)
                    multiOverlay.show(
                        initialNode = initialNode,
                        screenNodes = resolvedNodes,
                        onBeforeAttachTopBar = {
                            actionOverlay.remountFreshForMultiSelect(
                                targetBounds = initialNode?.bounds,
                                topBarClearancePx = topBarClearancePx
                            )
                        }
                    )
                }
            }
        } else {
            isEnteringMultiSelect = false
            multiOverlay.show(
                initialNode = initialNode,
                screenNodes = fallbackNodes,
                onBeforeAttachTopBar = {
                    actionOverlay.remountFreshForMultiSelect(
                        targetBounds = initialNode?.bounds,
                        topBarClearancePx = topBarClearancePx
                    )
                }
            )
        }
    }

    private fun armMultiSelectScrollAutoWake(enteredBySwipe: Boolean) {
        mainHandler.removeCallbacks(multiSelectAutoWakeRunnable)
        isMultiSelectScrollAutoWakeArmed = true
        com.princeniithompson.rapcha.service.RapchaAccessibilityService.instance
            ?.setMultiSelectScrollListener {
                mainHandler.post {
                    if (!isMultiSelectScrollAutoWakeArmed) return@post
                    mainHandler.removeCallbacks(multiSelectAutoWakeRunnable)
                    mainHandler.postDelayed(
                        multiSelectAutoWakeRunnable,
                        ScrollAutoWakePolicy.SCROLL_SETTLE_DELAY_MS
                    )
                }
            }
        if (enteredBySwipe) {
            mainHandler.postDelayed(
                multiSelectAutoWakeRunnable,
                ScrollAutoWakePolicy.SWIPE_FALLBACK_WAKE_DELAY_MS
            )
        }
    }

    private fun disarmMultiSelectScrollAutoWake() {
        isMultiSelectScrollAutoWakeArmed = false
        mainHandler.removeCallbacks(multiSelectAutoWakeRunnable)
        com.princeniithompson.rapcha.service.RapchaAccessibilityService.instance
            ?.setMultiSelectScrollListener(null)
    }

    private fun rescanScreenForMultiSelect() {
        val multiOverlay = telescopeMultiSelectOverlay ?: return
        if (!multiOverlay.isShowing) return
        val scope = overlayScope ?: return
        scope.launch(Dispatchers.Default) {
            val freshNodes = com.princeniithompson.rapcha.service.RapchaAccessibilityService.instance
                ?.captureVisibleTextNodes()
                .orEmpty()
            mainHandler.post {
                if (!multiOverlay.isShowing) return@post
                // Canvas is already below both Compose overlays; never detach/reattach them!
                multiOverlay.applyRescannedNodes(freshNodes)
            }
        }
    }

    fun dismissTelescopeWorkspace() {
        isEnteringMultiSelect = false
        disarmMultiSelectScrollAutoWake()
        mainHandler.removeCallbacks(telescopeDwellRunnable)
        telescopeFocusTracker.reset()
        currentHighlightedNode = null
        activeHighlightBounds = null
        lastDismissedHighlightBounds = null
        clearPendingTelescopeRestore(dismissRestorePill = true)
        telescopeSnapshotNodes = emptyList()
        lastTelescopeSnapshotNodes = emptyList()
        if (isTelescopeDragging) {
            isTelescopeDragging = false
            syncIdleBubbleState()
        }
        telescopeMultiSelectOverlay?.dismiss(notifyCaller = false)
        telescopeActionOverlay?.dismiss(notifyCaller = false)
        telescopeHighlightOverlay.hideAndDetach()
    }

    private fun clearPendingTelescopeRestore(dismissRestorePill: Boolean) {
        pendingTelescopeRestore = null
        if (dismissRestorePill && activeUndoPillKind == TelescopeReplaceUndoManager.UndoKind.RESTORE_CARD) {
            telescopeUndoPillOverlay?.dismiss()
            telescopeUndoPillOverlay = null
            activeUndoPillKind = null
        }
    }

    private fun handleTelescopeUnhandledDismiss(snapshot: TelescopeActionRestoreSnapshot) {
        val savedHighlightBounds = lastDismissedHighlightBounds
        lastDismissedHighlightBounds = null
        pendingTelescopeRestore = PendingTelescopeRestore(
            snapshot = snapshot,
            highlightBounds = savedHighlightBounds
        )
        val pillSnapshot = TelescopeReplaceUndoManager.UndoSnapshot(
            id = snapshot.id,
            originalText = "",
            injectedText = snapshot.uiState.resultText.orEmpty(),
            targetPackage = "",
            createdAtMs = System.currentTimeMillis(),
            kind = TelescopeReplaceUndoManager.UndoKind.RESTORE_CARD
        )
        mainHandler.post {
            telescopeUndoPillOverlay?.dismiss()
            activeUndoPillKind = TelescopeReplaceUndoManager.UndoKind.RESTORE_CARD
            val pill = TelescopeUndoPillOverlay(
                context = context,
                onUndoClicked = { snapshotId -> handleTelescopeRestoreClicked(snapshotId) },
                onDismissedWithoutUndo = { snapshotId ->
                    if (pendingTelescopeRestore?.snapshot?.id == snapshotId) {
                        pendingTelescopeRestore = null
                    }
                    if (activeUndoPillKind == TelescopeReplaceUndoManager.UndoKind.RESTORE_CARD) {
                        activeUndoPillKind = null
                    }
                }
            )
            telescopeUndoPillOverlay = pill
            pill.show(pillSnapshot)
        }
    }

    private fun handleTelescopeRestoreClicked(snapshotId: String) {
        val pending = pendingTelescopeRestore ?: return
        if (pending.snapshot.id != snapshotId) return
        pendingTelescopeRestore = null
        activeUndoPillKind = null

        val ageMs = (SystemClock.elapsedRealtime() - pending.snapshot.createdAtElapsedMs).coerceAtLeast(0L)
        if (ageMs > TelescopeUndoPillOverlay.AUTO_DISMISS_MS) return

        pending.highlightBounds?.let { bounds ->
            activeHighlightBounds = Rect(bounds)
            telescopeHighlightOverlay.showHighlight(bounds)
        }
        telescopeActionOverlay?.restore(pending.snapshot)
    }

    private fun wakeFromHalfTuck(animatePosition: Boolean) {
        mainHandler.removeCallbacks(shrinkRunnable)
        val wasTucked = overlayHalfTucked
        overlayHalfTucked = false
        if (wasTucked) {
            syncIdleBubbleState()
            if (animatePosition) {
                val lp = layoutParams
                if (lp != null && !overlayExpanded.value) {
                    dragSnapHandler.animateHalfEdgeTuck(
                        tucked = false,
                        lp = lp,
                        windowManager = windowManager,
                        overlayView = overlayView,
                        onProgress = { progress -> idleBubbleView?.setTuckProgress(progress) }
                    )
                } else {
                    idleBubbleView?.setTuckProgress(0f)
                }
            } else {
                idleBubbleView?.setTuckProgress(0f)
            }
        }
    }

    /**
     * Prepares the collapsed lifesaver window at its awake non-bezel resting position
     * (20dp off edge, saved Y) before popping into view.
     */
    private fun prepareCollapsedAwakeLayout(commitLayout: Boolean = true) {
        val lp = layoutParams ?: return
        val density = context.resources.displayMetrics.density
        val windowSize = (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * density).toInt()
        val targetX = dragSnapHandler.getCollapsedRestingX(windowSize)
        val targetY = dragSnapHandler.resolveYForWindow(windowHeightPx = windowSize, isExpanded = false)
        dragSnapHandler.cancel()
        overlayHalfTucked = false
        wasHalfTuckedAtTouchDown = false
        overlayShrunk.value = false
        idleBubbleView?.visibility = View.VISIBLE
        idleBubbleView?.setTuckProgress(0f)
        syncIdleBubbleState()

        val changed = lp.width != windowSize ||
            lp.height != windowSize ||
            lp.x != targetX ||
            lp.y != targetY ||
            lp.alpha != 1f
        lp.width = windowSize
        lp.height = windowSize
        lp.gravity = Gravity.TOP or Gravity.START
        lp.flags = OVERLAY_WINDOW_FLAGS
        lp.alpha = 1f
        lp.x = targetX
        lp.y = targetY
        if (commitLayout && changed && isAttached()) {
            try {
                windowManager?.updateViewLayout(overlayView, lp)
            } catch (e: Exception) {
                Log.w(TAG, "Failed preparing collapsed awake layout", e)
            }
        }
    }

    fun onAlwaysOnScreenChanged(enabled: Boolean, isSessionActive: Boolean) {
        fun apply() {
            val root = overlayView ?: return
            if (enabled) {
                if (!root.isAttachedToWindow) {
                    attachWithRetry("always_on_screen")
                }
                if (!overlayExpanded.value && (root.visibility != View.VISIBLE || isConcealing)) {
                    prepareCollapsedAwakeLayout(commitLayout = false)
                } else {
                    wakeFromHalfTuck(animatePosition = true)
                }
                revealBubble(root)
                resetInactivityTimer(keepShrunk = false)
            } else {
                mainHandler.removeCallbacks(shrinkRunnable)
                if (!FloatingBubbleManager.isKeyboardVisible.value &&
                    !isSessionActive &&
                    !overlayRecording.value &&
                    !overlayExpanded.value &&
                    A11yWatchdog.repairKind.value == A11yRepairKind.NONE
                ) {
                    dismissTelescopeWorkspace()
                    dragSnapHandler.cancel()
                    concealBubble(root, BubbleHealthLog.HIDE_NO_IME_AFTER_SETTLE)
                } else if (!overlayHalfTucked) {
                    resetInactivityTimer(keepShrunk = true)
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply()
        } else {
            mainHandler.post { apply() }
        }
    }

    private fun isRawDraggableExpandedChrome(): Boolean {
        if (!overlayExpanded.value || overlayPendingFinalizing.value) return false
        val chrome = FloatingBubbleManager.bubbleChrome.value
        return chrome == BubbleChromeStyle.PIXEL_GLOW || chrome == BubbleChromeStyle.COMPACT
    }

    /**
     * Handles 1:1 full-screen drags for expanded Pixel Glow and Compact (Mini) containers using
     * screen-absolute `MotionEvent.rawX`/`rawY` (zero window-origin coordinate jitter), allowing
     * them to glide smoothly anywhere on screen — including directly over the keyboard — and stay
     * right where dropped while keeping taps on Cancel and Complete 100% crisp.
     */
    private inner class ExpandedOverlayDragFrameLayout(ctx: Context) : FrameLayout(ctx) {
        private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
        private var trackingTouch = false
        private var downRawX = 0f
        private var downRawY = 0f
        private var startLpX = 0
        private var startLpY = 0
        private var activeBounds: PixelGlowPositionMath.FloatBounds? = null

        private fun computeActiveDragBounds(lp: WindowManager.LayoutParams): PixelGlowPositionMath.FloatBounds {
            return when (FloatingBubbleManager.bubbleChrome.value) {
                BubbleChromeStyle.PIXEL_GLOW -> computePixelGlowFloatBounds()
                BubbleChromeStyle.COMPACT -> computeCompactDragBounds(lp)
                BubbleChromeStyle.ORIGINAL -> computeCompactDragBounds(lp)
            }
        }

        private fun beginTouchTracking(ev: MotionEvent, lp: WindowManager.LayoutParams) {
            trackingTouch = true
            isDraggingExpandedOverlay = false
            downRawX = ev.rawX
            downRawY = ev.rawY
            startLpX = lp.x
            startLpY = lp.y
            activeBounds = computeActiveDragBounds(lp)
        }

        private fun startActiveDrag(ev: MotionEvent, lp: WindowManager.LayoutParams) {
            isDraggingExpandedOverlay = true
            dragSnapHandler.cancel()
            if (lp.x != startLpX || lp.y != startLpY) {
                startLpX = lp.x
                startLpY = lp.y
                downRawX = ev.rawX
                downRawY = ev.rawY
            }
            resetInactivityTimer(keepShrunk = true)
            applyRawExpandedDrag(lp, ev.rawX - downRawX, ev.rawY - downRawY)
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (!isRawDraggableExpandedChrome()) {
                trackingTouch = false
                isDraggingExpandedOverlay = false
                return super.onInterceptTouchEvent(ev)
            }
            val lp = this@FloatingOverlayWindowManager.layoutParams ?: return super.onInterceptTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    beginTouchTracking(ev, lp)
                    return false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!trackingTouch) {
                        beginTouchTracking(ev, lp)
                    }
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!isDraggingExpandedOverlay && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                        startActiveDrag(ev, lp)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    trackingTouch = false
                    isDraggingExpandedOverlay = false
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val lp = this@FloatingOverlayWindowManager.layoutParams
            if (lp == null || (!isRawDraggableExpandedChrome() && !isDraggingExpandedOverlay)) {
                trackingTouch = false
                isDraggingExpandedOverlay = false
                return super.onTouchEvent(event)
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    beginTouchTracking(event, lp)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!isRawDraggableExpandedChrome()) {
                        if (isDraggingExpandedOverlay) {
                            finishExpandedDrag(lp)
                        } else {
                            trackingTouch = false
                            activeBounds = null
                        }
                        return true
                    }
                    if (!trackingTouch) {
                        beginTouchTracking(event, lp)
                    }
                    if (!isDraggingExpandedOverlay) {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                            startActiveDrag(event, lp)
                        }
                    } else {
                        applyRawExpandedDrag(lp, event.rawX - downRawX, event.rawY - downRawY)
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isDraggingExpandedOverlay) {
                        finishExpandedDrag(lp)
                    } else {
                        trackingTouch = false
                        activeBounds = null
                    }
                    return true
                }
            }
            return true
        }

        private fun applyRawExpandedDrag(lp: WindowManager.LayoutParams, dx: Float, dy: Float) {
            val bounds = activeBounds ?: computeActiveDragBounds(lp).also { activeBounds = it }
            val nextX = (startLpX + dx.toInt()).coerceIn(bounds.minX, bounds.maxX)
            val nextY = (startLpY + dy.toInt()).coerceIn(bounds.minY, bounds.maxY)
            if (lp.x == nextX && lp.y == nextY) return
            lp.x = nextX
            lp.y = nextY
            val view = overlayView ?: return
            if (view.isAttachedToWindow) {
                try {
                    windowManager?.updateViewLayout(view, lp)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed updating expanded overlay drag position", e)
                }
            }
        }

        private fun finishExpandedDrag(lp: WindowManager.LayoutParams) {
            trackingTouch = false
            isDraggingExpandedOverlay = false
            val bounds = activeBounds ?: computeActiveDragBounds(lp)
            activeBounds = null
            when (FloatingBubbleManager.bubbleChrome.value) {
                BubbleChromeStyle.PIXEL_GLOW -> dragSnapHandler.savePixelGlowFloatPosition(lp.x, lp.y, bounds)
                BubbleChromeStyle.COMPACT -> dragSnapHandler.saveCompactPosition(lp.x, lp.y, bounds)
                BubbleChromeStyle.ORIGINAL -> dragSnapHandler.saveOriginalPositionY(lp.y, bounds.minY, bounds.maxY)
            }
            resetInactivityTimer(keepShrunk = true)
        }
    }

    private fun resolveScreenSizePx(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val bounds = windowManager?.currentWindowMetrics?.bounds
                if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width() to bounds.height()
                }
            } catch (_: Throwable) {
            }
        }
        val dm = context.resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    private fun resolveSafeVerticalInsetsPx(): Pair<Int, Int> {
        val density = context.resources.displayMetrics.density
        val minTopPx = (36 * density).toInt()
        val minBottomPx = (16 * density).toInt()
        val extraPadPx = (8 * density).toInt()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val insets = windowManager?.currentWindowMetrics?.windowInsets
                    ?.getInsetsIgnoringVisibility(
                        WindowInsets.Type.statusBars() or
                            WindowInsets.Type.displayCutout() or
                            WindowInsets.Type.navigationBars()
                    )
                if (insets != null) {
                    val top = maxOf(insets.top, minTopPx) + extraPadPx
                    val bottom = maxOf(insets.bottom, minBottomPx) + extraPadPx
                    return top to bottom
                }
            } catch (_: Throwable) {
            }
        }
        val statusResId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusPx = if (statusResId > 0) context.resources.getDimensionPixelSize(statusResId) else minTopPx
        val navResId = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val navPx = if (navResId > 0) context.resources.getDimensionPixelSize(navResId) else minBottomPx
        return (maxOf(statusPx, minTopPx) + extraPadPx) to (maxOf(navPx, minBottomPx) + extraPadPx)
    }

    private fun computePixelGlowConstantWidthPx(screenWidthPx: Int): Int {
        val density = context.resources.displayMetrics.density
        val horizontalMarginPx = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_PADDING_H_DP * density).toInt()
        val maxWidthPx = (BubbleChromeGeometry.PIXEL_GLOW_MAX_WIDTH_DP * density).toInt()
        return PixelGlowPositionMath.computeConstantPillWidthPx(
            screenWidthPx = screenWidthPx,
            horizontalMarginPx = horizontalMarginPx,
            maxPillWidthPx = maxWidthPx
        )
    }

    private fun computePixelGlowFloatBounds(): PixelGlowPositionMath.FloatBounds {
        val density = context.resources.displayMetrics.density
        val (screenW, screenH) = resolveScreenSizePx()
        val (topInset, bottomInset) = resolveSafeVerticalInsetsPx()
        val constantWidth = computePixelGlowConstantWidthPx(screenW)
        val windowHeight = (BubbleChromeGeometry.PIXEL_GLOW_WINDOW_HEIGHT_DP * density).toInt()
        val horizontalMargin = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_PADDING_H_DP * density).toInt()
        return PixelGlowPositionMath.computeFloatBounds(
            screenWidthPx = screenW,
            screenHeightPx = screenH,
            floatWidthPx = constantWidth,
            windowHeightPx = windowHeight,
            horizontalMarginPx = horizontalMargin,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset
        )
    }

    private fun computeCompactDragBounds(lp: WindowManager.LayoutParams): PixelGlowPositionMath.FloatBounds {
        val density = context.resources.displayMetrics.density
        val (screenW, screenH) = resolveScreenSizePx()
        val (topInset, bottomInset) = resolveSafeVerticalInsetsPx()
        val windowWidth = if (lp.width > 0) lp.width else (BubbleChromeGeometry.RECORDING_WINDOW_WIDTH_DP * density).toInt()
        val windowHeight = if (lp.height > 0) lp.height else (BubbleChromeGeometry.RECORDING_WINDOW_HEIGHT_DP * density).toInt()
        return PixelGlowPositionMath.computeFloatBounds(
            screenWidthPx = screenW,
            screenHeightPx = screenH,
            floatWidthPx = windowWidth,
            windowHeightPx = windowHeight,
            horizontalMarginPx = 0,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset
        )
    }

    private fun applyPixelGlowInitialLayout(lp: WindowManager.LayoutParams) {
        val density = context.resources.displayMetrics.density
        val (screenW, screenH) = resolveScreenSizePx()
        val constantWidth = computePixelGlowConstantWidthPx(screenW)
        val windowHeight = (BubbleChromeGeometry.PIXEL_GLOW_WINDOW_HEIGHT_DP * density).toInt()
        val bounds = computePixelGlowFloatBounds()
        val startAboveKeyboard = FloatingBubbleManager.isPixelGlowStartAboveKeyboardSync(context)

        val (targetX, targetY) = if (!startAboveKeyboard && dragSnapHandler.hasPixelGlowCustomFloatPos) {
            dragSnapHandler.resolveSavedPositionInBounds(
                bounds = bounds,
                xRatio = dragSnapHandler.pixelGlowFloatXRatio,
                yRatio = dragSnapHandler.pixelGlowFloatYRatio
            )
        } else {
            val centerX = ((screenW - constantWidth) / 2).coerceIn(bounds.minX, bounds.maxX)
            val imeState = FloatingBubbleManager.imeWindowState.value
            val fullKeyboardMinHeightPx = (BubbleChromeGeometry.PIXEL_GLOW_FULL_IME_MIN_HEIGHT_DP * density).toInt()
            val liveImeTop = when {
                imeState.isVisible && imeState.topPx > 0 && imeState.heightPx >= fullKeyboardMinHeightPx -> imeState.topPx
                !imeState.isVisible && FloatingBubbleManager.imeTopPx.value > 0 -> FloatingBubbleManager.imeTopPx.value
                else -> 0
            }
            val effectiveImeTop = when {
                liveImeTop > 0 -> liveImeTop
                FloatingBubbleManager.lastKnownKeyboardTopPx > 0 -> FloatingBubbleManager.lastKnownKeyboardTopPx
                imeState.isVisible && imeState.topPx > 0 -> imeState.topPx
                else -> 0
            }
            val gapAboveImePx = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_GAP_ABOVE_IME_DP * density).toInt()
            val defaultY = if (effectiveImeTop > 0) {
                (effectiveImeTop - windowHeight - gapAboveImePx).coerceIn(bounds.minY, bounds.maxY)
            } else {
                (screenH * 0.56f).toInt().coerceIn(bounds.minY, bounds.maxY)
            }
            centerX to defaultY
        }

        lp.gravity = Gravity.TOP or Gravity.START
        lp.width = constantWidth
        lp.height = windowHeight
        lp.x = targetX
        lp.y = targetY
    }

    private fun ensureExpandedComposeViewAttached() {
        val root = overlayRoot ?: return
        if (expandedComposeView != null) {
            expandedComposeView?.visibility = View.VISIBLE
            return
        }
        val composeContext = createFontWeightSafeContext(context)
        val useLowPower = DevicePerformanceTier.isLowPowerDevice(context)
        val composeView = ComposeView(composeContext).apply {
            lifecycleOwner.attachToView(this)
            isFocusable = false
            isFocusableInTouchMode = false
            isHapticFeedbackEnabled = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                val recording by overlayRecording.collectAsState()
                val pendingFinalizing by overlayPendingFinalizing.collectAsState()
                val recheckingRoughTalk by overlayRecheckingRoughTalk.collectAsState()
                val finishSignal by overlayFinishSignal.collectAsState()
                val isExpanded by overlayExpanded.collectAsState()
                val isShrunk by overlayShrunk.collectAsState()
                val elapsedSeconds by overlayElapsedSeconds.collectAsState()
                val repairKind by A11yWatchdog.repairKind.collectAsState()
                val transcript by overlayTranscript.collectAsState()
                val audioAmplitude by overlayAudioAmplitude.collectAsState()
                val bubbleVisible by overlayBubbleVisible.collectAsState()

                FloatingOverlayContent(
                    recording = recording,
                    pendingFinalizing = pendingFinalizing,
                    recheckingRoughTalk = recheckingRoughTalk,
                    finishSignal = finishSignal,
                    onFinishExitComplete = onPixelGlowFinishExitCompleteCallback,
                    isExpanded = isExpanded,
                    isShrunk = isShrunk,
                    isSnappedToRight = dragSnapHandler.isSnappedToRight,
                    elapsedSeconds = elapsedSeconds,
                    transcript = transcript,
                    audioAmplitude = audioAmplitude,
                    speechBandDbProvider = { overlaySpeechBandDb.value },
                    bubbleVisible = bubbleVisible,
                    lowPower = useLowPower,
                    isDockedAboveKeyboard = false,
                    repairKind = repairKind,
                    onRepairClick = onRepairClickCallback,
                    onRingClick = onRingClickCallback,
                    onCancelClick = onCancelClickCallback,
                    onCompleteClick = onCompleteClickCallback,
                    onLongPressBubble = onLongPressBubbleCallback,
                    onDragStart = {
                        resetInactivityTimer(keepShrunk = true)
                    },
                    onDrag = { dx, dy ->
                        val lp = this@FloatingOverlayWindowManager.layoutParams ?: return@FloatingOverlayContent
                        val activeChrome = FloatingBubbleManager.bubbleChrome.value
                        // Pixel Glow and Compact (Mini) dragging are handled natively in
                        // ExpandedOverlayDragFrameLayout via screen-absolute rawX/rawY.
                        if (activeChrome == BubbleChromeStyle.PIXEL_GLOW || activeChrome == BubbleChromeStyle.COMPACT) {
                            return@FloatingOverlayContent
                        }
                        dragSnapHandler.handleOverlayDrag(
                            dx = dx,
                            dy = dy,
                            isExpanded = overlayExpanded.value,
                            lp = lp,
                            windowManager = windowManager,
                            overlayView = overlayView,
                            freeVerticalDrag = true
                        )
                    },
                    onDragEnd = {
                        val lp = this@FloatingOverlayWindowManager.layoutParams ?: return@FloatingOverlayContent
                        val activeChrome = FloatingBubbleManager.bubbleChrome.value
                        if (activeChrome == BubbleChromeStyle.PIXEL_GLOW || activeChrome == BubbleChromeStyle.COMPACT) {
                            resetInactivityTimer(keepShrunk = true)
                            return@FloatingOverlayContent
                        }
                        dragSnapHandler.handleOverlayDragEnd(
                            isExpanded = overlayExpanded.value,
                            lp = lp,
                            windowManager = windowManager,
                            overlayView = overlayView,
                            onComplete = {
                                resetInactivityTimer(keepShrunk = true)
                            }
                        )
                    }
                )
            }
        }
        expandedComposeView = composeView
        root.addView(
            composeView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }

    private fun disposeExpandedComposeView() {
        val compose = expandedComposeView ?: return
        expandedComposeView = null
        try {
            compose.disposeComposition()
        } catch (_: Throwable) {
        }
        try {
            overlayRoot?.removeView(compose)
        } catch (_: Throwable) {
        }
    }

    fun attachWithRetry(reason: String): Boolean {
        val view = overlayView ?: return false
        val lp = layoutParams ?: return false
        if (view.isAttachedToWindow) return true

        if (!Settings.canDrawOverlays(context)) {
            BubbleHealthLog.updateOpportunityBlockingReason("overlay_permission_missing")
            BubbleHealthLog.record(
                context = context,
                type = DiagnosticType.BUBBLE_ATTACH_FAILED,
                message = "reason=$reason kind=overlay_permission_missing"
            )
            BubbleHealthLog.recordHideReason(context, BubbleHealthLog.HIDE_OVERLAY_PERMISSION_MISSING)
            return false
        }

        val wm = windowManager
            ?: (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager).also { windowManager = it }
            ?: return false

        val resultKind = try {
            wm.addView(view, lp)
            null
        } catch (e: IllegalStateException) {
            try {
                wm.removeViewImmediate(view)
                wm.addView(view, lp)
                null
            } catch (retryEx: Throwable) {
                "IllegalStateException:${retryEx.javaClass.simpleName}"
            }
        } catch (e: WindowManager.BadTokenException) {
            "BadTokenException"
        } catch (e: IllegalArgumentException) {
            "IllegalArgumentException"
        } catch (e: SecurityException) {
            "SecurityException"
        } catch (e: Throwable) {
            e.javaClass.simpleName
        }

        if (resultKind == null) {
            attachRetryAttempt = 0
            cancelPendingAttachRetry()
            Log.d(TAG, "Overlay window attached to WindowManager (reason=$reason)")
            view.post {
                if (view.isAttachedToWindow && view.visibility == View.VISIBLE) {
                    BubbleHealthLog.confirmBubbleVisible(context, "attached_visible:$reason")
                }
            }
            return true
        }

        Log.e(TAG, "addView failed (reason=$reason, kind=$resultKind)")
        BubbleHealthLog.updateOpportunityBlockingReason("add_failed:$resultKind")
        BubbleHealthLog.record(
            context = context,
            type = DiagnosticType.BUBBLE_ATTACH_FAILED,
            message = "reason=$reason kind=$resultKind attempt=$attachRetryAttempt"
        )
        scheduleNextAttachRetry(reason)
        return false
    }

    private fun scheduleNextAttachRetry(reason: String) {
        if (!attachRateLimiter.tryAcquire()) {
            Log.w(TAG, "Attach retry cap (6/min) reached; handing over to watchdog")
            FloatingNotificationManager.postRestoreNotification(context)
            return
        }
        if (attachRetryAttempt >= ATTACH_BACKOFF_MS.size) {
            FloatingNotificationManager.postRestoreNotification(context)
            return
        }
        val delayMs = ATTACH_BACKOFF_MS[attachRetryAttempt++]
        cancelPendingAttachRetry()
        val runnable = Runnable {
            pendingRetryRunnable = null
            attachWithRetry("retry_$reason")
        }
        pendingRetryRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun cancelPendingAttachRetry() {
        pendingRetryRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRetryRunnable = null
    }

    private fun setViewVisibilityImmediate(view: View, visible: Boolean, reason: String? = null) {
        view.visibility = if (visible) View.VISIBLE else View.GONE
        overlayBubbleVisible.value = visible
        setOverlayRendering(visible && overlayExpanded.value)
        if (!visible && reason != null) {
            lastHideReason = reason
        } else if (visible) {
            isConcealing = false
            lastHideReason = null
        }
    }

    /** Pause Compose frames whenever the window is hidden or collapsed. */
    private fun setOverlayRendering(active: Boolean) {
        val apply = {
            try {
                lifecycleOwner.setRendering(active)
            } catch (t: Throwable) {
                Log.w(TAG, "Overlay lifecycle change failed: ${t.javaClass.simpleName}")
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) apply() else mainHandler.post { apply() }
    }

    fun resetInactivityTimer(keepShrunk: Boolean = false) {
        mainHandler.removeCallbacks(shrinkRunnable)
        if (!overlayRecording.value && !overlayExpanded.value && !isTelescopeOverlayActive()) {
            if (!keepShrunk) {
                overlayShrunk.value = false
                wakeFromHalfTuck(animatePosition = false)
                mainHandler.postDelayed(shrinkRunnable, SHRINK_TIMEOUT_MS)
            } else {
                if (!overlayShrunk.value && !overlayHalfTucked) {
                    mainHandler.postDelayed(shrinkRunnable, SHRINK_TIMEOUT_MS)
                }
            }
        }
    }

    fun expandToFullSize() {
        mainHandler.removeCallbacks(shrinkRunnable)
        overlayShrunk.value = false
        wakeFromHalfTuck(animatePosition = true)
        syncIdleBubbleState()
    }

    private fun applyShrink() {
        if (overlayRecording.value || overlayExpanded.value || isTelescopeOverlayActive()) return
        if (overlayView?.visibility != View.VISIBLE || isConcealing || overlayHalfTucked) return
        // Unified idle hide for BOTH Always-on-Screen OFF and ON: smoothly fade and tuck
        // 50% into the nearest left/right bezel without shifting Y.
        overlayShrunk.value = false
        overlayHalfTucked = true
        syncIdleBubbleState()
        val lp = layoutParams ?: return
        dragSnapHandler.animateHalfEdgeTuck(
            tucked = true,
            lp = lp,
            windowManager = windowManager,
            overlayView = overlayView,
            onProgress = { progress -> idleBubbleView?.setTuckProgress(progress) }
        )
    }

    fun expandPanel() {
        val root = overlayView ?: return
        dismissTelescopeWorkspace()
        overlayHalfTucked = false
        wasHalfTuckedAtTouchDown = false
        idleBubbleView?.setTuckProgress(0f)
        dragSnapHandler.cancel()
        dragSnapHandler.updateImeTopPx(FloatingBubbleManager.imeTopPx.value)
        visibilityAnimToken++
        isConcealing = false
        isRevealing = false
        idleBubbleView?.cancelVisibilityAnimation(snapVisible = true)
        root.animate().cancel()
        root.alpha = 1f
        root.scaleX = 1f
        root.scaleY = 1f
        overlayExpanded.value = true
        idleBubbleView?.visibility = View.GONE
        setViewVisibilityImmediate(root, true, null)
        ensureExpandedComposeViewAttached()
        setOverlayRendering(true)

        val lp = layoutParams ?: return
        val displayMetrics = context.resources.displayMetrics
        val density = displayMetrics.density

        val activeChrome = FloatingBubbleManager.bubbleChrome.value
        val edgeMarginPx = (BubbleChromeGeometry.EDGE_MARGIN_DP * density).toInt()
        val windowPaddingPx = (BubbleChromeGeometry.WINDOW_PADDING_DP * density).toInt()
        isDraggingExpandedOverlay = false
        when (activeChrome) {
            BubbleChromeStyle.PIXEL_GLOW -> {
                applyPixelGlowInitialLayout(lp)
            }
            BubbleChromeStyle.COMPACT -> {
                val windowWidth = (BubbleChromeGeometry.RECORDING_WINDOW_WIDTH_DP * density).toInt()
                val windowHeight = (BubbleChromeGeometry.RECORDING_WINDOW_HEIGHT_DP * density).toInt()
                lp.width = windowWidth
                lp.height = windowHeight
                lp.gravity = Gravity.TOP or Gravity.START
                val bounds = computeCompactDragBounds(lp)
                if (dragSnapHandler.hasCompactCustomPos) {
                    val (savedX, savedY) = dragSnapHandler.resolveSavedPositionInBounds(
                        bounds = bounds,
                        xRatio = dragSnapHandler.compactXRatio,
                        yRatio = dragSnapHandler.compactYRatio
                    )
                    lp.x = savedX
                    lp.y = savedY
                } else {
                    val defaultX = if (dragSnapHandler.isSnappedToRight) {
                        (displayMetrics.widthPixels - windowWidth - edgeMarginPx + windowPaddingPx).coerceIn(bounds.minX, bounds.maxX)
                    } else {
                        (edgeMarginPx - windowPaddingPx).coerceIn(bounds.minX, bounds.maxX)
                    }
                    val defaultY = dragSnapHandler.resolveYForWindow(
                        windowHeightPx = windowHeight,
                        isExpanded = true
                    ).coerceIn(bounds.minY, bounds.maxY)
                    lp.x = defaultX
                    lp.y = defaultY
                }
            }
            BubbleChromeStyle.ORIGINAL -> {
                val estHeightPx = (190 * density).toInt()
                val (_, screenH) = resolveScreenSizePx()
                val (topInset, bottomInset) = resolveSafeVerticalInsetsPx()
                val maxY = (screenH - estHeightPx - bottomInset).coerceAtLeast(topInset)
                lp.width = WindowManager.LayoutParams.MATCH_PARENT
                lp.height = WindowManager.LayoutParams.WRAP_CONTENT
                lp.x = 0
                lp.gravity = Gravity.TOP or Gravity.START
                lp.y = if (dragSnapHandler.hasOriginalCustomPos) {
                    val spanY = (maxY - topInset).coerceAtLeast(0)
                    (topInset + (dragSnapHandler.originalYRatio.coerceIn(0f, 1f) * spanY + 0.5f).toInt())
                        .coerceIn(topInset, maxY)
                } else {
                    dragSnapHandler.resolveYForWindow(
                        windowHeightPx = estHeightPx,
                        isExpanded = true
                    ).coerceIn(topInset, maxY)
                }
            }
        }
        lp.alpha = 1f
        lp.flags = resolveOverlayFlags(keepScreenOn = true)

        if (!isAttached()) {
            attachWithRetry("expand")
        }
        if (isAttached()) {
            try {
                windowManager?.updateViewLayout(root, lp)
            } catch (e: Exception) {
                Log.e(TAG, "Error updating window layout on expand", e)
            }
        }
    }

    fun collapsePanel() {
        val wasExpanded = overlayExpanded.value
        overlayExpanded.value = false
        overlayFinishSignal.value = PixelGlowFinishSignal()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            overlayView?.resetPivot()
        }
        isDraggingExpandedOverlay = false
        overlayHalfTucked = false
        wasHalfTuckedAtTouchDown = false
        overlayShrunk.value = false
        idleBubbleView?.setTuckProgress(0f)
        disposeExpandedComposeView()
        idleBubbleView?.visibility = View.VISIBLE
        syncIdleBubbleState()
        setOverlayRendering(false)

        dragSnapHandler.updateImeTopPx(FloatingBubbleManager.imeTopPx.value)
        val lp = layoutParams ?: return
        val density = context.resources.displayMetrics.density
        val windowSize = (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * density).toInt()
        val targetX = dragSnapHandler.getCollapsedRestingX(windowSize)
        val targetY = dragSnapHandler.resolveYForWindow(
            windowHeightPx = windowSize,
            isExpanded = false
        )
        val keepScreenOn = overlayRecording.value || overlayPendingFinalizing.value
        val targetFlags = resolveOverlayFlags(keepScreenOn)
        val layoutChanged = wasExpanded ||
            lp.width != windowSize ||
            lp.height != windowSize ||
            lp.x != targetX ||
            lp.y != targetY ||
            lp.flags != targetFlags

        lp.alpha = 1f
        lp.width = windowSize
        lp.height = windowSize
        lp.gravity = Gravity.TOP or Gravity.START
        lp.flags = targetFlags
        lp.x = targetX
        lp.y = targetY

        if (layoutChanged) {
            try {
                if (isAttached()) {
                    windowManager?.updateViewLayout(overlayView, lp)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error updating window layout on collapse", e)
            }
        }
        resetInactivityTimer()
    }

    fun showImmediately(trigger: String = "focus_or_restore") {
        fun apply() {
            val root = overlayView ?: return
            if (!FloatingBubbleManager.isKeyboardVisible.value &&
                !FloatingBubbleManager.isAlwaysOnScreen.value &&
                A11yWatchdog.repairKind.value == A11yRepairKind.NONE &&
                !overlayRecording.value &&
                !overlayExpanded.value
            ) {
                return
            }
            val imeTop = FloatingBubbleManager.imeTopPx.value
            if (imeTop > 0) {
                dragSnapHandler.updateImeTopPx(imeTop)
            }
            if (!root.isAttachedToWindow) {
                attachWithRetry(trigger)
            }
            if (!overlayExpanded.value && (root.visibility != View.VISIBLE || isConcealing)) {
                prepareCollapsedAwakeLayout(commitLayout = false)
                revealBubble(root)
                resetInactivityTimer(keepShrunk = false)
            } else if (overlayExpanded.value) {
                if (root.visibility != View.VISIBLE) {
                    setViewVisibilityImmediate(root, true, null)
                }
            } else if (!isRevealing && !overlayHalfTucked && idleBubbleView?.isFullyVisible() != true) {
                revealBubble(root)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply()
        } else {
            mainHandler.post { apply() }
        }
    }

    fun onKeyboardVisibilityChanged(isVisible: Boolean, isSessionActive: Boolean) {
        fun apply() {
            val root = overlayView ?: return
            val repairActive = A11yWatchdog.repairKind.value != A11yRepairKind.NONE
            val alwaysOn = FloatingBubbleManager.isAlwaysOnScreen.value
            if (isVisible || repairActive) {
                val imeTop = FloatingBubbleManager.imeTopPx.value
                dragSnapHandler.updateImeTopPx(imeTop)
                if (!root.isAttachedToWindow) {
                    attachWithRetry("keyboard_show")
                }
                if (overlayExpanded.value) {
                    // Expanded containers stay exactly where placed when the keyboard appears.
                    if (root.visibility != View.VISIBLE) {
                        setViewVisibilityImmediate(root, true, null)
                    }
                } else if (!overlayRecording.value) {
                    if (root.visibility != View.VISIBLE || isConcealing) {
                        // Pop cleanly into view at the awake non-bezel resting spot (zero Y jump)
                        prepareCollapsedAwakeLayout(commitLayout = false)
                        revealBubble(root)
                        resetInactivityTimer(keepShrunk = false)
                    } else if (overlayHalfTucked) {
                        // Peek smoothly out of the bezel horizontally on keyboard open (same Y)
                        wakeFromHalfTuck(animatePosition = true)
                        resetInactivityTimer(keepShrunk = false)
                    } else {
                        if (!isRevealing && idleBubbleView?.isFullyVisible() != true) {
                            revealBubble(root)
                        }
                        resetInactivityTimer(keepShrunk = false)
                    }
                } else {
                    revealBubble(root)
                }
            } else if (alwaysOn) {
                if (isSessionActive || overlayRecording.value || overlayExpanded.value) {
                    if (root.visibility != View.VISIBLE) {
                        setViewVisibilityImmediate(root, true, null)
                    }
                } else if (isTelescopeOverlayActive()) {
                    // Keep bubble visible while Telescope drag or action bar is open.
                } else if (
                    overlayHalfTucked &&
                    root.visibility == View.VISIBLE &&
                    !isConcealing &&
                    !BubbleInteractionPolicy.shouldWakeOnKeyboardHide(
                        alwaysOnScreen = true,
                        alreadyHidden = true
                    )
                ) {
                    // Already sleeping in the bezel: stay peacefully hidden when keyboard closes.
                } else if (root.visibility != View.VISIBLE || isConcealing) {
                    prepareCollapsedAwakeLayout(commitLayout = false)
                    revealBubble(root)
                    resetInactivityTimer(keepShrunk = false)
                } else if (
                    BubbleInteractionPolicy.shouldTuckImmediatelyOnKeyboardHide(
                        alwaysOnScreen = true,
                        alreadyHidden = overlayHalfTucked,
                        isSessionOrTelescopeActive = false
                    )
                ) {
                    // Keyboard closed before the 3s countdown finished: immediately glide & fade
                    // smoothly back to the side bezel half-ring (never disappear, never wait 3s).
                    mainHandler.removeCallbacks(shrinkRunnable)
                    applyShrink()
                }
            } else if (!isSessionActive) {
                if (isTelescopeOverlayActive()) {
                    // Keep Telescope Multi-Select / action bar open when we auto-dismiss the keyboard
                    return
                }
                dismissTelescopeWorkspace()
                mainHandler.removeCallbacks(shrinkRunnable)
                dragSnapHandler.cancel()
                wasHalfTuckedAtTouchDown = false
                if (overlayExpanded.value) {
                    collapsePanel()
                }
                concealBubble(root, BubbleHealthLog.HIDE_NO_IME_AFTER_SETTLE)
            } else if (root.visibility != View.VISIBLE) {
                setViewVisibilityImmediate(root, true, null)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply()
        } else {
            mainHandler.post { apply() }
        }
    }

    private fun revealBubble(root: View) {
        if (!root.isAttachedToWindow) {
            attachWithRetry("reveal")
        }
        if (root.visibility == View.VISIBLE && !isConcealing && !overlayHalfTucked &&
            (isRevealing || overlayExpanded.value || idleBubbleView?.isFullyVisible() == true)
        ) {
            overlayBubbleVisible.value = true
            setOverlayRendering(overlayExpanded.value)
            return
        }

        val token = ++visibilityAnimToken
        isConcealing = false
        isRevealing = !overlayExpanded.value
        root.animate().cancel()
        // Never animate alpha=0 on the WindowManager root view: on Samsung One UI / Android 14
        // a GONE -> VISIBLE overlay whose root renders frame 1 at alpha=0 can stay invisible in
        // SurfaceFlinger until updateViewLayout + child invalidate runs 3s later on idle tuck.
        root.alpha = 1f
        root.scaleX = 1f
        root.scaleY = 1f
        if (!overlayExpanded.value) {
            idleBubbleView?.visibility = View.VISIBLE
        }
        setViewVisibilityImmediate(root, true, null)

        val lp = layoutParams
        if (lp != null && root.isAttachedToWindow) {
            lp.alpha = 1f
            try {
                windowManager?.updateViewLayout(root, lp)
            } catch (e: Exception) {
                Log.w(TAG, "Failed committing overlay layout on reveal", e)
            }
        }
        root.requestLayout()
        root.invalidate()

        root.post {
            if (root.isAttachedToWindow && root.visibility == View.VISIBLE) {
                BubbleHealthLog.confirmBubbleVisible(context, "reveal_visible")
            }
        }

        if (!overlayExpanded.value) {
            val bubble = idleBubbleView
            if (bubble != null) {
                bubble.startRevealAnimation(BUBBLE_ANIM_MS) {
                    if (token == visibilityAnimToken) {
                        isRevealing = false
                    }
                }
            } else {
                isRevealing = false
            }
        }
    }

    private fun concealBubble(root: View, hideReason: String) {
        if (root.visibility != View.VISIBLE || isConcealing) {
            overlayBubbleVisible.value = false
            setOverlayRendering(false)
            return
        }
        val token = ++visibilityAnimToken
        isRevealing = false
        isConcealing = true
        root.animate().cancel()
        BubbleHealthLog.cancelShowOpportunity(context, hideReason)
        lastHideReason = hideReason

        fun finishConceal() {
            if (token != visibilityAnimToken) return
            isConcealing = false
            overlayHalfTucked = false
            wasHalfTuckedAtTouchDown = false
            idleBubbleView?.cancelVisibilityAnimation(snapVisible = true)
            idleBubbleView?.setTuckProgress(0f)
            syncIdleBubbleState()
            setViewVisibilityImmediate(root, false, hideReason)
            root.alpha = 1f
            root.scaleX = 1f
            root.scaleY = 1f
        }

        val bubble = idleBubbleView
        if (!overlayExpanded.value && bubble != null && bubble.visibility == View.VISIBLE) {
            bubble.startConcealAnimation(BUBBLE_CONCEAL_MS) {
                finishConceal()
            }
        } else {
            finishConceal()
        }
    }

    @Volatile
    private var isConcealing = false

    fun hideOverlayImmediately(reason: String) {
        mainHandler.post {
            val root = overlayView
            val wasVisibleOrPending = (root?.visibility == View.VISIBLE) ||
                isConcealing ||
                BubbleHealthLog.hasPendingOpportunity()
            visibilityAnimToken++
            isConcealing = false
            isRevealing = false
            overlayHalfTucked = false
            wasHalfTuckedAtTouchDown = false
            root?.animate()?.cancel()
            idleBubbleView?.cancelVisibilityAnimation(snapVisible = true)
            idleBubbleView?.setTuckProgress(0f)
            syncIdleBubbleState()
            root?.let {
                it.alpha = 1f
                it.scaleX = 1f
                it.scaleY = 1f
                setViewVisibilityImmediate(it, false, reason)
            }
            if (wasVisibleOrPending) {
                BubbleHealthLog.cancelShowOpportunity(context, reason)
            }
        }
    }

    fun restoreOverlayVisibility(isKeyboardOpen: Boolean) {
        mainHandler.post {
            val root = overlayView ?: return@post
            val repairActive = A11yWatchdog.repairKind.value != A11yRepairKind.NONE
            if (isKeyboardOpen ||
                FloatingBubbleManager.isAlwaysOnScreen.value ||
                repairActive ||
                overlayRecording.value ||
                overlayExpanded.value
            ) {
                if (overlayExpanded.value) {
                    if (root.visibility != View.VISIBLE) {
                        setViewVisibilityImmediate(root, true, null)
                    }
                } else {
                    prepareCollapsedAwakeLayout(commitLayout = false)
                    revealBubble(root)
                    resetInactivityTimer(keepShrunk = false)
                }
            } else {
                concealBubble(root, BubbleHealthLog.HIDE_NO_IME_AFTER_SETTLE)
            }
        }
    }

    fun updateOverlayVisibility(isSessionActive: Boolean) {
        // Use actual live IME presence when a session has just ended, because KeyboardSettleStateMachine
        // holds isKeyboardVisible=true while sessionProtected=true even if the user closed the keyboard.
        val isKeyboardOpen = FloatingBubbleManager.isKeyboardVisible.value &&
            FloatingBubbleManager.isImeActuallyVisible.value
        val alwaysOn = FloatingBubbleManager.isAlwaysOnScreen.value
        val repairActive = A11yWatchdog.repairKind.value != A11yRepairKind.NONE
        val root = overlayView ?: return
        if (!isSessionActive && !isKeyboardOpen && !repairActive) {
            if (!alwaysOn) {
                visibilityAnimToken++
                isConcealing = false
                isRevealing = false
                overlayHalfTucked = false
                wasHalfTuckedAtTouchDown = false
                mainHandler.removeCallbacks(shrinkRunnable)
                idleBubbleView?.cancelVisibilityAnimation(snapVisible = true)
                idleBubbleView?.setTuckProgress(0f)
                syncIdleBubbleState()
                root.alpha = 1f
                root.scaleX = 1f
                root.scaleY = 1f
                setViewVisibilityImmediate(root, false, BubbleHealthLog.HIDE_NO_IME_AFTER_SETTLE)
                BubbleHealthLog.cancelShowOpportunity(context, BubbleHealthLog.HIDE_NO_IME_AFTER_SETTLE)
            } else {
                if (!root.isAttachedToWindow) {
                    attachWithRetry("update_visibility")
                }
                visibilityAnimToken++
                isConcealing = false
                isRevealing = false
                root.alpha = 1f
                root.scaleX = 1f
                root.scaleY = 1f
                idleBubbleView?.cancelVisibilityAnimation(snapVisible = true)
                setViewVisibilityImmediate(root, true, null)
                if (!overlayExpanded.value && !overlayHalfTucked && !isTelescopeOverlayActive()) {
                    mainHandler.removeCallbacks(shrinkRunnable)
                    applyShrink()
                }
            }
        } else {
            if (!root.isAttachedToWindow) {
                attachWithRetry("update_visibility")
            }
            visibilityAnimToken++
            isConcealing = false
            isRevealing = false
            root.alpha = 1f
            root.scaleX = 1f
            root.scaleY = 1f
            idleBubbleView?.cancelVisibilityAnimation(snapVisible = true)
            setViewVisibilityImmediate(root, true, null)
            layoutParams?.let { lp ->
                if (root.isAttachedToWindow) {
                    lp.alpha = 1f
                    try {
                        windowManager?.updateViewLayout(root, lp)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    fun showTelescopeUndoPill(
        snapshot: TelescopeReplaceUndoManager.UndoSnapshot,
        onUndoClicked: (snapshotId: String) -> Unit,
        onDismissedWithoutUndo: (snapshotId: String) -> Unit
    ) {
        mainHandler.post {
            pendingTelescopeRestore = null
            lastDismissedHighlightBounds = null
            telescopeUndoPillOverlay?.dismiss()
            activeUndoPillKind = snapshot.kind
            val pill = TelescopeUndoPillOverlay(
                context = context,
                onUndoClicked = { id ->
                    activeUndoPillKind = null
                    onUndoClicked(id)
                },
                onDismissedWithoutUndo = { id ->
                    activeUndoPillKind = null
                    onDismissedWithoutUndo(id)
                }
            )
            telescopeUndoPillOverlay = pill
            pill.show(snapshot)
        }
    }

    fun dismissTelescopeUndoPill() {
        mainHandler.post {
            pendingTelescopeRestore = null
            lastDismissedHighlightBounds = null
            telescopeUndoPillOverlay?.dismiss()
            telescopeUndoPillOverlay = null
            activeUndoPillKind = null
        }
    }

    fun showDictationRetryPill(
        pendingId: String,
        onRetryClicked: (pendingId: String) -> Unit,
        onExpired: (pendingId: String) -> Unit
    ) {
        mainHandler.post {
            dictationRetryPillOverlay?.dismiss()
            val lp = layoutParams
            val density = context.resources.displayMetrics.density
            val fallbackSize = (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * density).toInt()
            val anchor = lp?.let {
                DictationRetryPillOverlay.BubbleAnchor(
                    xPx = it.x,
                    yPx = it.y,
                    widthPx = if (it.width > 0) it.width else fallbackSize,
                    heightPx = if (it.height > 0) it.height else fallbackSize,
                    snappedToRight = dragSnapHandler.isSnappedToRight
                )
            }
            val pill = DictationRetryPillOverlay(
                context = context,
                onRetryClicked = onRetryClicked,
                onExpired = { id ->
                    dictationRetryPillOverlay = null
                    onExpired(id)
                }
            )
            dictationRetryPillOverlay = pill
            pill.show(pendingId = pendingId, anchor = anchor)
        }
    }

    fun setDictationRetryPillRetrying(retrying: Boolean) {
        mainHandler.post {
            dictationRetryPillOverlay?.setRetrying(retrying)
        }
    }

    fun dismissDictationRetryPill() {
        mainHandler.post {
            dictationRetryPillOverlay?.dismiss()
            dictationRetryPillOverlay = null
        }
    }

    fun onDestroy() {
        cancelPendingAttachRetry()
        dismissTelescopeWorkspace()
        telescopeUndoPillOverlay?.dismiss()
        telescopeUndoPillOverlay = null
        dictationRetryPillOverlay?.dismiss()
        dictationRetryPillOverlay = null
        activeUndoPillKind = null
        telescopeActionOverlay = null
        overlayBubbleVisible.value = false
        overlayScope?.cancel()
        overlayScope = null
        mainHandler.removeCallbacks(shrinkRunnable)
        dragSnapHandler.cancel()

        disposeExpandedComposeView()
        idleBubbleView?.release()
        idleBubbleView = null
        overlayRoot = null

        lifecycleOwner.onPause()
        lifecycleOwner.onStop()
        lifecycleOwner.onDestroy()

        if (overlayView != null) {
            try {
                windowManager?.removeViewImmediate(overlayView)
            } catch (_: Throwable) {
                try {
                    windowManager?.removeView(overlayView)
                } catch (e: Exception) {
                    Log.e(TAG, "Error removing overlayView from WindowManager", e)
                }
            }
            overlayView = null
        }
    }
}

