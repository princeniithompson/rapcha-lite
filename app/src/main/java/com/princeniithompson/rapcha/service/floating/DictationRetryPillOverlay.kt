package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import com.princeniithompson.rapcha.ui.theme.resolveThemeSeedColor

/**
 * Small floating Retry pill anchored right next to the bubble for [AUTO_DISMISS_MS] (8 seconds)
 * after a failed dictation. Works identically for every bubble style (Words, Mini, Pixel Glow).
 *
 * Uses a single Retry icon + one-word "Retry" label, stays non-focusable so keyboard/editor focus
 * is never stolen, and calls [onExpired] when the 8-second window ends so a notification can take
 * over.
 */
internal class DictationRetryPillOverlay(
    private val context: Context,
    private val onRetryClicked: (pendingId: String) -> Unit,
    private val onExpired: (pendingId: String) -> Unit
) {

    companion object {
        private const val TAG = "DictationRetryPill"
        const val AUTO_DISMISS_MS = 8_000L
        private const val ENTER_ANIM_MS = 140L
        private const val EXIT_ANIM_MS = 110L
    }

    data class BubbleAnchor(
        val xPx: Int,
        val yPx: Int,
        val widthPx: Int,
        val heightPx: Int,
        val snappedToRight: Boolean
    )

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var rootView: View? = null
    private var capsuleView: RetryCapsuleLayout? = null
    private var iconView: RetryArrowView? = null
    private var labelView: TextView? = null
    private var activePendingId: String? = null
    private var autoDismissRunnable: Runnable? = null
    private var countdownTickRunnable: Runnable? = null
    private var isRetryingState: Boolean = false
    private var remainingMs: Long = AUTO_DISMISS_MS
    private var countdownSegmentStartUptimeMs: Long = 0L

    val isShowing: Boolean
        get() = rootView != null

    fun show(pendingId: String, anchor: BubbleAnchor?) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { show(pendingId, anchor) }
            return
        }
        dismissInternal(animate = false, notifyExpired = false)

        val wm = windowManager ?: return
        val dm = context.resources.displayMetrics
        val density = dm.density
        fun dp(v: Float): Int = (v * density + 0.5f).toInt()

        val palette = resolveDynamicPalette()
        activePendingId = pendingId
        isRetryingState = false
        remainingMs = AUTO_DISMISS_MS

        val capsuleHeightPx = dp(44f)
        val pillRadiusPx = capsuleHeightPx / 2f
        val borderWidthPx = (1.25f * density).toInt().coerceAtLeast(1)

        val capsule = RetryCapsuleLayout(
            context = context,
            barColor = palette.lighterEdgeArgb,
            density = density
        ).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48f)
            setPadding(dp(14f), dp(8f), dp(15f), dp(8f))
            isClickable = true
            isFocusable = false
            contentDescription = "Retry failed dictation"
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = pillRadiusPx
                setColor(palette.pillFillArgb)
                setStroke(borderWidthPx, palette.pillBorderArgb)
            }
            elevation = 8f * density
            clipToOutline = true
            setOnClickListener {
                val id = activePendingId ?: return@setOnClickListener
                if (!isRetryingState) {
                    onRetryClicked(id)
                }
            }
        }

        val retryIcon = RetryArrowView(context, palette.pillTextArgb).apply {
            layoutParams = LinearLayout.LayoutParams(dp(17f), dp(17f)).apply {
                marginEnd = dp(6f)
            }
        }

        val retryLabel = TextView(context).apply {
            text = "Retry"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.pillTextArgb)
            includeFontPadding = false
            maxLines = 1
        }

        capsule.addView(retryIcon)
        capsule.addView(retryLabel)

        val wrapper = FrameLayout(context).apply {
            setPadding(dp(8f), dp(6f), dp(8f), dp(8f))
            clipChildren = false
            clipToPadding = false
            addView(
                capsule,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
        }

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val statusBarHeight = resolveStatusBarHeightPx(dp(28f))
        val screenW = dm.widthPixels.coerceAtLeast(dp(320f))
        val screenH = dm.heightPixels.coerceAtLeast(dp(480f))
        val approxPillH = dp(60f)
        val gapPx = dp(8f)

        val anchorOnRight = anchor?.let {
            it.snappedToRight || (it.xPx + it.widthPx / 2 > screenW / 2)
        } ?: true

        val resolvedY = if (anchor != null) {
            val bubbleCenterY = anchor.yPx + anchor.heightPx / 2
            (bubbleCenterY - approxPillH / 2).coerceIn(
                statusBarHeight + dp(12f),
                (screenH - approxPillH - dp(24f)).coerceAtLeast(statusBarHeight + dp(12f))
            )
        } else {
            statusBarHeight + dp(80f)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (anchorOnRight) {
                gravity = Gravity.TOP or Gravity.END
                val bubbleLeft = anchor?.xPx ?: (screenW - dp(68f))
                val distFromRightEdge = (screenW - bubbleLeft + gapPx).coerceIn(dp(12f), screenW / 2)
                x = distFromRightEdge
            } else {
                gravity = Gravity.TOP or Gravity.START
                val bubbleRight = anchor?.let { it.xPx + it.widthPx } ?: dp(68f)
                x = (bubbleRight + gapPx).coerceIn(dp(12f), screenW / 2)
            }
            y = resolvedY
        }

        try {
            wm.addView(wrapper, params)
            rootView = wrapper
            capsuleView = capsule
            iconView = retryIcon
            labelView = retryLabel
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to attach floating Retry pill", t)
            activePendingId = null
            return
        }

        capsule.alpha = 0f
        capsule.translationX = (if (anchorOnRight) dp(10f) else -dp(10f)).toFloat()
        capsule.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(ENTER_ANIM_MS)
            .setInterpolator(DecelerateInterpolator())
            .start()

        startCountdownWindow(AUTO_DISMISS_MS)
    }

    fun setRetrying(retrying: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { setRetrying(retrying) }
            return
        }
        if (rootView == null || isRetryingState == retrying) return
        isRetryingState = retrying
        iconView?.setSpinning(retrying)
        labelView?.text = if (retrying) "..." else "Retry"
        if (retrying) {
            pauseCountdownWindow()
        } else if (remainingMs > 0L) {
            startCountdownWindow(remainingMs.coerceAtLeast(1_500L))
        }
    }

    fun dismiss() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { dismiss() }
            return
        }
        dismissInternal(animate = false, notifyExpired = false)
    }

    private fun startCountdownWindow(durationMs: Long) {
        pauseCountdownWindow()
        val cappedDuration = durationMs.coerceIn(250L, AUTO_DISMISS_MS)
        remainingMs = cappedDuration
        countdownSegmentStartUptimeMs = SystemClock.uptimeMillis()

        val tickRunnable = object : Runnable {
            override fun run() {
                if (countdownTickRunnable !== this || rootView == null || isRetryingState) return
                val elapsed = (SystemClock.uptimeMillis() - countdownSegmentStartUptimeMs).coerceAtLeast(0L)
                val left = (cappedDuration - elapsed).coerceAtLeast(0L)
                remainingMs = left
                val fraction = (left.toFloat() / AUTO_DISMISS_MS.toFloat()).coerceIn(0f, 1f)
                capsuleView?.setCountdownFraction(fraction)
                if (left > 0L && rootView != null) {
                    mainHandler.postDelayed(this, 16L)
                }
            }
        }
        countdownTickRunnable = tickRunnable
        mainHandler.post(tickRunnable)

        val timeoutRunnable = Runnable {
            dismissInternal(animate = true, notifyExpired = true)
        }
        autoDismissRunnable = timeoutRunnable
        mainHandler.postDelayed(timeoutRunnable, cappedDuration)
    }

    private fun pauseCountdownWindow() {
        if (countdownSegmentStartUptimeMs > 0L && autoDismissRunnable != null) {
            val elapsed = (SystemClock.uptimeMillis() - countdownSegmentStartUptimeMs).coerceAtLeast(0L)
            remainingMs = (remainingMs - elapsed).coerceAtLeast(0L)
        }
        autoDismissRunnable?.let { mainHandler.removeCallbacks(it) }
        autoDismissRunnable = null
        countdownTickRunnable?.let { mainHandler.removeCallbacks(it) }
        countdownTickRunnable = null
    }

    private fun dismissInternal(animate: Boolean, notifyExpired: Boolean) {
        autoDismissRunnable?.let { mainHandler.removeCallbacks(it) }
        autoDismissRunnable = null
        countdownTickRunnable?.let { mainHandler.removeCallbacks(it) }
        countdownTickRunnable = null
        iconView?.setSpinning(false)

        val expiredId = activePendingId
        activePendingId = null
        isRetryingState = false

        val view = rootView ?: return
        rootView = null
        capsuleView = null
        iconView = null
        labelView = null

        if (notifyExpired && expiredId != null) {
            onExpired(expiredId)
        }

        val removeNow = {
            try {
                windowManager?.removeViewImmediate(view)
            } catch (_: Throwable) {
                try {
                    windowManager?.removeView(view)
                } catch (_: Throwable) {
                }
            }
        }

        if (!animate || !view.isAttachedToWindow) {
            view.animate().cancel()
            removeNow()
        } else {
            view.animate().cancel()
            view.animate()
                .alpha(0f)
                .setDuration(EXIT_ANIM_MS)
                .withEndAction { removeNow() }
                .start()
        }
    }

    private fun resolveDynamicPalette(): DynamicShieldPalette {
        val seedArgb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                context.getColor(android.R.color.system_accent1_500)
            } catch (_: Throwable) {
                resolveThemeSeedColor(context, dynamicColor = true).toArgb()
            }
        } else {
            resolveThemeSeedColor(context, dynamicColor = true).toArgb()
        }
        return DynamicShieldPalette.fromSeedArgb(seedArgb)
    }

    private fun resolveStatusBarHeightPx(fallbackPx: Int): Int {
        val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) context.resources.getDimensionPixelSize(resId) else fallbackPx
    }

    private class RetryCapsuleLayout(
        context: Context,
        barColor: Int,
        private val density: Float
    ) : LinearLayout(context) {
        private var fraction: Float = 1f
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = DynamicShieldPalette.withAlpha(barColor, 0xE6)
            style = Paint.Style.FILL
        }
        private val barRect = RectF()

        fun setCountdownFraction(next: Float) {
            val clamped = next.coerceIn(0f, 1f)
            if (clamped != fraction) {
                fraction = clamped
                invalidate()
            }
        }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            if (fraction <= 0f || width <= 0 || height <= 0) return
            val insetX = 14f * density
            val usableW = (width - insetX * 2f).coerceAtLeast(0f)
            if (usableW <= 0f) return
            val barH = (2.2f * density).coerceAtLeast(2f)
            val bottomPad = 2.2f * density
            val barRadius = barH / 2f
            barRect.set(
                insetX,
                height - bottomPad - barH,
                insetX + usableW * fraction,
                height - bottomPad
            )
            canvas.drawRoundRect(barRect, barRadius, barRadius, barPaint)
        }
    }

    /** Crisp circular refresh/retry arrow drawn directly on Canvas; spins smoothly while retrying. */
    private class RetryArrowView(context: Context, color: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val arcRect = RectF()
        private val arrowPath = Path()
        private var spinning = false
        private var angleDeg = 0f
        private val spinTick = object : Runnable {
            override fun run() {
                if (!spinning) return
                angleDeg = (angleDeg + 14f) % 360f
                invalidate()
                postOnAnimation(this)
            }
        }

        fun setSpinning(active: Boolean) {
            if (spinning == active) return
            spinning = active
            removeCallbacks(spinTick)
            if (active) {
                postOnAnimation(spinTick)
            } else {
                angleDeg = 0f
                invalidate()
            }
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            spinning = false
            removeCallbacks(spinTick)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val stroke = (w * 0.13f).coerceAtLeast(2f)
            paint.strokeWidth = stroke
            val pad = stroke * 1.15f
            arcRect.set(pad, pad, w - pad, h - pad)

            canvas.save()
            if (spinning) {
                canvas.rotate(angleDeg, w / 2f, h / 2f)
            }
            canvas.drawArc(arcRect, -45f, 285f, false, paint)

            if (!spinning) {
                val tipX = w - pad * 1.05f
                val tipY = h * 0.30f
                val head = w * 0.21f
                arrowPath.reset()
                arrowPath.moveTo(tipX - head, tipY - head * 0.15f)
                arrowPath.lineTo(tipX, tipY)
                arrowPath.lineTo(tipX - head * 0.15f, tipY - head)
                canvas.drawPath(arrowPath, paint)
            }
            canvas.restore()
        }
    }
}
