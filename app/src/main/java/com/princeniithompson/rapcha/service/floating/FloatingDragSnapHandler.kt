package com.princeniithompson.rapcha.service.floating

import android.animation.TimeInterpolator
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

internal object OverlayDisplayMetrics {
    fun screenSizePx(context: Context, windowManager: WindowManager? = null): Pair<Int, Int> {
        val wm = windowManager ?: (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val bounds = wm?.currentWindowMetrics?.bounds
                if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width() to bounds.height()
                }
            } catch (_: Throwable) {
            }
        }
        val dm = context.resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }
}

internal object CollapsedBubbleBoundsMath {
    fun restingX(
        screenWidthPx: Int,
        windowSizePx: Int,
        density: Float,
        snappedToRight: Boolean
    ): Int {
        val windowPaddingPx = (BubbleChromeGeometry.WINDOW_PADDING_DP * density).toInt()
        val edgeMarginPx = (BubbleChromeGeometry.EDGE_MARGIN_DP * density).toInt()
        val maxValidX = (screenWidthPx - windowSizePx).coerceAtLeast(0)
        return if (snappedToRight) {
            (screenWidthPx - windowSizePx - edgeMarginPx + windowPaddingPx).coerceIn(0, maxValidX)
        } else {
            (edgeMarginPx - windowPaddingPx).coerceIn(0, maxValidX)
        }
    }

    fun tuckedX(
        screenWidthPx: Int,
        windowSizePx: Int,
        snappedToRight: Boolean
    ): Int {
        return if (snappedToRight) {
            screenWidthPx - (windowSizePx / 2)
        } else {
            -(windowSizePx / 2)
        }
    }

    fun clampY(
        currentY: Int,
        windowHeightPx: Int,
        screenHeightPx: Int,
        density: Float
    ): Int {
        val topY = (36 * density).toInt()
        val maxY = (screenHeightPx - windowHeightPx - (16 * density).toInt()).coerceAtLeast(topY)
        return currentY.coerceIn(topY, maxY)
    }

    fun clampForDisplayChange(
        currentY: Int,
        windowSizePx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        density: Float,
        snappedToRight: Boolean,
        halfTucked: Boolean
    ): Pair<Int, Int> {
        val nextX = if (halfTucked) {
            tuckedX(screenWidthPx, windowSizePx, snappedToRight)
        } else {
            restingX(screenWidthPx, windowSizePx, density, snappedToRight)
        }
        val nextY = clampY(currentY, windowSizePx, screenHeightPx, density)
        return nextX to nextY
    }
}

object OverlayVerticalPositionMath {
    fun resolveY(
        savedY: Int,
        imeTopPx: Int,
        savedOffsetAboveImePx: Int,
        windowHeightPx: Int,
        topY: Int,
        fallbackMaxY: Int,
        minGapAboveImePx: Int
    ): Int {
        val safeMaxY = fallbackMaxY.coerceAtLeast(topY)
        if (imeTopPx > 0) {
            val safeMinGap = minGapAboveImePx.coerceAtLeast(0)
            val effectiveOffset = savedOffsetAboveImePx.coerceAtLeast(safeMinGap)
            val maxAboveKeyboardY = (imeTopPx - safeMinGap - windowHeightPx).coerceAtLeast(topY)
            val desiredY = imeTopPx - effectiveOffset - windowHeightPx
            return desiredY.coerceIn(topY, minOf(safeMaxY, maxAboveKeyboardY))
        }
        return savedY.coerceIn(topY, safeMaxY)
    }
}

/**
 * Pure positioning math for Pixel Glow's constant-width docked vs. compact-IME-aware vs.
 * free-floating states:
 * - Always maintains the exact same constant window width (`min(screenWidth - 2*margin, maxWidth)`)
 *   whether docked above a full keyboard or floating anywhere on screen.
 * - Full keyboard visible (`imeHeight >= fullKeyboardMinHeightPx`): locked directly above
 *   `imeTopPx` with dragging disabled; never overwrites saved floating ratios.
 * - Compact/floating IME bar visible (`compactImeMinHeightPx <= imeHeight < fullKeyboardMinHeightPx`):
 *   stays draggable at preferred floating position if clear of the IME bar, or shifts cleanly
 *   below (when IME is near the top) / above (when IME is lower) so neither bar ever overlaps.
 * - No IME visible: top-of-screen default on first try (`!hasCustomFloatPos`), or exact remembered
 *   floating position (`hasCustomFloatPos`) independent of the collapsed Lifesaver ring.
 */
object PixelGlowPositionMath {
    enum class AnchorMode {
        DOCKED_FULL_IME,
        FLOATING_CLEAR_OF_COMPACT_IME,
        FLOATING_FREE
    }

    data class FloatBounds(
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int
    )

    data class WindowPlacement(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val isDraggable: Boolean = true,
        val mode: AnchorMode = AnchorMode.FLOATING_FREE
    )

    fun computeConstantPillWidthPx(
        screenWidthPx: Int,
        horizontalMarginPx: Int,
        maxPillWidthPx: Int
    ): Int {
        val safeMargin = horizontalMarginPx.coerceAtLeast(0)
        val available = (screenWidthPx - 2 * safeMargin).coerceAtLeast(1)
        return minOf(available, maxPillWidthPx.coerceAtLeast(1))
    }

    fun computeFloatBounds(
        screenWidthPx: Int,
        screenHeightPx: Int,
        floatWidthPx: Int,
        windowHeightPx: Int,
        horizontalMarginPx: Int,
        topInsetPx: Int,
        bottomInsetPx: Int
    ): FloatBounds {
        val safeMargin = horizontalMarginPx.coerceAtLeast(0)
        val rawMaxX = (screenWidthPx - floatWidthPx - safeMargin).coerceAtLeast(0)
        val minX = minOf(safeMargin, rawMaxX)
        val maxX = maxOf(minX, rawMaxX)

        val minY = topInsetPx.coerceAtLeast(0)
        val maxY = (screenHeightPx - windowHeightPx - bottomInsetPx.coerceAtLeast(0))
            .coerceAtLeast(minY)
        return FloatBounds(minX = minX, maxX = maxX, minY = minY, maxY = maxY)
    }

    fun resolvePlacementForIme(
        imeVisible: Boolean,
        imeTopPx: Int,
        imeBottomPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        pillWidthPx: Int,
        windowHeightPx: Int,
        gapAboveFullImePx: Int,
        compactImeGapPx: Int,
        fullKeyboardMinHeightPx: Int,
        compactImeMinHeightPx: Int,
        horizontalMarginPx: Int,
        topInsetPx: Int,
        bottomInsetPx: Int,
        hasCustomFloatPos: Boolean,
        savedFloatXRatio: Float,
        savedFloatYRatio: Float
    ): WindowPlacement {
        val bounds = computeFloatBounds(
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            floatWidthPx = pillWidthPx,
            windowHeightPx = windowHeightPx,
            horizontalMarginPx = horizontalMarginPx,
            topInsetPx = topInsetPx,
            bottomInsetPx = bottomInsetPx
        )
        val centerX = ((screenWidthPx - pillWidthPx) / 2).coerceIn(bounds.minX, bounds.maxX)
        val imeHeightPx = if (imeVisible && imeBottomPx > imeTopPx) imeBottomPx - imeTopPx else 0

        // 1. Full docked keyboard: strictly locked above keyboard (or below if floating near top),
        //    always keeping the exact same constant pill width and never overlapping the IME.
        if (imeVisible && imeHeightPx >= fullKeyboardMinHeightPx && imeTopPx > 0) {
            val gap = gapAboveFullImePx.coerceAtLeast(0)
            val rawAboveY = imeTopPx - windowHeightPx - gap
            val rawBelowY = imeBottomPx + gap
            val dockedY = if (rawAboveY >= bounds.minY) {
                rawAboveY.coerceIn(bounds.minY, bounds.maxY)
            } else if (imeBottomPx > imeTopPx && rawBelowY <= bounds.maxY) {
                rawBelowY
            } else {
                rawAboveY.coerceIn(bounds.minY, bounds.maxY)
            }
            return WindowPlacement(
                x = centerX,
                y = dockedY,
                width = pillWidthPx,
                height = windowHeightPx,
                isDraggable = false,
                mode = AnchorMode.DOCKED_FULL_IME
            )
        }

        // Preferred free-floating coordinates (top-of-screen on first try, saved spot otherwise)
        val spanX = (bounds.maxX - bounds.minX).coerceAtLeast(0)
        val spanY = (bounds.maxY - bounds.minY).coerceAtLeast(0)
        val prefX = if (!hasCustomFloatPos) {
            centerX
        } else {
            (bounds.minX + (savedFloatXRatio.coerceIn(0f, 1f) * spanX + 0.5f).toInt())
                .coerceIn(bounds.minX, bounds.maxX)
        }
        val prefY = if (!hasCustomFloatPos) {
            bounds.minY
        } else {
            (bounds.minY + (savedFloatYRatio.coerceIn(0f, 1f) * spanY + 0.5f).toInt())
                .coerceIn(bounds.minY, bounds.maxY)
        }

        // 2. Compact/floating IME bar (e.g. Gboard collapsed floating toolbar): never overlap it
        if (imeVisible && imeHeightPx >= compactImeMinHeightPx && imeBottomPx > imeTopPx) {
            val gap = compactImeGapPx.coerceAtLeast(0)
            val overlapsIme = prefY < (imeBottomPx + gap) && (prefY + windowHeightPx) > (imeTopPx - gap)
            val resolvedY = if (!overlapsIme) {
                prefY
            } else {
                val aboveY = imeTopPx - windowHeightPx - gap
                val belowY = imeBottomPx + gap
                val canFitAbove = aboveY >= bounds.minY
                val canFitBelow = belowY <= bounds.maxY
                val imeCenterY = (imeTopPx + imeBottomPx) / 2
                val imeInUpperHalf = imeCenterY < (screenHeightPx / 2)
                when {
                    imeInUpperHalf && canFitBelow -> belowY
                    !canFitAbove && canFitBelow -> belowY
                    canFitAbove -> aboveY
                    canFitBelow -> belowY
                    else -> if (imeInUpperHalf) bounds.maxY else bounds.minY
                }
            }
            return WindowPlacement(
                x = prefX,
                y = resolvedY.coerceIn(bounds.minY, bounds.maxY),
                width = pillWidthPx,
                height = windowHeightPx,
                isDraggable = true,
                mode = AnchorMode.FLOATING_CLEAR_OF_COMPACT_IME
            )
        }

        // 3. No IME window visible: free-floating at top-of-screen default or remembered spot
        return WindowPlacement(
            x = prefX,
            y = prefY,
            width = pillWidthPx,
            height = windowHeightPx,
            isDraggable = true,
            mode = AnchorMode.FLOATING_FREE
        )
    }

    fun resolvePlacement(
        isKeyboardVisible: Boolean,
        imeTopPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        floatWidthPx: Int,
        windowHeightPx: Int,
        gapAboveImePx: Int,
        horizontalMarginPx: Int,
        topInsetPx: Int,
        bottomInsetPx: Int,
        hasCustomFloatPos: Boolean,
        savedFloatXRatio: Float,
        savedFloatYRatio: Float
    ): WindowPlacement {
        val bounds = computeFloatBounds(
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            floatWidthPx = floatWidthPx,
            windowHeightPx = windowHeightPx,
            horizontalMarginPx = horizontalMarginPx,
            topInsetPx = topInsetPx,
            bottomInsetPx = bottomInsetPx
        )

        if (isKeyboardVisible) {
            val dockedY = if (imeTopPx > 0) {
                (imeTopPx - windowHeightPx - gapAboveImePx.coerceAtLeast(0))
                    .coerceIn(bounds.minY, bounds.maxY)
            } else {
                ((screenHeightPx * 0.56f).toInt()).coerceIn(bounds.minY, bounds.maxY)
            }
            return WindowPlacement(
                x = 0,
                y = dockedY,
                width = WindowManager.LayoutParams.MATCH_PARENT,
                height = windowHeightPx,
                isDraggable = false,
                mode = AnchorMode.DOCKED_FULL_IME
            )
        }

        val defaultCenterX = ((screenWidthPx - floatWidthPx) / 2).coerceIn(bounds.minX, bounds.maxX)
        if (!hasCustomFloatPos) {
            return WindowPlacement(
                x = defaultCenterX,
                y = bounds.minY,
                width = floatWidthPx,
                height = windowHeightPx,
                isDraggable = true,
                mode = AnchorMode.FLOATING_FREE
            )
        }

        val spanX = (bounds.maxX - bounds.minX).coerceAtLeast(0)
        val spanY = (bounds.maxY - bounds.minY).coerceAtLeast(0)
        val restoredX = (bounds.minX + (savedFloatXRatio.coerceIn(0f, 1f) * spanX + 0.5f).toInt())
            .coerceIn(bounds.minX, bounds.maxX)
        val restoredY = (bounds.minY + (savedFloatYRatio.coerceIn(0f, 1f) * spanY + 0.5f).toInt())
            .coerceIn(bounds.minY, bounds.maxY)

        return WindowPlacement(
            x = restoredX,
            y = restoredY,
            width = floatWidthPx,
            height = windowHeightPx,
            isDraggable = true,
            mode = AnchorMode.FLOATING_FREE
        )
    }

    fun toRatios(x: Int, y: Int, bounds: FloatBounds): Pair<Float, Float> {
        val spanX = bounds.maxX - bounds.minX
        val spanY = bounds.maxY - bounds.minY
        val rx = if (spanX > 0) ((x - bounds.minX).toFloat() / spanX).coerceIn(0f, 1f) else 0.5f
        val ry = if (spanY > 0) ((y - bounds.minY).toFloat() / spanY).coerceIn(0f, 1f) else 0f
        return rx to ry
    }
}

/**
 * Handles touch dragging, keyboard-relative vertical docking, and crisp snap-to-edge
 * animations for the floating overlay bubble.
 */
class FloatingDragSnapHandler(private val context: Context) {

    companion object {
        private const val TAG = "FloatingDragSnap"
        private const val DEFAULT_IME_OFFSET_DP = 12f
        private const val MIN_GAP_ABOVE_IME_DP = 4f
        private const val SPRING_SNAP_MS = 240L
        private const val EXPANDED_SPRING_SNAP_MS = 360L
        private const val WAKE_TUCK_ANIM_MS = 240L
        private const val SLEEP_TUCK_ANIM_MS = 220L

        const val PREF_PIXEL_GLOW_HAS_CUSTOM_FLOAT = "pixel_glow_has_custom_float_pos"
        const val PREF_PIXEL_GLOW_FLOAT_X_RATIO = "pixel_glow_float_x_ratio"
        const val PREF_PIXEL_GLOW_FLOAT_Y_RATIO = "pixel_glow_float_y_ratio"

        const val PREF_COMPACT_HAS_CUSTOM_POS = "compact_has_custom_pos"
        const val PREF_COMPACT_X_RATIO = "compact_pos_x_ratio"
        const val PREF_COMPACT_Y_RATIO = "compact_pos_y_ratio"

        const val PREF_ORIGINAL_HAS_CUSTOM_POS = "original_has_custom_pos"
        const val PREF_ORIGINAL_X_RATIO = "original_pos_x_ratio"
        const val PREF_ORIGINAL_Y_RATIO = "original_pos_y_ratio"
    }

    /**
     * Smooth underdamped spring curve (1 - e^(-d*t) * cos(w*t), normalized to f(0)=0, f(1)=1).
     * Gives Mini, Pixel Glow, and Original containers a crisp Wispr Flow / Google Voice Bar
     * bounce into the nearest edge on drag release, running once and stopping cleanly.
     */
    private class DampedSpringInterpolator(
        private val damping: Float = 6.5f,
        private val omega: Float = 7.6f
    ) : TimeInterpolator {
        private val endValue: Float =
            1f - (kotlin.math.exp(-damping.toDouble()) * kotlin.math.cos(omega.toDouble())).toFloat()

        override fun getInterpolation(input: Float): Float {
            if (input <= 0f) return 0f
            if (input >= 1f) return 1f
            val raw = 1f - (
                kotlin.math.exp((-damping * input).toDouble()) *
                    kotlin.math.cos((omega * input).toDouble())
                ).toFloat()
            return if (endValue > 0.001f) raw / endValue else input
        }
    }

    enum class SettlePosition { TOP, BOTTOM }

    var isSnappedToRight = true
        private set

    var savedY = 0
        private set

    var savedOffsetAboveImePx = 0
        private set

    var currentImeTopPx = 0
        private set

    var currentSettlePosition = SettlePosition.BOTTOM
        private set

    var hasPixelGlowCustomFloatPos = false
        private set

    var pixelGlowFloatXRatio = 0.5f
        private set

    var pixelGlowFloatYRatio = 0f
        private set

    var hasCompactCustomPos = false
        private set

    var compactXRatio = 1f
        private set

    var compactYRatio = 0.52f
        private set

    var hasOriginalCustomPos = false
        private set

    var originalXRatio = 0.5f
        private set

    var originalYRatio = 0.52f
        private set

    private val snapHandler = Handler(Looper.getMainLooper())
    private var snapRunnable: Runnable? = null

    init {
        loadPreferences()
    }

    fun loadPreferences() {
        val prefs = context.getSharedPreferences("voxstream_settings", Context.MODE_PRIVATE)
        isSnappedToRight = prefs.getBoolean("bubble_snapped_right", true)
        val posStr = prefs.getString("settle_position", SettlePosition.BOTTOM.name) ?: SettlePosition.BOTTOM.name
        currentSettlePosition = try {
            SettlePosition.valueOf(posStr)
        } catch (_: Exception) {
            SettlePosition.BOTTOM
        }
        val density = context.resources.displayMetrics.density
        val (_, screenHeight) = OverlayDisplayMetrics.screenSizePx(context)
        val defaultY = (screenHeight * 0.52f).toInt()
        savedY = prefs.getInt("bubble_pos_y", defaultY)
        val defaultImeOffset = (DEFAULT_IME_OFFSET_DP * density).toInt()
        val minImeGap = (MIN_GAP_ABOVE_IME_DP * density).toInt()
        savedOffsetAboveImePx = prefs.getInt("bubble_ime_offset_px", defaultImeOffset).coerceAtLeast(minImeGap)

        hasPixelGlowCustomFloatPos = prefs.getBoolean(PREF_PIXEL_GLOW_HAS_CUSTOM_FLOAT, false)
        pixelGlowFloatXRatio = prefs.getFloat(PREF_PIXEL_GLOW_FLOAT_X_RATIO, 0.5f).coerceIn(0f, 1f)
        pixelGlowFloatYRatio = prefs.getFloat(PREF_PIXEL_GLOW_FLOAT_Y_RATIO, 0f).coerceIn(0f, 1f)

        hasCompactCustomPos = prefs.getBoolean(PREF_COMPACT_HAS_CUSTOM_POS, false)
        compactXRatio = prefs.getFloat(PREF_COMPACT_X_RATIO, 1f).coerceIn(0f, 1f)
        compactYRatio = prefs.getFloat(PREF_COMPACT_Y_RATIO, 0.52f).coerceIn(0f, 1f)

        hasOriginalCustomPos = prefs.getBoolean(PREF_ORIGINAL_HAS_CUSTOM_POS, false)
        originalXRatio = prefs.getFloat(PREF_ORIGINAL_X_RATIO, 0.5f).coerceIn(0f, 1f)
        originalYRatio = prefs.getFloat(PREF_ORIGINAL_Y_RATIO, 0.52f).coerceIn(0f, 1f)
    }

    /**
     * Persists Pixel Glow's full-screen position independently of the collapsed Lifesaver ring's
     * `bubble_pos_y` so moving Pixel Glow never alters where the collapsed ring rests, and Pixel
     * Glow always recalls this exact spot across sessions and restarts regardless of keyboard state.
     */
    fun savePixelGlowFloatPosition(
        x: Int,
        y: Int,
        bounds: PixelGlowPositionMath.FloatBounds
    ) {
        val (rx, ry) = PixelGlowPositionMath.toRatios(x, y, bounds)
        hasPixelGlowCustomFloatPos = true
        pixelGlowFloatXRatio = rx
        pixelGlowFloatYRatio = ry
        context.getSharedPreferences("voxstream_settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PREF_PIXEL_GLOW_HAS_CUSTOM_FLOAT, true)
            .putFloat(PREF_PIXEL_GLOW_FLOAT_X_RATIO, rx)
            .putFloat(PREF_PIXEL_GLOW_FLOAT_Y_RATIO, ry)
            .apply()
    }

    /**
     * Persists Compact (Mini) pill's exact full-screen (x, y) independently of the collapsed ring.
     */
    fun saveCompactPosition(
        x: Int,
        y: Int,
        bounds: PixelGlowPositionMath.FloatBounds
    ) {
        val (rx, ry) = PixelGlowPositionMath.toRatios(x, y, bounds)
        hasCompactCustomPos = true
        compactXRatio = rx
        compactYRatio = ry
        context.getSharedPreferences("voxstream_settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PREF_COMPACT_HAS_CUSTOM_POS, true)
            .putFloat(PREF_COMPACT_X_RATIO, rx)
            .putFloat(PREF_COMPACT_Y_RATIO, ry)
            .apply()
    }

    /**
     * Persists Original (Words) container's exact full-screen position independently.
     */
    fun saveOriginalPosition(
        x: Int,
        y: Int,
        bounds: PixelGlowPositionMath.FloatBounds
    ) {
        val (rx, ry) = PixelGlowPositionMath.toRatios(x, y, bounds)
        hasOriginalCustomPos = true
        originalXRatio = rx
        originalYRatio = ry
        context.getSharedPreferences("voxstream_settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PREF_ORIGINAL_HAS_CUSTOM_POS, true)
            .putFloat(PREF_ORIGINAL_X_RATIO, rx)
            .putFloat(PREF_ORIGINAL_Y_RATIO, ry)
            .apply()
    }

    /**
     * Persists Original (Words) container's exact full-screen vertical position independently.
     */
    fun saveOriginalPositionY(y: Int, minY: Int, maxY: Int) {
        val spanY = (maxY - minY).coerceAtLeast(0)
        val ry = if (spanY > 0) ((y - minY).toFloat() / spanY).coerceIn(0f, 1f) else 0f
        hasOriginalCustomPos = true
        originalYRatio = ry
        context.getSharedPreferences("voxstream_settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PREF_ORIGINAL_HAS_CUSTOM_POS, true)
            .putFloat(PREF_ORIGINAL_Y_RATIO, ry)
            .apply()
    }

    fun resolveSavedPositionInBounds(
        bounds: PixelGlowPositionMath.FloatBounds,
        xRatio: Float,
        yRatio: Float
    ): Pair<Int, Int> {
        val spanX = (bounds.maxX - bounds.minX).coerceAtLeast(0)
        val spanY = (bounds.maxY - bounds.minY).coerceAtLeast(0)
        val rx = (bounds.minX + (xRatio.coerceIn(0f, 1f) * spanX + 0.5f).toInt())
            .coerceIn(bounds.minX, bounds.maxX)
        val ry = (bounds.minY + (yRatio.coerceIn(0f, 1f) * spanY + 0.5f).toInt())
            .coerceIn(bounds.minY, bounds.maxY)
        return rx to ry
    }

    fun savePreferences(snappedRight: Boolean, y: Int, offsetAboveImePx: Int? = null) {
        isSnappedToRight = snappedRight
        savedY = y
        val editor = context.getSharedPreferences("voxstream_settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("bubble_snapped_right", snappedRight)
            .putInt("bubble_pos_y", y)
        if (offsetAboveImePx != null) {
            val density = context.resources.displayMetrics.density
            val clampedOffset = offsetAboveImePx.coerceAtLeast((MIN_GAP_ABOVE_IME_DP * density).toInt())
            savedOffsetAboveImePx = clampedOffset
            editor.putInt("bubble_ime_offset_px", clampedOffset)
        }
        editor.apply()
    }

    fun updateImeTopPx(imeTopPx: Int) {
        currentImeTopPx = imeTopPx.coerceAtLeast(0)
    }

    fun getCollapsedRestingX(windowSize: Int): Int {
        val (screenWidth, _) = OverlayDisplayMetrics.screenSizePx(context)
        val density = context.resources.displayMetrics.density
        return CollapsedBubbleBoundsMath.restingX(
            screenWidthPx = screenWidth,
            windowSizePx = windowSize,
            density = density,
            snappedToRight = isSnappedToRight
        )
    }

    fun resolveYForWindow(
        windowHeightPx: Int,
        isExpanded: Boolean,
        imeTopPx: Int = currentImeTopPx
    ): Int {
        val (_, screenHeight) = OverlayDisplayMetrics.screenSizePx(context)
        val density = context.resources.displayMetrics.density
        if (!isExpanded) {
            // Collapsed lifesaver bubble crosses and rests anywhere vertically (including
            // over the keyboard area) so opening or closing the keyboard never causes vertical jumps.
            return CollapsedBubbleBoundsMath.clampY(
                currentY = savedY,
                windowHeightPx = windowHeightPx,
                screenHeightPx = screenHeight,
                density = density
            )
        }
        val topY = (36 * density).toInt()
        val fallbackMaxY = (screenHeight - windowHeightPx - (16 * density).toInt()).coerceAtLeast(topY)
        val minGapAboveImePx = (MIN_GAP_ABOVE_IME_DP * density).toInt()
        return OverlayVerticalPositionMath.resolveY(
            savedY = savedY,
            imeTopPx = imeTopPx,
            savedOffsetAboveImePx = savedOffsetAboveImePx,
            windowHeightPx = windowHeightPx,
            topY = topY,
            fallbackMaxY = fallbackMaxY,
            minGapAboveImePx = minGapAboveImePx
        )
    }

    @Suppress("UNUSED_PARAMETER")
    fun handleOverlayDrag(
        dx: Float,
        dy: Float,
        isExpanded: Boolean,
        lp: WindowManager.LayoutParams,
        windowManager: WindowManager?,
        overlayView: View?,
        freeVerticalDrag: Boolean = true,
        activeChrome: BubbleChromeStyle? = null
    ) {
        val (screenWidth, screenHeight) = OverlayDisplayMetrics.screenSizePx(context, windowManager)
        val density = context.resources.displayMetrics.density

        val topY = (32 * density).toInt()
        val estWindowHeightPx = when {
            lp.height > 0 -> lp.height
            (overlayView?.height ?: 0) > 0 -> overlayView!!.height
            else -> (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * density).toInt()
        }
        val maxY = (screenHeight - estWindowHeightPx - (16 * density).toInt())
            .coerceAtLeast(topY)

        cancel()
        val oldX = lp.x
        val oldY = lp.y

        lp.y = (lp.y + dy.toInt()).coerceIn(topY, maxY)

        val matchParent = lp.width == WindowManager.LayoutParams.MATCH_PARENT
        val isOriginalCentered = isExpanded && activeChrome == BubbleChromeStyle.ORIGINAL
        if (isOriginalCentered && !matchParent) {
            val windowWidth = lp.width.coerceAtLeast(1)
            lp.x = ((screenWidth - windowWidth) / 2).coerceAtLeast(0)
        } else {
            val lockX = OverlayDragMath.locksHorizontal(isExpanded, matchParent || isOriginalCentered)
            val windowWidth = if (matchParent) screenWidth else lp.width.coerceAtLeast(1)
            lp.x = OverlayDragMath.nextX(lp.x, dx.toInt(), screenWidth, windowWidth, lockX)
        }

        if (lp.x == oldX && lp.y == oldY) return

        try {
            windowManager?.updateViewLayout(overlayView, lp)
        } catch (e: Exception) {
            Log.e(TAG, "Error updating overlay layout during drag", e)
        }
    }

    fun handleOverlayDragEnd(
        isExpanded: Boolean,
        lp: WindowManager.LayoutParams,
        windowManager: WindowManager?,
        overlayView: View?,
        releaseRawX: Float? = null,
        releaseRawY: Float? = null,
        activeChrome: BubbleChromeStyle? = null,
        onComplete: () -> Unit
    ) {
        val (screenWidth, screenHeight) = OverlayDisplayMetrics.screenSizePx(context, windowManager)
        val density = context.resources.displayMetrics.density
        val topY = (36 * density).toInt()
        val estWindowHeightPx = when {
            lp.height > 0 -> lp.height
            (overlayView?.height ?: 0) > 0 -> overlayView!!.height
            else -> (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * density).toInt()
        }
        val maxY = (screenHeight - estWindowHeightPx - (16 * density).toInt())
            .coerceAtLeast(topY)

        if (!isExpanded) {
            val windowSize = (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * density).toInt()
            val maxCollapsedY = (screenHeight - windowSize - (16 * density).toInt())
                .coerceAtLeast(topY + (60 * density).toInt())
            val snapRight = if (releaseRawX != null) {
                releaseRawX >= screenWidth / 2f
            } else {
                (lp.x + windowSize / 2) >= screenWidth / 2
            }
            val rawTargetY = if (releaseRawY != null) {
                (releaseRawY - windowSize / 2f).toInt()
            } else {
                lp.y
            }
            val targetY = rawTargetY.coerceIn(topY, maxCollapsedY)
            savePreferences(snapRight, targetY, null)
            val targetX = getCollapsedRestingX(windowSize)

            animateWindowTo(
                lp = lp,
                windowManager = windowManager,
                overlayView = overlayView,
                targetX = targetX,
                targetY = targetY,
                allowOffscreenX = true,
                durationMs = SPRING_SNAP_MS,
                interpolator = OvershootInterpolator(1.1f),
                onComplete = onComplete
            )
            return
        } else if (activeChrome == BubbleChromeStyle.COMPACT ||
            (activeChrome == null && lp.width != WindowManager.LayoutParams.MATCH_PARENT)
        ) {
            // Compact (Mini): stay at the exact (x, y) where dropped across the entire screen
            // without snapping back to an edge.
            val windowWidth = lp.width.coerceAtLeast(1)
            val bounds = PixelGlowPositionMath.FloatBounds(
                minX = 0,
                maxX = (screenWidth - windowWidth).coerceAtLeast(0),
                minY = topY,
                maxY = maxY
            )
            saveCompactPosition(lp.x, lp.y, bounds)
        } else {
            // Original (Words): centered horizontally, stays at the dropped vertical ratio.
            val prevX = lp.x
            lp.x = if (lp.width == WindowManager.LayoutParams.MATCH_PARENT) {
                0
            } else {
                ((screenWidth - lp.width.coerceAtLeast(1)) / 2).coerceAtLeast(0)
            }
            saveOriginalPositionY(lp.y, minY = topY, maxY = maxY)
            if (prevX != lp.x) {
                try {
                    windowManager?.updateViewLayout(overlayView, lp)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed updating expanded layout after drag end", e)
                }
            }
        }

        onComplete()
    }

    /**
     * Springs an expanded voice-typing container (Mini, Pixel Glow, or Original) smoothly to its
     * resolved edge/safe target with a lively physical bounce on release.
     */
    fun animateExpandedSpringSnap(
        lp: WindowManager.LayoutParams,
        windowManager: WindowManager?,
        overlayView: View?,
        targetX: Int,
        targetY: Int,
        durationMs: Long = EXPANDED_SPRING_SNAP_MS,
        onComplete: () -> Unit = {}
    ) {
        animateWindowTo(
            lp = lp,
            windowManager = windowManager,
            overlayView = overlayView,
            targetX = targetX,
            targetY = targetY,
            allowOffscreenX = true,
            durationMs = durationMs,
            interpolator = DampedSpringInterpolator(),
            onComplete = onComplete
        )
    }

    /**
     * Smoothly returns the collapsed lifesaver ring to its saved non-edge resting position
     * without overwriting saved coordinates (used when Telescope drag releases on highlighted text).
     */
    fun animateReturnToRestingPosition(
        lp: WindowManager.LayoutParams,
        windowManager: WindowManager?,
        overlayView: View?,
        onComplete: () -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        val windowSize = (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * density).toInt()
        val targetX = getCollapsedRestingX(windowSize)
        val targetY = resolveYForWindow(windowHeightPx = windowSize, isExpanded = false)
        animateWindowTo(
            lp = lp,
            windowManager = windowManager,
            overlayView = overlayView,
            targetX = targetX,
            targetY = targetY,
            allowOffscreenX = false,
            durationMs = SPRING_SNAP_MS,
            interpolator = OvershootInterpolator(1.1f),
            onComplete = onComplete
        )
    }

    /**
     * Idle sleeping half-ring transition: slides 50% of the circular lifesaver ring off the
     * nearest left/right screen bezel when sleeping, or springs smoothly back out to its
     * non-bezel resting position (20dp off edge) when waking — always keeping Y unchanged.
     */
    fun animateHalfEdgeTuck(
        tucked: Boolean,
        lp: WindowManager.LayoutParams,
        windowManager: WindowManager?,
        overlayView: View?,
        onProgress: (Float) -> Unit = {},
        onComplete: () -> Unit = {}
    ) {
        val (screenWidth, _) = OverlayDisplayMetrics.screenSizePx(context, windowManager)
        val density = context.resources.displayMetrics.density
        val windowSize = (BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP * density).toInt()

        val targetX = if (tucked) {
            CollapsedBubbleBoundsMath.tuckedX(screenWidth, windowSize, isSnappedToRight)
        } else {
            getCollapsedRestingX(windowSize)
        }
        val animDuration = if (tucked) SLEEP_TUCK_ANIM_MS else WAKE_TUCK_ANIM_MS
        val animInterpolator: TimeInterpolator = if (tucked) {
            DecelerateInterpolator(1.6f)
        } else {
            OvershootInterpolator(1.25f)
        }
        // allowOffscreenX = true in both directions so waking glides smoothly out of the bezel
        // instead of clamping/teleporting onto the screen edge on frame 1.
        animateWindowTo(
            lp = lp,
            windowManager = windowManager,
            overlayView = overlayView,
            targetX = targetX,
            targetY = lp.y,
            allowOffscreenX = true,
            durationMs = animDuration,
            interpolator = animInterpolator,
            onFrameFraction = { f ->
                val tuckProgress = if (tucked) f else (1f - f)
                onProgress(tuckProgress.coerceIn(0f, 1f))
            },
            onComplete = onComplete
        )
    }

    private fun animateWindowTo(
        lp: WindowManager.LayoutParams,
        windowManager: WindowManager?,
        overlayView: View?,
        targetX: Int,
        targetY: Int,
        allowOffscreenX: Boolean,
        durationMs: Long = SPRING_SNAP_MS,
        interpolator: TimeInterpolator = DecelerateInterpolator(1.6f),
        onFrameFraction: ((Float) -> Unit)? = null,
        onComplete: () -> Unit
    ) {
        val startX = lp.x
        val startY = lp.y
        cancel()
        if (startX == targetX && startY == targetY) {
            onFrameFraction?.invoke(1f)
            onComplete()
            return
        }
        val (screenWidth, _) = OverlayDisplayMetrics.screenSizePx(context, windowManager)
        val totalDistX = (targetX - startX).toFloat()
        val totalDistY = (targetY - startY).toFloat()
        val safeDuration = durationMs.coerceAtLeast(16L)
        val startTimeMs = SystemClock.uptimeMillis()

        val runnable = object : Runnable {
            override fun run() {
                if (snapRunnable !== this) return
                val elapsed = (SystemClock.uptimeMillis() - startTimeMs).coerceAtLeast(0L)
                val raw = (elapsed.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
                val f = interpolator.getInterpolation(raw)
                onFrameFraction?.invoke(if (raw >= 1f) 1f else f)

                val nextX = if (raw >= 1f) {
                    if (lp.width == WindowManager.LayoutParams.MATCH_PARENT) 0 else targetX
                } else {
                    val rawNextX = (startX + totalDistX * f).toInt()
                    if (allowOffscreenX || lp.width == WindowManager.LayoutParams.MATCH_PARENT) {
                        if (lp.width == WindowManager.LayoutParams.MATCH_PARENT) 0 else rawNextX
                    } else {
                        val w = if (lp.width > 0) lp.width else 0
                        rawNextX.coerceIn(0, (screenWidth - w).coerceAtLeast(0))
                    }
                }
                val nextY = if (raw >= 1f) targetY else (startY + totalDistY * f).toInt()
                if (nextX != lp.x || nextY != lp.y) {
                    lp.x = nextX
                    lp.y = nextY
                    if (overlayView?.isAttachedToWindow == true) {
                        try {
                            windowManager?.updateViewLayout(overlayView, lp)
                        } catch (_: Throwable) {
                        }
                    }
                }
                if (raw < 1f) {
                    snapHandler.postDelayed(this, 16L)
                } else {
                    snapRunnable = null
                    onComplete()
                }
            }
        }
        snapRunnable = runnable
        snapHandler.post(runnable)
    }

    fun cancel() {
        snapRunnable?.let { snapHandler.removeCallbacks(it) }
        snapRunnable = null
    }
}

