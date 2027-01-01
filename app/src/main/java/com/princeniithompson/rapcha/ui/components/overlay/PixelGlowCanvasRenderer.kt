package com.princeniithompson.rapcha.ui.components.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.util.Log
import android.view.Choreographer
import android.view.View
import android.view.WindowManager
import com.princeniithompson.rapcha.diagnostics.GlowHeartbeatLogEntry
import kotlin.math.sin

private const val RENDERER_TAG = "PixelGlowRenderer"

internal fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * Where the wings of the light are: they open from the middle, and while the words are written they
 * gather in the middle and run to the right. The wings have Google's colours.
 */
internal data class RainbowEnvelopeState(
    val rainbowAlpha: Float = 0f,
    val rainbowHeight: Float = 0.45f,
    val rainbowCenterX: Float = 0.50f,
    val rainbowWidth: Float = 1.0f,
    val startAccentFloor: Float = 0f,
    val accentSuppress: Float = 0f,
    val containerAlpha: Float = 1f,
    val rainbowColorPhase: Float = 0f,
    /** 1 = the colours move together with the wings. 0 = every colour stays in its place. */
    val coloursFollow: Float = 1f
)

/**
 * The user stops while the light still opens. The closing step takes over from the picture that is on
 * the screen right now, so nothing jumps.
 * @param from the last picture of the opening
 * @param to the picture of the closing step
 * @param t how far the closing step is, 0..1. From 1 on only [to] counts.
 */
internal fun handOver(from: RainbowEnvelopeState, to: RainbowEnvelopeState, t: Float): RainbowEnvelopeState {
    if (t >= 1f) return to
    val x = smoothStep(0f, 1f, t)
    fun mix(a: Float, b: Float) = a + (b - a) * x
    // The wings never open wider again. Very small ones grow only to the size that flies out.
    val widest = mix(from.rainbowWidth, maxOf(from.rainbowWidth, PixelGlowFinishController.ORB_WIDTH))
    return to.copy(
        rainbowAlpha = maxOf(from.rainbowAlpha, to.rainbowAlpha),
        rainbowHeight = mix(from.rainbowHeight, to.rainbowHeight),
        rainbowWidth = minOf(widest, to.rainbowWidth),
        accentSuppress = maxOf(from.accentSuppress, to.accentSuppress),
        coloursFollow = mix(from.coloursFollow, to.coloursFollow)
    )
}

private fun easeOutCubic(t: Float): Float {
    val c = t.coerceIn(0f, 1f)
    val inv = 1f - c
    return 1f - inv * inv * inv
}

/**
 * Sequenced fixed-envelope START animation (1200 ms total) — completely independent of mic level or settled state:
 * - 0-180 ms: container opens and becomes 100% visible first with NO rainbow yet (dark calm pill while mic calibrates).
 * - 180-250 ms: brief 70 ms beat so the user clearly registers the open container before colors ignite.
 * - 250-580 ms: rainbow blooms from bottom center outward (`25% -> 100%` width, `34% -> 50%` height).
 * - 580-920 ms: full-width rainbow holds at 50% (`>= 45%`) height long enough to comfortably read the colors.
 * - 920-1200 ms: smooth crossfade into live voice-reactive accent glow, reaching full voice control right at 1200 ms.
 */
internal fun evalStartRainbowEnvelope(elapsedMs: Float): RainbowEnvelopeState {
    val t = elapsedMs.coerceAtLeast(0f)
    return when {
        t <= 180f -> RainbowEnvelopeState(
            rainbowAlpha = 0f,
            rainbowHeight = 0.34f,
            rainbowCenterX = 0.50f,
            rainbowWidth = 0.25f,
            startAccentFloor = 0f,
            accentSuppress = 1f,
            containerAlpha = smoothStep(0f, 180f, t)
        )
        t <= 250f -> RainbowEnvelopeState(
            rainbowAlpha = 0f,
            rainbowHeight = 0.34f,
            rainbowCenterX = 0.50f,
            rainbowWidth = 0.25f,
            startAccentFloor = 0f,
            accentSuppress = 1f,
            containerAlpha = 1f
        )
        t <= 580f -> {
            val u = ((t - 250f) / 330f).coerceIn(0f, 1f)
            val ease = easeOutCubic(u)
            RainbowEnvelopeState(
                rainbowAlpha = smoothStep(250f, 310f, t),
                rainbowHeight = 0.34f + 0.16f * ease,
                rainbowCenterX = 0.50f,
                rainbowWidth = 0.25f + 0.75f * ease,
                startAccentFloor = 0f,
                accentSuppress = 1f,
                containerAlpha = 1f,
                coloursFollow = 0f
            )
        }
        t <= 920f -> {
            val prep = smoothStep(840f, 920f, t)
            RainbowEnvelopeState(
                rainbowAlpha = 1f,
                rainbowHeight = 0.50f,
                rainbowCenterX = 0.50f,
                rainbowWidth = 1.0f,
                startAccentFloor = 0.36f * prep,
                accentSuppress = 1f - prep,
                containerAlpha = 1f,
                coloursFollow = 0f
            )
        }
        t <= 1200f -> {
            val u = ((t - 920f) / 280f).coerceIn(0f, 1f)
            RainbowEnvelopeState(
                rainbowAlpha = 1f - smoothStep(920f, 1200f, t),
                rainbowHeight = 0.50f - 0.05f * u,
                rainbowCenterX = 0.50f,
                rainbowWidth = 1.0f,
                startAccentFloor = 0.36f * (1f - smoothStep(960f, 1200f, t)),
                accentSuppress = 0f,
                containerAlpha = 1f,
                coloursFollow = 0f
            )
        }
        else -> RainbowEnvelopeState(
            rainbowAlpha = 0f,
            rainbowHeight = 0.45f,
            rainbowCenterX = 0.50f,
            rainbowWidth = 1.0f,
            startAccentFloor = 0f,
            accentSuppress = 0f,
            containerAlpha = 1f
        )
    }
}

/**
 * Two-stage fixed-envelope FINISH animation — completely independent of mic level or settled state:
 * - Stage 1 (Finalizing / Waiting for text to land, `isFadeOutReady = false`):
 *   - 0-150 ms: glow turns into 40% Google rainbow along bottom with soft top edge.
 *   - 150 ms+: container stays 100% visible while the Google rainbow gently flows horizontally
 *     with a soft 34-42% breathing wave until text actually lands in the field.
 * - Stage 2 (Dismiss fade-out, `isFadeOutReady = true`):
 *   - Quick sessions (`elapsedMs < 600 ms`): smoothly relaxes right-of-center into a soft 33% lump.
 *   - Once `elapsedMs >= 600 ms` (`fadeOutElapsedMs` ticks `0..200 ms`): holds right-relaxed 33% lump
 *     (smoothly easing from the flowing loop on long sessions) and fades rainbow + dots + container
 *     out together over 200 ms without ever collapsing to a thin line.
 */
internal fun evalFinishRainbowEnvelope(
    elapsedMs: Float,
    isFadeOutReady: Boolean = true,
    fadeOutElapsedMs: Float = (elapsedMs - 600f).coerceAtLeast(0f)
): RainbowEnvelopeState {
    val t = elapsedMs.coerceAtLeast(0f)
    if (t <= 150f) {
        val u = (t / 150f).coerceIn(0f, 1f)
        val ease = easeOutCubic(u)
        return RainbowEnvelopeState(
            rainbowAlpha = ease,
            rainbowHeight = 0.40f,
            rainbowCenterX = 0.50f,
            rainbowWidth = 1.0f,
            startAccentFloor = 0f,
            accentSuppress = ease,
            containerAlpha = 1f,
            rainbowColorPhase = 0f
        )
    }

    if (!isFadeOutReady) {
        val loopSec = (t - 150f) / 1000f
        val breatheHeight = 0.38f + 0.04f * sin(loopSec * 2.8f)
        val driftCenterX = 0.50f + 0.06f * sin(loopSec * 1.9f)
        val flowPhase = (loopSec * 0.42f) % 1f
        return RainbowEnvelopeState(
            rainbowAlpha = 1f,
            rainbowHeight = breatheHeight,
            rainbowCenterX = driftCenterX,
            rainbowWidth = 1.0f,
            startAccentFloor = 0f,
            accentSuppress = 1f,
            containerAlpha = 1f,
            rainbowColorPhase = flowPhase
        )
    }

    if (t < 600f) {
        val relax = smoothStep(150f, 520f, t)
        return RainbowEnvelopeState(
            rainbowAlpha = 1f,
            rainbowHeight = 0.40f - 0.07f * relax,
            rainbowCenterX = 0.50f + 0.16f * relax,
            rainbowWidth = 1.0f - 0.40f * relax,
            startAccentFloor = 0f,
            accentSuppress = 1f,
            containerAlpha = 1f,
            rainbowColorPhase = 0f
        )
    }

    val fElapsed = fadeOutElapsedMs.coerceAtLeast(0f)
    val fadeOut = 1f - smoothStep(0f, 200f, fElapsed)
    val holdStartMs = (t - fElapsed).coerceAtLeast(0f)
    val fromProcessingLoop = holdStartMs > 620f
    return if (fromProcessingLoop) {
        val settleRight = smoothStep(0f, 120f, fElapsed)
        val loopSec = (t - 150f) / 1000f
        RainbowEnvelopeState(
            rainbowAlpha = fadeOut,
            rainbowHeight = 0.38f - 0.05f * settleRight,
            rainbowCenterX = 0.50f + 0.16f * settleRight,
            rainbowWidth = 1.0f - 0.40f * settleRight,
            startAccentFloor = 0f,
            accentSuppress = 1f,
            containerAlpha = fadeOut,
            rainbowColorPhase = (loopSec * 0.42f) % 1f
        )
    } else {
        RainbowEnvelopeState(
            rainbowAlpha = fadeOut,
            rainbowHeight = 0.33f,
            rainbowCenterX = 0.66f,
            rainbowWidth = 0.60f,
            startAccentFloor = 0f,
            accentSuppress = 1f,
            containerAlpha = fadeOut,
            rainbowColorPhase = 0f
        )
    }
}

/**
 * The moving light of Pixel Glow. A plain Android [View] that gets every picture from
 * [Choreographer.FrameCallback], so the light never stops, also when animations are turned off on the
 * phone. It writes one line per second to Diagnostics and notices when the light stands still.
 */
internal class PixelGlowSurfaceView(context: Context) : View(context) {
    private val renderer = PixelLightRenderer()
    private val light = PixelLightMotion()
    private val hills = PixelLightMotion.Hills { u ->
        val rest = PixelGlowAnimationEngine.RESTING_HEIGHT
        ((engine?.surfaceHeightAtNormalizedX(u) ?: rest) - rest) / (PixelGlowAnimationEngine.PEAK_HEIGHT - rest)
    }
    private val diagnosticsTracker = GlowHeightSpanTracker()
    private val frameRateController = AdaptiveGlowFrameRateController()
    private val clipPath = Path()
    private val clipRect = RectF()

    private var engine: PixelGlowAnimationEngine? = null
    private var colors: TalkColors? = null
    private var offline: Boolean = false
    private var lowPower: Boolean = false
    private var shouldAnimate: Boolean = false
    private var isRecording: Boolean = false
    private var isPendingFinalizing: Boolean = false

    private var audioAmplitudeProvider: () -> Float = { 0f }
    private var speechBandDbProvider: () -> Float? = { null }
    private var rainbowEnvelopeProvider: () -> RainbowEnvelopeState = { RainbowEnvelopeState() }
    private var onHeartbeat: ((GlowHeartbeatLogEntry) -> Unit)? = null

    private var frameCallbackPosted: Boolean = false
    private var trackingLoopActive: Boolean = false
    private var lastVsyncNanos: Long = 0L
    private var lastDrawnFrameNanos: Long = 0L
    private var frameCount: Long = 0L

    private fun resolveDisplayRefreshRateHz(): Float {
        val viewRate = try {
            display?.refreshRate ?: 0f
        } catch (_: Throwable) {
            0f
        }
        if (viewRate.isFinite() && viewRate >= 24f) return viewRate
        val wmRate = try {
            @Suppress("DEPRECATION")
            (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay?.refreshRate ?: 0f
        } catch (_: Throwable) {
            0f
        }
        return if (wmRate.isFinite() && wmRate >= 24f) wmRate else 60f
    }

    private fun resetFrameRateGovernor() {
        frameRateController.reset(
            nativeRefreshHzFloat = resolveDisplayRefreshRateHz(),
            lowPower = lowPower
        )
        lastVsyncNanos = 0L
        lastDrawnFrameNanos = 0L
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameCallbackPosted = false
            if (!shouldAnimate || !isAttachedToWindow) {
                if (trackingLoopActive) {
                    trackingLoopActive = false
                    PixelGlowAnimationTracker.onLoopStopped()
                }
                return
            }

            // Re-post immediately for the next vsync frame so the animation loop never stalls
            postNextFrame()

            if (lastVsyncNanos == 0L) {
                lastVsyncNanos = frameTimeNanos
                lastDrawnFrameNanos = frameTimeNanos
                invalidate()
                return
            }

            val vsyncDeltaNanos = frameTimeNanos - lastVsyncNanos
            if (vsyncDeltaNanos <= 0L) return
            lastVsyncNanos = frameTimeNanos

            val wasCapped = frameRateController.isCappedTo60
            val shouldDraw = frameRateController.onVsyncTick(vsyncDeltaNanos)
            if (!wasCapped && frameRateController.isCappedTo60) {
                Log.i(
                    RENDERER_TAG,
                    "Glow stepped down from ${frameRateController.nativeRefreshHz}Hz to 60fps cap " +
                        "(late=${frameRateController.lateFrames}/${frameRateController.measuredFrames})"
                )
            }
            if (!shouldDraw) return

            val drawElapsedNanos = (frameTimeNanos - lastDrawnFrameNanos).coerceAtLeast(1L)
            val dtSec = (drawElapsedNanos / 1_000_000_000f).coerceIn(0f, 1f / 30f)
            lastDrawnFrameNanos = frameTimeNanos

            val eng = engine ?: return
            val micActive = isRecording && !isPendingFinalizing
            if (micActive) {
                val bandDb = speechBandDbProvider()
                if (bandDb != null) {
                    eng.stepDb(dtSec, bandDb)
                } else {
                    val amp = audioAmplitudeProvider()
                    if (amp > 0.0001f) {
                        eng.stepMeter(dtSec, amp)
                    } else {
                        // Avoid poisoning the adaptive noise floor with fake -80 dBFS before AudioRecord delivers its first frame
                        eng.stepIdleWaitingForMic(dtSec)
                    }
                }
            } else {
                eng.stepDb(dtSec, PixelGlowAnimationEngine.MIN_FLOOR_DB)
            }
            light.step(
                seconds = dtSec,
                loud = eng.energy,
                strength = if (micActive) PixelLightMath.strength(eng.latestLevelDb, eng.floorDb) else 0f,
                offline = offline
            )

            frameCount++
            val heartbeat = diagnosticsTracker.recordFrame(
                dtSec = dtSec,
                heights = eng.smoothedSurfaceHeights,
                heightScale = 1f,
                micActive = micActive,
                state = eng.state.name,
                level = eng.currentX,
                noiseFloorDb = eng.floorDb,
                energy = eng.energy,
                frameCount = frameCount,
                levelDb = eng.latestLevelDb,
                timeSinceStartSec = eng.timeSinceSessionStartSec,
                firstReactionLatencyMs = eng.firstReactionLatencyMs,
                fpsMode = frameRateController.fpsDiagnosticLabel
            )
            if (heartbeat != null) {
                onHeartbeat?.invoke(heartbeat)
            }

            invalidate()
        }
    }

    fun bind(
        engine: PixelGlowAnimationEngine,
        colors: TalkColors,
        offline: Boolean,
        lowPower: Boolean,
        shouldAnimate: Boolean,
        isRecording: Boolean,
        isPendingFinalizing: Boolean,
        audioAmplitudeProvider: () -> Float,
        speechBandDbProvider: () -> Float? = { null },
        rainbowEnvelopeProvider: () -> RainbowEnvelopeState,
        onHeartbeat: ((GlowHeartbeatLogEntry) -> Unit)? = this.onHeartbeat
    ) {
        val wasAnimating = this.shouldAnimate
        val lookChanged = this.colors != colors || this.offline != offline

        this.engine = engine
        this.colors = colors
        this.offline = offline
        this.lowPower = lowPower
        this.shouldAnimate = shouldAnimate
        this.isRecording = isRecording
        this.isPendingFinalizing = isPendingFinalizing
        this.audioAmplitudeProvider = audioAmplitudeProvider
        this.speechBandDbProvider = speechBandDbProvider
        this.rainbowEnvelopeProvider = rainbowEnvelopeProvider
        this.onHeartbeat = onHeartbeat

        if (shouldAnimate && !wasAnimating) {
            resetFrameRateGovernor()
            diagnosticsTracker.reset()
            if (isAttachedToWindow) {
                postNextFrame()
            }
            invalidate()
        } else if (!shouldAnimate && wasAnimating) {
            stopLoop()
            invalidate()
        } else if (!shouldAnimate || lookChanged) {
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        resetFrameRateGovernor()
        if (shouldAnimate) {
            postNextFrame()
        }
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        clipPath.reset()
        if (w > 0 && h > 0) {
            clipRect.set(0f, 0f, w.toFloat(), h.toFloat())
            val radius = h * 0.5f
            clipPath.addRoundRect(clipRect, radius, radius, Path.Direction.CW)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return

        if (engine == null) return
        val look = colors ?: return
        val density = resources.displayMetrics.density
        light.look(hills, rainbowEnvelopeProvider())

        val saveCount = canvas.save()
        if (!clipPath.isEmpty) {
            canvas.clipPath(clipPath)
        }
        renderer.draw(
            canvas = canvas,
            widthPx = w,
            heightPx = h,
            density = density,
            frame = light.frame,
            normal = look.pixel,
            orange = look.pixelOrange
        )
        canvas.restoreToCount(saveCount)
    }

    private fun postNextFrame() {
        if (frameCallbackPosted) return
        frameCallbackPosted = true
        if (!trackingLoopActive) {
            trackingLoopActive = true
            PixelGlowAnimationTracker.onLoopStarted()
        }
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopLoop() {
        if (frameCallbackPosted) {
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            frameCallbackPosted = false
        }
        if (trackingLoopActive) {
            trackingLoopActive = false
            PixelGlowAnimationTracker.onLoopStopped()
        }
    }
}

/** Read-only tracker of whether any PixelGlow Choreographer frame loop is currently running. */
internal object PixelGlowAnimationTracker {
    private val activeLoops = java.util.concurrent.atomic.AtomicInteger(0)

    val isRunning: Boolean
        get() = activeLoops.get() > 0

    fun onLoopStarted() {
        activeLoops.incrementAndGet()
    }

    fun onLoopStopped() {
        activeLoops.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
    }

    internal fun resetForTest() {
        activeLoops.set(0)
    }
}
