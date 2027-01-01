package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.data.ThemeRepository
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import kotlin.math.max
import kotlin.math.min

/**
 * After Insert the answer flies as a small card from the one box into the text field, so the user sees
 * where his words went. It is only a picture: it takes no touch, and it is gone after [FLY_MS].
 */
internal class AnswerFlight(private val context: Context) {
    companion object {
        private const val TAG = "AnswerFlight"
        const val FLY_MS = 620

        /** The words go into the field a little before the card lands, because the other app needs a moment. */
        const val LANDS_MS = 420L

        private const val SIDE_DP = 20f
        private const val HOP_DP = 8f
        private const val HIGHEST_CARD_DP = 130f
    }

    private class Flying(val root: FrameLayout, val compose: ComposeView, val owner: FloatingOverlayLifecycleOwner)

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var flying: Flying? = null
    private val landed = Runnable { stop() }

    /** Both places are the top of the card, in pixels on the screen. */
    fun fly(text: String, fromPx: Int, toPx: Int) {
        stop()
        val wm = windowManager ?: return
        ThemeRepository.init(context)
        val density = context.resources.displayMetrics.density
        val windowTop = min(fromPx, toPx) - ((HOP_DP + 2f) * density).toInt()
        val windowHeight = max(fromPx, toPx) - windowTop + (HIGHEST_CARD_DP * density).toInt()

        val owner = FloatingOverlayLifecycleOwner().apply {
            onCreate()
            onStart()
            onResume()
        }
        val safeContext = plainFontContext(context)
        val root = FrameLayout(safeContext).apply {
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
                val now = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(now.density, fontScale = 1f)) {
                    MyApplicationTheme(darkTheme = dark, dynamicColor = true) {
                        // The box around it lets the card be only as high as its words.
                        Box(Modifier.fillMaxSize()) {
                            Card(text, from = (fromPx - windowTop).toFloat(), to = (toPx - windowTop).toFloat())
                        }
                    }
                }
            }
        }
        root.addView(
            compose,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        @Suppress("DEPRECATION")
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            windowHeight,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = windowTop
            windowAnimations = 0
            standStill()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val now = Flying(root, compose, owner)
        try {
            wm.addView(root, params)
        } catch (t: Throwable) {
            Log.w(TAG, "The card could not fly: ${t.javaClass.simpleName}")
            takeDown(now)
            return
        }
        flying = now
        mainHandler.postDelayed(landed, FLY_MS + 40L)
    }

    fun stop() {
        mainHandler.removeCallbacks(landed)
        flying?.let { takeDown(it) }
        flying = null
    }

    private fun takeDown(old: Flying) {
        try {
            old.compose.disposeComposition()
        } catch (_: Throwable) {
        }
        try {
            windowManager?.removeViewImmediate(old.root)
        } catch (_: Throwable) {
            try {
                windowManager?.removeView(old.root)
            } catch (_: Throwable) {
            }
        }
        try {
            old.owner.onPause()
            old.owner.onStop()
            old.owner.onDestroy()
        } catch (_: Throwable) {
        }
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

    /** First a tiny hop up, then down into the field. */
    @Composable
    private fun Card(text: String, from: Float, to: Float) {
        val colors = rememberOneBoxColors()
        val way = remember { Animatable(0f) }
        LaunchedEffect(Unit) { way.animateTo(1f, tween(FLY_MS, easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f))) }
        Text(
            text = text,
            style = RapchaType.Soft.copy(fontSize = 15.sp, lineHeight = 21.sp),
            color = colors.onTray,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = SIDE_DP.dp)
                .graphicsLayer {
                    val t = way.value
                    val hop = HOP_DP.dp.toPx()
                    val fall = ((t - 0.25f) / 0.75f).coerceIn(0f, 1f)
                    translationY = if (t < 0.25f) from - hop * (t / 0.25f) else from - hop + (to - from + hop) * fall
                    scaleX = 1f - 0.04f * fall
                    scaleY = 1f - 0.04f * fall
                    // At the end it melts into the field, where the same words stand now.
                    alpha = if (t < 0.9f) 1f - 0.1f * t else ((1f - t) / 0.1f).coerceIn(0f, 1f) * 0.9f
                }
                .background(colors.tray, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 9.dp)
        )
    }
}
