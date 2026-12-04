package com.princeniithompson.rapcha.service.floating

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.RoundedCorner
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import com.princeniithompson.rapcha.ui.theme.resolveThemeSeedColor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Lightweight, low-end-device-friendly Multi-Select overlay for Telescope mode:
 *
 * 1. A single native hardware-accelerated [MultiSelectCanvasView] draws all visible message boxes
 *    with zero per-frame allocations and handles tap-to-select / tap-again-to-unselect.
 *    When switched to Scroll mode, it turns pass-through (`FLAG_NOT_TOUCHABLE` + `GONE`) so
 *    native scrolling in WhatsApp/other apps works at full speed.
 * 2. A compact floating top bar (`×`, tappable count pill with expandable selected-items list,
 *    and `Scroll` / `Pick` toggle) adapts to phones and tablets via [TelescopeOverlayLayoutMath].
 */
internal class TelescopeMultiSelectOverlay(
    private val context: Context,
    private val onSelectionChanged: (combinedText: String, selectedCount: Int) -> Unit,
    private val onRequestScreenRescan: () -> Unit,
    private val onScrollModeChanged: (isScrollMode: Boolean, enteredBySwipe: Boolean) -> Unit = { _, _ -> },
    private val onClosed: () -> Unit
) {
    companion object {
        private const val TAG = "TelescopeMultiSelect"
        private const val TOP_BAR_HEIGHT_ESTIMATE_DP = TelescopeOverlayLayoutMath.MULTI_SELECT_TOP_BAR_CLEARANCE_DP
    }

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val controller = TelescopeMultiSelectController()
    private val uiState = MutableStateFlow(TelescopeMultiSelectUiState())
    private val paletteState = MutableStateFlow(resolveDynamicShieldPalette(context))

    private var canvasView: MultiSelectCanvasView? = null
    private var canvasLp: WindowManager.LayoutParams? = null
    private var closingCanvasView: MultiSelectCanvasView? = null
    private var topBarContainer: FrameLayout? = null
    private var topBarLp: WindowManager.LayoutParams? = null
    private var topBarComposeView: ComposeView? = null
    private var topBarLifecycleOwner: FloatingOverlayLifecycleOwner? = null

    val isShowing: Boolean
        get() = topBarContainer != null

    val isInScrollMode: Boolean
        get() = uiState.value.isScrollMode

    fun show(
        initialNode: ScreenTextNode?,
        screenNodes: List<ScreenTextNode>,
        onBeforeAttachTopBar: () -> Unit = {}
    ) {
        dismiss(notifyCaller = false)
        val wm = windowManager ?: return

        val (screenW, screenH) = resolveScreenSizePx()
        val topInsetPx = resolveTopSafeInsetPx()
        val density = context.resources.displayMetrics.density
        val topExcludeBottomPx = topInsetPx + (TOP_BAR_HEIGHT_ESTIMATE_DP * density).toInt()

        val initialBoxes = controller.start(
            initialNode = initialNode,
            screenNodes = screenNodes,
            screenWidth = screenW,
            screenHeight = screenH,
            topExcludeBottomPx = topExcludeBottomPx
        )
        uiState.value = controller.snapshotUiState()

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // 1. Attach full-screen native pick canvas FIRST (bottom Z-layer)
        val canvas = MultiSelectCanvasView(
            context = context,
            onNodeTapped = { tappedNode -> handleNodeTapped(tappedNode) },
            onSwipeToScroll = { handleSwipeToScroll() },
            onPaletteChanged = { nextPalette -> paletteState.value = nextPalette }
        ).apply {
            setBoxes(initialBoxes)
        }
        val cLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            resolveCanvasFlags(scrollPassThrough = false),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            windowAnimations = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            wm.addView(canvas, cLp)
            canvasView = canvas
            canvasLp = cLp
            // Every fresh Multi-Select session plays the full opening + scan sequence
            canvas.startOpeningAnimation(skipOpening = false)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed attaching multi-select canvas", t)
            dismiss(notifyCaller = false)
            return
        }

        // 2. Mount middle Z-layer (e.g. fresh bottom-docked TelescopeActionOverlay) BEFORE top bar
        onBeforeAttachTopBar()

        // 3. Attach slim responsive top control bar LAST (top Z-layer — never detached/reattached)
        val owner = FloatingOverlayLifecycleOwner().apply {
            onCreate()
            onStart()
            onResume()
        }
        topBarLifecycleOwner = owner

        val safeContext = createFontWeightSafeContext(context)
        val barContainer = FrameLayout(safeContext).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            clipChildren = false
            clipToPadding = false
            isFocusable = false
            isFocusableInTouchMode = false
            isHapticFeedbackEnabled = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        owner.attachToView(barContainer)

        val cv = ComposeView(safeContext).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            owner.attachToView(this)
            isFocusable = false
            isFocusableInTouchMode = false
            isHapticFeedbackEnabled = false
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(owner))
            setContent {
                val state by uiState.collectAsState()
                val livePalette by paletteState.collectAsState()
                val localDensity = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(localDensity.density, fontScale = 1f)) {
                    MyApplicationTheme(darkTheme = true, dynamicColor = true) {
                        MultiSelectTopBarContent(
                            state = state,
                            palette = livePalette,
                            onClose = { dismiss(notifyCaller = true, animate = true) },
                            onToggleCountList = { handleToggleCountList() },
                            onToggleScrollMode = { handleToggleScrollMode() },
                            onRemoveItem = { id -> handleRemoveSelectedItem(id) },
                            onClearAll = { handleClearAll() }
                        )
                    }
                }
            }
        }
        barContainer.addView(
            cv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val horiz = TelescopeOverlayLayoutMath.computeHorizontalPlacement(
            screenWidthPx = screenW,
            density = density,
            maxWidthDp = TelescopeOverlayLayoutMath.MAX_TOP_BAR_WIDTH_DP
        )
        val barLp = WindowManager.LayoutParams(
            horiz.widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = horiz.xPx
            y = topInsetPx
            windowAnimations = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            wm.addView(barContainer, barLp)
            topBarContainer = barContainer
            topBarLp = barLp
            topBarComposeView = cv
        } catch (t: Throwable) {
            Log.e(TAG, "Failed attaching multi-select top bar", t)
            dismiss(notifyCaller = false)
            return
        }

        notifySelectionChanged()
    }

    /**
     * Called after the user finishes scrolling and taps "Pick" so newly scrolled messages
     * appear with fresh outlines and any previously selected items re-highlight cleanly.
     */
    fun applyRescannedNodes(screenNodes: List<ScreenTextNode>) {
        if (!isShowing) return
        val (screenW, screenH) = resolveScreenSizePx()
        val topInsetPx = resolveTopSafeInsetPx()
        val density = context.resources.displayMetrics.density
        val topExcludeBottomPx = topInsetPx + (TOP_BAR_HEIGHT_ESTIMATE_DP * density).toInt()

        controller.setScrollMode(false)
        val freshBoxes = controller.updateVisibleNodes(
            screenNodes = screenNodes,
            screenWidth = screenW,
            screenHeight = screenH,
            topExcludeBottomPx = topExcludeBottomPx
        )
        uiState.value = controller.snapshotUiState()
        canvasView?.setBoxes(freshBoxes)
        // Returning from scroll (auto-wake or manual Pick): skip opening grow, play scan pass only
        updateCanvasScrollPassThrough(scrollPassThrough = false, skipOpening = true)
        onScrollModeChanged(false, false)
    }

    fun dismiss(notifyCaller: Boolean = true, animate: Boolean = false) {
        val wasShowing = topBarContainer != null || canvasView != null

        // Always cancel any prior in-flight closing canvas immediately
        cancelClosingCanvasImmediate()

        val cv = topBarComposeView
        topBarComposeView = null
        try {
            cv?.disposeComposition()
        } catch (_: Throwable) {
        }

        val bar = topBarContainer
        topBarContainer = null
        topBarLp = null
        if (bar != null) {
            try {
                windowManager?.removeViewImmediate(bar)
            } catch (_: Throwable) {
                try {
                    windowManager?.removeView(bar)
                } catch (_: Throwable) {
                }
            }
        }

        val canvas = canvasView
        val cLp = canvasLp
        canvasView = null
        canvasLp = null
        if (canvas != null) {
            val shouldAnimateClose = animate && canvas.isAttachedToWindow && canvas.visibility == View.VISIBLE
            if (shouldAnimateClose) {
                // Make non-touchable immediately so touches pass through while shrinking out over 350ms
                if (cLp != null) {
                    cLp.flags = resolveCanvasFlags(scrollPassThrough = true)
                    runCatching { windowManager?.updateViewLayout(canvas, cLp) }
                }
                canvas.setBoxes(emptyList())
                closingCanvasView = canvas
                canvas.playCloseAnimation {
                    detachCanvasImmediate(canvas)
                    if (closingCanvasView === canvas) {
                        closingCanvasView = null
                    }
                }
            } else {
                detachCanvasImmediate(canvas)
            }
        }

        topBarLifecycleOwner?.let { owner ->
            try {
                owner.onPause()
                owner.onStop()
                owner.onDestroy()
            } catch (_: Throwable) {
            }
        }
        topBarLifecycleOwner = null
        controller.reset()
        uiState.value = TelescopeMultiSelectUiState()
        if (wasShowing) {
            onScrollModeChanged(false, false)
        }

        if (notifyCaller && wasShowing) {
            onClosed()
        }
    }

    private fun cancelClosingCanvasImmediate() {
        val closing = closingCanvasView ?: return
        closingCanvasView = null
        detachCanvasImmediate(closing)
    }

    private fun detachCanvasImmediate(canvas: MultiSelectCanvasView) {
        canvas.release()
        try {
            windowManager?.removeViewImmediate(canvas)
        } catch (_: Throwable) {
            try {
                windowManager?.removeView(canvas)
            } catch (_: Throwable) {
            }
        }
    }

    private fun handleNodeTapped(node: ScreenTextNode) {
        controller.toggleNode(node)
        canvasView?.setBoxes(controller.buildVisibleBoxes())
        uiState.value = controller.snapshotUiState()
        notifySelectionChanged()
    }

    private fun handleSwipeToScroll() {
        if (uiState.value.isScrollMode) return
        controller.setScrollMode(true)
        uiState.value = controller.snapshotUiState()
        updateCanvasScrollPassThrough(scrollPassThrough = true)
        onScrollModeChanged(true, true)
    }

    private fun handleToggleCountList() {
        controller.toggleListExpanded()
        uiState.value = controller.snapshotUiState()
    }

    private fun handleToggleScrollMode() {
        val enteringScroll = !uiState.value.isScrollMode
        if (enteringScroll) {
            controller.setScrollMode(true)
            uiState.value = controller.snapshotUiState()
            updateCanvasScrollPassThrough(scrollPassThrough = true)
            onScrollModeChanged(true, false)
        } else {
            // Re-scan current scrolled screen before re-enabling touchable highlight canvas
            onScrollModeChanged(false, false)
            onRequestScreenRescan()
        }
    }

    private fun handleRemoveSelectedItem(id: String) {
        if (controller.removeSelectedById(id)) {
            canvasView?.setBoxes(controller.buildVisibleBoxes())
            uiState.value = controller.snapshotUiState()
            notifySelectionChanged()
        }
    }

    private fun handleClearAll() {
        controller.clearAll()
        canvasView?.setBoxes(controller.buildVisibleBoxes())
        uiState.value = controller.snapshotUiState()
        notifySelectionChanged()
    }

    private fun notifySelectionChanged() {
        val state = controller.snapshotUiState()
        onSelectionChanged(controller.combinedText(), state.selectedItems.size)
    }

    private fun updateCanvasScrollPassThrough(
        scrollPassThrough: Boolean,
        skipOpening: Boolean = false
    ) {
        val view = canvasView ?: return
        val lp = canvasLp ?: return
        lp.flags = resolveCanvasFlags(scrollPassThrough)
        view.animate().cancel()
        if (scrollPassThrough) {
            view.stopGlowAnimation()
            view.visibility = View.GONE
        } else {
            view.alpha = 1f
            view.visibility = View.VISIBLE
            view.startOpeningAnimation(skipOpening = skipOpening)
        }
        if (view.isAttachedToWindow) {
            try {
                windowManager?.updateViewLayout(view, lp)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed toggling scroll pass-through=$scrollPassThrough", t)
            }
        }
    }

    private fun resolveCanvasFlags(scrollPassThrough: Boolean): Int {
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        return if (scrollPassThrough) {
            base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            base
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

    private fun resolveTopSafeInsetPx(): Int {
        val density = context.resources.displayMetrics.density
        val minTopPx = (32 * density).toInt()
        val extraPadPx = (6 * density).toInt()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val insets = windowManager?.currentWindowMetrics?.windowInsets
                    ?.getInsetsIgnoringVisibility(
                        WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
                    )
                if (insets != null) {
                    return maxOf(insets.top, minTopPx) + extraPadPx
                }
            } catch (_: Throwable) {
            }
        }
        val statusResId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusPx = if (statusResId > 0) context.resources.getDimensionPixelSize(statusResId) else minTopPx
        return maxOf(statusPx, minTopPx) + extraPadPx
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

    /**
     * Hardware-accelerated full-screen Canvas rendering the minimal screen-edge glow,
     * one-time top-to-bottom scan pass, and single selected-item outline:
     *
     * - Opening (`0..1.2s`): Unchanged smooth rounded grow from 26%/13% to 100%/100% landing
     *   cleanly on the device's physical rounded screen corners.
     * - Minimal glow (additive Screen blending, single Dynamic Color hue, never white):
     *   1) 1.5dp edge line on the very edge, lighter shade of same hue, alpha 0.95.
     *   2) One soft 10dp inner glow band inside the edge, same hue, alpha 0.55.
     *   3) Subtle 14dp extra soft lift at the top edge only, alpha 0.35.
     *   4) Middle of screen: 0% tint.
     * - Settle (`t > 1.2s`): Eases 100% -> 85% over 1.0s, then breathes 85% +/- 5% every 5.0s.
     * - One-time scan (`1.25s..2.75s`): Single 1.5s ease-in-out pass from top to bottom with
     *   a 110dp soft trail (0 -> 0.30 alpha) ending in a 1.5dp leading line (alpha 0.95).
     * - Pick mode outlines: Only the currently selected item gets a 1.5dp lighter-hue outline.
     */
    internal class MultiSelectCanvasView(
        context: Context,
        private val onNodeTapped: (ScreenTextNode) -> Unit,
        private val onSwipeToScroll: () -> Unit,
        private val onPaletteChanged: (DynamicShieldPalette) -> Unit = {}
    ) : View(context) {
        companion object {
            private const val EDGE_LINE_DP = 1.5f
            private const val INNER_GLOW_BLUR_DP = 10f
            private const val INNER_GLOW_INSET_DP = 3f
            private const val TOP_LIFT_BLUR_DP = 14f
            private const val TOP_LIFT_CORE_DP = 4f
            private const val SCAN_BAND_HEIGHT_DP = 110f
            private const val SCAN_LEAD_LINE_DP = 1.5f

            private const val UNSELECTED_STROKE_DP = 1.5f
            private const val SELECTED_STROKE_DP = 2.0f
            private const val CHECK_BADGE_DIAMETER_DP = 16f
            private const val CHECK_MARK_STROKE_DP = 1.75f

            private const val EDGE_LINE_ALPHA = 0.95f
            private const val INNER_GLOW_ALPHA = 0.55f
            private const val TOP_LIFT_ALPHA = 0.35f
            private const val SCAN_TRAIL_MAX_ALPHA = 0.30f
            private const val SCAN_LEAD_ALPHA = 0.95f

            private fun applyAdditiveBlend(paint: Paint) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    paint.blendMode = BlendMode.SCREEN
                } else {
                    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
                }
            }
        }

        private val liveThemeContext: Context = context.applicationContext ?: context
        private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        private val density = resources.displayMetrics.density
        private val maxBoxCornerRadiusPx = 12f * density
        private val padPx = 3.5f * density
        private val checkBadgeRadiusPx = (CHECK_BADGE_DIAMETER_DP * 0.5f) * density
        private val hitSlopPx = (6f * density).toInt()
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

        private var colorSignature: Long = 0L
        private var dynamicSeedOverride: Int? = null
        private var palette: DynamicShieldPalette = DynamicShieldPalette.fromSeedArgb(0xFF00895B.toInt())
        private var boxes: List<VisibleMultiSelectBox> = emptyList()

        internal var lastRenderedOutlineCount: Int = 0
            private set
        internal var lastRenderedSelectedBadgeCount: Int = 0
            private set

        // Physical screen corner radii (queried from Android 12+ WindowInsets for Pixel 7 & square screens)
        private var deviceTopLeftRadiusPx = 0f
        private var deviceTopRightRadiusPx = 0f
        private var deviceBottomRightRadiusPx = 0f
        private var deviceBottomLeftRadiusPx = 0f

        // Wall-clock Handler animation clock (16ms / ~60fps, immune to ANIMATOR_DURATION_SCALE == 0):
        // opening 0..1.2s -> one-time laser scan 1.25s..2.75s + settle breath -> 350ms close.
        private var isFrameLoopRunning: Boolean = false
        private var isCloseLoopRunning: Boolean = false
        private var closeStartUptimeMs: Long = 0L
        private var closeCompleteAction: (() -> Unit)? = null
        private var pendingStart: Boolean = false
        private var startOffsetMs: Long = 0L
        private var animStartUptimeMs: Long = 0L
        private var elapsedMs: Long = 0L
        private var isClosing: Boolean = false
        private var closeProgress: Float = 0f

        private val mainFrameTick = object : Runnable {
            override fun run() {
                if (!isFrameLoopRunning || isClosing) return
                elapsedMs = (SystemClock.uptimeMillis() - animStartUptimeMs).coerceAtLeast(startOffsetMs)
                invalidate()
                mainHandler.postDelayed(this, 16L)
            }
        }

        private val closeFrameTick = object : Runnable {
            override fun run() {
                if (!isCloseLoopRunning) return
                val elapsed = (SystemClock.uptimeMillis() - closeStartUptimeMs).coerceAtLeast(0L)
                closeProgress = (elapsed.toFloat() / ScreenEdgeGlowMath.CLOSE_DURATION_MS.toFloat()).coerceIn(0f, 1f)
                invalidate()
                if (closeProgress >= 1f) {
                    isCloseLoopRunning = false
                    val action = closeCompleteAction
                    closeCompleteAction = null
                    action?.invoke()
                } else {
                    mainHandler.postDelayed(this, 16L)
                }
            }
        }

        internal val currentElapsedMsForTest: Long
            get() = elapsedMs

        // Cached blur radii to prevent per-frame allocations
        private var cachedInnerBlurPx = -1f
        private var cachedTopLiftBlurPx = -1f

        // Live wallpaper / palette listener while attached
        private val mainHandler = Handler(Looper.getMainLooper())
        private val delayedColorRefresh = Runnable { refreshDynamicColors(force = false) }
        private var componentCallbacks: ComponentCallbacks? = null
        private var wallpaperListener: WallpaperManager.OnColorsChangedListener? = null

        // Touch tracking
        private var downRawX = 0f
        private var downRawY = 0f
        private var downUptimeMs = 0L
        private var trackingTap = false
        private var triggeredSwipeScroll = false

        // Pre-allocated Paints, Shaders, Paths, and RectFs (zero per-frame allocations once settled)
        private val innerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            applyAdditiveBlend(this)
        }
        private val topLiftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            applyAdditiveBlend(this)
        }
        private val edgeLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            // Clipped strictly inside shapePath, so 2x strokeWidth draws an exact 1.5dp inner edge.
            // SRC_OVER preserves exact single-hue fidelity (0 deg drift) without triple-SCREEN cyan shift.
            strokeWidth = EDGE_LINE_DP * 2f * density
        }
        private val scanTrailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            applyAdditiveBlend(this)
        }
        private val scanLeadLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            applyAdditiveBlend(this)
        }
        private val unselectedStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = UNSELECTED_STROKE_DP * density
        }
        private val selectedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val selectedStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = SELECTED_STROKE_DP * density
        }
        private val checkBadgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val checkBadgeMarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = android.graphics.Color.WHITE
            strokeWidth = CHECK_MARK_STROKE_DP * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        private var scanTrailShader: LinearGradient? = null
        private val scanMatrix = Matrix()

        private val drawRect = RectF()
        private val shapeRect = RectF()
        private val outerFrameRect = RectF()
        private val innerHoleRect = RectF()
        private val topLiftRect = RectF()
        private val shapePath = Path()
        private val checkPath = Path()
        private val glowFramePath = Path().apply { fillType = Path.FillType.EVEN_ODD }
        private val shapeRadii = FloatArray(8)
        private val holeRadii = FloatArray(8)
        private val screenLoc = IntArray(2)

        init {
            isFocusable = false
            isClickable = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            refreshDeviceCornerRadii()
            refreshDynamicColors(force = true)
        }

        fun setBoxes(nextBoxes: List<VisibleMultiSelectBox>) {
            refreshDynamicColors(force = false)
            boxes = nextBoxes
            invalidate()
        }

        internal fun setDynamicColorSeedOverride(seedArgb: Int?) {
            dynamicSeedOverride = seedArgb
            refreshDynamicColors(force = true)
        }

        internal fun setDeviceCornerRadiiForTest(
            topLeftPx: Float,
            topRightPx: Float,
            bottomRightPx: Float,
            bottomLeftPx: Float
        ) {
            deviceTopLeftRadiusPx = topLeftPx
            deviceTopRightRadiusPx = topRightPx
            deviceBottomRightRadiusPx = bottomRightPx
            deviceBottomLeftRadiusPx = bottomLeftPx
        }

        fun startOpeningAnimation(skipOpening: Boolean = false) {
            stopGlowAnimation()
            refreshDeviceCornerRadii()
            refreshDynamicColors(force = false)
            isClosing = false
            closeProgress = 0f
            startOffsetMs = if (skipOpening) ScreenEdgeGlowMath.SCAN_START_MS else 0L
            elapsedMs = startOffsetMs
            pendingStart = true
            invalidate()

            // Launch strictly AFTER layout so frame 0 is never lost during surface creation
            if (width > 0 && height > 0 && isAttachedToWindow) {
                postOnAnimation { launchPendingAnimationIfReady() }
            }
        }

        internal fun launchPendingAnimationIfReadyForTest() {
            launchPendingAnimationIfReady()
        }

        private fun launchPendingAnimationIfReady() {
            if (!pendingStart || width <= 0 || height <= 0) return
            pendingStart = false
            animStartUptimeMs = SystemClock.uptimeMillis() - startOffsetMs
            elapsedMs = startOffsetMs
            mainHandler.removeCallbacks(mainFrameTick)
            isFrameLoopRunning = true
            invalidate()
            mainHandler.postDelayed(mainFrameTick, 16L)
        }

        fun playCloseAnimation(onComplete: () -> Unit) {
            pendingStart = false
            isFrameLoopRunning = false
            mainHandler.removeCallbacks(mainFrameTick)
            mainHandler.removeCallbacks(closeFrameTick)
            isClosing = true
            closeProgress = 0f
            var completed = false
            fun finishOnce() {
                if (!completed) {
                    completed = true
                    onComplete()
                }
            }
            closeStartUptimeMs = SystemClock.uptimeMillis()
            closeCompleteAction = ::finishOnce
            isCloseLoopRunning = true
            invalidate()
            mainHandler.postDelayed(closeFrameTick, 16L)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            refreshDeviceCornerRadii()
            if (w > 0 && h > 0 && pendingStart) {
                postOnAnimation { launchPendingAnimationIfReady() }
            }
        }

        override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
            updateDeviceCornerRadiiFromInsets(insets)
            return super.onApplyWindowInsets(insets)
        }

        fun stopGlowAnimation() {
            pendingStart = false
            startOffsetMs = 0L
            isFrameLoopRunning = false
            mainHandler.removeCallbacks(mainFrameTick)
            val wasClosing = isCloseLoopRunning
            isCloseLoopRunning = false
            mainHandler.removeCallbacks(closeFrameTick)
            val pendingClose = closeCompleteAction
            closeCompleteAction = null
            if (wasClosing) {
                pendingClose?.invoke()
            }
            isClosing = false
            closeProgress = 0f
        }

        fun release() {
            animate().cancel()
            stopGlowAnimation()
            unregisterColorListeners()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            registerColorListeners()
            refreshDeviceCornerRadii()
            refreshDynamicColors(force = false)
            if (width > 0 && height > 0 && pendingStart) {
                postOnAnimation { launchPendingAnimationIfReady() }
            }
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            stopGlowAnimation()
            unregisterColorListeners()
        }

        private fun refreshDeviceCornerRadii() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                deviceTopLeftRadiusPx = 0f
                deviceTopRightRadiusPx = 0f
                deviceBottomRightRadiusPx = 0f
                deviceBottomLeftRadiusPx = 0f
                return
            }
            val insets = rootWindowInsets ?: runCatching {
                windowManager?.currentWindowMetrics?.windowInsets
            }.getOrNull()
            if (insets != null) {
                updateDeviceCornerRadiiFromInsets(insets)
            }
        }

        private fun updateDeviceCornerRadiiFromInsets(insets: WindowInsets) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
            deviceTopLeftRadiusPx = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f
            deviceTopRightRadiusPx = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius?.toFloat() ?: 0f
            deviceBottomRightRadiusPx = insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius?.toFloat() ?: 0f
            deviceBottomLeftRadiusPx = insets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius?.toFloat() ?: 0f
        }

        private fun registerColorListeners() {
            if (componentCallbacks == null) {
                val cb = object : ComponentCallbacks {
                    override fun onConfigurationChanged(newConfig: Configuration) {
                        refreshDynamicColors(force = false)
                        mainHandler.removeCallbacks(delayedColorRefresh)
                        mainHandler.postDelayed(delayedColorRefresh, 350L)
                    }
                    override fun onLowMemory() = Unit
                }
                componentCallbacks = cb
                runCatching { liveThemeContext.registerComponentCallbacks(cb) }
            }
            if (wallpaperListener == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                runCatching {
                    val wm = WallpaperManager.getInstance(liveThemeContext)
                    val listener = WallpaperManager.OnColorsChangedListener { _, _ ->
                        refreshDynamicColors(force = false)
                        mainHandler.removeCallbacks(delayedColorRefresh)
                        mainHandler.postDelayed(delayedColorRefresh, 350L)
                    }
                    wm.addOnColorsChangedListener(listener, mainHandler)
                    wallpaperListener = listener
                }
            }
        }

        private fun unregisterColorListeners() {
            mainHandler.removeCallbacks(delayedColorRefresh)
            componentCallbacks?.let { cb ->
                runCatching { liveThemeContext.unregisterComponentCallbacks(cb) }
            }
            componentCallbacks = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                wallpaperListener?.let { listener ->
                    runCatching {
                        WallpaperManager.getInstance(liveThemeContext).removeOnColorsChangedListener(listener)
                    }
                }
            }
            wallpaperListener = null
        }

        fun refreshDynamicColors(force: Boolean = false) {
            val seedArgb = dynamicSeedOverride ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    liveThemeContext.getColor(android.R.color.system_accent1_500)
                } catch (_: Throwable) {
                    resolveThemeSeedColor(liveThemeContext, dynamicColor = true).toArgb()
                }
            } else {
                resolveThemeSeedColor(liveThemeContext, dynamicColor = true).toArgb()
            }
            val nextSig = seedArgb.toLong()
            if (!force && nextSig == colorSignature && scanTrailShader != null) return
            colorSignature = nextSig
            palette = DynamicShieldPalette.fromSeedArgb(seedArgb)

            val baseRgb = palette.baseArgb and 0x00FFFFFF
            val lighterRgb = palette.lighterEdgeArgb and 0x00FFFFFF

            innerGlowPaint.color = DynamicShieldPalette.withAlpha(baseRgb, (INNER_GLOW_ALPHA * 255f).toInt())
            topLiftPaint.color = DynamicShieldPalette.withAlpha(baseRgb, (TOP_LIFT_ALPHA * 255f).toInt())
            edgeLinePaint.color = DynamicShieldPalette.withAlpha(lighterRgb, (EDGE_LINE_ALPHA * 255f).toInt())
            scanLeadLinePaint.color = DynamicShieldPalette.withAlpha(lighterRgb, (SCAN_LEAD_ALPHA * 255f).toInt())

            // Pre-build 110dp scan trail gradient (transparent top -> 0.30 alpha same hue at bottom)
            val bandHeightPx = SCAN_BAND_HEIGHT_DP * density
            val trailMaxAlpha = (SCAN_TRAIL_MAX_ALPHA * 255f).toInt().coerceIn(0, 255)
            val shader = LinearGradient(
                0f,
                0f,
                0f,
                bandHeightPx,
                intArrayOf(
                    DynamicShieldPalette.withAlpha(baseRgb, 0),
                    DynamicShieldPalette.withAlpha(baseRgb, (trailMaxAlpha * 0.22f).toInt()),
                    DynamicShieldPalette.withAlpha(baseRgb, (trailMaxAlpha * 0.56f).toInt()),
                    DynamicShieldPalette.withAlpha(baseRgb, trailMaxAlpha)
                ),
                floatArrayOf(0f, 0.45f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
            scanTrailShader = shader
            scanTrailPaint.shader = shader

            unselectedStrokePaint.color = DynamicShieldPalette.withAlpha(
                palette.unselectedOutlineArgb,
                (DynamicShieldPalette.UNSELECTED_OUTLINE_ALPHA * 255f).toInt()
            )
            selectedFillPaint.color = palette.selectedFillArgb
            selectedStrokePaint.color = DynamicShieldPalette.withAlpha(palette.selectedOutlineArgb, 0xFF)
            checkBadgeBgPaint.color = DynamicShieldPalette.withAlpha(palette.checkBadgeFillArgb, 0xFF)
            checkBadgeMarkPaint.color = android.graphics.Color.WHITE

            onPaletteChanged(palette)
            invalidate()
        }

        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            refreshDeviceCornerRadii()
            refreshDynamicColors(force = false)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (isClosing) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    downUptimeMs = SystemClock.uptimeMillis()
                    trackingTap = true
                    triggeredSwipeScroll = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = abs(event.rawX - downRawX)
                    val dy = abs(event.rawY - downRawY)
                    if (trackingTap && hypot(dx.toDouble(), dy.toDouble()) > touchSlop * PickModeGesturePolicy.TAP_SLOP_MULTIPLIER) {
                        trackingTap = false
                    }
                    if (!triggeredSwipeScroll &&
                        PickModeGesturePolicy.isDeliberateSwipeToScroll(
                            dxPx = dx,
                            dyPx = dy,
                            touchSlopPx = touchSlop,
                            density = density
                        )
                    ) {
                        triggeredSwipeScroll = true
                        trackingTap = false
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSwipeToScroll()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (trackingTap && !triggeredSwipeScroll) {
                        trackingTap = false
                        val dx = abs(event.rawX - downRawX)
                        val dy = abs(event.rawY - downRawY)
                        val pressDurationMs = (SystemClock.uptimeMillis() - downUptimeMs).coerceAtLeast(0L)
                        if (PickModeGesturePolicy.isCleanTap(dx, dy, pressDurationMs, touchSlop)) {
                            val hit = TelescopeMultiSelectPolicy.hitTestNode(
                                nodes = boxes.map { it.node },
                                rawX = event.rawX.toInt(),
                                rawY = event.rawY.toInt(),
                                hitSlopPx = hitSlopPx
                            )
                            if (hit != null) {
                                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onNodeTapped(hit)
                            }
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    trackingTap = false
                    triggeredSwipeScroll = false
                    return true
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            val w = width
            val h = height
            if (w <= 0 || h <= 0) return
            renderFrameAt(
                canvas = canvas,
                widthPx = w,
                heightPx = h,
                timeMs = elapsedMs,
                closeFraction = if (isClosing) closeProgress else 0f
            )
        }

        /**
         * Renders an exact frame at [timeMs] (or closing at [closeFraction]) onto [canvas].
         * Exposed internally so automated pixel tests run the identical production renderer.
         */
        internal fun renderFrameAt(
            canvas: Canvas,
            widthPx: Int,
            heightPx: Int,
            timeMs: Long,
            closeFraction: Float = 0f
        ) {
            val w = widthPx.toFloat()
            val h = heightPx.toFloat()
            if (w <= 0f || h <= 0f) return

            lastRenderedOutlineCount = 0
            lastRenderedSelectedBadgeCount = 0
            val closing = closeFraction > 0f
            val shapeGeom = if (closing) {
                ScreenEdgeGlowMath.computeCloseGeometry(
                    closeProgress = closeFraction,
                    screenWidthPx = w,
                    screenHeightPx = h,
                    deviceTopLeftRadiusPx = deviceTopLeftRadiusPx,
                    deviceTopRightRadiusPx = deviceTopRightRadiusPx,
                    deviceBottomRightRadiusPx = deviceBottomRightRadiusPx,
                    deviceBottomLeftRadiusPx = deviceBottomLeftRadiusPx
                )
            } else {
                val openP = (timeMs.toFloat() / ScreenEdgeGlowMath.OPEN_DURATION_MS).coerceIn(0f, 1f)
                ScreenEdgeGlowMath.computeShapeGeometry(
                    openProgress = openP,
                    screenWidthPx = w,
                    screenHeightPx = h,
                    deviceTopLeftRadiusPx = deviceTopLeftRadiusPx,
                    deviceTopRightRadiusPx = deviceTopRightRadiusPx,
                    deviceBottomRightRadiusPx = deviceBottomRightRadiusPx,
                    deviceBottomLeftRadiusPx = deviceBottomLeftRadiusPx
                )
            }

            // Pass 1: Outlines on EVERY tappable element (selected gets 2dp 74% + 20% tint + 16dp check badge)
            if (!closing && boxes.isNotEmpty()) {
                drawSelectableOutlines(canvas, w, h, shapeGeom)
            }

            // Pass 2: Minimal additive edge glow (10dp inner glow + 14dp top lift + 1.5dp edge line)
            drawScreenEdgeGlow(canvas, w, h, timeMs, closeFraction, shapeGeom)

            // Pass 3: One-time post-opening top-to-bottom scan pass (1.25s..2.75s, passes over everything)
            if (!closing) {
                drawScanPass(canvas, w, h, timeMs, shapeGeom)
            }
        }

        private fun drawSelectableOutlines(
            canvas: Canvas,
            w: Float,
            h: Float,
            shapeGeom: GlowShapeGeometry
        ) {
            getLocationOnScreen(screenLoc)
            val offsetX = screenLoc[0].toFloat()
            val offsetY = screenLoc[1].toFloat()

            val unselectedMaxAlpha = (DynamicShieldPalette.UNSELECTED_OUTLINE_ALPHA * 255f).toInt()
            val selectedFillMaxAlpha = (DynamicShieldPalette.SELECTED_FILL_ALPHA * 255f).toInt()

            for (i in boxes.indices) {
                val item = boxes[i]
                val b = item.node.bounds
                val localLeft = b.left - offsetX - padPx
                val localTop = b.top - offsetY - padPx
                val localRight = b.right - offsetX + padPx
                val localBottom = b.bottom - offsetY + padPx

                val reveal = ScreenEdgeGlowMath.computeBoxReveal(
                    boxCenterX = (localLeft + localRight) * 0.5f,
                    boxCenterY = (localTop + localBottom) * 0.5f,
                    shapeGeom = shapeGeom
                )
                if (reveal <= 0.01f) continue

                val inset = (1f - reveal) * (3f * density)
                drawRect.set(localLeft + inset, localTop + inset, localRight - inset, localBottom - inset)
                val boxCorner = minOf(
                    maxBoxCornerRadiusPx,
                    minOf(drawRect.width(), drawRect.height()) * 0.45f
                ).coerceAtLeast(4f * density)

                val isSelected = item.selectionOrder != null
                if (isSelected) {
                    // Selected: 20% same-hue tint + 2dp 74% outline + 16dp 55% circle with white check
                    selectedFillPaint.alpha = (selectedFillMaxAlpha * reveal).toInt().coerceIn(0, 255)
                    canvas.drawRoundRect(drawRect, boxCorner, boxCorner, selectedFillPaint)

                    selectedStrokePaint.alpha = (255f * reveal).toInt().coerceIn(0, 255)
                    canvas.drawRoundRect(drawRect, boxCorner, boxCorner, selectedStrokePaint)
                    lastRenderedOutlineCount++

                    // Small 16dp check badge anchored cleanly on top-right corner
                    val cx = (drawRect.right - checkBadgeRadiusPx * 0.15f)
                        .coerceIn(checkBadgeRadiusPx, w - checkBadgeRadiusPx)
                    val cy = (drawRect.top + checkBadgeRadiusPx * 0.15f)
                        .coerceIn(checkBadgeRadiusPx, h - checkBadgeRadiusPx)

                    checkBadgeBgPaint.alpha = (255f * reveal).toInt().coerceIn(0, 255)
                    checkBadgeMarkPaint.alpha = (255f * reveal).toInt().coerceIn(0, 255)
                    canvas.drawCircle(cx, cy, checkBadgeRadiusPx, checkBadgeBgPaint)

                    val r = checkBadgeRadiusPx
                    checkPath.reset()
                    checkPath.moveTo(cx - r * 0.44f, cy + r * 0.02f)
                    checkPath.lineTo(cx - r * 0.12f, cy + r * 0.34f)
                    checkPath.lineTo(cx + r * 0.46f, cy - r * 0.30f)
                    canvas.drawPath(checkPath, checkBadgeMarkPaint)
                    lastRenderedSelectedBadgeCount++
                } else {
                    // Unselected: 1.5dp 62% outline at 0.60 alpha, no fill
                    unselectedStrokePaint.alpha = (unselectedMaxAlpha * reveal).toInt().coerceIn(0, 255)
                    canvas.drawRoundRect(drawRect, boxCorner, boxCorner, unselectedStrokePaint)
                    lastRenderedOutlineCount++
                }
            }
        }

        private fun drawScreenEdgeGlow(
            canvas: Canvas,
            screenW: Float,
            screenH: Float,
            timeMs: Long,
            closeFraction: Float,
            shapeGeom: GlowShapeGeometry
        ) {
            val closing = closeFraction > 0f
            val closeFade = if (closing) {
                (1f - closeFraction * closeFraction).coerceIn(0f, 1f)
            } else {
                1f
            }
            val glowFade = if (closing) closeFade else ScreenEdgeGlowMath.computeGlowFadeIn(timeMs)
            if (glowFade <= 0.004f) return

            val settleAlpha = if (closing) 1f else ScreenEdgeGlowMath.computeSettleAlpha(timeMs)
            val masterAlpha = (glowFade * settleAlpha).coerceIn(0f, 1f)

            val glowGeom = if (closing) {
                shapeGeom
            } else {
                val laggedP = ScreenEdgeGlowMath.computeLaggedGlowProgress(timeMs)
                ScreenEdgeGlowMath.computeShapeGeometry(
                    openProgress = laggedP,
                    screenWidthPx = screenW,
                    screenHeightPx = screenH,
                    deviceTopLeftRadiusPx = deviceTopLeftRadiusPx,
                    deviceTopRightRadiusPx = deviceTopRightRadiusPx,
                    deviceBottomRightRadiusPx = deviceBottomRightRadiusPx,
                    deviceBottomLeftRadiusPx = deviceBottomLeftRadiusPx
                )
            }

            val gw = (glowGeom.right - glowGeom.left).coerceAtLeast(1f)
            val gh = (glowGeom.bottom - glowGeom.top).coerceAtLeast(1f)
            val minHalfSpan = minOf(gw, gh) * 0.5f

            updateShapePath(glowGeom)

            val innerBlurPx = minOf(INNER_GLOW_BLUR_DP * density, minHalfSpan * 0.16f).coerceAtLeast(2f * density)
            val topLiftBlurPx = minOf(TOP_LIFT_BLUR_DP * density, gh * 0.12f).coerceAtLeast(2f * density)
            ensureBlurFilters(innerBlurPx, topLiftBlurPx)

            val innerInsetPx = minOf(INNER_GLOW_INSET_DP * density, minHalfSpan * 0.08f)
            val topLiftCorePx = minOf(TOP_LIFT_CORE_DP * density, gh * 0.05f)

            val saveCount = canvas.save()
            canvas.clipPath(shapePath)

            // 1) Inner glow: one soft band ~10dp wide inside the edge, same hue, alpha 0.55
            buildHollowGlowFrame(
                shape = glowGeom,
                outerExpandPx = innerBlurPx * 2.5f + 16f * density,
                insetPx = innerInsetPx
            )
            innerGlowPaint.alpha = (masterAlpha * INNER_GLOW_ALPHA * 255f).toInt().coerceIn(0, 255)
            canvas.drawPath(glowFramePath, innerGlowPaint)

            // 2) Top lift: extra soft glow at the top edge ONLY (~14dp, alpha 0.35; nothing extra on sides/bottom)
            val topPad = topLiftBlurPx * 2.2f + 12f * density
            topLiftRect.set(
                glowGeom.left - topPad,
                glowGeom.top - topPad,
                glowGeom.right + topPad,
                glowGeom.top + topLiftCorePx
            )
            topLiftPaint.alpha = (masterAlpha * TOP_LIFT_ALPHA * 255f).toInt().coerceIn(0, 255)
            canvas.drawRect(topLiftRect, topLiftPaint)

            // 3) Edge line: 1.5dp line right on the very edge, lighter shade of same hue (never white), alpha 0.95
            edgeLinePaint.alpha = (masterAlpha * EDGE_LINE_ALPHA * 255f).toInt().coerceIn(0, 255)
            canvas.drawPath(shapePath, edgeLinePaint)

            canvas.restoreToCount(saveCount)
        }

        private fun drawScanPass(
            canvas: Canvas,
            screenW: Float,
            screenH: Float,
            timeMs: Long,
            shapeGeom: GlowShapeGeometry
        ) {
            val scan = ScreenEdgeGlowMath.computeScanPass(timeMs)
            if (!scan.isActive) return
            val shader = scanTrailShader ?: return

            val leadY = scan.progress * screenH
            val bandHeightPx = SCAN_BAND_HEIGHT_DP * density
            val trailTop = leadY - bandHeightPx
            val lineHeightPx = SCAN_LEAD_LINE_DP * density

            updateShapePath(shapeGeom)
            val saveCount = canvas.save()
            canvas.clipPath(shapePath)

            // Soft 110dp trail fading in from transparent above to 0.30 alpha same hue, ending cleanly at leading line
            val trailBottom = leadY - lineHeightPx
            scanMatrix.setTranslate(0f, trailTop)
            shader.setLocalMatrix(scanMatrix)
            scanTrailPaint.alpha = (scan.alphaFactor * 255f).toInt().coerceIn(0, 255)
            canvas.drawRect(0f, trailTop, screenW, trailBottom, scanTrailPaint)

            // Bright 1.5dp leading line at the bottom edge of the band, lighter shade of same hue, alpha 0.95
            scanLeadLinePaint.alpha = (scan.alphaFactor * SCAN_LEAD_ALPHA * 255f).toInt().coerceIn(0, 255)
            canvas.drawRect(0f, trailBottom, screenW, leadY, scanLeadLinePaint)

            canvas.restoreToCount(saveCount)
        }

        private fun updateShapePath(geom: GlowShapeGeometry) {
            shapeRect.set(geom.left, geom.top, geom.right, geom.bottom)
            shapeRadii[0] = geom.topLeftRadius
            shapeRadii[1] = geom.topLeftRadius
            shapeRadii[2] = geom.topRightRadius
            shapeRadii[3] = geom.topRightRadius
            shapeRadii[4] = geom.bottomRightRadius
            shapeRadii[5] = geom.bottomRightRadius
            shapeRadii[6] = geom.bottomLeftRadius
            shapeRadii[7] = geom.bottomLeftRadius
            shapePath.reset()
            shapePath.addRoundRect(shapeRect, shapeRadii, Path.Direction.CW)
        }

        private fun ensureBlurFilters(innerBlurPx: Float, topLiftBlurPx: Float) {
            val threshold = 1.0f * density
            if (cachedInnerBlurPx < 0f || abs(innerBlurPx - cachedInnerBlurPx) > threshold) {
                cachedInnerBlurPx = innerBlurPx
                innerGlowPaint.maskFilter = BlurMaskFilter(innerBlurPx, BlurMaskFilter.Blur.NORMAL)
            }
            if (cachedTopLiftBlurPx < 0f || abs(topLiftBlurPx - cachedTopLiftBlurPx) > threshold) {
                cachedTopLiftBlurPx = topLiftBlurPx
                topLiftPaint.maskFilter = BlurMaskFilter(topLiftBlurPx, BlurMaskFilter.Blur.NORMAL)
            }
        }

        private fun buildHollowGlowFrame(
            shape: GlowShapeGeometry,
            outerExpandPx: Float,
            insetPx: Float
        ) {
            glowFramePath.reset()
            outerFrameRect.set(
                shape.left - outerExpandPx,
                shape.top - outerExpandPx,
                shape.right + outerExpandPx,
                shape.bottom + outerExpandPx
            )
            glowFramePath.addRect(outerFrameRect, Path.Direction.CW)

            val holeLeft = shape.left + insetPx
            val holeTop = shape.top + insetPx
            val holeRight = shape.right - insetPx
            val holeBottom = shape.bottom - insetPx
            if (holeRight > holeLeft + 2f && holeBottom > holeTop + 2f) {
                innerHoleRect.set(holeLeft, holeTop, holeRight, holeBottom)
                val maxHoleR = minOf(holeRight - holeLeft, holeBottom - holeTop) * 0.5f
                val rTL = (shape.topLeftRadius - insetPx * 0.5f).coerceIn(0f, maxHoleR)
                val rTR = (shape.topRightRadius - insetPx * 0.5f).coerceIn(0f, maxHoleR)
                val rBR = (shape.bottomRightRadius - insetPx * 0.5f).coerceIn(0f, maxHoleR)
                val rBL = (shape.bottomLeftRadius - insetPx * 0.5f).coerceIn(0f, maxHoleR)
                holeRadii[0] = rTL
                holeRadii[1] = rTL
                holeRadii[2] = rTR
                holeRadii[3] = rTR
                holeRadii[4] = rBR
                holeRadii[5] = rBR
                holeRadii[6] = rBL
                holeRadii[7] = rBL
                glowFramePath.addRoundRect(innerHoleRect, holeRadii, Path.Direction.CW)
            }
        }
    }
}

/**
 * Resolves the single-hue Dynamic Color palette from Android 12+ wallpaper `system_accent1_500`
 * (or the app's resolved dynamic seed on older Android versions). Shared by the full-screen canvas,
 * top multi-select pill, and bottom action pill so changing dynamic color re-colors everything together.
 */
internal fun resolveDynamicShieldPalette(context: Context): DynamicShieldPalette {
    val liveCtx = context.applicationContext ?: context
    val seedArgb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        try {
            liveCtx.getColor(android.R.color.system_accent1_500)
        } catch (_: Throwable) {
            resolveThemeSeedColor(liveCtx, dynamicColor = true).toArgb()
        }
    } else {
        resolveThemeSeedColor(liveCtx, dynamicColor = true).toArgb()
    }
    return DynamicShieldPalette.fromSeedArgb(seedArgb)
}

@Composable
internal fun MultiSelectTopBarContent(
    state: TelescopeMultiSelectUiState,
    palette: DynamicShieldPalette,
    onClose: () -> Unit,
    onToggleCountList: () -> Unit,
    onToggleScrollMode: () -> Unit,
    onRemoveItem: (String) -> Unit,
    onClearAll: () -> Unit
) {
    val count = state.selectedItems.size
    val pillFill = Color(palette.pillFillArgb)
    val pillBorder = Color(palette.pillBorderArgb)
    val chipFill = Color(palette.pillChipFillArgb)
    val chipActiveFill = Color(palette.pillChipActiveFillArgb)
    val textColor = Color(palette.pillTextArgb)
    val mutedTextColor = Color(palette.pillMutedTextArgb)
    val dividerColor = Color(palette.pillDividerArgb)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("multiselect_top_bar_root"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Slim deep dynamic-color top pill: 18% fill @ 95% alpha, 1dp 62% border @ 85% alpha, 28% inner chips
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = pillFill,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = BorderStroke(1.dp, pillBorder),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .testTag("multiselect_top_bar")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Close button (48dp touch target, lightness 28% chip fill)
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("multiselect_close_button")
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(chipFill),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Exit multi-select",
                            tint = textColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Tappable count chip (lightness 28% fill, 95% tinted near-white text & icon)
                val countContainer = if (state.isListExpanded) chipActiveFill else chipFill
                val countContent = if (count > 0) textColor else mutedTextColor
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = countContainer,
                    modifier = Modifier
                        .heightIn(min = 42.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(enabled = count > 0, onClick = onToggleCountList)
                        .testTag("multiselect_count_pill")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Checklist,
                            contentDescription = "Selected messages",
                            tint = countContent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = count.toString(),
                            color = countContent,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (count > 0) {
                            Spacer(modifier = Modifier.width(3.dp))
                            Icon(
                                imageVector = if (state.isListExpanded) {
                                    Icons.Rounded.KeyboardArrowUp
                                } else {
                                    Icons.Rounded.KeyboardArrowDown
                                },
                                contentDescription = if (state.isListExpanded) "Hide list" else "Show list",
                                tint = countContent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // Scroll / Pick toggle chip (lightness 28% fill, 38% when Scroll active, 95% text)
                val isScroll = state.isScrollMode
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (isScroll) chipActiveFill else chipFill,
                    modifier = Modifier
                        .heightIn(min = 42.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(onClick = onToggleScrollMode)
                        .testTag("multiselect_scroll_toggle")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (isScroll) Icons.Rounded.TouchApp else Icons.Rounded.SwapVert,
                            contentDescription = if (isScroll) "Pick messages" else "Scroll screen",
                            tint = textColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isScroll) "Pick" else "Scroll",
                            color = textColor,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Expandable Selected Items mini-list (matching deep dynamic-color pill)
        AnimatedVisibility(
            visible = state.isListExpanded && state.selectedItems.isNotEmpty(),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = pillFill,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                border = BorderStroke(1.dp, pillBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .testTag("multiselect_selected_list_card")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Selected",
                            color = textColor,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        if (state.selectedItems.size >= 2) {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 36.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(onClick = onClearAll)
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                                    .testTag("multiselect_clear_all"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Clear",
                                    color = MaterialTheme.colorScheme.error,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = dividerColor)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 230.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        state.selectedItems.forEachIndexed { idx, item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(chipFill),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${idx + 1}",
                                        color = textColor,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = item.text,
                                    color = textColor,
                                    fontSize = 14.sp,
                                    lineHeight = 19.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onRemoveItem(item.id) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("multiselect_remove_item_${item.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Remove message",
                                        tint = mutedTextColor,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            if (idx < state.selectedItems.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    color = dividerColor
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
