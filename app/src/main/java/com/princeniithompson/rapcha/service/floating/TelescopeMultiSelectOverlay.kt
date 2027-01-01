package com.princeniithompson.rapcha.service.floating

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.PathInterpolator
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.princeniithompson.rapcha.ui.expressive.SquareCookie
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.hypot

/**
 * "Many": picking more than one message.
 *
 * One native full-screen layer draws a thin line around every message and the numbers of the picked ones,
 * and it takes the taps. It lies under the one box, so the box never has to be opened again. While the
 * user scrolls, the layer sleeps and every touch goes to the app below.
 *
 * The buttons, the list and ✕ are all in the one box ([TelescopeWorkspaceContent]).
 */
internal class TelescopeMultiSelectOverlay(
    private val context: Context,
    private val onSelectionChanged: (combinedText: String, selectedCount: Int) -> Unit,
    private val onRequestScreenRescan: () -> Unit,
    private val onScrollModeChanged: (isScrollMode: Boolean, enteredBySwipe: Boolean) -> Unit = { _, _ -> },
    /** Messages were taken away in the list. True = Undo can bring them back. False = nothing to bring back. */
    private val onCanUndoChanged: (canUndo: Boolean) -> Unit = {}
) : ManyActions {
    companion object {
        private const val TAG = "TelescopeMultiSelect"
    }

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val controller = TelescopeMultiSelectController()
    private val history = PickHistory()
    private val current = MutableStateFlow<TelescopeMultiSelectUiState?>(null)

    private var layer: MultiSelectCanvasView? = null
    private var layerParams: WindowManager.LayoutParams? = null

    /** Null while the user is not picking. */
    val state: StateFlow<TelescopeMultiSelectUiState?> = current.asStateFlow()

    val isShowing: Boolean
        get() = current.value != null

    val isInScrollMode: Boolean
        get() = current.value?.isScrollMode == true

    val picked: List<SelectedMessageItem>
        get() = controller.picked()

    /**
     * Puts the layer on the screen before the one box opens, so it lies under the box. It sleeps: nothing
     * is drawn and every touch goes through.
     */
    fun prepare(): Boolean {
        dismiss()
        val wm = windowManager ?: return false
        val view = MultiSelectCanvasView(
            context = context,
            onNodeTapped = { handleNodeTapped(it) },
            onSwipeToScroll = { handleSwipeToScroll() }
        ).apply { visibility = View.GONE }
        @Suppress("DEPRECATION")
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            flagsFor(awake = false),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            windowAnimations = 0
            standStill()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        return try {
            wm.addView(view, params)
            layer = view
            layerParams = params
            true
        } catch (t: Throwable) {
            Log.w(TAG, "The picking layer could not be added: ${t.javaClass.simpleName}")
            false
        }
    }

    /** Starts picking. Nothing is picked, except after Restore. The messages come with [showMessages]. */
    fun begin(restored: List<SelectedMessageItem> = emptyList()) {
        if (layer == null && !prepare()) return
        history.clear()
        controller.start(restored)
        publish()
        tellSelection()
    }

    /** The screen was read: a scan line goes down, and every message it passes gets a thin line. */
    fun showMessages(nodes: List<ScreenTextNode>, again: Boolean) {
        if (!isShowing) return
        val (width, height) = screenSizePx()
        controller.setScrollMode(false)
        val boxes = controller.updateVisibleNodes(
            screenNodes = nodes,
            screenWidth = width,
            screenHeight = height,
            topExcludeBottomPx = statusBarPx()
        )
        publish()
        layer?.setBoxes(boxes)
        wake(again)
        onScrollModeChanged(false, false)
    }

    fun dismiss() {
        val wasShowing = isShowing
        val view = layer
        layer = null
        layerParams = null
        if (view != null) {
            view.release()
            try {
                windowManager?.removeViewImmediate(view)
            } catch (_: Throwable) {
                try {
                    windowManager?.removeView(view)
                } catch (_: Throwable) {
                }
            }
        }
        controller.reset()
        history.clear()
        current.value = null
        if (wasShowing) {
            onScrollModeChanged(false, false)
            onCanUndoChanged(false)
        }
    }

    /** False when the list was not open. */
    fun closeList(): Boolean {
        if (current.value?.isListExpanded != true) return false
        controller.setListExpanded(false)
        publish()
        return true
    }

    /** Undo in the list: one step back. The same messages, the same numbers, the same place in the list. */
    fun undoTakeAway() {
        val step = history.back() ?: return
        controller.restoreSelection(step.items, step.listOpen)
        layer?.setBoxes(controller.buildVisibleBoxes())
        publish()
        tellSelection()
        onCanUndoChanged(!history.isEmpty)
    }

    /** Undo was not tapped in time. */
    fun forgetTakenAway() = history.clear()

    // ───────────────────────────── the blue button and the list ─────────────────────────────

    override fun onManyTapped() {
        val now = current.value ?: return
        if (now.selectedItems.isEmpty()) {
            onRequestScreenRescan()
            return
        }
        controller.toggleListExpanded()
        publish()
    }

    override fun onRemove(id: String) {
        val before = controller.picked()
        val listOpen = current.value?.isListExpanded == true
        if (controller.removeSelectedById(id)) afterTakingAway(before, listOpen)
    }

    override fun onClear() {
        val before = controller.picked()
        if (before.isEmpty()) return
        val listOpen = current.value?.isListExpanded == true
        controller.clearAll()
        afterTakingAway(before, listOpen)
    }

    private fun afterTakingAway(before: List<SelectedMessageItem>, listOpen: Boolean) {
        history.remember(before, listOpen)
        layer?.setBoxes(controller.buildVisibleBoxes())
        publish()
        tellSelection()
        onCanUndoChanged(true)
    }

    private fun handleNodeTapped(node: ScreenTextNode) {
        if (!isShowing) return
        if (!history.isEmpty) {
            history.clear()
            onCanUndoChanged(false)
        }
        controller.toggleNode(node)
        layer?.setBoxes(controller.buildVisibleBoxes())
        publish()
        tellSelection()
    }

    private fun handleSwipeToScroll() {
        if (isInScrollMode || !isShowing) return
        controller.setScrollMode(true)
        publish()
        sleep()
        onScrollModeChanged(true, true)
    }

    private fun publish() {
        current.value = controller.snapshotUiState()
    }

    private fun tellSelection() {
        onSelectionChanged(controller.combinedText(), controller.picked().size)
    }

    // ───────────────────────────── the layer ─────────────────────────────

    private fun wake(again: Boolean) {
        val view = layer ?: return
        view.visibility = View.VISIBLE
        setAwake(view, true)
        view.startScan(if (again) ScanMath.AGAIN_MS else ScanMath.FIRST_MS)
    }

    private fun sleep() {
        val view = layer ?: return
        view.stop()
        view.visibility = View.GONE
        setAwake(view, false)
    }

    private fun setAwake(view: View, awake: Boolean) {
        val params = layerParams ?: return
        params.flags = flagsFor(awake)
        if (view.isAttachedToWindow) {
            try {
                windowManager?.updateViewLayout(view, params)
            } catch (t: Throwable) {
                Log.w(TAG, "The picking layer could not change (awake=$awake)", t)
            }
        }
    }

    private fun flagsFor(awake: Boolean): Int {
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        return if (awake) base else base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    }

    private fun screenSizePx(): Pair<Int, Int> {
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

    private fun statusBarPx(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val insets = windowManager?.currentWindowMetrics?.windowInsets
                    ?.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
                if (insets != null) return insets.top
            } catch (_: Throwable) {
            }
        }
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }

    /**
     * Draws the thin lines, the numbers and the scan line. Everything is made once and used again for each
     * picture, so it stays smooth on phones with little memory.
     */
    internal class MultiSelectCanvasView(
        context: Context,
        private val onNodeTapped: (ScreenTextNode) -> Unit,
        private val onSwipeToScroll: () -> Unit
    ) : View(context) {
        private companion object {
            const val FREE_STROKE_DP = 1.5f
            const val PICKED_STROKE_DP = 2f
            const val AROUND_DP = 3.5f
            const val CORNER_DP = 14f
            const val NUMBER_SIZE_DP = 30f
            const val SCAN_LINE_DP = 2.5f
            const val FREE_ALPHA = 0.60f
            const val PICKED_FILL_ALPHA = 0.20f
            const val TRAIL_ALPHA = 0.34f
            const val NUMBER_IN_MS = 350L
            const val PICTURE_MS = 16L
        }

        private val density = resources.displayMetrics.density
        private val around = AROUND_DP * density
        private val numberSize = NUMBER_SIZE_DP * density
        private val trail = ScanMath.TRAIL_DP * density
        private val hitSlop = (6f * density).toInt()
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private val spring = PathInterpolator(0.34f, 1.45f, 0.5f, 1f)
        private val mainHandler = Handler(Looper.getMainLooper())

        private var ink = ManyInk(0, 0, 0, 0, 0)
        private var boxes: List<VisibleMultiSelectBox> = emptyList()

        /** When each picked message got its number, so the number can jump in. */
        private val numberSince = HashMap<String, Long>()

        private var scanLength = ScanMath.FIRST_MS
        private var scanStartMs = 0L
        private var scanWaits = false
        private var running = false

        internal var lastRenderedOutlineCount: Int = 0
            private set
        internal var lastRenderedNumberCount: Int = 0
            private set

        private val freePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = FREE_STROKE_DP * density
        }
        private val pickedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = PICKED_STROKE_DP * density
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val numberBack = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val numberText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 15f * density
            typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Typeface.create(Typeface.DEFAULT, 600, false)
            } else {
                Typeface.DEFAULT_BOLD
            }
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private var trailShader: LinearGradient? = null
        private val trailPlace = Matrix()
        private val area = RectF()
        private val here = IntArray(2)
        private val cookie: Path = cookiePath(numberSize)

        private var downX = 0f
        private var downY = 0f
        private var downMs = 0L
        private var mayBeTap = false
        private var swiped = false

        private val nextPicture = object : Runnable {
            override fun run() {
                if (!running) return
                invalidate()
                if (isStill()) running = false else mainHandler.postDelayed(this, PICTURE_MS)
            }
        }

        init {
            isFocusable = false
            isClickable = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            readColors()
        }

        private fun readColors() = useColors(ManyInk.read(context))

        internal fun useColors(next: ManyInk) {
            ink = next
            freePaint.color = next.outline
            pickedPaint.color = next.on
            fillPaint.color = next.on
            numberBack.color = next.on
            numberText.color = next.onOn
            linePaint.color = next.on
            val rgb = next.on and 0x00FFFFFF
            trailShader = LinearGradient(
                0f, 0f, 0f, trail,
                intArrayOf(rgb, ((TRAIL_ALPHA * 255).toInt() shl 24) or rgb),
                null,
                Shader.TileMode.CLAMP
            )
            trailPaint.shader = trailShader
            invalidate()
        }

        fun setBoxes(next: List<VisibleMultiSelectBox>) {
            val now = SystemClock.uptimeMillis()
            val ids = next.mapNotNull { it.selectedItemId }.toSet()
            numberSince.keys.retainAll(ids)
            for (id in ids) if (id !in numberSince) numberSince[id] = now
            boxes = next
            run()
        }

        /** The scan line starts when the layer really has its size, so the first part is never lost. */
        fun startScan(lengthMs: Long) {
            readColors()
            scanLength = lengthMs
            scanWaits = true
            scanStartMs = SystemClock.uptimeMillis()
            invalidate()
            if (width > 0 && height > 0) beginScan()
        }

        private fun beginScan() {
            if (!scanWaits) return
            scanWaits = false
            scanStartMs = SystemClock.uptimeMillis()
            run()
        }

        fun stop() {
            running = false
            scanWaits = false
            mainHandler.removeCallbacks(nextPicture)
        }

        fun release() {
            stop()
            boxes = emptyList()
            numberSince.clear()
        }

        private fun run() {
            invalidate()
            if (running) return
            running = true
            mainHandler.removeCallbacks(nextPicture)
            mainHandler.postDelayed(nextPicture, PICTURE_MS)
        }

        private fun isStill(): Boolean {
            val now = SystemClock.uptimeMillis()
            return now - scanStartMs > scanLength + ScanMath.LINE_IN_MS &&
                numberSince.values.all { now - it > NUMBER_IN_MS }
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0 && h > 0) beginScan()
        }

        override fun onDetachedFromWindow() {
            stop()
            super.onDetachedFromWindow()
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    downMs = SystemClock.uptimeMillis()
                    mayBeTap = true
                    swiped = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = abs(event.rawX - downX)
                    val dy = abs(event.rawY - downY)
                    if (mayBeTap &&
                        hypot(dx.toDouble(), dy.toDouble()) > touchSlop * PickModeGesturePolicy.TAP_SLOP_MULTIPLIER
                    ) {
                        mayBeTap = false
                    }
                    if (!swiped && PickModeGesturePolicy.isDeliberateSwipeToScroll(dx, dy, touchSlop, density)) {
                        swiped = true
                        mayBeTap = false
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onSwipeToScroll()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (mayBeTap && !swiped) tap(event)
                    mayBeTap = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    mayBeTap = false
                    swiped = false
                }
            }
            return true
        }

        private fun tap(event: MotionEvent) {
            val dx = abs(event.rawX - downX)
            val dy = abs(event.rawY - downY)
            val pressedMs = (SystemClock.uptimeMillis() - downMs).coerceAtLeast(0L)
            if (!PickModeGesturePolicy.isCleanTap(dx, dy, pressedMs, touchSlop)) return
            val hit = TelescopeMultiSelectPolicy.hitTestNode(
                nodes = boxes.map { it.node },
                rawX = event.rawX.toInt(),
                rawY = event.rawY.toInt(),
                hitSlopPx = hitSlop
            ) ?: return
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onNodeTapped(hit)
        }

        override fun onDraw(canvas: Canvas) {
            if (width <= 0 || height <= 0) return
            renderAt(canvas, width, height, SystemClock.uptimeMillis())
        }

        /** Draws the picture for one moment. Tests use the same function. */
        internal fun renderAt(canvas: Canvas, widthPx: Int, heightPx: Int, nowMs: Long) {
            val scanned = if (scanWaits) 0L else (nowMs - scanStartMs).coerceAtLeast(0L)
            getLocationOnScreen(here)
            lastRenderedOutlineCount = 0
            lastRenderedNumberCount = 0
            for (box in boxes) drawFrame(canvas, box, heightPx.toFloat(), scanned)
            // The numbers come last, so no line of another message goes through them.
            for (box in boxes) drawNumber(canvas, box, widthPx.toFloat(), nowMs)
            if (scanned < scanLength) drawScan(canvas, widthPx.toFloat(), heightPx.toFloat(), scanned)
        }

        private fun placeOf(box: VisibleMultiSelectBox) {
            val b = box.node.bounds
            area.set(
                b.left - here[0] - around,
                b.top - here[1] - around,
                b.right - here[0] + around,
                b.bottom - here[1] + around
            )
        }

        private fun drawFrame(canvas: Canvas, box: VisibleMultiSelectBox, height: Float, scanned: Long) {
            placeOf(box)
            val corner = minOf(CORNER_DP * density, area.height() * 0.45f, area.width() * 0.45f)
            if (box.selectionOrder != null) {
                fillPaint.alpha = (PICKED_FILL_ALPHA * 255).toInt()
                canvas.drawRoundRect(area, corner, corner, fillPaint)
                canvas.drawRoundRect(area, corner, corner, pickedPaint)
                lastRenderedOutlineCount++
                return
            }
            val seen = ScanMath.outlineAlpha(scanned, area.centerY(), scanLength, height, trail)
            if (seen <= 0f) return
            freePaint.alpha = (FREE_ALPHA * 255 * seen).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(area, corner, corner, freePaint)
            lastRenderedOutlineCount++
        }

        private fun drawNumber(canvas: Canvas, box: VisibleMultiSelectBox, width: Float, nowMs: Long) {
            val order = box.selectionOrder ?: return
            placeOf(box)
            val half = numberSize / 2f
            val cx = (area.right - 1.5f * density).coerceIn(half + density, width - half - density)
            val cy = (area.top + 3f * density).coerceAtLeast(half + density)
            val since = numberSince[box.selectedItemId] ?: 0L
            val come = ((nowMs - since).toFloat() / NUMBER_IN_MS).coerceIn(0f, 1f)
            val big = if (come >= 1f) 1f else spring.getInterpolation(come)
            if (big <= 0.01f) return
            val save = canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(big, big)
            canvas.drawPath(cookie, numberBack)
            numberText.textSize = (if (order < 10) 16f else if (order < 100) 14f else 11f) * density
            canvas.drawText(order.toString(), 0f, -(numberText.ascent() + numberText.descent()) / 2f, numberText)
            canvas.restoreToCount(save)
            lastRenderedNumberCount++
        }

        /** One line from the top to the bottom, with a soft light above it. */
        private fun drawScan(canvas: Canvas, width: Float, height: Float, scanned: Long) {
            val y = ScanMath.lineY(scanned, scanLength, height, trail)
            val thick = SCAN_LINE_DP * density
            trailPlace.setTranslate(0f, y - trail)
            trailShader?.setLocalMatrix(trailPlace)
            canvas.drawRect(0f, y - trail, width, y - thick, trailPaint)
            canvas.drawRect(0f, y - thick, width, y, linePaint)
        }

        /** The same soft square as in the app, with its middle at 0. */
        private fun cookiePath(size: Float): Path {
            val outline = SquareCookie.createOutline(Size(size, size), LayoutDirection.Ltr, Density(1f))
            val path = Path()
            if (outline is Outline.Generic) path.set(outline.path.asAndroidPath())
            path.offset(-size / 2f, -size / 2f)
            return path
        }
    }
}
