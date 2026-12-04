package com.princeniithompson.rapcha.ui.components.overlay.sections

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.princeniithompson.rapcha.ui.components.overlay.animateWallClockProgress
import com.princeniithompson.rapcha.ui.components.overlay.rememberWallClockElapsedMs
import com.princeniithompson.rapcha.ui.components.overlay.wallClockLerp
import com.princeniithompson.rapcha.ui.components.overlay.wallClockRestartFraction
import com.princeniithompson.rapcha.ui.components.overlay.wallClockReverseFraction

/**
 * State holder managing animations, audio amplitude smoothing, and completion transitions
 * for the floating dictation popup.
 */
@Stable
class FloatingDictationPopupState(
    private val glowPulseProvider: () -> Float,
    private val phase1Provider: () -> Float,
    private val phase2Provider: () -> Float,
    private val animatedAmplitudeProvider: () -> Float,
    private val idleBreathingProvider: () -> Float,
    val cursorAlphaProvider: () -> Float,
    private val morphProgressProvider: () -> Float,
    val sunsetEntranceProgress: Float,
    private val waitingLoopProgressProvider: () -> Float,
    val isFinalizing: Boolean,
    val isPolishing: Boolean,
    val scrollState: ScrollState,
    val mimicTalkingWhenSilent: Boolean = false,
    val lowPower: Boolean = false,
    private val onLocalCompleteTriggered: () -> Unit
) {
    val glowPulse: Float get() = glowPulseProvider()
    val phase1: Float get() = phase1Provider()
    val phase2: Float get() = phase2Provider()
    val animatedAmplitude: Float get() = animatedAmplitudeProvider()
    val idleBreathing: Float get() = idleBreathingProvider()
    val cursorAlpha: Float get() = cursorAlphaProvider()
    val morphProgress: Float get() = morphProgressProvider()
    val waitingLoopProgress: Float get() = waitingLoopProgressProvider()

    val effectiveAmp: Float
        get() {
            val animAmp = animatedAmplitude
            if (mimicTalkingWhenSilent) {
                return if (animAmp > 0.05f) {
                    animAmp.coerceIn(0.85f, 1.0f)
                } else {
                    (0.88f + 0.12f * kotlin.math.abs(kotlin.math.sin(phase1 * 3.2f))).coerceIn(0.85f, 1.0f)
                }
            }
            val voiceWeight = (animAmp / 0.18f).coerceIn(0f, 1f)
            return ((1f - voiceWeight) * idleBreathing + animAmp).coerceIn(0.08f, 1f)
        }

    fun markLocalComplete() {
        onLocalCompleteTriggered()
    }
}

@Composable
fun rememberFloatingDictationPopupState(
    transcriptText: String,
    isRecording: Boolean,
    isPendingFinalizing: Boolean,
    isPolishing: Boolean,
    audioAmplitude: Float,
    mimicTalkingWhenSilent: Boolean = false,
    bubbleVisible: Boolean = true,
    lowPower: Boolean = false
): FloatingDictationPopupState {
    val twoPi = (2.0 * Math.PI).toFloat()
    val elapsedMs = rememberWallClockElapsedMs(active = bubbleVisible, lowPower = lowPower)
    val glowPulseProvider: () -> Float
    val phase1Provider: () -> Float
    val phase2Provider: () -> Float
    val idleBreathingProvider: () -> Float
    val waitingLoopAnimProvider: () -> Float
    val cursorAlphaProvider: () -> Float

    if (bubbleVisible) {
        if (lowPower) {
            phase1Provider = { wallClockRestartFraction(elapsedMs(), 3600L) * twoPi }
            phase2Provider = { twoPi - wallClockRestartFraction(elapsedMs(), 3600L) * twoPi }
            glowPulseProvider = {
                val p1 = wallClockRestartFraction(elapsedMs(), 3600L) * twoPi
                0.92f + 0.08f * kotlin.math.sin(p1.toDouble()).toFloat()
            }
            idleBreathingProvider = { 0.12f }
            waitingLoopAnimProvider = { wallClockRestartFraction(elapsedMs(), 3600L) }
            cursorAlphaProvider = {
                wallClockLerp(1f, 0.15f, wallClockReverseFraction(elapsedMs(), 850L, FastOutSlowInEasing))
            }
        } else {
            glowPulseProvider = {
                wallClockLerp(0.85f, 1.05f, wallClockReverseFraction(elapsedMs(), 1800L, FastOutSlowInEasing))
            }
            phase1Provider = { wallClockRestartFraction(elapsedMs(), 2200L) * twoPi }
            phase2Provider = { (1f - wallClockRestartFraction(elapsedMs(), 3000L)) * twoPi }
            idleBreathingProvider = {
                wallClockLerp(0.08f, 0.18f, wallClockReverseFraction(elapsedMs(), 2400L, FastOutSlowInEasing))
            }
            waitingLoopAnimProvider = {
                FastOutSlowInEasing.transform(wallClockRestartFraction(elapsedMs(), 1800L))
            }
            cursorAlphaProvider = {
                wallClockLerp(1f, 0f, wallClockReverseFraction(elapsedMs(), 550L, FastOutSlowInEasing))
            }
        }
    } else {
        glowPulseProvider = { 0.95f }
        phase1Provider = { 0f }
        phase2Provider = { 0f }
        idleBreathingProvider = { 0.12f }
        waitingLoopAnimProvider = { 0f }
        cursorAlphaProvider = { 1f }
    }

    // Asymmetric audio amplitude tracking; silent mimicTalkingWhenSilent modulation runs in draw phase.
    val rawTargetAmp = if (isRecording && audioAmplitude > 0.05f) {
        audioAmplitude.coerceIn(0f, 1f)
    } else 0f
    var prevTargetAmp by remember { mutableFloatStateOf(0f) }
    val isAttacking = rawTargetAmp > prevTargetAmp

    val animatedAmplitudeState = animateFloatAsState(
        targetValue = rawTargetAmp,
        animationSpec = if (isAttacking) {
            spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessHigh)
        } else {
            spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow)
        },
        label = "animatedAmplitude"
    )

    LaunchedEffect(rawTargetAmp) {
        prevTargetAmp = rawTargetAmp
    }

    var isCompletingLocally by remember { mutableStateOf(false) }
    val isFinalizing = isPendingFinalizing || isCompletingLocally
    val isFinishingActive = isFinalizing || isPolishing

    val exitAnimProgress = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isFinishingActive) {
        if (isFinishingActive) {
            animateWallClockProgress(durationMs = 1400L) { raw ->
                exitAnimProgress.floatValue = raw
            }
        } else {
            exitAnimProgress.floatValue = 0f
        }
    }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            isCompletingLocally = false
        }
    }

    val scrollState = rememberScrollState()
    // Movie end-credits upward roll: whenever new speech wraps onto a new line (maxValue grows),
    // smoothly glide upward with a critically-damped low-stiffness spring (~435ms, zero bounce,
    // full velocity continuity if speech wraps again mid-roll).
    LaunchedEffect(scrollState.maxValue) {
        val target = scrollState.maxValue
        when {
            target == 0 && scrollState.value != 0 -> scrollState.scrollTo(0)
            target > scrollState.value -> scrollState.animateScrollTo(
                value = target,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = 180f
                )
            )
            target < scrollState.value -> scrollState.scrollTo(target)
        }
    }

    return remember(
        isFinalizing, isPolishing, scrollState, mimicTalkingWhenSilent, lowPower, bubbleVisible
    ) {
        FloatingDictationPopupState(
            glowPulseProvider = glowPulseProvider,
            phase1Provider = phase1Provider,
            phase2Provider = phase2Provider,
            animatedAmplitudeProvider = { animatedAmplitudeState.value },
            idleBreathingProvider = idleBreathingProvider,
            cursorAlphaProvider = cursorAlphaProvider,
            morphProgressProvider = { exitAnimProgress.floatValue },
            sunsetEntranceProgress = 1f,
            waitingLoopProgressProvider = {
                if (isFinishingActive && exitAnimProgress.floatValue >= 0.999f) waitingLoopAnimProvider() else 0f
            },
            isFinalizing = isFinalizing,
            isPolishing = isPolishing,
            scrollState = scrollState,
            mimicTalkingWhenSilent = mimicTalkingWhenSilent,
            lowPower = lowPower,
            onLocalCompleteTriggered = {
                isCompletingLocally = true
            }
        )
    }
}
