package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PixelGlowPositionMathTest {

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences("voxstream_settings", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun first_time_floating_centers_horizontally_at_top_below_status_bar() {
        val placement = PixelGlowPositionMath.resolvePlacement(
            isKeyboardVisible = false,
            imeTopPx = 0,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            floatWidthPx = 900,
            windowHeightPx = 138,
            gapAboveImePx = 18,
            horizontalMarginPx = 36,
            topInsetPx = 132,
            bottomInsetPx = 72,
            hasCustomFloatPos = false,
            savedFloatXRatio = 0.5f,
            savedFloatYRatio = 0f
        )

        assertEquals(900, placement.width)
        assertEquals(138, placement.height)
        assertEquals(90, placement.x) // (1080 - 900) / 2
        assertEquals(132, placement.y) // topInsetPx
    }

    @Test
    fun keyboard_active_always_docks_full_width_above_ime_regardless_of_saved_float_pos() {
        val placement = PixelGlowPositionMath.resolvePlacement(
            isKeyboardVisible = true,
            imeTopPx = 1480,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            floatWidthPx = 900,
            windowHeightPx = 138,
            gapAboveImePx = 18,
            horizontalMarginPx = 36,
            topInsetPx = 132,
            bottomInsetPx = 72,
            hasCustomFloatPos = true,
            savedFloatXRatio = 0.9f,
            savedFloatYRatio = 0.95f
        )

        assertEquals(WindowManager.LayoutParams.MATCH_PARENT, placement.width)
        assertEquals(138, placement.height)
        assertEquals(0, placement.x)
        assertEquals(1480 - 138 - 18, placement.y)
    }

    @Test
    fun custom_floating_position_round_trips_and_clamps_safely_across_bounds() {
        val bounds = PixelGlowPositionMath.computeFloatBounds(
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            floatWidthPx = 900,
            windowHeightPx = 138,
            horizontalMarginPx = 36,
            topInsetPx = 132,
            bottomInsetPx = 72
        )

        // User drags pill near the bottom-left
        val targetX = bounds.minX + 12
        val targetY = bounds.maxY - 24
        val (rx, ry) = PixelGlowPositionMath.toRatios(targetX, targetY, bounds)

        val restored = PixelGlowPositionMath.resolvePlacement(
            isKeyboardVisible = false,
            imeTopPx = 1480,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            floatWidthPx = 900,
            windowHeightPx = 138,
            gapAboveImePx = 18,
            horizontalMarginPx = 36,
            topInsetPx = 132,
            bottomInsetPx = 72,
            hasCustomFloatPos = true,
            savedFloatXRatio = rx,
            savedFloatYRatio = ry
        )
        assertEquals(targetX, restored.x)
        assertEquals(targetY, restored.y)
        assertEquals(900, restored.width)

        // Out-of-range ratios clamp cleanly inside safe bounds (e.g. rotated / split screen)
        val clamped = PixelGlowPositionMath.resolvePlacement(
            isKeyboardVisible = false,
            imeTopPx = 0,
            screenWidthPx = 800,
            screenHeightPx = 1200,
            floatWidthPx = 720,
            windowHeightPx = 138,
            gapAboveImePx = 18,
            horizontalMarginPx = 36,
            topInsetPx = 100,
            bottomInsetPx = 60,
            hasCustomFloatPos = true,
            savedFloatXRatio = 1.8f,
            savedFloatYRatio = -0.5f
        )
        val smallBounds = PixelGlowPositionMath.computeFloatBounds(
            screenWidthPx = 800,
            screenHeightPx = 1200,
            floatWidthPx = 720,
            windowHeightPx = 138,
            horizontalMarginPx = 36,
            topInsetPx = 100,
            bottomInsetPx = 60
        )
        assertEquals(smallBounds.maxX, clamped.x)
        assertEquals(smallBounds.minY, clamped.y)
    }

    @Test
    fun saved_pixel_glow_float_position_persists_independently_of_collapsed_lifesaver_ring() {
        val handler = FloatingDragSnapHandler(ctx)
        assertFalse(handler.hasPixelGlowCustomFloatPos)

        // Place collapsed Lifesaver ring on the left at Y = 640
        handler.savePreferences(snappedRight = false, y = 640, offsetAboveImePx = 40)
        assertFalse(handler.isSnappedToRight)
        assertEquals(640, handler.savedY)

        // Drag Pixel Glow pill while floating to the bottom-right
        val bounds = PixelGlowPositionMath.computeFloatBounds(
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            floatWidthPx = 900,
            windowHeightPx = 138,
            horizontalMarginPx = 36,
            topInsetPx = 132,
            bottomInsetPx = 72
        )
        val draggedX = bounds.maxX
        val draggedY = bounds.maxY - 10
        handler.savePixelGlowFloatPosition(draggedX, draggedY, bounds)

        // Collapsed ring coordinates must remain completely untouched
        assertFalse(handler.isSnappedToRight)
        assertEquals(640, handler.savedY)

        // Simulate a fresh service restart / next day session
        val reloaded = FloatingDragSnapHandler(ctx)
        assertTrue(reloaded.hasPixelGlowCustomFloatPos)
        assertFalse(reloaded.isSnappedToRight)
        assertEquals(640, reloaded.savedY)

        // Keyboard opens -> docks above keyboard without overwriting saved floating coords
        val docked = PixelGlowPositionMath.resolvePlacement(
            isKeyboardVisible = true,
            imeTopPx = 1500,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            floatWidthPx = 900,
            windowHeightPx = 138,
            gapAboveImePx = 18,
            horizontalMarginPx = 36,
            topInsetPx = 132,
            bottomInsetPx = 72,
            hasCustomFloatPos = reloaded.hasPixelGlowCustomFloatPos,
            savedFloatXRatio = reloaded.pixelGlowFloatXRatio,
            savedFloatYRatio = reloaded.pixelGlowFloatYRatio
        )
        assertEquals(WindowManager.LayoutParams.MATCH_PARENT, docked.width)
        assertEquals(0, docked.x)
        assertEquals(1500 - 138 - 18, docked.y)

        // Moving the collapsed Lifesaver ring later must NOT alter Pixel Glow's floating spot
        reloaded.savePreferences(snappedRight = true, y = 920)
        val afterRingMove = FloatingDragSnapHandler(ctx)
        assertTrue(afterRingMove.isSnappedToRight)
        assertEquals(920, afterRingMove.savedY)
        assertTrue(afterRingMove.hasPixelGlowCustomFloatPos)

        // Keyboard closes -> recalls the exact dragged floating position
        val restored = PixelGlowPositionMath.resolvePlacement(
            isKeyboardVisible = false,
            imeTopPx = 0,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            floatWidthPx = 900,
            windowHeightPx = 138,
            gapAboveImePx = 18,
            horizontalMarginPx = 36,
            topInsetPx = 132,
            bottomInsetPx = 72,
            hasCustomFloatPos = afterRingMove.hasPixelGlowCustomFloatPos,
            savedFloatXRatio = afterRingMove.pixelGlowFloatXRatio,
            savedFloatYRatio = afterRingMove.pixelGlowFloatYRatio
        )
        assertEquals(draggedX, restored.x)
        assertEquals(draggedY, restored.y)
    }
}
