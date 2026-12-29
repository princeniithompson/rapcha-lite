package com.princeniithompson.rapcha.service.floating

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.data.ThemeRepository
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.ui.expressive.RetryPhase
import com.princeniithompson.rapcha.ui.expressive.RetryPill
import com.princeniithompson.rapcha.ui.expressive.RetryTalkList
import com.princeniithompson.rapcha.ui.expressive.Tick
import com.princeniithompson.rapcha.ui.expressive.shakeOn
import com.princeniithompson.rapcha.ui.expressive.tick
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The Retry box next to the bubble, for every bubble style (Words, Mini, Pixel Glow).
 *
 * - Pill: Retry types only the last failed talk. The arrow opens the list. Both change to Paste
 *   when the text is ready.
 * - List: every failed talk on its own line, newest first.
 *
 * The window never takes focus, so the keyboard stays open and Paste goes into the text box the
 * user is in. After [AUTO_DISMISS_MS] without a tap, a notification takes over.
 *
 * The user can drag the box (Retry, Typing, Paste or the list) onto the X circle to clear it away.
 * Nothing is deleted and nothing comes back by itself: the talk or its text waits on Home.
 * This is only for this box. The floating bubble has its own dragging and is not touched here.
 */
internal class DictationRetryPillOverlay(
    private val context: Context,
    private val anchorNow: () -> BubbleAnchor?
) {

    companion object {
        private const val TAG = "DictationRetryPill"
        const val AUTO_DISMISS_MS = 8_000L

        /** Paste stays a little longer. If it is not tapped, the text is still on Home. */
        private const val PASTE_MS = 15_000L
        private const val LIST_IDLE_MS = 45_000L
        private const val ROW_DP = 66
        private const val MAX_ROWS = 4
    }

    data class BubbleAnchor(
        val xPx: Int,
        val yPx: Int,
        val widthPx: Int,
        val heightPx: Int,
        val snappedToRight: Boolean
    )

    private class Shown(
        val root: DragBox,
        val compose: ComposeView,
        val owner: FloatingOverlayLifecycleOwner,
        val params: WindowManager.LayoutParams
    )

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var shown: Shown? = null
    private var leaving: ValueAnimator? = null

    /** The talk the pill is about. Null when nothing or the list is shown. */
    private var pillTalkId: String? = null

    /** True while the user moves the box. The box never leaves by itself during that time. */
    private var dragging by mutableStateOf(false)
    private var drag: Drag? = null

    val isShowing: Boolean
        get() = shown != null

    /** Shows the pill for one talk. It shows Retry, Typing or Paste, depending on that talk. */
    fun showPill(talkId: String) = onMain {
        val onRight = isOnRight(anchorNow())
        mount(heightDp = 80, wantsAboveBubble = false, dragFromTopDp = null) {
            PopBox(onRight) { PillContent(talkId) }
        }
        if (shown != null) pillTalkId = talkId
    }

    /** An automatic retry worked. A pill or list that is open already shows it by itself. */
    fun showReady(talkId: String) = onMain {
        val alreadyThere = shown != null && leaving == null && (pillTalkId == null || pillTalkId == talkId)
        if (!alreadyThere) showPill(talkId)
    }

    fun showList() = onMain {
        val count = FailedDictationRetryManager.talks.value.size
        if (count == 0) {
            dismissNow()
            return@onMain
        }
        val dm = context.resources.displayMetrics
        val screenHeightDp = (dm.heightPixels / dm.density).toInt()
        val screenWidthDp = (dm.widthPixels / dm.density).toInt()
        val rowsDp = minOf(count, MAX_ROWS) * ROW_DP
        val maxRowsDp = minOf(MAX_ROWS * ROW_DP, screenHeightDp * 45 / 100)
        val widthDp = minOf(330, screenWidthDp - 84).coerceAtLeast(240)
        val onRight = isOnRight(anchorNow())
        mount(
            heightDp = minOf(rowsDp, maxRowsDp) + 58 + 20,
            wantsAboveBubble = true,
            // A long list scrolls under the finger, so there only its top line moves the box.
            dragFromTopDp = if (rowsDp > maxRowsDp || count > MAX_ROWS) 66 else null
        ) {
            PopBox(onRight) { ListContent(widthDp.dp, maxRowsDp.dp) }
        }
    }

    fun dismiss() = onMain { dismissNow() }

    // ───────────────────────────── content ─────────────────────────────

    /** Slides open from the side of the bubble. Smooth: it never grows too big and never bounces. */
    @Composable
    private fun PopBox(onRight: Boolean, content: @Composable () -> Unit) {
        val open = remember { Animatable(0f) }
        LaunchedEffect(Unit) { open.animateTo(1f, tween(520, easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f))) }
        Box(
            Modifier
                .graphicsLayer {
                    val v = open.value
                    alpha = (v * 3f).coerceIn(0f, 1f)
                    clip = v < 1f
                    shape = if (v < 1f) OpeningShape(v, onRight) else RectangleShape
                }
                .padding(10.dp)
        ) { content() }
    }

    @Composable
    private fun PillContent(talkId: String) {
        val talks by FailedDictationRetryManager.talks.collectAsState()
        val typed by FailedDictationRetryManager.typed.collectAsState()
        val retryingId by FailedDictationRetryManager.retryingId.collectAsState()
        val busy by FailedTalkRunner.busy.collectAsState()
        val problem by FailedTalkRunner.problem.collectAsState()
        var shakes by remember { mutableIntStateOf(0) }

        val text = typed[talkId]
        val words = problem?.takeIf { it.talkId == talkId }?.words
        val phase = when {
            text != null -> RetryPhase.Ready
            talkId in busy || retryingId == talkId -> RetryPhase.Typing
            words != null -> RetryPhase.Problem
            else -> RetryPhase.Failed
        }
        val gone = text == null && talks.none { it.id == talkId }

        LaunchedEffect(words) { if (words != null) shakes++ }
        LaunchedEffect(phase, gone, dragging) {
            when {
                gone -> dismissNow()
                dragging -> Unit
                phase == RetryPhase.Failed -> {
                    delay(AUTO_DISMISS_MS)
                    flyUpToNotification()
                }
                phase == RetryPhase.Ready -> {
                    delay(PASTE_MS)
                    dismissNow()
                }
                else -> Unit
            }
        }

        RetryPill(
            phase = phase,
            count = talks.size,
            problem = words.orEmpty(),
            onRetry = { FailedTalkRunner.retry(context, talkId, "pill", copy = true) },
            onSeeAll = { showList() },
            onPaste = {
                if (text != null) {
                    dismissNow()
                    paste(talkId, text)
                }
            },
            modifier = Modifier.shakeOn(shakes)
        )
    }

    @Composable
    private fun ListContent(width: Dp, maxRowsHeight: Dp) {
        val talks by FailedDictationRetryManager.talks.collectAsState()
        val typed by FailedDictationRetryManager.typed.collectAsState()
        val busy by FailedTalkRunner.busy.collectAsState()
        val playing by FailedTalkPlayer.playingId.collectAsState()

        // Every change starts the clock again. It never closes while a talk plays or is typed.
        LaunchedEffect(talks, typed, busy, playing, dragging) {
            if (busy.isEmpty() && playing == null && !dragging) {
                delay(LIST_IDLE_MS)
                flyUpToNotification()
            }
        }

        RetryTalkList(
            maxRowsHeight = maxRowsHeight,
            onClose = {
                FailedTalkPlayer.stop()
                val newest = FailedDictationRetryManager.talks.value.firstOrNull()
                if (newest != null) showPill(newest.id) else dismissNow()
            },
            onPaste = { id, text -> paste(id, text) },
            onAllGone = { dismissNow() },
            modifier = Modifier.width(width)
        )
    }

    /** Puts ONE text into the text box the user is in. With no text box, it is copied instead. */
    private fun paste(talkId: String, text: String) {
        scope.launch {
            val placed = FloatingTextInjector.injectReporting(context, text)
            if (placed !is RapchaTextInserter.InsertionResult.SuccessDirect) {
                FailedDictationRetryManager.copyToClipboard(context, text)
                runCatching { Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show() }
            }
            FailedDictationRetryManager.forgetTyped(talkId)
        }
    }

    // ───────────────────────────── window ─────────────────────────────

    private fun mount(
        heightDp: Int,
        wantsAboveBubble: Boolean,
        dragFromTopDp: Int?,
        content: @Composable () -> Unit
    ) {
        dismissNow()
        val wm = windowManager ?: return postNotification()
        ThemeRepository.init(context)

        val owner = FloatingOverlayLifecycleOwner().apply {
            onCreate()
            onStart()
            onResume()
        }
        val safeContext = plainFontContext(context)
        val root = DragBox(safeContext).apply {
            clipChildren = false
            clipToPadding = false
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        owner.attachToView(root)
        val compose = ComposeView(safeContext).apply {
            owner.attachToView(this)
            isFocusable = false
            isFocusableInTouchMode = false
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(owner))
            setContent {
                val dark by ThemeRepository.isDarkTheme.collectAsState()
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
                    MyApplicationTheme(darkTheme = dark, dynamicColor = true) { content() }
                }
            }
        }
        root.addView(
            compose,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val params = placeNextToBubble(heightDp, wantsAboveBubble)
        try {
            wm.addView(root, params)
            val now = Shown(root, compose, owner, params)
            shown = now
            val limitPx = dragFromTopDp?.let { it * context.resources.displayMetrics.density }
            root.canStart = { y -> shown === now && leaving == null && drag == null && (limitPx == null || y <= limitPx) }
            root.onStart = { startDrag(now) }
            root.onMove = { dx, dy, rawX, rawY -> drag?.move(dx, dy, rawX, rawY) }
            root.onEnd = { letGo -> drag?.end(letGo) }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not show the Retry box", t)
            release(compose, owner)
            postNotification()
        }
    }

    private fun placeNextToBubble(heightDp: Int, wantsAboveBubble: Boolean): WindowManager.LayoutParams {
        val anchor = anchorNow()
        val dm = context.resources.displayMetrics
        fun dp(v: Int): Int = (v * dm.density + 0.5f).toInt()
        val screenW = dm.widthPixels.coerceAtLeast(dp(320))
        val screenH = dm.heightPixels.coerceAtLeast(dp(320))
        val heightPx = dp(heightDp)
        val top = statusBarHeight(dp(28)) + dp(8)
        val lowest = (screenH - heightPx - dp(24)).coerceAtLeast(top)

        @Suppress("DEPRECATION")
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (isOnRight(anchor)) {
                gravity = Gravity.TOP or Gravity.END
                val bubbleLeft = anchor?.xPx ?: (screenW - dp(60))
                x = (screenW - bubbleLeft).coerceIn(0, dp(76))
            } else {
                gravity = Gravity.TOP or Gravity.START
                val bubbleRight = anchor?.let { it.xPx + it.widthPx } ?: dp(60)
                x = bubbleRight.coerceIn(0, dp(76))
            }
            y = when {
                anchor == null -> top + dp(80)
                // The list grows upwards from the bubble, so it does not cover the keyboard.
                wantsAboveBubble -> anchor.yPx + anchor.heightPx + dp(14) - heightPx
                else -> anchor.yPx + anchor.heightPx / 2 - heightPx / 2
            }.coerceIn(top, lowest)
            windowAnimations = 0
        }
    }

    private fun isOnRight(anchor: BubbleAnchor?): Boolean {
        if (anchor == null) return true
        val screenW = context.resources.displayMetrics.widthPixels
        return anchor.snappedToRight || anchor.xPx + anchor.widthPx / 2 > screenW / 2
    }

    /** Nobody tapped: the box glides up and fades, and the notification takes over. */
    private fun flyUpToNotification() {
        val now = shown ?: return
        if (leaving != null || drag != null) return
        FailedTalkPlayer.stop()
        val fromY = now.params.y
        val travel = (110 * context.resources.displayMetrics.density).toInt()
        leaving = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260L
            addUpdateListener {
                val f = it.animatedValue as Float
                now.root.alpha = 1f - f
                now.params.y = fromY - (travel * f * f).toInt()
                if (now.root.isAttachedToWindow) {
                    runCatching { windowManager?.updateViewLayout(now.root, now.params) }
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (shown === now) {
                        dismissNow()
                        postNotification()
                    }
                }
            })
            start()
        }
    }

    // ───────────────────────────── drag it away ─────────────────────────────

    private fun startDrag(now: Shown) {
        if (shown !== now || drag != null) return
        val wm = windowManager ?: return
        dragging = true
        drag = Drag(wm, now)
        now.root.tick(Tick.PickUp)
    }

    private fun dragFinished(cleared: Boolean) {
        drag = null
        dragging = false
        if (cleared) clearAway()
    }

    /** The user does not want the box now. Everything stays on Home, and nothing pops up again. */
    private fun clearAway() {
        FailedDictationAutoRetry.keepQuiet()
        FailedDictationRetryManager.typed.value.keys.forEach { FailedDictationRetryManager.forgetTyped(it) }
        FloatingNotificationManager.cancelDictationRetryNotification(context)
        dismissNow()
        runCatching { Toast.makeText(context, "Saved in Rapcha", Toast.LENGTH_SHORT).show() }
    }

    /** One drag, from the first move until the box is back in its place or cleared away. */
    private inner class Drag(private val wm: WindowManager, private val box: Shown) {
        private val density = context.resources.displayMetrics.density
        private val homeX = box.params.x
        private val homeY = box.params.y
        private val fromRight = box.params.gravity and Gravity.END == Gravity.END
        private val startLeft: Int
        private val startTop: Int
        private val circle = ClearCircle(context)
        private val circleX: Float
        private val circleY: Float
        private var circleShown = false

        private var moveX = 0f
        private var moveY = 0f

        /** 0 = the box follows the finger, 1 = the circle holds it. */
        private var held = 0f
        private var caught = false
        private var over = false
        private var anim: ValueAnimator? = null
        private val smallScale: Float

        init {
            val at = IntArray(2)
            box.root.getLocationOnScreen(at)
            startLeft = at[0]
            startTop = at[1]
            val widthDp = box.root.width / density
            smallScale = (130f / widthDp.coerceAtLeast(1f)).coerceIn(0.3f, 0.7f)
            val dm = context.resources.displayMetrics
            circleX = dm.widthPixels / 2f
            circleY = freeBottomPx() - 64f * density
            val sizePx = (CIRCLE_BOX_DP * density).toInt()
            @Suppress("DEPRECATION")
            val params = WindowManager.LayoutParams(
                sizePx,
                sizePx,
                box.params.type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (circleX - sizePx / 2f).toInt()
                y = (circleY - sizePx / 2f).toInt()
                windowAnimations = 0
            }
            circleShown = runCatching { wm.addView(circle, params) }
                .onFailure { Log.w(TAG, "Could not show the X circle", it) }
                .isSuccess
            circle.open()
        }

        /** The lowest free place: just above the keyboard, or near the bottom without a keyboard. */
        private fun freeBottomPx(): Float {
            val screenH = context.resources.displayMetrics.heightPixels.toFloat()
            val ime = FloatingBubbleManager.imeWindowState.value
            val realKeyboard = ime.isVisible && ime.heightPx > 120 * density && ime.topPx > screenH * 0.3f
            return if (realKeyboard) minOf(ime.topPx.toFloat(), screenH) else screenH - 40f * density
        }

        fun move(dx: Float, dy: Float, rawX: Float, rawY: Float) {
            if (over || shown !== box) return
            moveX = dx
            moveY = dy
            val boxX = startLeft + dx + box.root.width / 2f
            val boxY = startTop + dy + box.root.height / 2f
            val near = minOf(hypot(rawX - circleX, rawY - circleY), hypot(boxX - circleX, boxY - circleY))
            // Easy to get in, a bit harder to fall out, so it does not flicker at the edge.
            val inside = circleShown && near < (if (caught) 104f else 76f) * density
            if (inside != caught) {
                caught = inside
                circle.hold(inside)
                if (inside) box.root.tick(Tick.Light)
                run(from = held, to = if (inside) 1f else 0f, ms = 190L) { held = it; place() }
            } else {
                place()
            }
        }

        private fun place() {
            val h = box.root.height
            val heldLeft = circleX - box.root.width / 2f
            val heldTop = circleY - 26f * density - h * smallScale / 2f - h / 2f
            val left = lerp(startLeft + moveX, heldLeft, held)
            val top = lerp(startTop + moveY, heldTop, held)
            val scale = lerp(1f, smallScale, held)
            box.compose.scaleX = scale
            box.compose.scaleY = scale
            moveTo(left - startLeft, top - startTop)
        }

        private fun moveTo(dx: Float, dy: Float) {
            box.params.x = homeX + (if (fromRight) -dx else dx).roundToInt()
            box.params.y = homeY + dy.roundToInt()
            if (box.root.isAttachedToWindow) runCatching { wm.updateViewLayout(box.root, box.params) }
        }

        fun end(letGo: Boolean) {
            if (over) return
            over = true
            if (caught && letGo) fallIn() else springBack()
        }

        /** Into the circle, and gone. */
        private fun fallIn() {
            box.root.tick(Tick.Good)
            val fromScale = box.compose.scaleX
            val fromDy = (box.params.y - homeY).toFloat()
            val fromDx = (box.params.x - homeX).toFloat() * (if (fromRight) -1f else 1f)
            val toDy = circleY - box.root.height / 2f - startTop
            run(0f, 1f, 210L, onEnd = { close(cleared = true) }) { f ->
                box.compose.scaleX = lerp(fromScale, 0.05f, f)
                box.compose.scaleY = lerp(fromScale, 0.05f, f)
                box.compose.alpha = 1f - f * f
                moveTo(fromDx, lerp(fromDy, toDy, f))
            }
        }

        /** Not on the circle: back to its place next to the bubble. */
        private fun springBack() {
            circle.hold(false)
            val fromScale = box.compose.scaleX
            val fromDx = (box.params.x - homeX).toFloat() * (if (fromRight) -1f else 1f)
            val fromDy = (box.params.y - homeY).toFloat()
            circle.close {}
            run(0f, 1f, 340L, onEnd = { close(cleared = false) }) { f ->
                val back = OvershootInterpolator(1.1f).getInterpolation(f)
                val scale = lerp(fromScale, 1f, f)
                box.compose.scaleX = scale
                box.compose.scaleY = scale
                moveTo(fromDx * (1f - back), fromDy * (1f - back))
            }
        }

        private fun close(cleared: Boolean) {
            if (cleared) circle.close { removeCircle() } else removeCircle()
            if (drag === this) dragFinished(cleared)
        }

        /** The box went away while it was being dragged (for example a new talk started). */
        fun drop() {
            over = true
            anim?.let {
                it.removeAllListeners()
                it.removeAllUpdateListeners()
                it.cancel()
            }
            anim = null
            removeCircle()
        }

        private fun removeCircle() {
            if (!circleShown) return
            circleShown = false
            circle.visibility = View.GONE
            mainHandler.post { runCatching { wm.removeViewImmediate(circle) } }
        }

        private fun run(from: Float, to: Float, ms: Long, onEnd: () -> Unit = {}, step: (Float) -> Unit) {
            anim?.let {
                it.removeAllListeners()
                it.removeAllUpdateListeners()
                it.cancel()
            }
            anim = ValueAnimator.ofFloat(from, to).apply {
                duration = ms
                addUpdateListener { step(it.animatedValue as Float) }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) = onEnd()
                })
                start()
            }
        }
    }

    private fun dismissNow() {
        val old = shown
        shown = null
        pillTalkId = null
        drag?.drop()
        drag = null
        dragging = false
        leaving?.let {
            it.removeAllListeners()
            it.removeAllUpdateListeners()
            it.cancel()
        }
        leaving = null
        FailedTalkPlayer.stop()
        if (old == null) return
        // Later, not now: this can be called from inside the box's own content.
        old.root.visibility = View.GONE
        mainHandler.post {
            release(old.compose, old.owner)
            runCatching { windowManager?.removeViewImmediate(old.root) }
        }
    }

    private fun release(compose: ComposeView, owner: FloatingOverlayLifecycleOwner) {
        runCatching { compose.disposeComposition() }
        runCatching {
            owner.onPause()
            owner.onStop()
            owner.onDestroy()
        }
    }

    private fun postNotification() {
        FloatingNotificationManager.postDictationRetryNotification(
            context,
            FailedDictationRetryManager.talks.value
        )
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private fun plainFontContext(base: Context): Context {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return base
        return try {
            val config = Configuration(base.resources.configuration)
            config.fontWeightAdjustment = 0
            base.createConfigurationContext(config)
        } catch (_: Throwable) {
            base
        }
    }

    private fun statusBarHeight(fallbackPx: Int): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else fallbackPx
    }
}

private const val CIRCLE_BOX_DP = 112

/** The part of the box that can be seen while it opens: first a small round end next to the bubble. */
private class OpeningShape(private val open: Float, private val fromRight: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val edge = 10f * density.density
        val small = 60f * density.density
        val hidden = (size.width - edge - small).coerceAtLeast(0f) * (1f - open)
        val side = edge * (1f - open)
        val top = ((size.height - small) / 2f).coerceAtLeast(0f) * (1f - open)
        val r = 30f * density.density
        return Outline.Rounded(
            RoundRect(
                left = if (fromRight) hidden else side,
                top = top,
                right = size.width - if (fromRight) side else hidden,
                bottom = size.height - top,
                cornerRadius = CornerRadius(r, r)
            )
        )
    }
}

private fun lerp(a: Float, b: Float, f: Float): Float = a + (b - a) * f

/**
 * Lets the finger move the whole box from anywhere on it. A normal tap still reaches the buttons:
 * only when the finger really moves, the buttons get a "cancel" and the box follows the finger.
 */
internal class DragBox(context: Context) : FrameLayout(context) {
    var canStart: (yPx: Float) -> Boolean = { false }
    var onStart: () -> Unit = {}
    var onMove: (dx: Float, dy: Float, rawX: Float, rawY: Float) -> Unit = { _, _, _, _ -> }
    var onEnd: (letGo: Boolean) -> Unit = {}

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var allowed = false
    private var moving = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                moving = false
                allowed = canStart(event.y)
            }
            MotionEvent.ACTION_MOVE -> {
                if (allowed && !moving && hypot(event.rawX - downX, event.rawY - downY) > slop) {
                    moving = true
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    onStart()
                }
                if (moving) onMove(event.rawX - downX, event.rawY - downY, event.rawX, event.rawY)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (moving) {
                moving = false
                allowed = false
                onEnd(event.actionMasked == MotionEvent.ACTION_UP)
                return true
            }
        }
        if (moving) return true
        // "allowed" keeps the moves coming when the finger went down between two buttons.
        return super.dispatchTouchEvent(event) || allowed
    }
}

/** The round X at the bottom. It opens when a drag starts and gets bigger when it holds the box. */
internal class ClearCircle(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE61B1B1F.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3.2f * density
        strokeCap = Paint.Cap.ROUND
    }
    private var open = 0f
    private var held = 0f
    private var openAnim: ValueAnimator? = null
    private var holdAnim: ValueAnimator? = null

    fun open() {
        openAnim = animate(open, 1f, 260L, OvershootInterpolator(1.4f)) { open = it }
    }

    fun hold(on: Boolean) {
        holdAnim?.cancel()
        holdAnim = animate(held, if (on) 1f else 0f, 190L, OvershootInterpolator(1.8f)) { held = it }
    }

    fun close(after: () -> Unit) {
        openAnim?.cancel()
        openAnim = animate(open, 0f, 170L, AccelerateInterpolator()) { open = it }.apply {
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = after()
            })
        }
    }

    private fun animate(from: Float, to: Float, ms: Long, how: TimeInterpolator, set: (Float) -> Unit) =
        ValueAnimator.ofFloat(from, to).apply {
            duration = ms
            interpolator = how
            addUpdateListener {
                set(it.animatedValue as Float)
                invalidate()
            }
            start()
        }

    override fun onDraw(canvas: Canvas) {
        val size = open.coerceAtLeast(0f)
        if (size <= 0.01f) return
        val cx = width / 2f
        val cy = height / 2f
        val r = (30f + 13f * held) * density * size
        canvas.drawCircle(cx, cy, r, fill)
        canvas.drawCircle(cx, cy, r, ring)
        val arm = r * 0.27f
        canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, cross)
        canvas.drawLine(cx + arm, cy - arm, cx - arm, cy + arm, cross)
    }
}
