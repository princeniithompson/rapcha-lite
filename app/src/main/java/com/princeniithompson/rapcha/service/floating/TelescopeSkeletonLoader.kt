package com.princeniithompson.rapcha.service.floating

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.ui.components.overlay.rememberWallClockElapsedMs
import com.princeniithompson.rapcha.ui.components.overlay.wallClockLerp
import com.princeniithompson.rapcha.ui.components.overlay.wallClockRestartFraction
import com.princeniithompson.rapcha.ui.components.overlay.wallClockReverseFraction

private const val SHIMMER_SWEEP_PERIOD_MS = 1_250L
private const val GLOW_BREATH_PERIOD_MS = 1_500L

/**
 * Subtle Gboard Writing Tools–inspired ambient edge wash rendered inside [TelescopeResultCard]
 * strictly while Gemini is loading or streaming. Driven by the wall-clock ticker so it stays
 * fluid even when Android system animations are disabled, and performs zero draws once idle.
 */
internal fun Modifier.telescopeAmbientLoadingGlow(
    active: Boolean,
    accentColor: Color
): Modifier = if (!active) {
    this
} else {
    composed {
        val elapsedMs = rememberWallClockElapsedMs(active = true)
        drawBehind {
            val breath = wallClockReverseFraction(elapsedMs(), GLOW_BREATH_PERIOD_MS, FastOutSlowInEasing)
            val topAlpha = wallClockLerp(0.05f, 0.13f, breath)
            val bottomAlpha = wallClockLerp(0.08f, 0.19f, breath)
            val h = size.height
            if (h <= 0f) return@drawBehind

            drawRect(
                brush = Brush.verticalGradient(
                    0f to accentColor.copy(alpha = topAlpha),
                    0.35f to Color.Transparent,
                    0.65f to Color.Transparent,
                    1f to accentColor.copy(alpha = bottomAlpha)
                ),
                size = size
            )
        }
    }
}

/**
 * Full-card Gboard-style skeleton loader shown while waiting for the first streamed token from
 * Gemini. Uses 3 staggered pill bars + a subtle bottom-right action pill placeholder so users
 * perceive instant responsiveness with zero layout jump when streaming begins.
 *
 * Driven by [rememberWallClockElapsedMs] inside Canvas draw passes (zero recompositions per frame,
 * 60fps on budget devices like Samsung A15, and still shimmers when system animations are off).
 */
@Composable
internal fun TelescopeSkeletonLoader(
    palette: DynamicShieldPalette,
    modifier: Modifier = Modifier
) {
    val elapsedMs = rememberWallClockElapsedMs(active = true)
    val baseColor = Color(palette.pillTextArgb).copy(alpha = 0.085f)
    val tintColor = Color(palette.scanChipFillArgb)
    val midBase = Color(
        red = (baseColor.red * 0.65f + tintColor.red * 0.35f),
        green = (baseColor.green * 0.65f + tintColor.green * 0.35f),
        blue = (baseColor.blue * 0.65f + tintColor.blue * 0.35f),
        alpha = 0.16f
    )
    val highlightColor = tintColor.copy(alpha = 0.34f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp)
            .testTag("telescope_result_loading"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TelescopeShimmerBar(
            widthFraction = 0.96f,
            height = 13.5.dp,
            phaseOffsetMs = 0L,
            elapsedMs = elapsedMs,
            baseColor = midBase,
            highlightColor = highlightColor
        )
        TelescopeShimmerBar(
            widthFraction = 0.84f,
            height = 13.5.dp,
            phaseOffsetMs = 110L,
            elapsedMs = elapsedMs,
            baseColor = midBase,
            highlightColor = highlightColor
        )
        TelescopeShimmerBar(
            widthFraction = 0.56f,
            height = 13.5.dp,
            phaseOffsetMs = 220L,
            elapsedMs = elapsedMs,
            baseColor = midBase,
            highlightColor = highlightColor
        )
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TelescopeShimmerPillBox(
                width = 82.dp,
                height = 32.dp,
                elapsedMs = elapsedMs,
                baseColor = midBase,
                highlightColor = highlightColor
            )
        }
    }
}

/**
 * Compact trailing shimmer line rendered directly below actively streaming words (just like
 * Gboard Writing Tools), signaling that more text is flowing in without a harsh block cursor.
 */
@Composable
internal fun TelescopeStreamingTailSkeleton(
    palette: DynamicShieldPalette,
    modifier: Modifier = Modifier
) {
    val elapsedMs = rememberWallClockElapsedMs(active = true)
    val tintColor = Color(palette.scanChipFillArgb)
    val baseColor = tintColor.copy(alpha = 0.14f)
    val highlightColor = tintColor.copy(alpha = 0.32f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp)
            .testTag("telescope_streaming_skeleton_tail")
    ) {
        TelescopeShimmerBar(
            widthFraction = 0.54f,
            height = 12.dp,
            phaseOffsetMs = 0L,
            elapsedMs = elapsedMs,
            baseColor = baseColor,
            highlightColor = highlightColor
        )
    }
}

/**
 * Subtle shimmering pill placeholder occupying the "Insert" button slot while text is still
 * streaming, preventing layout shift when the real Insert button appears.
 */
@Composable
internal fun TelescopeShimmerActionPill(
    palette: DynamicShieldPalette,
    modifier: Modifier = Modifier
) {
    val elapsedMs = rememberWallClockElapsedMs(active = true)
    val tintColor = Color(palette.scanChipFillArgb)
    TelescopeShimmerPillBox(
        width = 82.dp,
        height = 36.dp,
        elapsedMs = elapsedMs,
        baseColor = tintColor.copy(alpha = 0.15f),
        highlightColor = tintColor.copy(alpha = 0.34f),
        modifier = modifier.testTag("telescope_streaming_action_skeleton")
    )
}

@Composable
private fun TelescopeShimmerBar(
    widthFraction: Float,
    height: Dp,
    phaseOffsetMs: Long,
    elapsedMs: () -> Long,
    baseColor: Color,
    highlightColor: Color
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth(widthFraction)
            .height(height)
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val t = wallClockRestartFraction((elapsedMs() + phaseOffsetMs).coerceAtLeast(0L), SHIMMER_SWEEP_PERIOD_MS)
        val bandHalf = w * 0.38f
        val center = -bandHalf + t * (w + bandHalf * 2f)
        val brush = Brush.linearGradient(
            colors = listOf(baseColor, highlightColor, baseColor),
            start = Offset(center - bandHalf, 0f),
            end = Offset(center + bandHalf, h * 0.7f)
        )
        val radius = h * 0.5f
        drawRoundRect(
            brush = brush,
            topLeft = Offset.Zero,
            size = Size(w, h),
            cornerRadius = CornerRadius(radius, radius)
        )
    }
}

@Composable
private fun TelescopeShimmerPillBox(
    width: Dp,
    height: Dp,
    elapsedMs: () -> Long,
    baseColor: Color,
    highlightColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .width(width)
            .height(height)
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val t = wallClockRestartFraction(elapsedMs(), SHIMMER_SWEEP_PERIOD_MS)
        val bandHalf = w * 0.55f
        val center = -bandHalf + t * (w + bandHalf * 2f)
        val brush = Brush.linearGradient(
            colors = listOf(baseColor, highlightColor, baseColor),
            start = Offset(center - bandHalf, 0f),
            end = Offset(center + bandHalf, h * 0.5f)
        )
        val radius = h * 0.5f
        drawRoundRect(
            brush = brush,
            topLeft = Offset.Zero,
            size = Size(w, h),
            cornerRadius = CornerRadius(radius, radius)
        )
    }
}
