package com.princeniithompson.rapcha.ui.components.overlay

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * Live pipeline stage reported by [com.princeniithompson.rapcha.service.FloatingBubbleService]
 * while finalizing and injecting dictation text so the Pixel Glow finishing animation adapts
 * intelligently and NEVER finishes before text has actually landed.
 */
enum class PixelGlowFinishStage {
    /** Not finalizing. */
    NONE,
    /** Waiting for Gemini Live `activityEnd` final transcript. */
    FINALIZING_LIVE,
    /** Live stream dropped/timed out and switched to batch audio transcription (longer expected wait). */
    FINALIZING_BATCH,
    /** Transcript has arrived and `FloatingTextInjector.injectReporting()` is actively injecting right now. */
    INJECTING,
    /** Text has actually landed in the field; complete the right-exit swipe and fade out. */
    INJECTED
}

/**
 * Real-time signal driving [PixelGlowFinishController].
 *
 * @property stage Current stage of the finalization/injection pipeline.
 * @property estimatedProcessingSec Dynamic workload estimate in seconds derived from real
 *   uncommitted audio duration, session length, Live preview readiness, and Smart Mode.
 */
data class PixelGlowFinishSignal(
    val stage: PixelGlowFinishStage = PixelGlowFinishStage.NONE,
    val estimatedProcessingSec: Float = 1.2f
)

/**
 * Internal visual phase of the smart finishing animation.
 */
enum class PixelGlowFinishPhase {
    IDLE,
    /** Reverse of opening wings: Google rainbow gathers inward from both sides to center. */
    CLOSING_WINGS,
    /** Orb glides rightward at smart adaptive speed; wraps seamlessly left-to-right if wait is long. */
    GLIDING_WAIT,
    /** Text has landed: crisp swipe into the right edge + smooth fade-out. */
    SWIPING_OUT,
    /** Orb exited right and container faded to alpha 0; ready to collapse overlay window. */
    FINISHED
}

/**
 * Frame-driven, zero-allocation smart finishing controller for the Pixel Glow pill:
 *
 * 1. **Closing Wings (`0..240 ms`):** Exact reverse of Start's opening wings — full-width Google
 *    rainbow folds smoothly inward from both left and right edges into a luminous orb at center
 *    (`width: 1.0 -> 0.38`, `centerX = 0.50`, `height >= 0.42`).
 * 2. **Smart Adaptive Glide (`GLIDING_WAIT`):** Once gathered in the middle, if text has not yet
 *    landed (`stage != INJECTED`), the orb NEVER freezes statically and NEVER finishes early:
 *    - Glides rightward from center (`0.50 -> 1.28`) at a speed adapted to [PixelGlowFinishSignal.estimatedProcessingSec]
 *      and live [PixelGlowFinishStage] (`FINALIZING_LIVE`, `FINALIZING_BATCH`, `INJECTING`).
 *    - Short phrases glide briskly; long multi-minute dictations / batch fallback glide slowly and
 *      deliberately, always staying visibly in motion (`>= MIN_VISIBLE_SPEED`).
 *    - If the orb fully enters/exits the right edge (`1.28`) and text still has not landed, it
 *      wraps seamlessly to just off the left edge (`-0.28`) — without replaying opening or closing
 *      wings — and glides left-to-right again for as long as needed with `containerAlpha = 1f`.
 *    - The moment `stage == INJECTING`, the orb smoothly accelerates forward.
 * 3. **Exit Swipe & Fade (`SWIPING_OUT` -> `FINISHED`):** Triggered ONLY AFTER `stage == INJECTED`
 *    (text has actually landed). Completes a crisp swipe to the right exit (`1.28`) and fades the
 *    container smoothly to `0f` as the orb enters the right edge, never collapsing to a thin line.
 */
internal class PixelGlowFinishController {

    companion object {
        const val CLOSING_WINGS_DURATION_SEC = 0.24f
        const val ORB_WIDTH = 0.38f
        const val RIGHT_EXIT_X = 1.28f
        const val LEFT_ENTER_X = -0.28f
        const val FADE_START_X = 0.85f

        /** Minimum rightward velocity (pill-widths/sec) so users always see unmistakable live motion. */
        const val MIN_VISIBLE_SPEED = 0.18f
        const val MAX_WAIT_SPEED = 0.96f
        const val INJECTING_SPEED = 0.68f
        const val INJECTING_WRAP_SPEED = 0.42f
        const val MIN_SWIPE_OUT_SPEED = 2.60f

        private const val MAX_DT_SEC = 1f / 20f

        private fun easeInOutCubic(t: Float): Float {
            val c = t.coerceIn(0f, 1f)
            return if (c < 0.5f) {
                4f * c * c * c
            } else {
                val f = -2f * c + 2f
                1f - (f * f * f) * 0.5f
            }
        }
    }

    var phase: PixelGlowFinishPhase = PixelGlowFinishPhase.IDLE
        private set

    var centerX: Float = 0.50f
        private set

    var currentSpeed: Float = 0f
        private set

    var wrapCount: Int = 0
        private set

    var totalElapsedSec: Float = 0f
        private set

    var currentEnvelope: RainbowEnvelopeState = RainbowEnvelopeState()
        private set

    val isDismissFinished: Boolean
        get() = phase == PixelGlowFinishPhase.FINISHED

    private var closingElapsedSec: Float = 0f
    private var waitElapsedSec: Float = 0f
    private var swipeSpeed: Float = MIN_SWIPE_OUT_SPEED
    private var colorPhase: Float = 0f

    fun reset() {
        phase = PixelGlowFinishPhase.IDLE
        centerX = 0.50f
        currentSpeed = 0f
        wrapCount = 0
        totalElapsedSec = 0f
        closingElapsedSec = 0f
        waitElapsedSec = 0f
        swipeSpeed = MIN_SWIPE_OUT_SPEED
        colorPhase = 0f
        currentEnvelope = RainbowEnvelopeState()
    }

    fun step(dtSec: Float, signal: PixelGlowFinishSignal): RainbowEnvelopeState {
        if (signal.stage == PixelGlowFinishStage.NONE) {
            reset()
            return currentEnvelope
        }

        val dt = dtSec.coerceIn(0f, MAX_DT_SEC)
        totalElapsedSec += dt

        if (phase == PixelGlowFinishPhase.IDLE) {
            phase = PixelGlowFinishPhase.CLOSING_WINGS
            closingElapsedSec = 0f
            waitElapsedSec = 0f
            centerX = 0.50f
            currentSpeed = 0f
            wrapCount = 0
            colorPhase = 0f
        }

        when (phase) {
            PixelGlowFinishPhase.CLOSING_WINGS -> stepClosingWings(dt, signal)
            PixelGlowFinishPhase.GLIDING_WAIT -> stepGlidingWait(dt, signal)
            PixelGlowFinishPhase.SWIPING_OUT -> stepSwipingOut(dt)
            PixelGlowFinishPhase.FINISHED -> {
                currentEnvelope = RainbowEnvelopeState(
                    rainbowAlpha = 0f,
                    rainbowHeight = 0.38f,
                    rainbowCenterX = RIGHT_EXIT_X,
                    rainbowWidth = ORB_WIDTH,
                    startAccentFloor = 0f,
                    accentSuppress = 1f,
                    containerAlpha = 0f,
                    rainbowColorPhase = colorPhase
                )
            }
            PixelGlowFinishPhase.IDLE -> Unit
        }
        return currentEnvelope
    }

    private fun stepClosingWings(dt: Float, signal: PixelGlowFinishSignal) {
        closingElapsedSec += dt
        val u = (closingElapsedSec / CLOSING_WINGS_DURATION_SEC).coerceIn(0f, 1f)
        val ease = easeInOutCubic(u)
        val fadeIn = smoothStep(0f, 0.075f, closingElapsedSec)

        centerX = 0.50f
        val width = 1.0f - (1.0f - ORB_WIDTH) * ease
        val height = 0.48f - 0.04f * ease

        currentEnvelope = RainbowEnvelopeState(
            rainbowAlpha = fadeIn,
            rainbowHeight = height,
            rainbowCenterX = centerX,
            rainbowWidth = width,
            startAccentFloor = 0f,
            accentSuppress = fadeIn,
            containerAlpha = 1f,
            rainbowColorPhase = colorPhase
        )

        if (closingElapsedSec >= CLOSING_WINGS_DURATION_SEC) {
            if (signal.stage == PixelGlowFinishStage.INJECTED) {
                enterSwipingOut()
            } else {
                phase = PixelGlowFinishPhase.GLIDING_WAIT
                waitElapsedSec = 0f
                // Seed gentle initial rightward momentum right out of the center gather
                currentSpeed = computeTargetWaitSpeed(signal) * 0.65f
            }
        }
    }

    private fun stepGlidingWait(dt: Float, signal: PixelGlowFinishSignal) {
        if (signal.stage == PixelGlowFinishStage.INJECTED) {
            enterSwipingOut()
            stepSwipingOut(dt)
            return
        }

        waitElapsedSec += dt
        val targetSpeed = computeTargetWaitSpeed(signal)
        val speedTau = if (targetSpeed > currentSpeed) 0.11f else 0.20f
        currentSpeed += (targetSpeed - currentSpeed) * (1f - exp(-dt / speedTau))
        currentSpeed = currentSpeed.coerceAtLeast(MIN_VISIBLE_SPEED)

        centerX += currentSpeed * dt
        colorPhase = (colorPhase + dt * (0.10f + 0.14f * (currentSpeed / INJECTING_SPEED).coerceIn(0f, 1f))) % 1f

        // Fully entered/exited into the right side while text STILL hasn't landed ->
        // wrap seamlessly to just off the left edge and glide left-to-right again (no opening/closing wings!)
        if (centerX >= RIGHT_EXIT_X) {
            wrapCount++
            centerX = LEFT_ENTER_X + (centerX - RIGHT_EXIT_X).coerceAtMost(0.05f)
        }

        val speedNorm = ((currentSpeed - MIN_VISIBLE_SPEED) / (INJECTING_SPEED - MIN_VISIBLE_SPEED)).coerceIn(0f, 1f)
        val orbWidth = ORB_WIDTH + 0.05f * speedNorm
        val breatheHeight = 0.43f + 0.025f * sin(waitElapsedSec * 3.1f)

        currentEnvelope = RainbowEnvelopeState(
            rainbowAlpha = 1f,
            rainbowHeight = breatheHeight,
            rainbowCenterX = centerX,
            rainbowWidth = orbWidth,
            startAccentFloor = 0f,
            accentSuppress = 1f,
            containerAlpha = 1f,
            rainbowColorPhase = colorPhase
        )
    }

    private fun enterSwipingOut() {
        phase = PixelGlowFinishPhase.SWIPING_OUT
        // If text landed just as the orb wrapped completely off the left edge, bring it smoothly to the left rim
        if (centerX < -0.08f) {
            centerX = -0.08f
        }
        val remainingDist = (RIGHT_EXIT_X - centerX).coerceAtLeast(0.18f)
        // Adaptive exit duration: ~180 ms from middle (0.50 -> 1.28), ~125 ms if already near right, ~250 ms from left
        val desiredSwipeSec = (0.11f + 0.105f * remainingDist).coerceIn(0.12f, 0.26f)
        swipeSpeed = max(max(currentSpeed, MIN_SWIPE_OUT_SPEED), remainingDist / desiredSwipeSec)
    }

    private fun stepSwipingOut(dt: Float) {
        // Accelerate briskly into the right exit swipe
        currentSpeed += (swipeSpeed - currentSpeed) * (1f - exp(-dt / 0.045f))
        val stepSpeed = max(currentSpeed, MIN_SWIPE_OUT_SPEED)
        centerX += stepSpeed * dt
        colorPhase = (colorPhase + dt * 0.22f) % 1f

        if (centerX >= RIGHT_EXIT_X) {
            centerX = RIGHT_EXIT_X
            phase = PixelGlowFinishPhase.FINISHED
            currentEnvelope = RainbowEnvelopeState(
                rainbowAlpha = 0f,
                rainbowHeight = 0.38f,
                rainbowCenterX = RIGHT_EXIT_X,
                rainbowWidth = ORB_WIDTH,
                startAccentFloor = 0f,
                accentSuppress = 1f,
                containerAlpha = 0f,
                rainbowColorPhase = colorPhase
            )
            return
        }

        val exitFade = 1f - smoothStep(FADE_START_X, RIGHT_EXIT_X, centerX)
        val rainbowTailFade = 1f - smoothStep(1.04f, RIGHT_EXIT_X, centerX)
        val swipeWidth = ORB_WIDTH + 0.06f * (1f - smoothStep(0.95f, RIGHT_EXIT_X, centerX))

        currentEnvelope = RainbowEnvelopeState(
            rainbowAlpha = rainbowTailFade,
            rainbowHeight = 0.42f - 0.04f * (1f - exitFade),
            rainbowCenterX = centerX,
            rainbowWidth = swipeWidth,
            startAccentFloor = 0f,
            accentSuppress = 1f,
            containerAlpha = exitFade,
            rainbowColorPhase = colorPhase
        )
    }

    private fun computeTargetWaitSpeed(signal: PixelGlowFinishSignal): Float {
        if (signal.stage == PixelGlowFinishStage.INJECTING) {
            return if (wrapCount == 0) INJECTING_SPEED else INJECTING_WRAP_SPEED
        }

        val estSec = signal.estimatedProcessingSec.coerceIn(0.45f, 8.0f)
        if (signal.stage == PixelGlowFinishStage.FINALIZING_BATCH) {
            // Batch fallback takes multiple seconds: patient, steady, clearly visible glide
            return if (wrapCount == 0) 0.24f else 0.32f
        }

        // First pass covers 0.50 -> 1.28 (0.78 pill-widths); subsequent wraps cover -0.28 -> 1.28 (1.56 pill-widths)
        if (wrapCount == 0) {
            val baseSpeed = (0.78f / estSec).coerceIn(MIN_VISIBLE_SPEED, MAX_WAIT_SPEED)
            // If actual wait is running longer than initially estimated, gently decelerate into a calm cruise
            val overrunRatio = (waitElapsedSec / estSec).coerceAtLeast(0f)
            val patienceScale = if (overrunRatio > 0.70f) {
                (1f / (1f + (overrunRatio - 0.70f) * 0.85f)).coerceIn(0.42f, 1f)
            } else {
                1f
            }
            return (baseSpeed * patienceScale).coerceIn(MIN_VISIBLE_SPEED, MAX_WAIT_SPEED)
        }

        // Subsequent left-to-right passes on very long waits: smooth ~4.2–5.0 s per full sweep
        return (0.34f / (1f + (wrapCount - 1) * 0.12f)).coerceIn(MIN_VISIBLE_SPEED, 0.38f)
    }
}
