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
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import kotlin.math.hypot
import kotlin.math.roundToInt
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
import com.princeniithompson.rapcha.service.RapchaAccessibilityService
import com.princeniithompson.rapcha.ui.components.overlay.PixelGlowFinishSignal
import com.princeniithompson.rapcha.ui.motion.SteadyMove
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
        private const val KEYBOARD_GLIDE_MS = 400L

        /** After this time the keyboard must be back, or its button comes back. */
        private const val KEYBOARD_MUST_BE_HERE_MS = 1_300L

        /** How long the Mini and the Words box fade when they close. */
        private const val BOX_FADE_MS = 140L
        private const val LOOK_AGAIN_MS = 400L
        private const val KEYBOARD_IS_OURS_MS = 1_500L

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
    private val answerFlight = AnswerFlight(context)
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
    /** We close the keyboard ourselves when picking starts. That is not a reason to look again. */
    private var keyboardIsOursUntilMs = 0L
    private val lookAgainRunnable = Runnable {
        if (telescopeMultiSelectOverlay?.isShowing == true) rescanScreenForMultiSelect() else findMessageAgain()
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
    private var lastDisplaySizePx: Pair<Int, Int>? = null

    val overlayRecording = MutableStateFlow(false)
    val overlayElapsedSeconds = MutableStateFlow(0)
    val overlayPendingFinalizing = MutableStateFlow(false)
    val overlayRecheckingRoughTalk = MutableStateFlow(false)
    val overlayFinishSignal = MutableStateFlow(PixelGlowFinishSignal())
    val overlayExpanded = MutableStateFlow(false)
    val overlayShrunk = MutableStateFlow(false)
    val overlayBubbleVisible = MutableStateFlow(false)

    /** Called each time the ring comes or goes. */
    var onRingShownChanged: (() -> Unit)? = null
    private val uprightHeight = UprightHeight()
    /** Live transcript for the Words bubble. */
    val overlayTranscript = MutableStateFlow("")
    /** 0..1 voice level that drives the glow. */
    val overlayAudioAmplitude = MutableStateFlow(0f)
    /** 20 ms speech-band (200 Hz - 4 kHz) dB level read directly at 60 fps without extra Compose recompositions. */
    val overlaySpeechBandDb = MutableStateFlow<Float?>(null)
    /** True when landscape or tight vertical clearance above IME requires compact Original layout. */
    val overlayCompactLandscape = MutableStateFlow(false)
    /**
     * The user put the keyboard away with the button in Pixel Glow. It comes back with the same button,
     * and always when the talk ends.
     */
    val overlayKeyboardAway = MutableStateFlow(false)
    private var glide: SteadyMove? = null
    private var boxFade: SteadyMove? = null
    private var glideToX = 0
    private var glideToY = 0
    private var isDraggingExpandedOverlay: Boolean = false
    private var userDraggedInCurrentSession: Boolean = false

    private val shrinkRunnable = Runnable { applyShrink() }
    private val postRotationSettleRunnable = Runnable {
        if (overlayExpanded.value && !isDraggingExpandedOverlay) {
            repositionExpandedOverlay("post_rotation_settle")
        }
    }
    private val postRotationSettleLateRunnable = Runnable {
        if (overlayExpanded.value && !isDraggingExpandedOverlay) {
            repositionExpandedOverlay("post_rotation_settle_late")
        }
    }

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

    fun shouldBeVisible(): Boolean = RingRules.shouldShow(
        busy = isRingBusy(),
        keyboard = FloatingBubbleManager.isKeyboardVisible.value,
        alwaysOn = FloatingBubbleManager.isAlwaysOnScreen.value,
        needsRepair = A11yWatchdog.repairKind.value != A11yRepairKind.NONE,
        sideways = FloatingBubbleManager.isSideways.value,
        hideSideways = FloatingBubbleManager.hideInLandscape.value,
        internetOff = FloatingBubbleManager.isInternetOff.value,
        hideWhenOff = FloatingBubbleManager.hideWhenOffline.value,
        isHere = isRingHere()
    )

    /** Talking, writing the text, or a module is open. Then no rule may take the ring away. */
    private fun isRingBusy(): Boolean = overlayRecording.value ||
        overlayExpanded.value ||
        overlayPendingFinalizing.value ||
        isTelescopeOverlayActive()

    private fun isRingHere(): Boolean = overlayView?.visibility == View.VISIBLE && !isConcealing

    /** The ring that says "fix me" follows "Hide in landscape" too, so it never lands on a game. */
    fun repairWantsRing(): Boolean =
        A11yWatchdog.repairKind.value != A11yRepairKind.NONE && FloatingBubbleManager.mayRestOnScreen()

    /** The internet is off and the ring is not here yet: it has to wait. Asks Android one more time to be sure. */
    private fun mustWaitForInternet(): Boolean {
        val mayCome = RingRules.mayCome(
            internetOff = FloatingBubbleManager.isInternetOff.value,
            hideWhenOff = FloatingBubbleManager.hideWhenOffline.value,
            isHere = isRingHere(),
            busy = isRingBusy()
        )
        if (mayCome || !FloatingBubbleManager.isInternetReallyOff()) return false
        BubbleHealthLog.cancelShowOpportunity(context, BubbleHealthLog.HIDE_INTERNET_OFF)
        return true
    }

    /**
     * The phone was turned, the internet came back, or a switch was changed. Brings the ring, or takes it away.
     * During a talk or while a module is open nothing happens: when it ends, [updateOverlayVisibility] looks again.
     */
    fun onRingRulesChanged() {
        fun apply() {
            val root = overlayView ?: return
            if (isRingBusy()) return
            if (shouldBeVisible()) {
                if (isRingHere()) return
                if (!root.isAttachedToWindow) attachWithRetry("ring_rules")
                prepareCollapsedAwakeLayout(commitLayout = false)
                revealBubble(root)
                resetInactivityTimer(keepShrunk = false)
            } else if (isRingHere()) {
                mainHandler.removeCallbacks(shrinkRunnable)
                dragSnapHandler.cancel()
                wasHalfTuckedAtTouchDown = false
                concealBubble(
                    root,
                    if (FloatingBubbleManager.mayRestOnScreen()) BubbleHealthLog.HIDE_NO_IME_AFTER_SETTLE
                    else BubbleHealthLog.HIDE_IN_LANDSCAPE
                )
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) apply() else mainHandler.post { apply() }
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
            onCanUndoChanged = { canUndo -> if (canUndo) offerPicksUndo() else hidePicksUndo() }
        )

        telescopeActionOverlay = TelescopeActionOverlay(
            context = context,
            onInsertText = { text -> flyIntoField(text) },
            onEnterMultiSelect = { enterTelescopeMultiSelectMode() },
            onUnhandledResultDismissed = { snapshot -> handleTelescopeUnhandledDismiss(snapshot) },
            many = telescopeMultiSelectOverlay,
            onBoxMoved = { top ->
                if (activeUndoPillKind == TelescopeReplaceUndoManager.UndoKind.PICKS) {
                    telescopeUndoPillOverlay?.moveWithBox(top)
                }
            },
            onKeyboardMoved = { onKeyboardMovedTheChat() },
            onDismissed = {
                isEnteringMultiSelect = false
                disarmMultiSelectScrollAutoWake()
                telescopeMultiSelectOverlay?.dismiss()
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

        val density = context.resources.displayMetrics.density
        val (screenWidth, screenHeight) = resolveScreenSizePx()
        lastDisplaySizePx = screenWidth to screenHeight
        FloatingBubbleManager.setSideways(screenWidth > screenHeight)
        val windowSize = (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * density).toInt()

        val initialY = dragSnapHandler.resolveYForWindow(
            windowHeightPx = windowSize,
            isExpanded = false
        )
        val initialX = CollapsedBubbleBoundsMath.restingX(
            screenWidthPx = screenWidth,
            windowSizePx = windowSize,
            density = density,
            snappedToRight = dragSnapHandler.isSnappedToRight
        )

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
            standStill()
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
                    closePills()
                    // The picking layer goes under the box now, so "Many" never has to open the box again.
                    telescopeMultiSelectOverlay?.prepare()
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
                            onRingRulesChanged()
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
        // A new view counts as visible. It is not "here" yet, so the rules below decide.
        rootContainer.visibility = View.GONE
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
                if (overlayExpanded.value && !isDraggingExpandedOverlay) {
                    repositionExpandedOverlay("ime_top_changed")
                }
            }
        }
        scope.launch {
            FloatingBubbleManager.imeWindowState.collect {
                if (overlayExpanded.value && !isDraggingExpandedOverlay) {
                    repositionExpandedOverlay("ime_window_state_changed")
                }
            }
        }
        scope.launch {
            FloatingBubbleManager.focusedFieldBounds.collect {
                if (overlayExpanded.value &&
                    !isDraggingExpandedOverlay &&
                    FloatingBubbleManager.bubbleChrome.value == BubbleChromeStyle.COMPACT
                ) {
                    repositionExpandedOverlay("focused_field_bounds_changed")
                }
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
                if (repairWantsRing()) {
                    val root = overlayView ?: return@collect
                    if (!root.isAttachedToWindow) {
                        attachWithRetry("a11y_repair")
                    }
                    if (!overlayExpanded.value && (root.visibility != View.VISIBLE || isConcealing)) {
                        prepareCollapsedAwakeLayout(commitLayout = false)
                    }
                    revealBubble(root)
                } else if (wasRepairing && kind == A11yRepairKind.NONE &&
                    !FloatingBubbleManager.isKeyboardVisible.value &&
                    !FloatingBubbleManager.restsOnScreen() &&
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
        val density = context.resources.displayMetrics.density
        val (screenWidth, screenHeight) = resolveScreenSizePx()
        val windowSize = if (lp.width > 0) lp.width else (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * density).toInt()
        val placement = TelescopeMagnifierGeometry.computePlacement(
            rawFingerX = rawX,
            rawFingerY = rawY,
            windowSizePx = windowSize,
            density = density,
            screenWidth = screenWidth,
            screenHeight = screenHeight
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

    /** The answer flies into the text field. Without a field it goes in at once. */
    private fun flyIntoField(text: String) {
        val from = telescopeActionOverlay?.insertedFromPx
        val to = FreeScreen(context).fieldTopPx()
        if (from == null || to == null) {
            onTelescopeInsertTextCallback(text)
            return
        }
        answerFlight.fly(text, from, to)
        mainHandler.postDelayed({ onTelescopeInsertTextCallback(text) }, AnswerFlight.LANDS_MS)
    }

    /** "Many" was tapped. */
    private fun enterTelescopeMultiSelectMode() {
        val picking = telescopeMultiSelectOverlay ?: return
        val box = telescopeActionOverlay ?: return
        if (!box.isShowing || picking.isShowing || isEnteringMultiSelect) return
        val fallbackNodes = lastTelescopeSnapshotNodes
        telescopeHighlightOverlay.hideAndDetach()
        currentHighlightedNode = null
        activeHighlightBounds = null
        picking.begin()
        box.enterMany(keyboardLeaves = FloatingBubbleManager.imeWindowState.value.isVisible)
        readScreenForPicking(fallbackNodes, again = false)
    }

    /**
     * Closes the keyboard when it is open, waits until the chat stands still, and then shows every message
     * that can be picked.
     */
    private fun readScreenForPicking(fallbackNodes: List<ScreenTextNode>, again: Boolean) {
        val picking = telescopeMultiSelectOverlay ?: return
        val box = telescopeActionOverlay ?: return
        fun showThem(nodes: List<ScreenTextNode>, keyboardStays: Boolean) {
            isEnteringMultiSelect = false
            if (!box.isShowing || !picking.isShowing) return
            picking.showMessages(nodes, again)
            box.onSpaceChanged(keyboardStays)
        }
        val scope = overlayScope
        if (scope == null) {
            showThem(fallbackNodes, keyboardStays = true)
            return
        }
        isEnteringMultiSelect = true
        keyboardIsOursUntilMs = SystemClock.elapsedRealtime() + KEYBOARD_IS_OURS_MS
        scope.launch(Dispatchers.Default) {
            val a11y = RapchaAccessibilityService.instance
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
            val keyboardStays = a11y?.hasVisibleImeWindow() != false
            mainHandler.post { showThem(liveNodes.ifEmpty { fallbackNodes }, keyboardStays) }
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
        val picking = telescopeMultiSelectOverlay ?: return
        if (!picking.isShowing) return
        val scope = overlayScope ?: return
        scope.launch(Dispatchers.Default) {
            val freshNodes = RapchaAccessibilityService.instance?.captureVisibleTextNodes().orEmpty()
            mainHandler.post {
                if (!picking.isShowing) return@post
                picking.showMessages(freshNodes, again = true)
                telescopeActionOverlay?.onSpaceChanged()
            }
        }
    }

    /** The keyboard came or went while the box was open, so the messages stand somewhere else now. */
    private fun onKeyboardMovedTheChat() {
        if (SystemClock.elapsedRealtime() >= keyboardIsOursUntilMs) lookAgainSoon()
    }

    /** Looks at the screen again as soon as everything stands still. */
    private fun lookAgainSoon() {
        mainHandler.removeCallbacks(lookAgainRunnable)
        mainHandler.postDelayed(lookAgainRunnable, LOOK_AGAIN_MS)
    }

    /** The messages moved while the box was open: the box and the light go to the same message again. */
    private fun findMessageAgain() {
        val box = telescopeActionOverlay ?: return
        val scope = overlayScope ?: return
        if (!box.isShowing) return
        scope.launch(Dispatchers.Default) {
            val nodes = RapchaAccessibilityService.instance?.captureVisibleTextNodes().orEmpty()
            mainHandler.post {
                if (!box.isShowing || telescopeMultiSelectOverlay?.isShowing == true) return@post
                val message = nodes.firstOrNull { it.text == box.messageText }
                currentHighlightedNode = message
                activeHighlightBounds = message?.let { Rect(it.bounds) }
                if (message != null) telescopeHighlightOverlay.showHighlight(message.bounds)
                box.messageMoved(message?.bounds)
            }
        }
    }

    /** A picked message was taken away in the list: Undo sits just above the box. */
    private fun offerPicksUndo() {
        val open = telescopeUndoPillOverlay
        if (activeUndoPillKind == TelescopeReplaceUndoManager.UndoKind.PICKS && open?.isShowing == true) {
            open.stay()
            return
        }
        val top = telescopeActionOverlay?.boxTopPx ?: return
        open?.dismiss()
        activeUndoPillKind = TelescopeReplaceUndoManager.UndoKind.PICKS
        val pill = TelescopeUndoPillOverlay(
            context = context,
            onUndoClicked = { telescopeMultiSelectOverlay?.undoTakeAway() },
            onDismissedWithoutUndo = {
                activeUndoPillKind = null
                telescopeMultiSelectOverlay?.forgetTakenAway()
            }
        )
        telescopeUndoPillOverlay = pill
        pill.show(
            TelescopeReplaceUndoManager.UndoSnapshot(
                id = "picks",
                originalText = "",
                injectedText = "",
                targetPackage = "",
                createdAtMs = System.currentTimeMillis(),
                kind = TelescopeReplaceUndoManager.UndoKind.PICKS
            ),
            boxTopPx = top
        )
    }

    private fun hidePicksUndo() {
        if (activeUndoPillKind != TelescopeReplaceUndoManager.UndoKind.PICKS) return
        activeUndoPillKind = null
        telescopeUndoPillOverlay?.dismiss(animate = true)
        telescopeUndoPillOverlay = null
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
        telescopeMultiSelectOverlay?.dismiss()
        telescopeActionOverlay?.dismiss(notifyCaller = false)
        telescopeHighlightOverlay.hideAndDetach()
    }

    /** A new box opens: Undo, Redo or Restore from before goes away. */
    private fun closePills() {
        pendingTelescopeRestore = null
        activeUndoPillKind = null
        telescopeUndoPillOverlay?.dismiss(animate = true)
        telescopeUndoPillOverlay = null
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
        if (ageMs > TelescopeReplaceUndoManager.MAX_UNDO_AGE_MS) return

        telescopeMultiSelectOverlay?.prepare()
        if (pending.snapshot.isMany) {
            // The same picks with the same numbers. A quick scan line shows that picking goes on.
            telescopeActionOverlay?.restore(pending.snapshot)
            telescopeMultiSelectOverlay?.begin(pending.snapshot.picks)
            readScreenForPicking(emptyList(), again = true)
            return
        }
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
                    !repairWantsRing()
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
        return overlayExpanded.value && !overlayPendingFinalizing.value
    }

    /**
     * Handles 1:1 full-screen drags for ALL expanded voice containers (Mini, Pixel Glow, and
     * Original) using screen-absolute `MotionEvent.rawX`/`rawY` (zero window-origin coordinate
     * jitter). Keeps taps on Cancel/Complete crisp, tracks raw flick velocity, and springs smoothly
     * to the nearest horizontal edge (left or right) on release like Wispr Flow and Pixel Voice Bar.
     */
    private inner class ExpandedOverlayDragFrameLayout(ctx: Context) : FrameLayout(ctx) {
        private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
        private var trackingTouch = false
        private var downRawX = 0f
        private var downRawY = 0f
        private var startLpX = 0
        private var startLpY = 0
        private var activeBounds: PixelGlowPositionMath.FloatBounds? = null

        private val velocityCapacity = 6
        private val sampleRawX = FloatArray(velocityCapacity)
        private val sampleRawY = FloatArray(velocityCapacity)
        private val sampleTimeMs = LongArray(velocityCapacity)
        private var sampleWriteIdx = 0
        private var sampleCount = 0

        private fun resetVelocitySamples() {
            sampleWriteIdx = 0
            sampleCount = 0
        }

        private fun recordVelocitySample(ev: MotionEvent) {
            sampleRawX[sampleWriteIdx] = ev.rawX
            sampleRawY[sampleWriteIdx] = ev.rawY
            sampleTimeMs[sampleWriteIdx] = ev.eventTime
            sampleWriteIdx = (sampleWriteIdx + 1) % velocityCapacity
            if (sampleCount < velocityCapacity) sampleCount++
        }

        private fun computeReleaseVelocityPxPerSec(): Pair<Float, Float> {
            if (sampleCount < 2) return 0f to 0f
            val newestIdx = (sampleWriteIdx - 1 + velocityCapacity) % velocityCapacity
            val newestX = sampleRawX[newestIdx]
            val newestY = sampleRawY[newestIdx]
            val newestT = sampleTimeMs[newestIdx]

            var refIdx = -1
            for (offset in 1 until sampleCount) {
                val idx = (newestIdx - offset + velocityCapacity) % velocityCapacity
                val dt = newestT - sampleTimeMs[idx]
                if (dt in 10L..120L) {
                    refIdx = idx
                } else if (dt > 120L) {
                    break
                }
            }
            if (refIdx < 0) return 0f to 0f
            val dtSec = (newestT - sampleTimeMs[refIdx]).toFloat() / 1000f
            if (dtSec <= 0.005f) return 0f to 0f
            val vx = ((newestX - sampleRawX[refIdx]) / dtSec).coerceIn(-4500f, 4500f)
            val vy = ((newestY - sampleRawY[refIdx]) / dtSec).coerceIn(-4500f, 4500f)
            return vx to vy
        }

        private fun computeActiveDragBounds(lp: WindowManager.LayoutParams): PixelGlowPositionMath.FloatBounds {
            return when (FloatingBubbleManager.bubbleChrome.value) {
                BubbleChromeStyle.PIXEL_GLOW -> computePixelGlowFloatBounds()
                BubbleChromeStyle.COMPACT -> computeCompactDragBounds(lp)
                BubbleChromeStyle.ORIGINAL -> computeOriginalDragBounds(lp)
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
            resetVelocitySamples()
            recordVelocitySample(ev)
        }

        private fun startActiveDrag(ev: MotionEvent, lp: WindowManager.LayoutParams) {
            stopGlide()
            isDraggingExpandedOverlay = true
            dragSnapHandler.cancel()
            if (lp.x != startLpX || lp.y != startLpY) {
                startLpX = lp.x
                startLpY = lp.y
                downRawX = ev.rawX
                downRawY = ev.rawY
            }
            resetInactivityTimer(keepShrunk = true)
            recordVelocitySample(ev)
            applyRawExpandedDrag(lp, ev.rawX - downRawX, ev.rawY - downRawY)
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (!isRawDraggableExpandedChrome()) {
                trackingTouch = false
                isDraggingExpandedOverlay = false
                resetVelocitySamples()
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
                    } else {
                        recordVelocitySample(ev)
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
                    resetVelocitySamples()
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
                resetVelocitySamples()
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
                            resetVelocitySamples()
                        }
                        return true
                    }
                    if (!trackingTouch) {
                        beginTouchTracking(event, lp)
                    }
                    recordVelocitySample(event)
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
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        recordVelocitySample(event)
                    }
                    if (isDraggingExpandedOverlay) {
                        finishExpandedDrag(lp)
                    } else {
                        trackingTouch = false
                        activeBounds = null
                        resetVelocitySamples()
                    }
                    return true
                }
            }
            return true
        }

        private fun applyRawExpandedDrag(lp: WindowManager.LayoutParams, dx: Float, dy: Float) {
            val bounds = activeBounds ?: computeActiveDragBounds(lp).also { activeBounds = it }
            val nextX = if (lp.width == WindowManager.LayoutParams.MATCH_PARENT) {
                0
            } else {
                (startLpX + dx.toInt()).coerceIn(bounds.minX, bounds.maxX)
            }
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
            userDraggedInCurrentSession = true
            val (vx, vy) = computeReleaseVelocityPxPerSec()
            resetVelocitySamples()
            activeBounds = null

            val density = context.resources.displayMetrics.density
            val (screenW, screenH) = resolveScreenSizePx()
            val (topInset, bottomInset) = resolveSafeVerticalInsetsPx()
            val chrome = FloatingBubbleManager.bubbleChrome.value

            val (winW, winH, hMargin) = when (chrome) {
                BubbleChromeStyle.PIXEL_GLOW -> Triple(
                    if (lp.width > 0) lp.width else computePixelGlowConstantWidthPx(screenW),
                    if (lp.height > 0) lp.height else (BubbleChromeGeometry.PIXEL_GLOW_WINDOW_HEIGHT_DP * density).toInt(),
                    (BubbleChromeGeometry.PIXEL_GLOW_DOCK_PADDING_H_DP * density).toInt()
                )
                BubbleChromeStyle.COMPACT -> Triple(
                    if (lp.width > 0) lp.width else (BubbleChromeGeometry.RECORDING_WINDOW_WIDTH_DP * density).toInt(),
                    if (lp.height > 0) lp.height else (BubbleChromeGeometry.RECORDING_WINDOW_HEIGHT_DP * density).toInt(),
                    ((BubbleChromeGeometry.EDGE_MARGIN_DP - BubbleChromeGeometry.WINDOW_PADDING_DP).coerceAtLeast(0) * density).toInt()
                )
                BubbleChromeStyle.ORIGINAL -> {
                    val estH = if (overlayCompactLandscape.value) {
                        (BubbleChromeGeometry.ORIGINAL_COMPACT_HEIGHT_DP * density).toInt()
                    } else {
                        (BubbleChromeGeometry.ORIGINAL_EST_HEIGHT_DP * density).toInt()
                    }
                    val actualH = overlayView?.height?.takeIf { it > 0 } ?: estH
                    val isMatchParent = lp.width == WindowManager.LayoutParams.MATCH_PARENT
                    Triple(
                        if (isMatchParent) screenW else lp.width.coerceAtLeast(1),
                        actualH,
                        if (isMatchParent) 0 else (BubbleChromeGeometry.PIXEL_GLOW_DOCK_PADDING_H_DP * density).toInt()
                    )
                }
            }

            val snap = ExpandedOverlayLayoutMath.resolveReleaseSnapTarget(
                currentX = lp.x,
                currentY = lp.y,
                windowWidthPx = winW,
                windowHeightPx = winH,
                screenWidthPx = screenW,
                screenHeightPx = screenH,
                horizontalMarginPx = hMargin,
                topInsetPx = topInset,
                bottomInsetPx = bottomInset,
                velocityXPxPerSec = vx,
                velocityYPxPerSec = vy
            )
            val snapBounds = PixelGlowPositionMath.computeFloatBounds(
                screenWidthPx = screenW,
                screenHeightPx = screenH,
                floatWidthPx = winW,
                windowHeightPx = winH,
                horizontalMarginPx = hMargin,
                topInsetPx = topInset,
                bottomInsetPx = bottomInset
            )
            when (chrome) {
                BubbleChromeStyle.PIXEL_GLOW -> dragSnapHandler.savePixelGlowFloatPosition(snap.x, snap.y, snapBounds)
                BubbleChromeStyle.COMPACT -> dragSnapHandler.saveCompactPosition(snap.x, snap.y, snapBounds)
                BubbleChromeStyle.ORIGINAL -> dragSnapHandler.saveOriginalPosition(snap.x, snap.y, snapBounds)
            }

            val targetX = if (lp.width == WindowManager.LayoutParams.MATCH_PARENT) 0 else snap.x
            dragSnapHandler.animateExpandedSpringSnap(
                lp = lp,
                windowManager = windowManager,
                overlayView = overlayView,
                targetX = targetX,
                targetY = snap.y,
                onComplete = {
                    resetInactivityTimer(keepShrunk = true)
                }
            )
        }
    }

    private fun resolveScreenSizePx(): Pair<Int, Int> {
        return OverlayDisplayMetrics.screenSizePx(context, windowManager)
    }

    /**
     * Re-computes width, height, and position for the active expanded overlay style from live
     * display metrics, IME bounds, and focused-field bounds without ever cancelling or resetting
     * an active dictation session.
     */
    private fun applyExpandedLayoutParams(lp: WindowManager.LayoutParams, reason: String): Boolean {
        val density = context.resources.displayMetrics.density
        val (screenW, screenH) = resolveScreenSizePx()
        if (screenW <= 0 || screenH <= 0) return false
        val (topInset, bottomInset) = resolveSafeVerticalInsetsPx()

        val imeState = FloatingBubbleManager.imeWindowState.value
        val fullImeMinHeightPx = (BubbleChromeGeometry.PIXEL_GLOW_FULL_IME_MIN_HEIGHT_DP * density).toInt()
        val keyboardAway = overlayKeyboardAway.value
        val validImeTop = if (keyboardAway) {
            0
        } else {
            ExpandedOverlayLayoutMath.resolveValidImeTopPx(
                imeWindowState = imeState,
                imeTopPx = FloatingBubbleManager.imeTopPx.value,
                lastKnownKeyboardTopPx = FloatingBubbleManager.lastKnownKeyboardTopPx,
                isKeyboardVisible = FloatingBubbleManager.isKeyboardVisible.value,
                screenWidthPx = screenW,
                screenHeightPx = screenH,
                topInsetPx = topInset,
                minFullImeHeightPx = fullImeMinHeightPx
            )
        }

        val activeChrome = FloatingBubbleManager.bubbleChrome.value
        val placement = when (activeChrome) {
            BubbleChromeStyle.PIXEL_GLOW -> {
                val horizontalMarginPx = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_PADDING_H_DP * density).toInt()
                val maxPillWidthPx = (BubbleChromeGeometry.PIXEL_GLOW_MAX_WIDTH_DP * density).toInt()
                val windowHeightPx = (BubbleChromeGeometry.PIXEL_GLOW_WINDOW_HEIGHT_DP * density).toInt()
                val gapAboveImePx = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_GAP_ABOVE_IME_DP * density).toInt()
                ExpandedOverlayLayoutMath.resolvePixelGlow(
                    screenWidthPx = screenW,
                    screenHeightPx = screenH,
                    topInsetPx = topInset,
                    bottomInsetPx = bottomInset,
                    horizontalMarginPx = horizontalMarginPx,
                    maxPillWidthPx = maxPillWidthPx,
                    windowHeightPx = windowHeightPx,
                    gapAboveImePx = gapAboveImePx,
                    imeTopPx = validImeTop,
                    startAboveKeyboard = FloatingBubbleManager.isPixelGlowStartAboveKeyboardSync(context),
                    userDraggedInSession = userDraggedInCurrentSession,
                    hasSavedCustomFloatPos = dragSnapHandler.hasPixelGlowCustomFloatPos,
                    savedFloatXRatio = dragSnapHandler.pixelGlowFloatXRatio,
                    savedFloatYRatio = dragSnapHandler.pixelGlowFloatYRatio,
                    keyboardAway = keyboardAway
                )
            }
            BubbleChromeStyle.COMPACT -> {
                val defaultWidthPx = (BubbleChromeGeometry.RECORDING_WINDOW_WIDTH_DP * density).toInt()
                val defaultHeightPx = (BubbleChromeGeometry.RECORDING_WINDOW_HEIGHT_DP * density).toInt()
                val edgeMarginPx = (BubbleChromeGeometry.EDGE_MARGIN_DP * density).toInt()
                val windowPaddingPx = (BubbleChromeGeometry.WINDOW_PADDING_DP * density).toInt()
                val gapAboveImePx = (BubbleChromeGeometry.COMPACT_GAP_ABOVE_IME_DP * density).toInt()
                val gapAroundActionPx = (BubbleChromeGeometry.COMPACT_GAP_AROUND_ACTION_DP * density).toInt()
                val focusedRect = FloatingBubbleManager.focusedFieldBounds.value?.let {
                    ScreenRectPx(it.left, it.top, it.right, it.bottom)
                }
                ExpandedOverlayLayoutMath.resolveCompact(
                    screenWidthPx = screenW,
                    screenHeightPx = screenH,
                    topInsetPx = topInset,
                    bottomInsetPx = bottomInset,
                    defaultWidthPx = defaultWidthPx,
                    defaultHeightPx = defaultHeightPx,
                    edgeMarginPx = edgeMarginPx,
                    windowPaddingPx = windowPaddingPx,
                    gapAboveImePx = gapAboveImePx,
                    gapAroundActionPx = gapAroundActionPx,
                    snappedToRight = dragSnapHandler.isSnappedToRight,
                    imeTopPx = validImeTop,
                    focusedFieldBounds = focusedRect,
                    userDraggedInSession = userDraggedInCurrentSession,
                    hasSavedCustomPos = dragSnapHandler.hasCompactCustomPos,
                    savedXRatio = dragSnapHandler.compactXRatio,
                    savedYRatio = dragSnapHandler.compactYRatio
                )
            }
            BubbleChromeStyle.ORIGINAL -> {
                val maxLandscapeWidthPx = (BubbleChromeGeometry.ORIGINAL_MAX_WIDTH_DP * density).toInt()
                // Always use deterministic height estimates (never feed a prior squished view height back!)
                val normalHeightPx = (BubbleChromeGeometry.ORIGINAL_EST_HEIGHT_DP * density).toInt()
                val compactHeightPx = (BubbleChromeGeometry.ORIGINAL_COMPACT_HEIGHT_DP * density).toInt()
                val gapAboveImePx = (BubbleChromeGeometry.ORIGINAL_GAP_ABOVE_IME_DP * density).toInt()
                val horizontalEdgeMarginPx = (BubbleChromeGeometry.PIXEL_GLOW_DOCK_PADDING_H_DP * density).toInt()
                ExpandedOverlayLayoutMath.resolveOriginal(
                    screenWidthPx = screenW,
                    screenHeightPx = screenH,
                    topInsetPx = topInset,
                    bottomInsetPx = bottomInset,
                    maxLandscapeWidthPx = maxLandscapeWidthPx,
                    normalHeightPx = normalHeightPx,
                    compactHeightPx = compactHeightPx,
                    gapAboveImePx = gapAboveImePx,
                    imeTopPx = validImeTop,
                    userDraggedInSession = userDraggedInCurrentSession,
                    hasSavedCustomPos = dragSnapHandler.hasOriginalCustomPos,
                    savedYRatio = dragSnapHandler.originalYRatio,
                    savedXRatio = dragSnapHandler.originalXRatio,
                    horizontalEdgeMarginPx = horizontalEdgeMarginPx
                )
            }
        }

        if (overlayCompactLandscape.value != placement.compactLandscape) {
            overlayCompactLandscape.value = placement.compactLandscape
        }

        val targetWidth = if (placement.useMatchParentWidth) {
            WindowManager.LayoutParams.MATCH_PARENT
        } else {
            placement.width
        }
        val targetHeight = if (placement.useWrapContentHeight) {
            WindowManager.LayoutParams.WRAP_CONTENT
        } else {
            placement.height
        }
        val targetGravity = Gravity.TOP or Gravity.START
        val changed = lp.width != targetWidth ||
            lp.height != targetHeight ||
            lp.x != placement.x ||
            lp.y != placement.y ||
            lp.gravity != targetGravity

        lp.gravity = targetGravity
        lp.width = targetWidth
        lp.height = targetHeight
        lp.x = placement.x
        lp.y = placement.y

        if (changed) {
            Log.d(
                TAG,
                "Expanded layout ($reason, chrome=$activeChrome, screen=${screenW}x${screenH}, imeTop=$validImeTop): " +
                    "x=${lp.x} y=${lp.y} w=${lp.width} h=${lp.height} compact=${placement.compactLandscape}"
            )
        }
        return changed
    }

    private fun repositionExpandedOverlay(reason: String) {
        if (!overlayExpanded.value || isDraggingExpandedOverlay) return
        val lp = layoutParams ?: return
        val view = overlayView ?: return
        if (glide?.isRunning == true) {
            // It is on its way already. Only the goal may have changed a little.
            val goal = WindowManager.LayoutParams().apply { copyFrom(lp) }
            applyExpandedLayoutParams(goal, reason)
            lp.width = goal.width
            lp.height = goal.height
            glideToX = goal.x
            glideToY = goal.y
            return
        }
        val changed = applyExpandedLayoutParams(lp, reason)
        if (view.visibility != View.VISIBLE) {
            setViewVisibilityImmediate(view, true, null)
        }
        if (changed && view.isAttachedToWindow) {
            dragSnapHandler.cancel()
            try {
                windowManager?.updateViewLayout(view, lp)
            } catch (e: Exception) {
                Log.w(TAG, "Error repositioning expanded overlay ($reason)", e)
            }
        }
    }

    /** The keyboard button of Pixel Glow. */
    private fun onKeyboardButton() {
        val away = !overlayKeyboardAway.value
        mainHandler.removeCallbacks(keyboardDidNotCome)
        if (RapchaAccessibilityService.instance?.setKeyboardAway(away) != true && away) return
        overlayKeyboardAway.value = away
        glideExpandedOverlay(if (away) "keyboard_put_away" else "keyboard_brought_back")
        if (!away) mainHandler.postDelayed(keyboardDidNotCome, KEYBOARD_MUST_BE_HERE_MS)
    }

    /** Some apps do not give the keyboard back. Then the button stays, so the user can tap it again. */
    private val keyboardDidNotCome = Runnable {
        if (overlayExpanded.value && overlayRecording.value && !overlayKeyboardAway.value &&
            RapchaAccessibilityService.instance?.isImeVisibleNow() == false
        ) {
            overlayKeyboardAway.value = true
            glideExpandedOverlay("keyboard_did_not_come")
        }
    }

    /** The talk is over: a keyboard that was put away comes back. */
    fun bringKeyboardBack() {
        if (!overlayKeyboardAway.value) return
        RapchaAccessibilityService.instance?.setKeyboardAway(false)
        overlayKeyboardAway.value = false
        glideExpandedOverlay("keyboard_brought_back")
    }

    /** Moves the talking box smoothly to its new place. */
    private fun glideExpandedOverlay(reason: String) {
        if (!overlayExpanded.value || isDraggingExpandedOverlay) return
        val lp = layoutParams ?: return
        val view = overlayView ?: return
        stopGlide()
        dragSnapHandler.cancel()
        val fromX = lp.x
        val fromY = lp.y
        val goal = WindowManager.LayoutParams().apply { copyFrom(lp) }
        applyExpandedLayoutParams(goal, reason)
        lp.width = goal.width
        lp.height = goal.height
        glideToX = goal.x
        glideToY = goal.y
        glide = SteadyMove(KEYBOARD_GLIDE_MS, PathInterpolator(0.2f, 0f, 0f, 1f)) { t ->
            lp.x = fromX + ((glideToX - fromX) * t).roundToInt()
            lp.y = fromY + ((glideToY - fromY) * t).roundToInt()
            if (view.isAttachedToWindow) {
                try {
                    windowManager?.updateViewLayout(view, lp)
                } catch (e: Exception) {
                    Log.w(TAG, "Error gliding expanded overlay ($reason)", e)
                }
            }
        }.start()
    }

    private fun stopGlide() {
        glide?.cancel()
        glide = null
    }

    /**
     * Re-computes dimensions and position for the floating bubble, expanded Pixel Glow / Compact /
     * Original pill, and Telescope workspace whenever display dimensions change (fold/unfold,
     * rotation, or multi-window resize) so no overlay window ever ends up off-screen, stretched,
     * or covering the keyboard. Never stops or resets an active dictation session.
     */
    fun onDisplayBoundsChanged(reason: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { onDisplayBoundsChanged(reason) }
            return
        }
        val currentSize = resolveScreenSizePx()
        val (screenW, screenH) = currentSize
        if (screenW <= 0 || screenH <= 0) return
        val previousSize = lastDisplaySizePx
        lastDisplaySizePx = currentSize

        val sizeChanged = previousSize != null && previousSize != currentSize
        if (sizeChanged) {
            FloatingBubbleManager.onDisplayBoundsChanged(screenW, screenH)
            com.princeniithompson.rapcha.service.RapchaAccessibilityService.instance?.requestEvaluation()
        }

        dragSnapHandler.cancel()

        val sideways = screenW > screenH
        val turned = FloatingBubbleManager.setSideways(sideways)
        val heightFromBefore = if (turned) uprightHeight.turned(sideways, dragSnapHandler.savedY) else null
        if (heightFromBefore != null && heightFromBefore != dragSnapHandler.savedY) {
            dragSnapHandler.savePreferences(dragSnapHandler.isSnappedToRight, heightFromBefore, null)
        }

        val lp = layoutParams
        val view = overlayView
        if (lp != null && view != null && !isTelescopeDragging) {
            val density = context.resources.displayMetrics.density
            if (!overlayExpanded.value) {
                val windowSize = (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * density).toInt()
                val (nextX, nextY) = CollapsedBubbleBoundsMath.clampForDisplayChange(
                    currentY = heightFromBefore ?: lp.y,
                    windowSizePx = windowSize,
                    screenWidthPx = screenW,
                    screenHeightPx = screenH,
                    density = density,
                    snappedToRight = dragSnapHandler.isSnappedToRight,
                    halfTucked = overlayHalfTucked
                )
                if (nextY != dragSnapHandler.savedY) {
                    dragSnapHandler.savePreferences(dragSnapHandler.isSnappedToRight, nextY, null)
                }
                val changed = lp.width != windowSize || lp.height != windowSize || lp.x != nextX || lp.y != nextY
                if (changed) {
                    lp.width = windowSize
                    lp.height = windowSize
                    lp.x = nextX
                    lp.y = nextY
                    if (view.isAttachedToWindow) {
                        try {
                            windowManager?.updateViewLayout(view, lp)
                        } catch (e: Exception) {
                            Log.w(TAG, "Error re-clamping collapsed overlay after $reason ($previousSize -> $currentSize)", e)
                        }
                    }
                }
            } else {
                repositionExpandedOverlay("display_bounds:$reason")
                // Android 17 WindowMetrics & IME re-layout settle 1-3 frames after rotation.
                mainHandler.removeCallbacks(postRotationSettleRunnable)
                mainHandler.removeCallbacks(postRotationSettleLateRunnable)
                mainHandler.postDelayed(postRotationSettleRunnable, 120L)
                mainHandler.postDelayed(postRotationSettleLateRunnable, 350L)
            }
        }

        if (sizeChanged && telescopeActionOverlay?.isShowing == true) {
            // The messages and the text field stand somewhere else now. Look again when they are still.
            RapchaAccessibilityService.instance?.forgetTextField()
            telescopeHighlightOverlay.hideAndDetach()
            lookAgainSoon()
        }
        telescopeActionOverlay?.reclampForDisplayChange()
        if (turned) onRingRulesChanged()
    }

    private fun resolveSafeVerticalInsetsPx(): Pair<Int, Int> {
        val density = context.resources.displayMetrics.density
        val (screenW, screenH) = resolveScreenSizePx()
        val isLandscape = screenW > screenH
        val minTopPx = if (isLandscape) (8 * density).toInt() else (36 * density).toInt()
        val minBottomPx = (16 * density).toInt()
        val extraPadPx = if (isLandscape) (4 * density).toInt() else (8 * density).toInt()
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
        val statusPx = if (!isLandscape && statusResId > 0) {
            context.resources.getDimensionPixelSize(statusResId)
        } else {
            minTopPx
        }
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

    private fun computeOriginalDragBounds(lp: WindowManager.LayoutParams): PixelGlowPositionMath.FloatBounds {
        val density = context.resources.displayMetrics.density
        val (screenW, screenH) = resolveScreenSizePx()
        val (topInset, bottomInset) = resolveSafeVerticalInsetsPx()
        val isMatchParent = lp.width == WindowManager.LayoutParams.MATCH_PARENT
        val windowWidth = if (isMatchParent) screenW else lp.width.coerceAtLeast(1)
        val estHeight = if (overlayCompactLandscape.value) {
            (BubbleChromeGeometry.ORIGINAL_COMPACT_HEIGHT_DP * density).toInt()
        } else {
            (BubbleChromeGeometry.ORIGINAL_EST_HEIGHT_DP * density).toInt()
        }
        val windowHeight = overlayView?.height?.takeIf { it > 0 } ?: estHeight
        val hMargin = if (isMatchParent) 0 else (BubbleChromeGeometry.PIXEL_GLOW_DOCK_PADDING_H_DP * density).toInt()
        return PixelGlowPositionMath.computeFloatBounds(
            screenWidthPx = screenW,
            screenHeightPx = screenH,
            floatWidthPx = windowWidth,
            windowHeightPx = windowHeight,
            horizontalMarginPx = hMargin,
            topInsetPx = topInset,
            bottomInsetPx = bottomInset
        )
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
                val compactLandscape by overlayCompactLandscape.collectAsState()
                val keyboardAway by overlayKeyboardAway.collectAsState()
                val keyboard by FloatingBubbleManager.imeWindowState.collectAsState()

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
                    compactLandscape = compactLandscape,
                    keyboardAway = keyboardAway,
                    onKeyboardClick = if (keyboardAway || keyboard.isVisible) ::onKeyboardButton else null,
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
                        // All expanded voice containers (Mini, Pixel Glow, Original) are dragged
                        // natively in ExpandedOverlayDragFrameLayout with raw screen coordinates
                        // and spring edge-snap physics on release.
                        if (overlayExpanded.value) {
                            return@FloatingOverlayContent
                        }
                        dragSnapHandler.handleOverlayDrag(
                            dx = dx,
                            dy = dy,
                            isExpanded = false,
                            lp = lp,
                            windowManager = windowManager,
                            overlayView = overlayView,
                            freeVerticalDrag = true,
                            activeChrome = FloatingBubbleManager.bubbleChrome.value
                        )
                    },
                    onDragEnd = {
                        val lp = this@FloatingOverlayWindowManager.layoutParams ?: return@FloatingOverlayContent
                        if (overlayExpanded.value) {
                            resetInactivityTimer(keepShrunk = true)
                            return@FloatingOverlayContent
                        }
                        dragSnapHandler.handleOverlayDragEnd(
                            isExpanded = false,
                            lp = lp,
                            windowManager = windowManager,
                            overlayView = overlayView,
                            activeChrome = FloatingBubbleManager.bubbleChrome.value,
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
        onRingShownChanged?.invoke()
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
        if (boxFade != null) {
            // The old box was just leaving. Every talk starts with a fresh one.
            stopBoxFade()
            disposeExpandedComposeView()
        }
        overlayExpanded.value = true
        idleBubbleView?.visibility = View.GONE
        setViewVisibilityImmediate(root, true, null)
        ensureExpandedComposeViewAttached()
        setOverlayRendering(true)

        val lp = layoutParams ?: return
        stopGlide()
        isDraggingExpandedOverlay = false
        userDraggedInCurrentSession = false
        mainHandler.removeCallbacks(postRotationSettleRunnable)
        mainHandler.removeCallbacks(postRotationSettleLateRunnable)

        applyExpandedLayoutParams(lp, "expand")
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

    /** The Mini or the Words box fades out softly. Then [then] closes it for real. */
    fun fadeBoxAway(then: () -> Unit) {
        val box = expandedComposeView
        if (boxFade != null) return
        if (box == null || !overlayExpanded.value || overlayView?.visibility != View.VISIBLE) {
            then()
            return
        }
        // It closes once, whatever comes first: the end of the fade, or the time when the fade should be
        // long over. Only a new talk that started in the meantime keeps its box.
        var open = true
        var fade: SteadyMove? = null
        val close = Runnable {
            if (open) {
                open = false
                if (boxFade === fade) stopBoxFade()
                if (expandedComposeView === box || !overlayExpanded.value) then()
            }
        }
        fade = SteadyMove(BOX_FADE_MS, onEnd = { close.run() }) { box.alpha = 1f - it }
        boxFade = fade.start()
        mainHandler.postDelayed(close, BOX_FADE_MS * 4)
    }

    private fun stopBoxFade() {
        boxFade?.cancel()
        boxFade = null
    }

    fun collapsePanel() {
        val wasExpanded = overlayExpanded.value
        stopBoxFade()
        mainHandler.removeCallbacks(keyboardDidNotCome)
        overlayExpanded.value = false
        bringKeyboardBack()
        stopGlide()
        overlayCompactLandscape.value = false
        overlayFinishSignal.value = PixelGlowFinishSignal()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            overlayView?.resetPivot()
        }
        isDraggingExpandedOverlay = false
        userDraggedInCurrentSession = false
        mainHandler.removeCallbacks(postRotationSettleRunnable)
        mainHandler.removeCallbacks(postRotationSettleLateRunnable)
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
        // The ring is back in its place at once. It comes with a small pop, not from the other side.
        if (wasExpanded) idleBubbleView?.startRevealAnimation(BUBBLE_ANIM_MS)
        resetInactivityTimer()
    }

    fun showImmediately(trigger: String = "focus_or_restore") {
        fun apply() {
            val root = overlayView ?: return
            if (!FloatingBubbleManager.isKeyboardVisible.value &&
                !FloatingBubbleManager.restsOnScreen() &&
                !repairWantsRing() &&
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
            val repairActive = repairWantsRing()
            val alwaysOn = FloatingBubbleManager.restsOnScreen()
            if (isVisible || repairActive) {
                val imeTop = FloatingBubbleManager.imeTopPx.value
                dragSnapHandler.updateImeTopPx(imeTop)
                if (!root.isAttachedToWindow) {
                    attachWithRetry("keyboard_show")
                }
                if (overlayExpanded.value) {
                    // Re-anchor expanded overlays cleanly above the new keyboard height.
                    repositionExpandedOverlay("keyboard_visible")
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
                    if (overlayExpanded.value && !isDraggingExpandedOverlay) {
                        repositionExpandedOverlay("keyboard_hidden")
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
            } else {
                if (root.visibility != View.VISIBLE) {
                    setViewVisibilityImmediate(root, true, null)
                }
                if (overlayExpanded.value && !isDraggingExpandedOverlay) {
                    repositionExpandedOverlay("keyboard_hidden")
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply()
        } else {
            mainHandler.post { apply() }
        }
    }

    private fun revealBubble(root: View) {
        if (mustWaitForInternet()) return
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
            val repairActive = repairWantsRing()
            if (isKeyboardOpen ||
                FloatingBubbleManager.restsOnScreen() ||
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
        val alwaysOn = FloatingBubbleManager.restsOnScreen()
        val repairActive = repairWantsRing()
        val root = overlayView ?: return
        val wanted = isSessionActive || isKeyboardOpen || repairActive || alwaysOn
        if (wanted && !isSessionActive && mustWaitForInternet()) return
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
            // The user opened a new box in the meantime. Its place is more important.
            if (telescopeActionOverlay?.isShowing == true) return@post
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

    /** Where the bubble is right now, so the Retry box can sit next to it. */
    private fun dictationRetryAnchor(): DictationRetryPillOverlay.BubbleAnchor? {
        val lp = layoutParams ?: return null
        val fallbackSize = (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * context.resources.displayMetrics.density).toInt()
        return DictationRetryPillOverlay.BubbleAnchor(
            xPx = lp.x,
            yPx = lp.y,
            widthPx = if (lp.width > 0) lp.width else fallbackSize,
            heightPx = if (lp.height > 0) lp.height else fallbackSize,
            snappedToRight = dragSnapHandler.isSnappedToRight
        )
    }

    private fun dictationRetryBox(): DictationRetryPillOverlay =
        dictationRetryPillOverlay
            ?: DictationRetryPillOverlay(context) { dictationRetryAnchor() }.also { dictationRetryPillOverlay = it }

    /** Shows Retry for one failed talk. */
    fun showDictationRetryPill(talkId: String) {
        mainHandler.post { dictationRetryBox().showPill(talkId) }
    }

    /** Shows Paste after an automatic retry worked. */
    fun showDictationRetryReady(talkId: String) {
        mainHandler.post { dictationRetryBox().showReady(talkId) }
    }

    /** Shows every failed talk, so the user can pick one. */
    fun showDictationRetryList() {
        mainHandler.post { dictationRetryBox().showList() }
    }

    fun dismissDictationRetryPill() {
        mainHandler.post {
            FailedTalkPlayer.stop()
            dictationRetryPillOverlay?.dismiss()
        }
    }

    fun onDestroy() {
        mainHandler.removeCallbacks(lookAgainRunnable)
        answerFlight.stop()
        bringKeyboardBack()
        stopGlide()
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
        mainHandler.removeCallbacks(postRotationSettleRunnable)
        mainHandler.removeCallbacks(postRotationSettleLateRunnable)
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

