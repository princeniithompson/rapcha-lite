package com.princeniithompson.rapcha.ui.components.overlay

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos

/**
 * Wall-clock frame helpers driven directly by Compose's [withFrameNanos] (Choreographer).
 *
 * Unlike `Animatable.animateTo` or `rememberInfiniteTransition` (which obey
 * `Settings.Global.ANIMATOR_DURATION_SCALE` and freeze at 0 when the user enables
 * "Reduce animations" / "Remove animations" on Samsung or low-end Android devices),
 * these helpers stay smooth for Rapcha's functional voice and overlay feedback while
 * pacing low-power devices to ~30fps and doing zero work when inactive or in static previews.
 */
private const val LOW_POWER_FRAME_STEP_NANOS = 33_333_333L // ~30fps

@Composable
internal fun rememberWallClockElapsedMs(
    active: Boolean,
    lowPower: Boolean = false
): () -> Long {
    val elapsedMsState = remember { mutableLongStateOf(0L) }
    LaunchedEffect(active, lowPower) {
        if (!active) {
            elapsedMsState.longValue = 0L
            return@LaunchedEffect
        }
        val startNanos = withFrameNanos { it }
        var lastPublishNanos = startNanos
        elapsedMsState.longValue = 0L
        while (true) {
            val frameNanos = withFrameNanos { it }
            if (lowPower && (frameNanos - lastPublishNanos) < LOW_POWER_FRAME_STEP_NANOS) {
                continue
            }
            lastPublishNanos = frameNanos
            elapsedMsState.longValue = ((frameNanos - startNanos) / 1_000_000L).coerceAtLeast(0L)
        }
    }
    return remember(elapsedMsState) { { elapsedMsState.longValue } }
}

/**
 * Runs a bounded wall-clock transition from `0f` to `1f` over [durationMs] using [withFrameNanos],
 * immune to `ANIMATOR_DURATION_SCALE == 0f`.
 */
internal suspend fun animateWallClockProgress(
    durationMs: Long,
    easing: Easing = LinearEasing,
    onFrame: (easedProgress: Float) -> Unit
) {
    if (durationMs <= 0L) {
        onFrame(1f)
        return
    }
    val startNanos = withFrameNanos { it }
    onFrame(easing.transform(0f))
    val durationNanos = durationMs * 1_000_000L
    while (true) {
        val nowNanos = withFrameNanos { it }
        val raw = ((nowNanos - startNanos).toFloat() / durationNanos.toFloat()).coerceIn(0f, 1f)
        onFrame(easing.transform(raw))
        if (raw >= 1f) break
    }
}

/** Repeating `0f -> 1f` sawtooth fraction over [periodMs]. */
internal fun wallClockRestartFraction(elapsedMs: Long, periodMs: Long): Float {
    if (periodMs <= 0L) return 0f
    val mod = ((elapsedMs % periodMs) + periodMs) % periodMs
    return (mod.toFloat() / periodMs.toFloat()).coerceIn(0f, 1f)
}

/** Ping-pong `0f -> 1f -> 0f` wave where each leg takes [halfPeriodMs]. */
internal fun wallClockReverseFraction(
    elapsedMs: Long,
    halfPeriodMs: Long,
    easing: Easing = FastOutSlowInEasing
): Float {
    if (halfPeriodMs <= 0L) return 0f
    val cycle = halfPeriodMs * 2L
    val mod = ((elapsedMs % cycle) + cycle) % cycle
    val raw = if (mod < halfPeriodMs) {
        mod.toFloat() / halfPeriodMs.toFloat()
    } else {
        1f - ((mod - halfPeriodMs).toFloat() / halfPeriodMs.toFloat())
    }.coerceIn(0f, 1f)
    return easing.transform(raw)
}

/** Linearly interpolates between [start] and [end] by [fraction]. */
internal fun wallClockLerp(start: Float, end: Float, fraction: Float): Float =
    start + (end - start) * fraction
