package com.princeniithompson.rapcha.ui.components.overlay

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import com.princeniithompson.rapcha.diagnostics.GlowHeartbeatLogEntry

enum class GlowActivityState {
    WAITING,
    SPEAKING,
    SETTLED
}

/**
 * Pre-allocated mutable tinted dark blob drawn on top of the glow
 * to create the organic breathing / flickering fire cutout effect.
 */
class DriftingDarkBlob {
    var xFraction: Float = 0.5f
    var vx: Float = 0f
    var widthFraction: Float = 0.30f
    var reachFraction: Float = 0.45f
    var lifetimeSec: Float = 1.0f
    var ageSec: Float = 0f
    var alpha: Float = 0f

    val isVisible: Boolean
        get() = ageSec >= 0f && ageSec < lifetimeSec && alpha > 0.005f
}

/**
 * Pure-Kotlin zero-allocation 60fps fluid-physics + dB sensitivity + onset-detection engine
 * for the Pixel Glow dictation bar.
 *
 * Key mechanics:
 * - Mic RMS -> dB with slow adaptive noise floor (`floorDb`) + fast auto-gain (instant attack, 4s decay).
 * - Onset detector (>6 dB jump above floor within 80ms) triggers an impulse kick (+0.8 over ~350ms),
 *   splashes 3-5 random columns, and wakes SETTLED within 1 frame.
 * - 40-column semi-implicit Euler fluid simulation with lateral ripple coupling + 6-10 Hz crackling flicker.
 * - Height range: calm = 50%, peak = 95%, settled = 45%, never overflowing the container.
 * - Drifting dark blobs with drift speed = base * (1 + 2x).
 */
class PixelGlowAnimationEngine(
    private val random: Random = Random.Default,
    private val onStateChanged: ((state: GlowActivityState, x: Float, floorDb: Float) -> Unit)? = null
) {
    companion object {
        const val COLUMN_COUNT = 40
        const val SURFACE_SAMPLES = 48
        const val DRAWN_HEIGHT_TAU_SEC = 0.022f

        const val RESTING_HEIGHT = 0.23f
        const val CALM_HEIGHT = RESTING_HEIGHT
        const val PEAK_HEIGHT = 0.955f
        const val SETTLED_HEIGHT = RESTING_HEIGHT

        const val SETTLED_WAVE_AMP_RATIO = 0f
        const val SETTLED_SPEED_RATIO = 0f

        const val GATE_THRESHOLD_DB = 4.0f
        const val MIN_AUTO_GAIN_RANGE_DB = 15.0f
        const val MAX_AUTO_GAIN_RANGE_DB = 36.0f
        const val ENVELOPE_GAMMA = 1.30f

        const val ATTACK_TAU_SEC = 0.022f
        const val RELEASE_TAU_SEC = 0.145f

        const val NOISE_BUCKET_SEC = 0.100f
        const val NOISE_HISTORY_BUCKETS = 60 // 6.0 s of 100 ms averaged buckets
        const val NOISE_STDDEV_BUCKETS = 10  // 1.0 s window for steady-noise vs speech check
        const val STEADY_MIN_BUCKETS = 4     // 400 ms minimum buckets for steady ambient tracking
        const val STEADY_STDDEV_THRESHOLD_DB = 2.0f
        const val FLOOR_RISE_STEADY_DB_PER_SEC = 7.0f
        const val FLOOR_RISE_SPEECH_DB_PER_SEC = 0.3f

        const val INITIAL_CAL_WINDOW_SEC = 0.450f
        const val INITIAL_CAL_SAMPLE_INTERVAL_SEC = 0.020f
        const val INITIAL_CAL_SPEECH_IGNORE_DB = -22f
        const val INITIAL_CAL_MAX_STDDEV_DB = 2.5f
        private const val INITIAL_CAL_CAPACITY = 32

        const val SPEECH_ABOVE_FLOOR_DB = 5.0f
        const val QUIET_ABOVE_FLOOR_DB = 4.0f
        const val ONSET_JUMP_DB = 6.0f
        const val ONSET_WINDOW_SEC = 0.080f
        const val ONSET_IMPULSE_KICK = 0.45f
        const val ONSET_IMPULSE_TAU_SEC = 0.110f
        const val ONSET_COOLDOWN_SEC = 0.140f

        const val SPEECH_HOLD_SEC = 0.032f
        const val QUIET_SETTLE_SEC = 0.900f
        const val SETTLE_EASE_SEC = 0.350f
        const val WAKE_EASE_SEC = 0.050f

        const val AUTO_GAIN_DECAY_SEC = 3.0f
        const val AUTO_GAIN_MIN_PEAK = 0.50f

        const val MIN_FLOOR_DB = -88f
        const val MAX_FLOOR_DB = -26f
        const val DEFAULT_FLOOR_DB = -58f
        /** Frames at or below -80 dBFS are digital-zero mic warm-up/muted buffers, not real room noise. */
        private const val SYNTHETIC_SILENCE_GUARD_DB = -80f

        const val SPRING_K = 480f
        const val DAMPING_C = 36f
        const val COUPLING_K = 22f

        private const val ONSET_HISTORY_SIZE = 8
        private const val MAX_DT_SEC = 1f / 30f
        private const val TWO_PI = (2.0 * PI).toFloat()
        private const val TWO_PI_WRAP = (200.0 * PI).toFloat()

        /**
         * Recovers linear normalized RMS from [com.princeniithompson.rapcha.audio.AudioRecorder.meterValue]
         * (`sqrt(rms / 3200) * 1.25`) and converts to dB.
         */
        fun meterValueToDb(audioAmplitude: Float): Float {
            val clamped = audioAmplitude.coerceIn(0f, 1f)
            val rmsLinear = (clamped / 1.25f).pow(2f)
            return rmsLinearToDb(rmsLinear)
        }

        fun rmsLinearToDb(rmsLinear: Float): Float {
            return (20.0 * log10(max(rmsLinear.toDouble(), 1e-4))).toFloat()
        }
    }

    var state: GlowActivityState = GlowActivityState.WAITING
        private set

    var hasSpokenThisSession: Boolean = false
        private set

    /** Adaptive ambient noise floor in dBFS (starts at -58 dBFS, capped at -42 dBFS). */
    var floorDb: Float = DEFAULT_FLOOR_DB
        private set

    /** Latest input level in dBFS. */
    var latestLevelDb: Float = DEFAULT_FLOOR_DB
        private set

    /** Latest auto-gained sensitivity x in [0..1]. */
    var currentX: Float = 0f
        private set

    /** Smoothed voice syllable envelope in [0..1]. */
    var smoothedX: Float = 0f
        private set

    /** Dynamic auto-gain peak span in dB above floor (strictly >= 18 dB). */
    var autoGainSpanDb: Float = MIN_AUTO_GAIN_RANGE_DB
        private set

    /** First reaction latency (ms) between first level > floor+4 dB and first glow height change. */
    var firstReactionLatencyMs: Long = -1L
        private set

    /** Time since session start in seconds. */
    val timeSinceSessionStartSec: Float
        get() = elapsedSec

    /** Impulse energy from onset detector. */
    var impulseEnergy: Float = 0f
        private set

    /** Combined active energy driving fluid targets & glow lift (0 when gated/settled). */
    var energy: Float = 0f
        private set

    /** Smoothed phase speed multiplier (drops to 0 when gated/settled — zero hardcoded idle pulsing). */
    var speedMultiplier: Float = 0f
        private set

    /** 0f = fully active, 1f = fully settled. */
    var settledEase: Float = 0f
        private set

    /** Count of detected onset events (useful for diagnostics & unit tests). */
    var onsetCount: Int = 0
        private set

    /**
     * Temporally smoothed visibility [0..1] for the subtle halftone dot texture.
     */
    var loudDotAlpha: Float = 0f
        private set

    val waveAmpFactor: Float
        get() = (smoothedX * 1.15f + impulseEnergy * 0.45f).coerceIn(0f, 1f)

    val blobVisibility: Float
        get() = (1f - settledEase).coerceIn(0f, 1f)

    // Integrated non-repeating phases (phase += dt * speed, zero jumps)
    var p1: Float = 0.4f
        private set
    var p2: Float = 2.1f
        private set
    var p3: Float = 4.7f
        private set

    /** Monotonically integrated upward plasma scroll clock (never jumps when voice speed changes). */
    var flowTimeSec: Float = 0f
        private set

    private var flickerTimeSec: Float = 0f

    /** 40 fluid columns: height h in [RESTING_HEIGHT..PEAK_HEIGHT] and vertical velocity v. */
    val colHeight = FloatArray(COLUMN_COUNT) { RESTING_HEIGHT }
    val colVel = FloatArray(COLUMN_COUNT)
    private val colAccel = FloatArray(COLUMN_COUNT)

    /** Temporally smoothed column heights. */
    val drawnHeight = FloatArray(COLUMN_COUNT) { RESTING_HEIGHT }

    /**
     * 48-point continuous wave surface heights (normalized height from bottom, 0 = bottom, 1 = top).
     */
    val smoothedSurfaceHeights = FloatArray(SURFACE_SAMPLES) { RESTING_HEIGHT }

    private val catmullScratch = FloatArray(SURFACE_SAMPLES)
    private val gaussianRadius = 7
    private val gaussianKernel: FloatArray = buildGaussianKernel(
        radius = gaussianRadius,
        sigmaSamples = 0.040f * (SURFACE_SAMPLES - 1)
    )

    /** Pool of 3 pre-allocated drifting dark blobs (kept for state telemetry compatibility). */
    val blobs: Array<DriftingDarkBlob> = Array(3) { DriftingDarkBlob() }

    private var settleRawProgress: Float = 0f
    private var speechAboveDurationSec: Float = 0f
    private var quietDurationSec: Float = 0f
    private var onsetCooldownSec: Float = 0f

    // 100 ms averaged level ring buffer over 6 seconds (60 buckets) for minimum-statistics noise floor
    private var bucketSumDb: Float = 0f
    private var bucketWeightSec: Float = 0f
    private val noiseBuckets = FloatArray(NOISE_HISTORY_BUCKETS) { DEFAULT_FLOOR_DB }
    private var noiseBucketCount: Int = 0
    private var noiseBucketIndex: Int = 0
    private var latestCompletedBucketDb: Float = Float.POSITIVE_INFINITY

    // Fast 0-450 ms initial ambient baseline calibration (20th percentile of 20 ms speech-band frames)
    private var hasReceivedLiveAudio: Boolean = false
    private var liveAudioElapsedSec: Float = 0f
    private var initialCalSampleAccumSec: Float = 0f
    private val initialCalSamples = FloatArray(INITIAL_CAL_CAPACITY)
    private val initialCalScratch = FloatArray(INITIAL_CAL_CAPACITY)
    private var initialCalCount: Int = 0

    // Short 80ms dB history ring buffer for onset jump detection (zero allocation)
    private val onsetDbRing = FloatArray(ONSET_HISTORY_SIZE) { DEFAULT_FLOOR_DB }
    private val onsetTimeRing = FloatArray(ONSET_HISTORY_SIZE)
    private var onsetRingCount: Int = 0
    private var onsetRingIdx: Int = 0
    private var elapsedSec: Float = 0f
    private var firstAbove4DbSec: Float = -1f

    init {
        initBlobsStaggered()
    }

    /**
     * Resets state for a fresh dictation session.
     * Starts at [DEFAULT_FLOOR_DB] (-58 dBFS) and fast-calibrates during the first 450 ms of live audio.
     */
    fun resetSession(@Suppress("UNUSED_PARAMETER") initialDb: Float = DEFAULT_FLOOR_DB) {
        state = GlowActivityState.WAITING
        hasSpokenThisSession = false
        floorDb = DEFAULT_FLOOR_DB
        latestLevelDb = DEFAULT_FLOOR_DB
        currentX = 0f
        smoothedX = 0f
        autoGainSpanDb = MIN_AUTO_GAIN_RANGE_DB
        firstReactionLatencyMs = -1L
        firstAbove4DbSec = -1f
        impulseEnergy = 0f
        energy = 0f
        speedMultiplier = 0f
        settleRawProgress = 0f
        settledEase = 0f
        onsetCount = 0
        loudDotAlpha = 0f
        speechAboveDurationSec = 0f
        quietDurationSec = 0f
        onsetCooldownSec = 0f
        bucketSumDb = 0f
        bucketWeightSec = 0f
        noiseBucketCount = 0
        noiseBucketIndex = 0
        latestCompletedBucketDb = Float.POSITIVE_INFINITY
        hasReceivedLiveAudio = false
        liveAudioElapsedSec = 0f
        initialCalSampleAccumSec = 0f
        initialCalCount = 0
        onsetRingCount = 0
        onsetRingIdx = 0
        elapsedSec = 0f
        flowTimeSec = 0f
        for (i in 0 until COLUMN_COUNT) {
            colHeight[i] = RESTING_HEIGHT
            drawnHeight[i] = RESTING_HEIGHT
            colVel[i] = 0f
            colAccel[i] = 0f
        }
        rebuildSmoothedSurfaceHeights()
        initBlobsStaggered()
        onStateChanged?.invoke(state, currentX, floorDb)
    }

    /**
     * Advances session elapsed time while waiting for the first live [AudioRecord] frame
     * without feeding synthetic `-80 dBFS` silence into the adaptive noise floor.
     */
    fun stepIdleWaitingForMic(dtSec: Float) {
        val dt = dtSec.coerceIn(0f, MAX_DT_SEC)
        if (dt <= 0f) return
        elapsedSec += dt
        stepFluidColumns(dt, 0f)
        val timeSmooth = 1f - exp(-dt / DRAWN_HEIGHT_TAU_SEC)
        for (i in 0 until COLUMN_COUNT) {
            drawnHeight[i] += (colHeight[i] - drawnHeight[i]) * timeSmooth
        }
        rebuildSmoothedSurfaceHeights()
        stepBlobs(dt)
    }

    /**
     * Snaps immediately to calm settled appearance (used when animator duration scale == 0
     * or for calm static Home previews).
     */
    fun snapToSettled() {
        state = GlowActivityState.SETTLED
        settleRawProgress = 1f
        settledEase = 1f
        currentX = 0f
        smoothedX = 0f
        impulseEnergy = 0f
        energy = 0f
        loudDotAlpha = 0f
        speedMultiplier = 0f
        for (i in 0 until COLUMN_COUNT) {
            colHeight[i] = SETTLED_HEIGHT
            drawnHeight[i] = SETTLED_HEIGHT
            colVel[i] = 0f
        }
        rebuildSmoothedSurfaceHeights()
        for (i in blobs.indices) {
            blobs[i].alpha = 0f
        }
    }

    /**
     * Advances dB sensitivity, onset detection, state machine, 40-column fluid physics,
     * integrated phases, and drifting blobs using the raw [audioAmplitude] meter value.
     */
    fun stepMeter(dtSec: Float, audioAmplitude: Float) {
        stepDb(dtSec, meterValueToDb(audioAmplitude))
    }

    /**
     * Advances the engine by [dtSec] seconds given the current mic level [db] in dB.
     */
    fun stepDb(dtSec: Float, db: Float) {
        val dt = dtSec.coerceIn(0f, MAX_DT_SEC)
        if (dt <= 0f) return
        elapsedSec += dt
        if (onsetCooldownSec > 0f) {
            onsetCooldownSec = max(0f, onsetCooldownSec - dt)
        }

        val clampedDb = db.coerceIn(-96f, 0f)
        latestLevelDb = clampedDb

        // 1. Minimum-statistics noise floor over 6 s (100 ms buckets; instant drop, 0.3 or 1.5 dB/s rise, capped at -42 dBFS)
        updateFloorDb(dt, clampedDb)

        // 2. SNR strictly above floor + soft noise gate + >= 18 dB auto-gain range + gamma 1.75
        val snrDb = (clampedDb - floorDb).coerceAtLeast(0f)
        if (firstAbove4DbSec < 0f && snrDb > 4.0f) {
            firstAbove4DbSec = elapsedSec
        }

        val microTremor = if (snrDb > 1.5f && snrDb <= GATE_THRESHOLD_DB) {
            ((snrDb - 1.5f) / 2.5f).coerceIn(0f, 1f) * 0.035f
        } else {
            0f
        }

        if (snrDb > GATE_THRESHOLD_DB) {
            if (snrDb > autoGainSpanDb) {
                autoGainSpanDb = min(MAX_AUTO_GAIN_RANGE_DB, snrDb)
            } else {
                autoGainSpanDb = max(
                    MIN_AUTO_GAIN_RANGE_DB,
                    MIN_AUTO_GAIN_RANGE_DB + (autoGainSpanDb - MIN_AUTO_GAIN_RANGE_DB) * exp(-dt / AUTO_GAIN_DECAY_SEC)
                )
            }
        } else {
            autoGainSpanDb = max(
                MIN_AUTO_GAIN_RANGE_DB,
                MIN_AUTO_GAIN_RANGE_DB + (autoGainSpanDb - MIN_AUTO_GAIN_RANGE_DB) * exp(-dt / AUTO_GAIN_DECAY_SEC)
            )
        }

        val gateKnee = smoothStep((snrDb - GATE_THRESHOLD_DB) / 2.5f)
        val effectiveRange = max(MIN_AUTO_GAIN_RANGE_DB, autoGainSpanDb)
        val linearRange = ((snrDb - GATE_THRESHOLD_DB) / effectiveRange).coerceIn(0f, 1f)
        val gatedNormalized = (linearRange * (0.25f + 0.75f * gateKnee)).coerceIn(0f, 1f)

        val shapedLevel = if (gatedNormalized > 0f) gatedNormalized.pow(ENVELOPE_GAMMA) else 0f
        currentX = shapedLevel
        val targetDrive = max(shapedLevel, microTremor)

        // 3. Asymmetric fast-attack (22ms <= 40ms) / crisp-release (145ms) envelope follower
        val envTau = if (targetDrive > smoothedX) ATTACK_TAU_SEC else RELEASE_TAU_SEC
        smoothedX += (targetDrive - smoothedX) * (1f - exp(-dt / envTau))
        if (targetDrive == 0f && smoothedX < 0.002f) {
            smoothedX = 0f
        }

        // 4. Onset detector (>6 dB jump above floor within 80ms -> syllable punch / wake)
        val minRecent80ms = findMinDbWithin80ms(clampedDb)
        if (clampedDb > SYNTHETIC_SILENCE_GUARD_DB) {
            recordOnsetSample(clampedDb)
        }
        val onsetDetected = onsetCooldownSec <= 0f &&
            onsetRingCount >= 2 &&
            snrDb > ONSET_JUMP_DB &&
            (clampedDb - minRecent80ms) > ONSET_JUMP_DB

        if (onsetDetected) {
            onsetCount++
            onsetCooldownSec = ONSET_COOLDOWN_SEC
            impulseEnergy = min(0.85f, impulseEnergy + ONSET_IMPULSE_KICK)
            splashRandomColumns()
            if (state == GlowActivityState.SETTLED) {
                quietDurationSec = 0f
                settleRawProgress = 0f
                settledEase = 0f
                transitionTo(GlowActivityState.SPEAKING)
            } else if (state == GlowActivityState.WAITING) {
                hasSpokenThisSession = true
                quietDurationSec = 0f
                transitionTo(GlowActivityState.SPEAKING)
            }
        } else {
            impulseEnergy *= exp(-dt / ONSET_IMPULSE_TAU_SEC)
            if (impulseEnergy < 0.002f) impulseEnergy = 0f
        }

        // 5. State machine (hysteresis strictly on SNR above adaptive noise floor)
        if (snrDb > SPEECH_ABOVE_FLOOR_DB) {
            speechAboveDurationSec += dt
        } else {
            speechAboveDurationSec = 0f
        }

        if (snrDb <= QUIET_ABOVE_FLOOR_DB) {
            quietDurationSec += dt
        } else {
            quietDurationSec = 0f
        }

        when (state) {
            GlowActivityState.WAITING -> {
                if (speechAboveDurationSec >= SPEECH_HOLD_SEC) {
                    hasSpokenThisSession = true
                    quietDurationSec = 0f
                    transitionTo(GlowActivityState.SPEAKING)
                }
            }
            GlowActivityState.SPEAKING -> {
                if (hasSpokenThisSession && quietDurationSec >= QUIET_SETTLE_SEC) {
                    transitionTo(GlowActivityState.SETTLED)
                }
            }
            GlowActivityState.SETTLED -> {
                if (speechAboveDurationSec >= SPEECH_HOLD_SEC) {
                    quietDurationSec = 0f
                    transitionTo(GlowActivityState.SPEAKING)
                }
            }
        }

        // 6. Smooth settle / wake ease
        if (state == GlowActivityState.SETTLED) {
            settleRawProgress = min(1f, settleRawProgress + dt / SETTLE_EASE_SEC)
            val inv = 1f - settleRawProgress
            settledEase = 1f - inv * inv * inv
        } else {
            settleRawProgress = max(0f, settleRawProgress - dt / WAKE_EASE_SEC)
            settledEase = settleRawProgress * settleRawProgress * (3f - 2f * settleRawProgress)
        }

        // 7. Energy & wave velocity strictly scaled by active voice envelope (NO hardcoded idle motion!)
        energy = (smoothedX + impulseEnergy * 0.35f).coerceIn(0f, 1.0f)
        val motionFactor = (smoothedX * 1.15f + impulseEnergy * 0.45f).coerceIn(0f, 1f)
        val targetSpeed = 2.40f * motionFactor
        val speedTau = if (targetSpeed > speedMultiplier) 0.024f else 0.070f
        speedMultiplier += (targetSpeed - speedMultiplier) * (1f - exp(-dt / speedTau))
        if (targetSpeed == 0f && speedMultiplier < 0.002f) {
            speedMultiplier = 0f
        }

        p1 = (p1 + dt * speedMultiplier * 2.15f) % TWO_PI_WRAP
        p2 = (p2 + dt * speedMultiplier * 3.47f) % TWO_PI_WRAP
        p3 = (p3 + dt * speedMultiplier * 5.29f) % TWO_PI_WRAP
        flowTimeSec = (flowTimeSec + dt * speedMultiplier * 1.10f) % 1000f
        flickerTimeSec = (flickerTimeSec + dt * motionFactor) % 1000f

        // 8. Halftone dot visibility strictly tied to strong active speech envelope
        val loudDbGate = smoothStep((snrDb - 11.5f) / 8.5f)
        val loudEnvGate = smoothStep((max(smoothedX, impulseEnergy * 0.65f) - 0.30f) / 0.45f)
        val targetDotAlpha = if (state == GlowActivityState.SPEAKING) {
            (loudDbGate * loudEnvGate).coerceIn(0f, 1f)
        } else {
            0f
        }
        val dotTau = if (targetDotAlpha > loudDotAlpha) 0.060f else 0.160f
        loudDotAlpha += (targetDotAlpha - loudDotAlpha) * (1f - exp(-dt / dotTau))
        if (loudDotAlpha < 0.004f && targetDotAlpha == 0f) loudDotAlpha = 0f

        // 9. Crisp 40-column fluid physics + minimal anti-jitter smoothing
        stepFluidColumns(dt, energy)

        val timeSmooth = 1f - exp(-dt / DRAWN_HEIGHT_TAU_SEC)
        for (i in 0 until COLUMN_COUNT) {
            drawnHeight[i] += (colHeight[i] - drawnHeight[i]) * timeSmooth
        }
        rebuildSmoothedSurfaceHeights()

        if (firstAbove4DbSec >= 0f && firstReactionLatencyMs < 0L) {
            var maxH = RESTING_HEIGHT
            for (i in 0 until SURFACE_SAMPLES) {
                if (smoothedSurfaceHeights[i] > maxH) maxH = smoothedSurfaceHeights[i]
            }
            if (maxH - RESTING_HEIGHT >= 0.02f) {
                firstReactionLatencyMs = ((elapsedSec - firstAbove4DbSec) * 1000f).toLong().coerceAtLeast(0L)
            }
        }

        // 10. Drifting dark blobs (kept for telemetry compatibility)
        stepBlobs(dt)
    }

    /**
     * Evaluates the single continuous smoothed surface height (normalized from bottom, 0..1.08)
     * at [nx] in [0..1] via linear interpolation over [smoothedSurfaceHeights].
     */
    fun surfaceHeightAtNormalizedX(nx: Float): Float {
        val pos = nx.coerceIn(0f, 1f) * (SURFACE_SAMPLES - 1)
        val i0 = pos.toInt().coerceIn(0, SURFACE_SAMPLES - 1)
        val i1 = min(SURFACE_SAMPLES - 1, i0 + 1)
        val frac = pos - i0
        return smoothedSurfaceHeights[i0] + (smoothedSurfaceHeights[i1] - smoothedSurfaceHeights[i0]) * frac
    }

    private fun rebuildSmoothedSurfaceHeights() {
        val maxCol = COLUMN_COUNT - 1
        // 1. Cubic Catmull-Rom upsampling from 40 spring columns -> 48 samples
        for (k in 0 until SURFACE_SAMPLES) {
            val tPos = (k.toFloat() / (SURFACE_SAMPLES - 1)) * maxCol
            val i1 = tPos.toInt().coerceIn(0, maxCol)
            val u = tPos - i1
            val p0 = drawnHeight[(i1 - 1).coerceAtLeast(0)]
            val p1 = drawnHeight[i1]
            val p2 = drawnHeight[(i1 + 1).coerceAtMost(maxCol)]
            val p3 = drawnHeight[(i1 + 2).coerceAtMost(maxCol)]

            val u2 = u * u
            val u3 = u2 * u
            val cubic = 0.5f * (
                (2f * p1) +
                    (-p0 + p2) * u +
                    (2f * p0 - 5f * p1 + 4f * p2 - p3) * u2 +
                    (-p0 + 3f * p1 - 3f * p2 + p3) * u3
                )
            // Soft-knee headroom above 0.90 so loud peaks reach ~0.94-0.955 right near the top without clipping flat
            val softTop = if (cubic > 0.90f) {
                val excess = cubic - 0.90f
                0.90f + excess / (1f + excess * 14f)
            } else {
                cubic
            }
            catmullScratch[k] = softTop.coerceIn(0.04f, PEAK_HEIGHT)
        }

        // 2. 1D Gaussian smooth across x (sigma = 4.0% of width, <= 5% cap -> 3-5 smooth organic lobes)
        val r = gaussianRadius
        val maxSample = SURFACE_SAMPLES - 1
        for (k in 0 until SURFACE_SAMPLES) {
            var sum = 0f
            for (offset in -r..r) {
                val idx = (k + offset).coerceIn(0, maxSample)
                sum += catmullScratch[idx] * gaussianKernel[offset + r]
            }
            smoothedSurfaceHeights[k] = sum.coerceIn(0.04f, PEAK_HEIGHT)
        }
    }

    private fun buildGaussianKernel(radius: Int, sigmaSamples: Float): FloatArray {
        val size = radius * 2 + 1
        val kernel = FloatArray(size)
        val invTwoSigma2 = 1f / (2f * sigmaSamples * sigmaSamples)
        var sum = 0f
        for (offset in -radius..radius) {
            val w = exp(-(offset * offset) * invTwoSigma2)
            kernel[offset + radius] = w
            sum += w
        }
        val invSum = if (sum > 0f) 1f / sum else 1f
        for (i in 0 until size) {
            kernel[i] *= invSum
        }
        return kernel
    }

    /**
     * Spatially smoothed fluid height at normalized width [nx] in [0..1] (5-tap Gaussian kernel)
     * so rendered light domes stay silky and free of rigid kinks.
     */
    fun smoothedFluidHeightAtNormalizedX(nx: Float): Float {
        val h0 = fluidHeightAtNormalizedX(nx)
        val hm1 = fluidHeightAtNormalizedX(nx - 0.035f)
        val hp1 = fluidHeightAtNormalizedX(nx + 0.035f)
        val hm2 = fluidHeightAtNormalizedX(nx - 0.070f)
        val hp2 = fluidHeightAtNormalizedX(nx + 0.070f)
        return (h0 * 0.36f + (hm1 + hp1) * 0.24f + (hm2 + hp2) * 0.08f).coerceIn(RESTING_HEIGHT, PEAK_HEIGHT)
    }

    /**
     * Smoothly interpolated fluid height fraction in [RESTING_HEIGHT..PEAK_HEIGHT] at normalized width [nx] in [0..1].
     */
    fun fluidHeightAtNormalizedX(nx: Float): Float {
        val pos = (nx.coerceIn(0f, 1f)) * (COLUMN_COUNT - 1)
        val i0 = pos.toInt().coerceIn(0, COLUMN_COUNT - 1)
        val i1 = min(COLUMN_COUNT - 1, i0 + 1)
        val frac = pos - i0
        return (colHeight[i0] + (colHeight[i1] - colHeight[i0]) * frac).coerceIn(RESTING_HEIGHT, PEAK_HEIGHT)
    }

    /**
     * Writes 12 evenly spaced fluid column heights into [out] (length >= 12) without allocating,
     * ready to pack into 3 float4 uniforms for the AGSL GPU shader.
     */
    fun sampleUniformHeights12(out: FloatArray) {
        val count = min(12, out.size)
        if (count <= 0) return
        val denom = max(1, count - 1).toFloat()
        for (i in 0 until count) {
            out[i] = fluidHeightAtNormalizedX(i / denom)
        }
    }

    /** Average height across all 40 columns (helpful for diagnostics & tests). */
    fun meanColumnHeight(): Float {
        var sum = 0f
        for (i in 0 until COLUMN_COUNT) sum += colHeight[i]
        return sum / COLUMN_COUNT
    }

    /** Max height across all 40 columns (helpful for tests verifying no overflow). */
    fun maxColumnHeight(): Float {
        var best = 0f
        for (i in 0 until COLUMN_COUNT) {
            if (colHeight[i] > best) best = colHeight[i]
        }
        return best
    }

    fun blobSizeBoost(): Float {
        return 1f + 0.20f * smoothedX + 0.12f * min(impulseEnergy, 1f)
    }

    private fun transitionTo(next: GlowActivityState) {
        if (state == next) return
        state = next
        onStateChanged?.invoke(state, currentX, floorDb)
    }

    private fun stepFluidColumns(dt: Float, effectiveEnergy: Float) {
        val clampedEnergy = effectiveEnergy.coerceIn(0f, 1.0f)
        // Wave lobe shaping engages strictly with active energy — zero hardcoded idle sine loop
        val activeWaveScale = ((clampedEnergy - 0.015f) / 0.12f).coerceIn(0f, 1f)

        // Compute accelerations from simultaneous pre-step heights
        for (i in 0 until COLUMN_COUNT) {
            val nx = i.toFloat() / (COLUMN_COUNT - 1)
            val angle = nx * TWO_PI
            val w3 = 0.52f * sin(1.35f * angle + p1) +
                0.34f * sin(2.45f * angle - p2) +
                0.24f * sin(3.60f * angle + p3)
            val normWave = (0.50f + 0.50f * (w3 / 0.92f)).coerceIn(0f, 1f)
            val lobeShape = 0.50f + 0.50f * (normWave * (0.35f + 0.65f * normWave))

            val flicker = (
                0.016f * sin(flickerTimeSec * 4.2f * TWO_PI + i * 0.45f) +
                    0.008f * sin(flickerTimeSec * 6.4f * TWO_PI - i * 0.72f)
                ) * clampedEnergy * activeWaveScale

            val modulatedFactor = 1f - activeWaveScale * (1f - lobeShape)
            val activePeakLift = (PEAK_HEIGHT - RESTING_HEIGHT) * clampedEnergy * modulatedFactor
            val target = (RESTING_HEIGHT + activePeakLift + flicker)
                .coerceIn(RESTING_HEIGHT, PEAK_HEIGHT)

            val h = colHeight[i]
            val v = colVel[i]
            val leftH = if (i > 0) colHeight[i - 1] else h
            val rightH = if (i < COLUMN_COUNT - 1) colHeight[i + 1] else h

            colAccel[i] = SPRING_K * (target - h) - DAMPING_C * v + COUPLING_K * (leftH + rightH - 2f * h)
        }

        // Semi-implicit Euler update (crest lift scales strictly with active voice envelope)
        val swellScale = smoothedX
        for (i in 0 until COLUMN_COUNT) {
            var v = colVel[i] + colAccel[i] * dt
            if (swellScale > 0.08f) {
                val phase = (i.toFloat() / COLUMN_COUNT) * TWO_PI * 2.3f - p2 * 1.15f
                val crestOnly = max(0f, sin(phase))
                v += crestOnly * crestOnly * swellScale * 3.6f * dt
            }
            var h = colHeight[i] + v * dt
            if (h > PEAK_HEIGHT) {
                h = PEAK_HEIGHT
                if (v > 0f) v = 0f
            } else if (h < RESTING_HEIGHT) {
                h = RESTING_HEIGHT
                if (v < 0f) v = 0f
            }
            colVel[i] = v
            colHeight[i] = h
        }
    }

    private fun splashRandomColumns() {
        // Spread each splash softly across a 5-column bell curve so it swells like liquid, not a needle spike
        val count = 3 + random.nextInt(2)
        repeat(count) {
            val center = random.nextInt(COLUMN_COUNT)
            val peakVel = 2.3f + random.nextFloat() * 1.4f
            for (offset in -2..2) {
                val idx = center + offset
                if (idx in 0 until COLUMN_COUNT) {
                    val weight = when (abs(offset)) {
                        0 -> 1.0f
                        1 -> 0.68f
                        else -> 0.30f
                    }
                    colVel[idx] += peakVel * weight
                }
            }
        }
    }

    private fun findMinDbWithin80ms(fallbackDb: Float): Float {
        if (onsetRingCount == 0) return fallbackDb
        var minDb = Float.POSITIVE_INFINITY
        var found = false
        for (i in 0 until onsetRingCount) {
            if (elapsedSec - onsetTimeRing[i] <= ONSET_WINDOW_SEC) {
                if (onsetDbRing[i] < minDb) {
                    minDb = onsetDbRing[i]
                    found = true
                }
            }
        }
        return if (found) minDb else fallbackDb
    }

    private fun recordOnsetSample(db: Float) {
        onsetDbRing[onsetRingIdx] = db
        onsetTimeRing[onsetRingIdx] = elapsedSec
        onsetRingIdx = (onsetRingIdx + 1) % ONSET_HISTORY_SIZE
        if (onsetRingCount < ONSET_HISTORY_SIZE) {
            onsetRingCount++
        }
    }

    /**
     * Adaptive minimum-statistics noise floor:
     * - Fast initial calibration (0–450 ms of live audio): seeds immediately from quiet/moderate
     *   ambient frames (<= [MAX_FLOOR_DB], ignoring loud spikes > -22 dBFS) and refines to the
     *   20th percentile of live 20 ms speech-band frames so true room/cafe baselines lock before
     *   the Start rainbow finishes.
     * - Instant downward drop whenever live sound falls below [floorDb].
     * - Steady ambient convergence: when recent 100 ms buckets (>= 4 buckets / 400 ms, up to 1.0 s)
     *   have `stdDev < 2.0 dB`, converges upward at [FLOOR_RISE_STEADY_DB_PER_SEC] (7.0 dB/s) up to
     *   [MAX_FLOOR_DB] (-26 dBFS).
     * - Speech protection: when `stdDev >= 2.0 dB` (dynamic syllables/talking), uses the 6-second
     *   minimum-statistics floor and caps upward drift at [FLOOR_RISE_SPEECH_DB_PER_SEC] (<= 0.3 dB/s).
     */
    private fun updateFloorDb(dt: Float, db: Float) {
        // Ignore digital-zero mic warm-up / muted buffers (<= -80 dBFS) so they never slam floorDb
        // down to -88 dB or poison the 6-second minimum-statistics buckets during the first seconds.
        if (db <= SYNTHETIC_SILENCE_GUARD_DB) return

        val isFirstLiveFrame = !hasReceivedLiveAudio
        hasReceivedLiveAudio = true
        liveAudioElapsedSec += dt

        // Seed floor immediately on first live frame if it represents realistic ambient noise (<= -26 dBFS),
        // ignoring loud speech spikes (> -22 dBFS).
        if (isFirstLiveFrame && db <= MAX_FLOOR_DB) {
            floorDb = db.coerceIn(MIN_FLOOR_DB, MAX_FLOOR_DB)
        }

        // Accumulate 20 ms samples during the 0-450 ms fast calibration window (ignoring > -22 dBFS spikes)
        if (liveAudioElapsedSec <= INITIAL_CAL_WINDOW_SEC) {
            initialCalSampleAccumSec += dt
            if ((isFirstLiveFrame || initialCalSampleAccumSec >= INITIAL_CAL_SAMPLE_INTERVAL_SEC) &&
                initialCalCount < INITIAL_CAL_CAPACITY &&
                db <= INITIAL_CAL_SPEECH_IGNORE_DB &&
                db > MIN_FLOOR_DB + 2f
            ) {
                initialCalSampleAccumSec = 0f
                initialCalSamples[initialCalCount++] = db
            }
        }

        bucketSumDb += db * dt
        bucketWeightSec += dt

        if (bucketWeightSec >= NOISE_BUCKET_SEC) {
            val bucketAvgDb = (bucketSumDb / bucketWeightSec).coerceIn(MIN_FLOOR_DB, 0f)
            bucketSumDb = 0f
            bucketWeightSec = 0f
            latestCompletedBucketDb = bucketAvgDb

            noiseBuckets[noiseBucketIndex] = bucketAvgDb
            noiseBucketIndex = (noiseBucketIndex + 1) % NOISE_HISTORY_BUCKETS
            if (noiseBucketCount < NOISE_HISTORY_BUCKETS) {
                noiseBucketCount++
            }
        }

        // 1. Instant downward drop whenever live sound (current partial >= 20 ms or latest 100 ms bucket) falls below floorDb
        var liveLowDb = latestCompletedBucketDb
        if (bucketWeightSec >= 0.020f) {
            val partialAvg = (bucketSumDb / bucketWeightSec).coerceIn(MIN_FLOOR_DB, 0f)
            if (partialAvg < liveLowDb) liveLowDb = partialAvg
        }
        if (liveLowDb.isFinite() && liveLowDb < floorDb) {
            floorDb = liveLowDb.coerceIn(MIN_FLOOR_DB, MAX_FLOOR_DB)
            return
        }

        // 2. Fast 0-450 ms initial ambient baseline calibration via 20th percentile
        if (liveAudioElapsedSec <= INITIAL_CAL_WINDOW_SEC && initialCalCount >= 3) {
            var sum = 0f
            for (i in 0 until initialCalCount) {
                val v = initialCalSamples[i]
                initialCalScratch[i] = v
                sum += v
            }
            val mean = sum / initialCalCount
            var varSum = 0f
            for (i in 0 until initialCalCount) {
                val d = initialCalScratch[i] - mean
                varSum += d * d
            }
            val calStdDev = sqrt(varSum / initialCalCount)

            // Insertion sort on <= 32 floats (zero allocation) to read exact 20th percentile
            for (i in 1 until initialCalCount) {
                val key = initialCalScratch[i]
                var j = i - 1
                while (j >= 0 && initialCalScratch[j] > key) {
                    initialCalScratch[j + 1] = initialCalScratch[j]
                    j--
                }
                initialCalScratch[j + 1] = key
            }
            val p20Index = ((initialCalCount - 1) * 0.20f).toInt().coerceIn(0, initialCalCount - 1)
            val p20Db = initialCalScratch[p20Index].coerceIn(MIN_FLOOR_DB, MAX_FLOOR_DB)

            if (p20Db < floorDb) {
                floorDb = p20Db
                return
            } else if (calStdDev < INITIAL_CAL_MAX_STDDEV_DB) {
                val alpha = 1f - exp(-dt / 0.055f)
                floorDb = (floorDb + (p20Db - floorDb) * alpha).coerceIn(MIN_FLOOR_DB, MAX_FLOOR_DB)
                return
            }
        }

        if (noiseBucketCount == 0) return

        // 3. Steady ambient vs varying speech check over recent buckets (>= 4 buckets / 400 ms, up to 1.0 s)
        val recentCount = min(noiseBucketCount, NOISE_STDDEV_BUCKETS)
        var meanRecent = 0f
        var minRecentDb = Float.POSITIVE_INFINITY
        for (k in 0 until recentCount) {
            val idx = (noiseBucketIndex - 1 - k + NOISE_HISTORY_BUCKETS) % NOISE_HISTORY_BUCKETS
            val v = noiseBuckets[idx]
            meanRecent += v
            if (v < minRecentDb) minRecentDb = v
        }
        meanRecent /= recentCount

        var varSum = 0f
        for (k in 0 until recentCount) {
            val idx = (noiseBucketIndex - 1 - k + NOISE_HISTORY_BUCKETS) % NOISE_HISTORY_BUCKETS
            val diff = noiseBuckets[idx] - meanRecent
            varSum += diff * diff
        }
        val stdDevRecent = sqrt(varSum / recentCount)
        val isSteadyAmbient = recentCount >= STEADY_MIN_BUCKETS && stdDevRecent < STEADY_STDDEV_THRESHOLD_DB

        if (isSteadyAmbient) {
            val steadyTargetDb = minRecentDb.coerceIn(MIN_FLOOR_DB, MAX_FLOOR_DB)
            if (steadyTargetDb > floorDb) {
                floorDb = min(steadyTargetDb, floorDb + FLOOR_RISE_STEADY_DB_PER_SEC * dt)
                    .coerceIn(MIN_FLOOR_DB, MAX_FLOOR_DB)
            }
            return
        }

        // 4. Dynamic speech: strict 6-second minimum-statistics window + <= 0.3 dB/s upward drift cap
        var min6sDb = Float.POSITIVE_INFINITY
        for (i in 0 until noiseBucketCount) {
            if (noiseBuckets[i] < min6sDb) {
                min6sDb = noiseBuckets[i]
            }
        }
        if (bucketWeightSec >= 0.040f) {
            val partialAvg = bucketSumDb / bucketWeightSec
            if (partialAvg < min6sDb) min6sDb = partialAvg
        }
        min6sDb = min6sDb.coerceIn(MIN_FLOOR_DB, MAX_FLOOR_DB)
        if (min6sDb > floorDb) {
            floorDb = min(min6sDb, floorDb + FLOOR_RISE_SPEECH_DB_PER_SEC * dt)
                .coerceIn(MIN_FLOOR_DB, MAX_FLOOR_DB)
        }
    }

    private fun initBlobsStaggered() {
        respawnBlob(blobs[0], initialDelaySec = 0f)
        blobs[0].ageSec = blobs[0].lifetimeSec * 0.28f
        blobs[0].xFraction = 0.32f
        blobs[0].alpha = 0.9f

        respawnBlob(blobs[1], initialDelaySec = 0.22f)
        blobs[1].xFraction = 0.68f

        respawnBlob(blobs[2], initialDelaySec = 0.72f)
        blobs[2].xFraction = 0.50f
    }

    private fun respawnBlob(blob: DriftingDarkBlob, initialDelaySec: Float) {
        blob.xFraction = 0.14f + random.nextFloat() * 0.72f
        val dir = if (random.nextBoolean()) 1f else -1f
        blob.vx = dir * (0.09f + random.nextFloat() * 0.15f)
        blob.widthFraction = 0.25f + random.nextFloat() * 0.10f
        blob.reachFraction = 0.40f + random.nextFloat() * 0.10f
        blob.lifetimeSec = 0.55f + random.nextFloat() * 0.95f
        blob.ageSec = -initialDelaySec
        blob.alpha = 0f
    }

    private fun stepBlobs(dt: Float) {
        // Spec: drift speed = base * (1 + 2x), slowing smoothly in SETTLED
        val driftFactor = (1f + 2f * currentX) * (1f - 0.80f * settledEase)

        for (i in blobs.indices) {
            val b = blobs[i]
            b.ageSec += dt * driftFactor
            if (b.ageSec < 0f) {
                b.alpha = 0f
                continue
            }
            if (b.ageSec >= b.lifetimeSec) {
                val cooldown = 0.14f + random.nextFloat() * 0.40f
                respawnBlob(b, initialDelaySec = cooldown)
                continue
            }

            b.xFraction += b.vx * dt * driftFactor
            if (b.xFraction < 0.12f) {
                b.xFraction = 0.12f
                b.vx = abs(b.vx)
            } else if (b.xFraction > 0.88f) {
                b.xFraction = 0.88f
                b.vx = -abs(b.vx)
            }

            val u = (b.ageSec / b.lifetimeSec).coerceIn(0f, 1f)
            b.alpha = when {
                u < 0.26f -> smoothStep(u / 0.26f)
                u > 0.72f -> smoothStep((1f - u) / 0.28f)
                else -> 1f
            }
        }
    }

    private fun smoothStep(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }
}

/**
 * Zero-allocation 1 Hz diagnostics + 5-second rolling surface-height span tracker.
 * Emits one [GlowHeartbeatLogEntry] per second and flags `frozen = true` whenever
 * `(maxH5s - minH5s) < 0.10f` while the microphone is active.
 */
class GlowHeightSpanTracker {
    companion object {
        private const val WINDOW_SECONDS = 5
        const val FROZEN_MIN_SPAN = 0.10f
        /** Minimum energy during WAITING before flat bars count as a real stuck-animation FROZEN flag. */
        const val FROZEN_WAITING_ENERGY_THRESHOLD = 0.12f
    }

    private val secMinH = FloatArray(WINDOW_SECONDS) { 1f }
    private val secMaxH = FloatArray(WINDOW_SECONDS) { 0f }
    private var bucketCount = 0
    private var bucketIndex = 0
    private var curSecMinH = Float.POSITIVE_INFINITY
    private var curSecMaxH = Float.NEGATIVE_INFINITY
    private var accumSec = 0f

    fun reset() {
        bucketCount = 0
        bucketIndex = 0
        curSecMinH = Float.POSITIVE_INFINITY
        curSecMaxH = Float.NEGATIVE_INFINITY
        accumSec = 0f
    }

    fun recordFrame(
        dtSec: Float,
        heights: FloatArray,
        heightScale: Float,
        micActive: Boolean,
        state: String,
        level: Float,
        noiseFloorDb: Float,
        energy: Float,
        frameCount: Long,
        levelDb: Float = -96f,
        timeSinceStartSec: Float = 0f,
        firstReactionLatencyMs: Long = -1L,
        fpsMode: String = "",
        timestampMs: Long = System.currentTimeMillis()
    ): GlowHeartbeatLogEntry? {
        for (i in heights.indices) {
            val h = (heights[i] * heightScale).coerceIn(0f, 1.05f)
            if (h < curSecMinH) curSecMinH = h
            if (h > curSecMaxH) curSecMaxH = h
        }

        accumSec += dtSec
        if (accumSec < 1.0f) return null
        accumSec -= 1.0f
        if (accumSec > 1.0f) accumSec = 0f

        val finishedMin = if (curSecMinH.isFinite()) curSecMinH else 0f
        val finishedMax = if (curSecMaxH.isFinite()) curSecMaxH else 0f
        secMinH[bucketIndex] = finishedMin
        secMaxH[bucketIndex] = finishedMax
        bucketIndex = (bucketIndex + 1) % WINDOW_SECONDS
        if (bucketCount < WINDOW_SECONDS) bucketCount++

        curSecMinH = Float.POSITIVE_INFINITY
        curSecMaxH = Float.NEGATIVE_INFINITY

        var min5s = Float.POSITIVE_INFINITY
        var max5s = Float.NEGATIVE_INFINITY
        for (i in 0 until bucketCount) {
            if (secMinH[i] < min5s) min5s = secMinH[i]
            if (secMaxH[i] > max5s) max5s = secMaxH[i]
        }
        if (!min5s.isFinite()) min5s = 0f
        if (!max5s.isFinite()) max5s = 0f

        val span = (max5s - min5s).coerceAtLeast(0f)
        val activelyDriven = state == GlowActivityState.SPEAKING.name || energy >= FROZEN_WAITING_ENERGY_THRESHOLD
        val frozen = micActive && activelyDriven && span < FROZEN_MIN_SPAN

        return GlowHeartbeatLogEntry(
            timestampMs = timestampMs,
            state = state,
            level = level,
            noiseFloorDb = noiseFloorDb,
            energy = energy,
            frameCount = frameCount,
            minH5s = min5s,
            maxH5s = max5s,
            frozen = frozen,
            levelDb = levelDb,
            timeSinceStartSec = timeSinceStartSec,
            firstReactionLatencyMs = firstReactionLatencyMs,
            fpsMode = fpsMode
        )
    }
}

/**
 * Adaptive Glow frame-rate governor for low-RAM devices with high-refresh displays (>60Hz).
 *
 * - Runs at the display's native refresh rate initially and measures Choreographer frame intervals
 *   for the first [MEASUREMENT_WINDOW_NANOS] (~2 seconds).
 * - If more than [LATE_FRAME_RATIO_THRESHOLD] (~10%) of frames arrive late (>1.35x native vsync
 *   interval), steps down cleanly to a phase-locked **60fps cap** (`60-capped`) — never down to 30fps.
 * - Otherwise keeps running at the native display refresh rate (e.g., `90` or `120`).
 */
class AdaptiveGlowFrameRateController {
    companion object {
        const val MEASUREMENT_WINDOW_NANOS = 2_000_000_000L
        const val LATE_FRAME_RATIO_THRESHOLD = 0.10f
        private const val LATE_FRAME_MULTIPLIER = 1.35
        private const val CAP_60_INTERVAL_NANOS = 16_666_667L
        private const val CAP_60_EPSILON_NANOS = 500_000L
        private const val MIN_MEASURED_FRAMES = 10
        private const val HIGH_REFRESH_THRESHOLD_HZ = 62
    }

    var nativeRefreshHz: Int = 60
        private set
    var isCappedTo60: Boolean = false
        private set
    var measurementComplete: Boolean = false
        private set
    var measuredFrames: Int = 0
        private set
    var lateFrames: Int = 0
        private set

    private var lowPowerEnabled: Boolean = false
    private var lateThresholdNanos: Long = 22_500_000L
    private var measurementElapsedNanos: Long = 0L
    private var capAccumulatorNanos: Long = 0L

    /** Diagnostic label logged in 1Hz glow diagnostics, e.g. `"90"` or `"60-capped"`. */
    val fpsDiagnosticLabel: String
        get() = if (isCappedTo60) "60-capped" else nativeRefreshHz.toString()

    fun reset(nativeRefreshHzFloat: Float, lowPower: Boolean) {
        val validHz = if (nativeRefreshHzFloat.isFinite() && nativeRefreshHzFloat >= 24f) {
            kotlin.math.round(nativeRefreshHzFloat).toInt().coerceIn(30, 240)
        } else {
            60
        }
        nativeRefreshHz = validHz
        lowPowerEnabled = lowPower
        isCappedTo60 = false
        measuredFrames = 0
        lateFrames = 0
        measurementElapsedNanos = 0L
        capAccumulatorNanos = 0L
        val nativeIntervalNanos = (1_000_000_000.0 / validHz).toLong()
        lateThresholdNanos = (nativeIntervalNanos * LATE_FRAME_MULTIPLIER).toLong()
        // Only low-RAM phones with >60Hz panels need the 2-second step-down probe
        measurementComplete = !(lowPower && validHz > HIGH_REFRESH_THRESHOLD_HZ)
    }

    /**
     * Called on every Choreographer vsync tick with [vsyncDeltaNanos] since the previous vsync.
     * Returns `true` if this vsync should step & draw a Glow frame, or `false` if skipped by the 60fps cap.
     */
    fun onVsyncTick(vsyncDeltaNanos: Long): Boolean {
        if (vsyncDeltaNanos <= 0L) return false

        if (!measurementComplete) {
            measuredFrames++
            if (vsyncDeltaNanos > lateThresholdNanos) {
                lateFrames++
            }
            measurementElapsedNanos += vsyncDeltaNanos.coerceAtMost(100_000_000L)
            if (measurementElapsedNanos >= MEASUREMENT_WINDOW_NANOS && measuredFrames >= MIN_MEASURED_FRAMES) {
                val lateRatio = lateFrames.toFloat() / measuredFrames.toFloat()
                isCappedTo60 = lateRatio > LATE_FRAME_RATIO_THRESHOLD
                measurementComplete = true
                capAccumulatorNanos = 0L
            }
            return true
        }

        if (!isCappedTo60) {
            return true
        }

        // Phase-locked 60Hz accumulator: draws 2 of every 3 vsyncs on 90Hz and 1 of every 2 on 120Hz -> exact 60fps
        capAccumulatorNanos += vsyncDeltaNanos.coerceAtMost(50_000_000L)
        return if (capAccumulatorNanos + CAP_60_EPSILON_NANOS >= CAP_60_INTERVAL_NANOS) {
            capAccumulatorNanos = (capAccumulatorNanos - CAP_60_INTERVAL_NANOS).coerceAtLeast(0L)
            true
        } else {
            false
        }
    }
}
