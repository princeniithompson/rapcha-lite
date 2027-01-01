package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.WindowInsets
import android.view.WindowManager
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.service.RapchaAccessibilityService
import kotlin.math.max

/** Where the text field was when somebody looked, and where the keyboard began then (0 = closed). */
internal data class TextFieldPlace(val bounds: Rect, val keyboardTopPx: Int, val seenAtMs: Long)

/**
 * The part of the screen that is free for the one box and its little pill: below the clock, above the
 * keyboard and above the text field.
 */
internal class FreeScreen(private val context: Context) {
    data class Space(val top: Int, val bottom: Int)

    private companion object {
        const val LEAVING_MS = 1_500L
    }

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager

    /** We closed the keyboard ourselves, but Android has not told us yet. Counts for a short time only. */
    private var keyboardLeavesUntilMs = 0L

    private val density: Float
        get() = context.resources.displayMetrics.density

    /** True: we just closed the keyboard. The box goes straight to its place, and not first above the keyboard. */
    fun keyboardIsLeaving(leaves: Boolean) {
        keyboardLeavesUntilMs = if (leaves) SystemClock.elapsedRealtime() + LEAVING_MS else 0L
    }

    fun space(picked: ScreenRectPx?): Space {
        val (width, height) = sizePx()
        val (top, bottomInset) = insetsPx()
        val keyboard = FloatingBubbleManager.imeWindowState.value
        if (!keyboard.isVisible) keyboardLeavesUntilMs = 0L
        val leaves = SystemClock.elapsedRealtime() < keyboardLeavesUntilMs
        val keyboardTop = if (keyboard.isVisible && !leaves) keyboard.topPx else 0
        val bottom = OneBoxRules.freeBottom(
            top = top,
            screenBottom = height - bottomInset,
            keyboardTop = keyboardTop,
            field = ExpandedOverlayLayoutMath.sanitizeFocusedFieldBounds(
                focusedFieldBounds = textField(keyboardTop, height - bottomBarPx()),
                screenWidthPx = width,
                screenHeightPx = height
            ),
            picked = picked,
            density = density
        )
        return Space(top, max(bottom, top + (OneBoxRules.REST_HEIGHT_DP * density).toInt()))
    }

    /** The top of the text field, or null when there is none. */
    fun fieldTopPx(): Int? {
        val (width, height) = sizePx()
        val keyboard = FloatingBubbleManager.imeWindowState.value
        return ExpandedOverlayLayoutMath.sanitizeFocusedFieldBounds(
            focusedFieldBounds = textField(if (keyboard.isVisible) keyboard.topPx else 0, height - bottomBarPx()),
            screenWidthPx = width,
            screenHeightPx = height
        )?.top
    }

    /**
     * The text field of the app below. We know it from two sides: from the last time the screen was read,
     * and from the field the user types in. The newest look wins.
     */
    private fun textField(keyboardTop: Int, screenFloor: Int): ScreenRectPx? {
        val read = RapchaAccessibilityService.instance?.textField
        val typing = FloatingBubbleManager.focusedFieldBounds.value
        val typingIsNewer = typing != null &&
            (read == null || FloatingBubbleManager.focusedFieldSeenAtMs > read.seenAtMs)
        if (typing != null && typingIsNewer && (keyboardTop > 0 || read == null)) {
            return ScreenRectPx(typing.left, typing.top, typing.right, typing.bottom)
        }
        if (read == null) return null
        return OneBoxRules.fieldNow(
            field = ScreenRectPx(read.bounds.left, read.bounds.top, read.bounds.right, read.bounds.bottom),
            keyboardTopThen = read.keyboardTopPx,
            keyboardTopNow = keyboardTop,
            screenFloor = screenFloor
        )
    }

    fun sizePx(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val bounds = windowManager?.currentWindowMetrics?.bounds
                if (bounds != null && bounds.width() > 0 && bounds.height() > 0) return bounds.width() to bounds.height()
            } catch (_: Throwable) {
            }
        }
        val dm = context.resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    private fun bottomBarPx(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val insets = windowManager?.currentWindowMetrics?.windowInsets
                    ?.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
                if (insets != null) return insets.bottom
            } catch (_: Throwable) {
            }
        }
        return systemSizePx("navigation_bar_height", 0)
    }

    /** The clock on top and the buttons of the phone at the bottom, each with 8 dp of air. */
    private fun insetsPx(): Pair<Int, Int> {
        val (width, height) = sizePx()
        val leastTop = ((if (width > height) 8 else 36) * density).toInt()
        val leastBottom = (16 * density).toInt()
        val air = (8 * density).toInt()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val insets = windowManager?.currentWindowMetrics?.windowInsets
                    ?.getInsetsIgnoringVisibility(
                        WindowInsets.Type.statusBars() or
                            WindowInsets.Type.displayCutout() or
                            WindowInsets.Type.navigationBars()
                    )
                if (insets != null) return (max(insets.top, leastTop) + air) to (max(insets.bottom, leastBottom) + air)
            } catch (_: Throwable) {
            }
        }
        return (max(systemSizePx("status_bar_height", leastTop), leastTop) + air) to (max(bottomBarPx(), leastBottom) + air)
    }

    private fun systemSizePx(name: String, otherwise: Int): Int {
        val id = context.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else otherwise
    }
}
