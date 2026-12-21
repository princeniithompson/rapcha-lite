package com.princeniithompson.rapcha.service.autokey

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * Compact floating status pill shown ONLY while Automatic (Beta) is running in the user's browser.
 * Shows a 1–2 word status (e.g. "Opening", "Sign in", "Finding", "Copying") and an always-tappable
 * 48dp Stop button so the user is always in full control.
 */
internal class AutoKeyFloatingPillOverlay(
    context: Context,
    private val onStopRequested: () -> Unit
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager

    private var rootView: LinearLayout? = null
    private var spinnerView: ProgressBar? = null
    private var pauseDotView: View? = null
    private var statusTextView: TextView? = null
    private var isShowing = false

    fun show(initialLabel: String, isPausedForSignIn: Boolean = false) {
        mainHandler.post {
            if (!Settings.canDrawOverlays(appContext) || windowManager == null) return@post
            if (isShowing && rootView != null) {
                applyState(initialLabel, isPausedForSignIn)
                return@post
            }
            val pill = buildPillView(initialLabel, isPausedForSignIn)
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(48)
            }
            try {
                windowManager.addView(pill, lp)
                rootView = pill
                isShowing = true
            } catch (_: Throwable) {
                rootView = null
                isShowing = false
            }
        }
    }

    fun updateStatus(label: String, isPausedForSignIn: Boolean = false) {
        mainHandler.post {
            if (!isShowing || rootView == null) return@post
            applyState(label, isPausedForSignIn)
        }
    }

    fun dismiss() {
        mainHandler.post {
            val view = rootView ?: return@post
            rootView = null
            spinnerView = null
            pauseDotView = null
            statusTextView = null
            isShowing = false
            try {
                windowManager?.removeView(view)
            } catch (_: Throwable) {
            }
        }
    }

    private fun applyState(label: String, isPausedForSignIn: Boolean) {
        statusTextView?.text = label.ifBlank { "Working" }
        spinnerView?.visibility = if (isPausedForSignIn) View.GONE else View.VISIBLE
        pauseDotView?.visibility = if (isPausedForSignIn) View.VISIBLE else View.GONE
    }

    private fun buildPillView(initialLabel: String, isPausedForSignIn: Boolean): LinearLayout {
        val pillBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(Color.parseColor("#FFFFFF"))
            setStroke(dp(1), Color.parseColor("#CBD5E1"))
        }

        val container = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg
            elevation = dp(8).toFloat()
            setPadding(dp(14), dp(4), dp(6), dp(4))
        }

        val spinner = ProgressBar(appContext, null, android.R.attr.progressBarStyleSmall).apply {
            isIndeterminate = true
            visibility = if (isPausedForSignIn) View.GONE else View.VISIBLE
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                marginEnd = dp(8)
            }
        }

        val pauseDot = View(appContext).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#EA580C"))
            }
            visibility = if (isPausedForSignIn) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply {
                marginEnd = dp(8)
            }
        }

        val statusTv = TextView(appContext).apply {
            text = initialLabel.ifBlank { "Working" }
            setTextColor(Color.parseColor("#0F172A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(10)
            }
        }

        val stopBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(Color.parseColor("#DC2626"))
        }

        val stopBtn = TextView(appContext).apply {
            text = "Stop"
            contentDescription = "Stop automatic key setup"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = stopBg
            minHeight = dp(48)
            minWidth = dp(64)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            isClickable = true
            isFocusable = true
            setOnClickListener { onStopRequested() }
        }

        container.addView(spinner)
        container.addView(pauseDot)
        container.addView(statusTv)
        container.addView(stopBtn)

        spinnerView = spinner
        pauseDotView = pauseDot
        statusTextView = statusTv
        return container
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            appContext.resources.displayMetrics
        ).toInt()
}
