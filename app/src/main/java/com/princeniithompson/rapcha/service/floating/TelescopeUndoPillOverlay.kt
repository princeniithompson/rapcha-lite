package com.princeniithompson.rapcha.service.floating

import android.animation.ValueAnimator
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
import android.view.Choreographer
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
 * Ultra-lightweight, tightly proportioned floating Undo pill shown for at most [AUTO_DISMISS_MS]
 * (5 seconds) right after:
 * 1. The magnifier (Telescope) replaces text in an editable field (`Undo`), OR
 * 2. The magnifier card is accidentally dismissed with an unhandled generated result and falls
 *    back to the clipboard (`Copied · Undo`).
 *
 * Design notes:
 * - Pure Android Views + Canvas-drawn countdown bar inside [PillCapsuleLayout.dispatchDraw] so
 *   the pill wraps TIGHTLY around its icon, label, and dismiss button with zero empty trailing space.
 * - Uses Rapcha's exact [DynamicShieldPalette] (deep solid fill + bright dynamic border) so it
 *   pops cleanly on both dark WhatsApp and bright Google Keep without distracting or blocking typing.
 * - Strictly non-focusable (`FLAG_NOT_FOCUSABLE`) so the underlying editor and keyboard keep focus.
 * - Hard maximum lifetime of 5,000ms (never longer).
 */
internal class TelescopeUndoPillOverlay(
    private val context: Context,
    private val onUndoClicked: (snapshotId: String) -> Unit,
    private val onDismissedWithoutUndo: (snapshotId: String) -> Unit = {}
) {

    companion object {
        private const val TAG = "TelescopeUndoPill"
        const val AUTO_DISMISS_MS = 5_000L
        private const val ENTER_ANIM_MS = 140L
        private const val EXIT_ANIM_MS = 110L
    }

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var rootView: View? = null
    private var countdownTickRunnable: Runnable? = null
    private var activeSnapshotId: String? = null
    private var autoDismissRunnable: Runnable? = null

    val isShowing: Boolean
        get() = rootView != null

    fun show(snapshot: TelescopeReplaceUndoManager.UndoSnapshot) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { show(snapshot) }
            return
        }
        dismissInternal(animate = false, notifyDismissed = false)

        val wm = windowManager ?: return
        val density = context.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * density + 0.5f).toInt()

        val palette = resolveDynamicPalette()
        activeSnapshotId = snapshot.id

        val isRestoreCard = snapshot.kind == TelescopeReplaceUndoManager.UndoKind.RESTORE_CARD
        val labelText = if (isRestoreCard) "Restore" else "Undo"
        val undoDescription = if (isRestoreCard) {
            "Restore dismissed Telescope result"
        } else {
            "Undo text replacement"
        }

        val capsuleHeightPx = dp(44f)
        val pillRadiusPx = capsuleHeightPx / 2f
        val borderWidthPx = (1.25f * density).toInt().coerceAtLeast(1)

        // Tight horizontal pill capsule — countdown line is drawn inside dispatchDraw so no
        // MATCH_PARENT child can ever stretch the pill wider than its actual buttons.
        val capsule = PillCapsuleLayout(
            context = context,
            barColor = palette.lighterEdgeArgb,
            density = density
        ).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = capsuleHeightPx
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = pillRadiusPx
                setColor(palette.pillFillArgb)
                setStroke(borderWidthPx, palette.pillBorderArgb)
            }
            elevation = 8f * density
            clipToOutline = true
        }

        // Primary Undo / Restore tap target
        val undoButton = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = capsuleHeightPx
            setPadding(dp(15f), dp(8f), dp(13f), dp(8f))
            isClickable = true
            isFocusable = false
            contentDescription = undoDescription
            setOnClickListener {
                val id = activeSnapshotId ?: return@setOnClickListener
                dismissInternal(animate = true, notifyDismissed = false)
                onUndoClicked(id)
            }
        }

        val undoIcon = UndoArrowView(context, palette.pillTextArgb).apply {
            layoutParams = LinearLayout.LayoutParams(dp(17f), dp(17f)).apply {
                marginEnd = dp(7f)
            }
        }

        val undoLabel = TextView(context).apply {
            text = labelText
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.pillTextArgb)
            includeFontPadding = false
            maxLines = 1
        }

        undoButton.addView(undoIcon)
        undoButton.addView(undoLabel)

        // Hairline divider between Undo and ×
        val divider = View(context).apply {
            setBackgroundColor(palette.pillDividerArgb)
            layoutParams = LinearLayout.LayoutParams(dp(1f).coerceAtLeast(1), dp(18f))
        }

        // Compact balanced × dismiss button (optically centered in curved right cap)
        val closeButton = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40f), capsuleHeightPx)
            setPadding(0, 0, dp(2f), 0)
            isClickable = true
            isFocusable = false
            contentDescription = "Dismiss undo"
            setOnClickListener {
                dismissInternal(animate = true, notifyDismissed = true)
            }
        }
        val closeIcon = CloseCrossView(context, palette.pillMutedTextArgb).apply {
            layoutParams = FrameLayout.LayoutParams(dp(13f), dp(13f), Gravity.CENTER)
        }
        closeButton.addView(closeIcon)

        capsule.addView(undoButton)
        capsule.addView(divider)
        capsule.addView(closeButton)

        // Outer wrapper gives room for elevation shadow and smooth entrance animation
        val wrapper = FrameLayout(context).apply {
            setPadding(dp(10f), dp(4f), dp(10f), dp(10f))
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
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = statusBarHeight + dp(12f)
        }

        try {
            wm.addView(wrapper, params)
            rootView = wrapper
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to attach floating Undo pill", t)
            activeSnapshotId = null
            return
        }

        // Smooth lightweight entrance animation
        capsule.alpha = 0f
        capsule.translationY = -dp(10f).toFloat()
        capsule.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(ENTER_ANIM_MS)
            .setInterpolator(DecelerateInterpolator())
            .start()

        // Smooth bottom countdown bar spanning strictly AUTO_DISMISS_MS (5s), driven by
        // wall-clock Handler ticks so it stays smooth even when Reduce animations is enabled.
        val countdownStartUptimeMs = SystemClock.uptimeMillis()
        capsule.setCountdownFraction(1f)
        val tickRunnable = object : Runnable {
            override fun run() {
                if (countdownTickRunnable !== this || rootView == null) return
                val elapsed = (SystemClock.uptimeMillis() - countdownStartUptimeMs).coerceAtLeast(0L)
                val fraction = (1f - elapsed.toFloat() / AUTO_DISMISS_MS.toFloat()).coerceIn(0f, 1f)
                capsule.setCountdownFraction(fraction)
                if (fraction > 0f && rootView != null) {
                    mainHandler.postDelayed(this, 16L)
                }
            }
        }
        countdownTickRunnable = tickRunnable
        mainHandler.postDelayed(tickRunnable, 16L)

        // Hard 5-second max timeout (never stays longer than 5,000ms)
        val timeoutRunnable = Runnable {
            dismissInternal(animate = true, notifyDismissed = true)
        }
        autoDismissRunnable = timeoutRunnable
        mainHandler.postDelayed(timeoutRunnable, AUTO_DISMISS_MS)
    }

    fun dismiss() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { dismiss() }
            return
        }
        dismissInternal(animate = false, notifyDismissed = false)
    }

    private fun dismissInternal(animate: Boolean, notifyDismissed: Boolean) {
        autoDismissRunnable?.let { mainHandler.removeCallbacks(it) }
        autoDismissRunnable = null
        countdownTickRunnable?.let { mainHandler.removeCallbacks(it) }
        countdownTickRunnable = null

        val dismissedId = activeSnapshotId
        activeSnapshotId = null

        val view = rootView ?: return
        rootView = null

        if (notifyDismissed && dismissedId != null) {
            onDismissedWithoutUndo(dismissedId)
        }

        val removeNow = {
            try {
                windowManager?.removeViewImmediate(view)
            } catch (_: Throwable) {
                try {
                    windowManager?.removeView(view)
                } catch (_: Throwable) {}
            }
        }

        if (!animate || !view.isAttachedToWindow) {
            view.animate().cancel()
            removeNow()
        } else {
            val density = context.resources.displayMetrics.density
            view.animate().cancel()
            view.animate()
                .alpha(0f)
                .translationY(-10f * density)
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

    /**
     * Tight horizontal pill layout that draws a subtle rounded bottom countdown indicator inside
     * its measured bounds without inflating width.
     */
    private class PillCapsuleLayout(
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
            val insetX = 16f * density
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

    /** Crisp curved left-return Undo arrow drawn directly on Canvas (zero drawable inflation). */
    private class UndoArrowView(context: Context, color: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            paint.strokeWidth = (w * 0.12f).coerceAtLeast(2f)

            path.reset()
            path.moveTo(w * 0.20f, h * 0.36f)
            path.lineTo(w * 0.58f, h * 0.36f)
            path.cubicTo(w * 0.86f, h * 0.36f, w * 0.86f, h * 0.78f, w * 0.56f, h * 0.78f)
            path.lineTo(w * 0.28f, h * 0.78f)
            canvas.drawPath(path, paint)

            path.reset()
            path.moveTo(w * 0.38f, h * 0.18f)
            path.lineTo(w * 0.18f, h * 0.36f)
            path.lineTo(w * 0.38f, h * 0.54f)
            canvas.drawPath(path, paint)
        }
    }

    /** Crisp × dismiss icon drawn directly on Canvas. */
    private class CloseCrossView(context: Context, color: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            paint.strokeWidth = (w * 0.145f).coerceAtLeast(2f)
            val pad = w * 0.18f
            canvas.drawLine(pad, pad, w - pad, h - pad, paint)
            canvas.drawLine(w - pad, pad, pad, h - pad, paint)
        }
    }
}
