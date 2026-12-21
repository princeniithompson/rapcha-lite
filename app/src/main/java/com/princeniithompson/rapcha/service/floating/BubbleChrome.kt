package com.princeniithompson.rapcha.service.floating

/**
 * Floating bubble styles:
 * - ORIGINAL ("words"): original v24 notched container (FloatingDictationPopup).
 * - COMPACT ("mini"): compact pill (CompactRecordingBar).
 * - PIXEL_GLOW ("pixel_glow"): Pixel-style voice-reactive radial-glow pill (PixelGlowOverlayPill).
 * Saved in the v24 bubble_chrome_style preference; older "original" and "compact" values still load.
 */
enum class BubbleChromeStyle {
    ORIGINAL,
    COMPACT,
    PIXEL_GLOW;

    /** Persisted activeContainer. */
    fun stored(): String = when (this) {
        ORIGINAL -> WORDS
        COMPACT -> MINI
        PIXEL_GLOW -> PIXEL_GLOW_KEY
    }

    companion object {
        const val WORDS = "words"
        const val MINI = "mini"
        const val PIXEL_GLOW_KEY = "pixel_glow"

        fun fromStored(value: String?): BubbleChromeStyle {
            return when (value?.lowercase()) {
                MINI, "compact" -> COMPACT
                PIXEL_GLOW_KEY, "pixelglow", "pixel" -> PIXEL_GLOW
                else -> ORIGINAL
            }
        }
    }
}

/**
 * Home top carousel: page 0 is the Words bubble, page 1 the Mini pill, page 2 Pixel Glow,
 * then the stats pages. Auto-advances after 19 s idle. Moving the carousel never changes
 * the saved bubble; only an explicit tap on a bubble card does.
 */
object HomeCarouselPolicy {
    const val IDLE_PAGE_MS = 19_000L
    const val PAGE_WORDS_BUBBLE = 0
    const val PAGE_MINI_BUBBLE = 1
    const val PAGE_PIXEL_GLOW_BUBBLE = 2
    const val PAGE_WORDS_SPOKEN = 3
    const val PAGE_WPM = 4
    const val PAGE_COUNT = 5

    fun nextPage(settledPage: Int): Int = (settledPage + 1) % PAGE_COUNT

    fun shouldAutoAdvance(idle: Boolean, userInteracting: Boolean): Boolean = idle && !userInteracting

    fun styleForPage(page: Int): BubbleChromeStyle? = when (page) {
        PAGE_WORDS_BUBBLE -> BubbleChromeStyle.ORIGINAL
        PAGE_MINI_BUBBLE -> BubbleChromeStyle.COMPACT
        PAGE_PIXEL_GLOW_BUBBLE -> BubbleChromeStyle.PIXEL_GLOW
        else -> null
    }

    fun pageFor(style: BubbleChromeStyle): Int = when (style) {
        BubbleChromeStyle.ORIGINAL -> PAGE_WORDS_BUBBLE
        BubbleChromeStyle.COMPACT -> PAGE_MINI_BUBBLE
        BubbleChromeStyle.PIXEL_GLOW -> PAGE_PIXEL_GLOW_BUBBLE
    }

    /** The saved bubble after the carousel moves. Only an explicit choice changes it. */
    fun styleAfter(current: BubbleChromeStyle, page: Int, explicitChoice: Boolean): BubbleChromeStyle {
        if (!explicitChoice) return current
        return styleForPage(page) ?: current
    }
}

/**
 * Overlay window geometry for the compact pill and Pixel Glow pill.
 * Compact sizes are taken from the phone screenshot at about 2.6 px/dp.
 * Cancel 48dp, pill 90x48dp, Complete 48dp, gaps 5dp.
 */
object BubbleChromeGeometry {
    const val EDGE_MARGIN_DP = 20
    const val WINDOW_PADDING_DP = 12
    const val CIRCLE_SIZE_DP = 48
    const val CANCEL_DP = 48
    const val PILL_WIDTH_DP = 90
    const val PILL_HEIGHT_DP = 48
    const val COMPLETE_DP = 48
    const val GAP_DP = 5
    const val TOTAL_COMPACT_WIDTH_DP = 48 + 5 + 90 + 5 + 48 // 196
    const val IDLE_WINDOW_SIZE_DP = 48 + 2 * WINDOW_PADDING_DP // 72
    const val RECORDING_WINDOW_WIDTH_DP = 196 + 2 * WINDOW_PADDING_DP // 220
    const val RECORDING_WINDOW_HEIGHT_DP = 48 + 2 * WINDOW_PADDING_DP // 72
    const val PIXEL_GLOW_PILL_HEIGHT_DP = 46
    const val PIXEL_GLOW_DOCK_PADDING_H_DP = 6
    const val PIXEL_GLOW_DOCK_PADDING_V_DP = 4
    const val PIXEL_GLOW_DOCK_GAP_ABOVE_IME_DP = 2
    const val PIXEL_GLOW_COMPACT_IME_GAP_DP = 6
    const val PIXEL_GLOW_MAX_WIDTH_DP = 460
    const val PIXEL_GLOW_FULL_IME_MIN_HEIGHT_DP = 140
    const val PIXEL_GLOW_COMPACT_IME_MIN_HEIGHT_DP = 24
    const val PIXEL_GLOW_FLOAT_WIDTH_DP = 320
    const val PIXEL_GLOW_WINDOW_HEIGHT_DP = PIXEL_GLOW_PILL_HEIGHT_DP + 2 * PIXEL_GLOW_DOCK_PADDING_V_DP // 54
    const val ORIGINAL_MAX_WIDTH_DP = 440
    const val ORIGINAL_EST_HEIGHT_DP = 132
    const val ORIGINAL_COMPACT_HEIGHT_DP = 102
    const val ORIGINAL_GAP_ABOVE_IME_DP = 6
    const val COMPACT_GAP_ABOVE_IME_DP = 8
    const val COMPACT_GAP_AROUND_ACTION_DP = 8
    const val SESSION_CAP_SECONDS = 600
}

/**
 * Expanded full-width chrome stays pinned to x = 0.
 * A compact window, even while the session is expanded, can move on both axes.
 */
object OverlayDragMath {
    fun nextX(
        currentX: Int,
        dx: Int,
        screenWidth: Int,
        windowWidth: Int,
        lockHorizontal: Boolean
    ): Int {
        if (lockHorizontal) return 0
        val maxX = (screenWidth - windowWidth).coerceAtLeast(0)
        return (currentX + dx).coerceIn(0, maxX)
    }

    fun locksHorizontal(expanded: Boolean, matchParentWidth: Boolean): Boolean {
        return expanded && matchParentWidth
    }
}

object SessionClockFormat {
    fun format(elapsedSeconds: Int): String {
        val capped = elapsedSeconds.coerceIn(0, BubbleChromeGeometry.SESSION_CAP_SECONDS)
        val minutes = capped / 60
        val seconds = capped % 60
        return "%02d:%02d".format(minutes, seconds)
    }
}

