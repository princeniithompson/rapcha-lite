package com.princeniithompson.rapcha.ui.components.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class PixelGlowAnimationEngineTest {

    private fun advanceDb(engine: PixelGlowAnimationEngine, seconds: Float, db: Float, fps: Int = 60) {
        val dt = 1f / fps
        val steps = (seconds * fps).toInt()
        repeat(steps) {
            engine.stepDb(dt, db)
        }
    }

    @Test
    fun silentTenSecondsAtStart_startsAtMinus58AndSettlesAtMinimalRestingHeight() {
        val transitions = mutableListOf<GlowActivityState>()
        val engine = PixelGlowAnimationEngine(random = Random(42)) { s, _, _ -> transitions.add(s) }
        val roomDb = -58f
        engine.resetSession()

        assertEquals(PixelGlowAnimationEngine.DEFAULT_FLOOR_DB, engine.floorDb, 0.001f)
        val p1Start = engine.p1
        val p2Start = engine.p2
        val p3Start = engine.p3

        advanceDb(engine, seconds = 10f, db = roomDb)

        assertEquals(GlowActivityState.WAITING, engine.state)
        assertEquals(listOf(GlowActivityState.WAITING), transitions)
        assertEquals("Idle silence must have zero energy", 0f, engine.energy, 0.001f)
        assertEquals("Idle silence must have zero hardcoded sine speed", 0f, engine.speedMultiplier, 0.001f)
        assertEquals(p1Start, engine.p1, 0.0001f)
        assertEquals(p2Start, engine.p2, 0.0001f)
        assertEquals(p3Start, engine.p3, 0.0001f)
        val meanH = engine.meanColumnHeight()
        assertTrue("Silence must rest softly around ~23% (was $meanH)", meanH in 0.21f..0.25f)
        assertTrue("Never overflow container", engine.maxColumnHeight() <= PixelGlowAnimationEngine.PEAK_HEIGHT + 0.001f)
    }

    @Test
    fun slightAmbientFluctuation_staysInMinimalRestingMicroTremorRange() {
        val engine = PixelGlowAnimationEngine(random = Random(9))
        val roomDb = PixelGlowAnimationEngine.DEFAULT_FLOOR_DB
        engine.resetSession()
        advanceDb(engine, seconds = 0.5f, db = roomDb)

        // Small +3 dB fluctuation stays strictly below noise gate -> only ~2-5% micro-tremor above 23% resting glow
        advanceDb(engine, seconds = 0.30f, db = roomDb + 3.0f)
        assertTrue("Near-floor noise must stay minimal (< 8% energy, was ${engine.energy})", engine.energy in 0.005f..0.08f)
        assertTrue("Near-floor noise must stay close to resting height (< 29%, was ${engine.maxColumnHeight()})", engine.maxColumnHeight() < 0.29f)
    }

    @Test
    fun voiceSyllables_reactUnder150msUseUpperContainerAndDropCrisplyBetweenWords() {
        val engine = PixelGlowAnimationEngine(random = Random(7))
        val roomDb = PixelGlowAnimationEngine.DEFAULT_FLOOR_DB
        engine.resetSession()
        // Zero calibration wait needed — speak immediately at t = 0.1s!
        advanceDb(engine, seconds = 0.1f, db = roomDb)

        // Moderate conversational voice (+15 dB above floor): reaches fluidly into the upper section of the pill
        advanceDb(engine, seconds = 0.18f, db = roomDb + 15f)
        val conversationalPeak = engine.smoothedSurfaceHeights.maxOrNull() ?: 0f
        assertTrue(
            "Normal conversational voice should lift comfortably into upper half (peak=$conversationalPeak)",
            conversationalPeak >= 0.65f
        )

        // Strong syllable (+26 dB above floor): fast attack (<= 40ms) reacts well under 150ms & hits near top!
        val voiceDb = roomDb + 26f
        advanceDb(engine, seconds = 0.18f, db = voiceDb)
        assertEquals(GlowActivityState.SPEAKING, engine.state)
        assertTrue("Fast attack must reach strong energy (was ${engine.energy})", engine.energy > 0.70f)
        assertTrue(
            "First reaction latency must be < 150ms (was ${engine.firstReactionLatencyMs}ms)",
            engine.firstReactionLatencyMs in 0L..149L
        )

        val syllablePeak = engine.smoothedSurfaceHeights.maxOrNull() ?: 0f
        val syllableValley = engine.smoothedSurfaceHeights.minOrNull() ?: 0f
        val syllableMean = engine.meanColumnHeight()
        assertTrue("Speaking voice should punch near container top (peak=$syllablePeak)", syllablePeak in 0.88f..0.96f)
        assertTrue("Valleys stay distinct below peaks (peak=$syllablePeak, valley=$syllableValley)", syllablePeak - syllableValley >= 0.12f)
        assertTrue("Never overflow container", engine.maxColumnHeight() <= PixelGlowAnimationEngine.PEAK_HEIGHT + 0.001f)

        // Brief 0.35s gap between words: crisp 145ms release drops smoothly back toward resting ~23%!
        advanceDb(engine, seconds = 0.35f, db = roomDb)
        assertEquals(GlowActivityState.SPEAKING, engine.state)
        val gapMean = engine.meanColumnHeight()
        assertTrue(
            "Glow must drop crisply between words toward ~23% resting glow (syllable=$syllableMean, gap=$gapMean)",
            gapMean < syllableMean - 0.32f && gapMean < 0.36f
        )

        // Next syllable punches right back up within 0.12s
        advanceDb(engine, seconds = 0.12f, db = voiceDb)
        assertTrue("Next syllable should punch right back up quickly", engine.meanColumnHeight() > gapMean + 0.25f)
    }

    @Test
    fun fastAmbientCalibration_atMinus46AndMinus34_calibratesUnder450msAndReactsInFirst2SecondsOf10SecondSession() {
        for (ambientDb in listOf(-46f, -34f)) {
            val engine = PixelGlowAnimationEngine(random = Random(19))
            engine.resetSession()
            val dt = 1f / 60f

            // Simulate ~100 ms before AudioRecord delivers its first frame (must NOT poison floor with -80 dBFS!)
            repeat(6) { engine.stepIdleWaitingForMic(dt) }
            assertEquals(-58f, engine.floorDb, 0.001f)

            // 400 ms of live ambient room/cafe noise during container reveal + start animation
            repeat(24) { step ->
                val jitter = if (step % 2 == 0) 0.6f else -0.6f
                engine.stepDb(dt, ambientDb + jitter)
            }
            assertTrue(
                "Floor at $ambientDb dBFS must calibrate within 450 ms (was ${engine.floorDb})",
                abs(engine.floorDb - ambientDb) <= 2.5f
            )

            // By t = 1.2 s (right as Start rainbow finishes), bar is settled cleanly at minimal resting energy!
            advanceDb(engine, seconds = 0.7f, db = ambientDb)
            assertTrue(
                "Ambient $ambientDb dBFS must settle cleanly within 1.5s (energy=${engine.energy})",
                engine.energy < 0.05f
            )
            assertTrue(
                "Ambient $ambientDb dBFS resting height must sit calmly around ~23% (mean=${engine.meanColumnHeight()})",
                engine.meanColumnHeight() in 0.21f..0.26f
            )

            // User starts talking at t = 1.2-2.0 s (+20 dB above ambient) -> reacts in < 150 ms!
            val speechDb = (ambientDb + 20f).coerceAtMost(-8f)
            advanceDb(engine, seconds = 0.12f, db = speechDb)
            assertEquals(GlowActivityState.SPEAKING, engine.state)
            assertTrue(
                "Voice at t=1.2s in $ambientDb dBFS room must react strongly (energy=${engine.energy})",
                engine.energy > 0.60f
            )
            assertTrue(
                "First reaction latency must be < 150 ms (was ${engine.firstReactionLatencyMs}ms)",
                engine.firstReactionLatencyMs in 0L..149L
            )

            // Short 10-second session: alternating words and pauses stay reactive throughout (never stuck!)
            for (sec in 0 until 8) {
                advanceDb(engine, seconds = 0.45f, db = speechDb)
                val peakEnergy = engine.energy
                advanceDb(engine, seconds = 0.55f, db = ambientDb)
                val pauseEnergy = engine.energy
                assertTrue(
                    "Short 10s session sec=$sec at $ambientDb dBFS must stay dynamic (peak=$peakEnergy, pause=$pauseEnergy)",
                    peakEnergy > 0.60f && pauseEnergy < 0.12f
                )
            }
        }
    }

    @Test
    fun minimumStatisticsFloor_adaptsSteadyNoiseUpToCapDropsInstantlyAndNeverSwallowsContinuousSpeech() {
        val engine = PixelGlowAnimationEngine(random = Random(11))
        engine.resetSession()
        assertEquals(-58f, engine.floorDb, 0.001f)

        // 1. Continuous varied speech for 35 seconds (syllables -22/-31 dBFS with brief dips to -48 dBFS):
        // floor rises by at most 0.3 dB/s using 6s minimum statistics -> reaction NEVER dies!
        val dt = 1f / 60f
        for (sec in 0 until 35) {
            repeat(45) { step ->
                val syllableDb = if ((step / 10) % 2 == 0) -22f else -31f
                engine.stepDb(dt, syllableDb)
            }
            repeat(15) {
                engine.stepDb(dt, -48f)
            }
        }
        assertTrue(
            "Floor during continuous varied speech must stay near the -48 dBFS pauses (was ${engine.floorDb})",
            engine.floorDb <= -44f
        )
        // Next syllable at t = 35s still reacts strongly!
        advanceDb(engine, seconds = 0.15f, db = -22f)
        assertTrue("Voice reaction at t=35s must still be strong (energy=${engine.energy})", engine.energy > 0.75f)
        assertEquals(GlowActivityState.SPEAKING, engine.state)

        // 2. Room drops quieter (-64 dBFS) -> drops floor INSTANTLY once quiet arrives!
        advanceDb(engine, seconds = 0.12f, db = -64f)
        assertTrue("Floor must drop instantly when input drops below current floor (was ${engine.floorDb})", engine.floorDb < -60f)

        // 3. Steady cafe/fan ambient shift to -34 dBFS -> converges briskly at ~7 dB/s and settles cleanly!
        advanceDb(engine, seconds = 6.0f, db = -34f)
        assertTrue("Steady ambient noise at -34 dBFS must raise floor cleanly (was ${engine.floorDb})", engine.floorDb > -36f)
        assertTrue("Steady ambient noise must settle cleanly (energy=${engine.energy})", engine.energy < 0.06f)

        // 4. Loud steady signal above -26 dBFS cap -> strictly capped at MAX_FLOOR_DB (-26 dBFS)
        advanceDb(engine, seconds = 4.0f, db = -18f)
        assertTrue(
            "Floor must never exceed MAX_FLOOR_DB (-26 dBFS) cap (was ${engine.floorDb})",
            engine.floorDb <= PixelGlowAnimationEngine.MAX_FLOOR_DB + 0.001f
        )
    }

    @Test
    fun coughOrTapWhileSettled_triggersInstantOneFrameWakeAndSplash() {
        val transitions = mutableListOf<GlowActivityState>()
        val engine = PixelGlowAnimationEngine(random = Random(13)) { s, _, _ -> transitions.add(s) }
        val roomDb = -58f
        engine.resetSession()
        advanceDb(engine, seconds = 0.3f, db = roomDb)

        // Speak briefly, then pause 1.5s to enter SETTLED
        advanceDb(engine, seconds = 0.6f, db = -24f)
        assertEquals(GlowActivityState.SPEAKING, engine.state)
        advanceDb(engine, seconds = 1.5f, db = roomDb)
        assertEquals(GlowActivityState.SETTLED, engine.state)
        assertEquals(1f, engine.settledEase, 0.02f)
        val settledMean = engine.meanColumnHeight()
        assertTrue("Settled height must rest softly around ~23% (was $settledMean)", settledMean in 0.21f..0.25f)
        val onsetsBefore = engine.onsetCount

        // Single-frame sudden cough/tap (+18 dB jump above floor!)
        engine.stepDb(1f / 60f, roomDb + 18f)

        assertEquals("Cough/tap while SETTLED must wake within ONE frame", GlowActivityState.SPEAKING, engine.state)
        assertEquals(onsetsBefore + 1, engine.onsetCount)
        assertTrue("Onset must inject impulse kick", engine.impulseEnergy >= 0.40f)
        assertTrue("Onset must splash column velocities", engine.colVel.any { it > 1.5f })
        assertTrue("Cough wake must immediately restore dark blobs", engine.blobVisibility > 0.9f)

        // Step a few frames so splash ripples visibly lift columns
        advanceDb(engine, seconds = 0.10f, db = roomDb)
        assertTrue("Splash must visibly raise glow above settled height", engine.maxColumnHeight() > settledMean + 0.15f)
        assertEquals(
            listOf(
                GlowActivityState.WAITING,
                GlowActivityState.SPEAKING,
                GlowActivityState.SETTLED,
                GlowActivityState.SPEAKING
            ),
            transitions
        )
    }

    @Test
    fun stopTalking_ignoresShortPauseAndSettlesCleanlyToMinimalHorizon() {
        val engine = PixelGlowAnimationEngine(random = Random(17))
        val roomDb = -58f
        engine.resetSession()
        advanceDb(engine, seconds = 0.6f, db = -24f)
        assertEquals(GlowActivityState.SPEAKING, engine.state)

        // 0.6s pause (< 0.9s) must NOT flip state to SETTLED yet, though height already drops crisply
        advanceDb(engine, seconds = 0.6f, db = roomDb)
        assertEquals(GlowActivityState.SPEAKING, engine.state)

        // Quick word resets quiet timer
        advanceDb(engine, seconds = 0.12f, db = -24f)
        assertEquals(GlowActivityState.SPEAKING, engine.state)

        // 1.0s straight quiet -> SETTLED, then ease-out completes
        advanceDb(engine, seconds = 1.4f, db = roomDb)
        assertEquals(GlowActivityState.SETTLED, engine.state)
        assertEquals(1f, engine.settledEase, 0.01f)
        assertEquals(0f, engine.blobVisibility, 0.01f)
        assertEquals("Settled energy must drop to 0", 0f, engine.energy, 0.005f)
        assertEquals("Settled wave speed must drop to 0", 0f, engine.speedMultiplier, 0.005f)
        assertTrue("Settled height sits softly around ~23%", engine.meanColumnHeight() in 0.21f..0.25f)
    }

    @Test
    fun steadyFanNoiseWithinCap_neverTriggersOnsetAndStillSettlesAfterSpeech() {
        val engine = PixelGlowAnimationEngine(random = Random(29))
        val fanDb = -34f
        engine.resetSession()

        // Steady -34 dBFS fan calibrates rapidly within < 450 ms and settles within 1.5 s with zero false onsets
        advanceDb(engine, seconds = 1.5f, db = fanDb)
        assertEquals("Steady fan must never trigger onset detector", 0, engine.onsetCount)
        assertTrue("Steady fan must settle calmly within 1.5s (energy=${engine.energy})", engine.energy < 0.04f)

        // User speaks clearly above fan noise (-14 dBFS)
        advanceDb(engine, seconds = 1.0f, db = -14f)
        assertEquals(GlowActivityState.SPEAKING, engine.state)
        assertTrue("Voice above fan noise must drive strong energy", engine.energy > 0.60f)

        // User stops talking while fan keeps humming steadily -> settles cleanly!
        advanceDb(engine, seconds = 2.5f, db = fanDb)
        assertEquals(GlowActivityState.SETTLED, engine.state)
        assertEquals(1f, engine.settledEase, 0.02f)
        assertTrue("Settled energy in steady fan must stay minimal", engine.energy < 0.04f)
    }

    @Test
    fun speakingRightAtSessionStart_startsAtMinus58WithZeroCalibrationWaitAndReactImmediately() {
        val engine = PixelGlowAnimationEngine(random = Random(33))
        val speechStartDb = -20f
        val quietDb = -64f
        engine.resetSession()

        // Always starts immediately at -58 dBFS with zero calibration wait
        assertEquals(-58f, engine.floorDb, 0.001f)
        assertTrue("Minimum auto-gain range >= 15 dB", engine.autoGainSpanDb >= 15.0f)

        // Speaking on frame 0 triggers immediate reaction without waiting
        advanceDb(engine, seconds = 0.06f, db = speechStartDb)
        assertEquals(GlowActivityState.SPEAKING, engine.state)
        assertTrue("Speech on frame 0 must react < 150ms (was ${engine.firstReactionLatencyMs}ms)", engine.firstReactionLatencyMs in 0L..149L)
        assertTrue("Speech on frame 0 must drive glow strongly", engine.energy > 0.50f)

        // User pauses to quiet room -> floor drops instantly down to actual room noise
        advanceDb(engine, seconds = 0.25f, db = quietDb)
        assertTrue("Floor must drop instantly down to quiet room noise (was ${engine.floorDb})", engine.floorDb < -60f)
    }

    @Test
    fun flowTimeAndUniformSampling12_stayMonotonicAndMatchColumns() {
        val engine = PixelGlowAnimationEngine(random = Random(31))
        val roomDb = -58f
        engine.resetSession()

        var prevFlow = engine.flowTimeSec
        // Silence -> zero idle flow advancement!
        repeat(60) {
            engine.stepDb(1f / 60f, roomDb)
        }
        assertEquals("flowTimeSec must stay still when gated/silent", prevFlow, engine.flowTimeSec, 0.001f)

        val flowBeforeSpeak = engine.flowTimeSec
        repeat(60) {
            engine.stepDb(1f / 60f, -20f)
            assertTrue("flowTimeSec must advance monotonically during speech", engine.flowTimeSec >= prevFlow)
            prevFlow = engine.flowTimeSec
        }
        val speakingDelta = engine.flowTimeSec - flowBeforeSpeak
        assertTrue("Speaking must advance flowTimeSec briskly (delta=$speakingDelta)", speakingDelta > 0.8f)

        val sampled = FloatArray(12)
        engine.sampleUniformHeights12(sampled)
        assertEquals(engine.colHeight.first(), sampled.first(), 0.001f)
        assertEquals(engine.colHeight.last(), sampled.last(), 0.001f)
        assertTrue("All 12 uniform heights stay within bounds", sampled.all { it in PixelGlowAnimationEngine.RESTING_HEIGHT..PixelGlowAnimationEngine.PEAK_HEIGHT })
    }

    @Test
    fun loudDotAlpha_zeroOnSettledAndSlightNoise_risesOnlyOnLoudVoice() {
        val engine = PixelGlowAnimationEngine(random = Random(53))
        val roomDb = PixelGlowAnimationEngine.DEFAULT_FLOOR_DB
        engine.resetSession()

        // 1. WAITING in silence -> ZERO dots
        advanceDb(engine, seconds = 1.0f, db = roomDb)
        assertEquals(0f, engine.loudDotAlpha, 0.001f)

        // 2. Slight noise (+7 dB above floor) -> still ZERO dots!
        advanceDb(engine, seconds = 0.5f, db = roomDb + 7f)
        assertEquals("Slight noise must NOT show dots", 0f, engine.loudDotAlpha, 0.001f)

        // 3. Loud voice (+28 dB above floor) -> dots fade in smoothly
        advanceDb(engine, seconds = 0.35f, db = roomDb + 28f)
        assertEquals(GlowActivityState.SPEAKING, engine.state)
        assertTrue("Loud voice should fade dots in (was ${engine.loudDotAlpha})", engine.loudDotAlpha > 0.55f)

        // 4. Stop talking and settle -> drops cleanly back to ZERO dots
        advanceDb(engine, seconds = 1.6f, db = roomDb)
        assertEquals(GlowActivityState.SETTLED, engine.state)
        assertEquals("Settled state must have ZERO dots", 0f, engine.loudDotAlpha, 0.001f)
    }

    @Test
    fun smoothedSurfaceHeights_isContinuous48SamplesSmoothAcrossXAndReachesTopOnLoudPeaks() {
        val engine = PixelGlowAnimationEngine(random = Random(61))
        val roomDb = PixelGlowAnimationEngine.DEFAULT_FLOOR_DB
        engine.resetSession()

        assertEquals(PixelGlowAnimationEngine.SURFACE_SAMPLES, engine.smoothedSurfaceHeights.size)

        // Loud close-to-lips speech drives peaks right near the top (~0.88-0.96) with breathing room and distinct valleys
        advanceDb(engine, seconds = 0.45f, db = roomDb + 28f)
        val loudPeak = engine.smoothedSurfaceHeights.maxOrNull() ?: 0f
        val loudValley = engine.smoothedSurfaceHeights.minOrNull() ?: 0f
        assertTrue("Close loud speech should hit near top with breathing room (peak=$loudPeak)", loudPeak in 0.88f..0.96f)
        assertTrue("Valleys stay distinct below peaks (peak=$loudPeak, valley=$loudValley)", loudPeak - loudValley >= 0.14f)

        var maxAdjacentDelta = 0f
        for (i in 1 until engine.smoothedSurfaceHeights.size) {
            val delta = abs(engine.smoothedSurfaceHeights[i] - engine.smoothedSurfaceHeights[i - 1])
            if (delta > maxAdjacentDelta) maxAdjacentDelta = delta
        }
        assertTrue("Gaussian-smoothed surface must be silky across x (maxDelta=$maxAdjacentDelta)", maxAdjacentDelta < 0.08f)

        // Settle cleanly back to soft visible resting ~23% baseline with zero idle pulsing
        advanceDb(engine, seconds = 2.0f, db = roomDb)
        assertEquals(GlowActivityState.SETTLED, engine.state)
        val settledMean = engine.smoothedSurfaceHeights.average().toFloat()
        assertTrue("Settled surface mean must rest softly around ~23% (was $settledMean)", settledMean in 0.21f..0.25f)
    }

    @Test
    fun fixA_relativeIntensityAndPaleAreaBudget_staysUnder30PercentEvenAtMaxHeight() {
        assertEquals(1f, evalPixelGlowIntensity(uNorm = 0f, hx = 0.45f), 0.0001f)
        assertEquals(1f, evalPixelGlowIntensity(uNorm = 0f, hx = 0.95f), 0.0001f)
        assertEquals(0f, evalPixelGlowIntensity(uNorm = 0.45f, hx = 0.45f), 0.0001f)
        assertEquals(0f, evalPixelGlowIntensity(uNorm = 0.70f, hx = 0.45f), 0.0001f)

        var paleCountAtMax = 0
        val samples = 1000
        for (i in 0 until samples) {
            val u = (i + 0.5f) / samples
            val intensity = evalPixelGlowIntensity(uNorm = u, hx = 1.0f)
            if (intensity >= 0.85f) paleCountAtMax++
        }
        val paleFractionAtMax = paleCountAtMax.toFloat() / samples
        assertTrue("Pale lip (I>=0.85) must stay well under 30% even at h=1.0 (was $paleFractionAtMax)", paleFractionAtMax < 0.15f)
    }

    @Test
    fun fixB_dotRadius_startsAtZeroGrowsSmoothlyAndMergesOnlyAbove083() {
        val pitch = 12f
        assertEquals(0f, evalPixelGlowDotRadius(0.00f, pitch), 0.0001f)
        assertEquals(0f, evalPixelGlowDotRadius(0.03f, pitch), 0.0001f)

        val midBodyR = evalPixelGlowDotRadius(0.43f, pitch)
        assertEquals(0.25f * pitch, midBodyR, 0.01f)
        assertTrue("Dots in mid body must stay separated (< 0.5 * pitch)", midBodyR < 0.5f * pitch)

        val mergedLipR = evalPixelGlowDotRadius(0.84f, pitch)
        assertEquals(0.50f * pitch, mergedLipR, 0.001f)
    }

    @Test
    fun fixC_threeMomentsFiveSecondsApartHaveDistinctShapesAndFrozenDetectorWorks() {
        val engine = PixelGlowAnimationEngine(random = Random(73))
        val tracker = GlowHeightSpanTracker()
        val roomDb = PixelGlowAnimationEngine.DEFAULT_FLOOR_DB
        engine.resetSession()

        val snapshots = mutableListOf<FloatArray>()
        val heartbeats = mutableListOf<com.princeniithompson.rapcha.diagnostics.GlowHeartbeatLogEntry>()
        var frames = 0L
        val dt = 1f / 60f

        for (sec in 0 until 15) {
            val db = when {
                sec % 3 == 0 -> roomDb + 28f
                sec % 3 == 1 -> roomDb + 15f
                else -> roomDb + 2f
            }
            repeat(60) {
                engine.stepDb(dt, db)
                frames++
                val hb = tracker.recordFrame(
                    dtSec = dt,
                    heights = engine.smoothedSurfaceHeights,
                    heightScale = 1f,
                    micActive = true,
                    state = engine.state.name,
                    level = engine.currentX,
                    noiseFloorDb = engine.floorDb,
                    energy = engine.energy,
                    frameCount = frames,
                    levelDb = engine.latestLevelDb,
                    timeSinceStartSec = engine.timeSinceSessionStartSec,
                    firstReactionLatencyMs = engine.firstReactionLatencyMs
                )
                if (hb != null) heartbeats.add(hb)
            }
            if (sec == 2 || sec == 7 || sec == 12) {
                snapshots.add(engine.smoothedSurfaceHeights.copyOf())
            }
        }

        assertEquals(3, snapshots.size)
        fun maxDiff(a: FloatArray, b: FloatArray): Float {
            var best = 0f
            for (i in a.indices) {
                val d = abs(a[i] - b[i])
                if (d > best) best = d
            }
            return best
        }
        assertTrue("t=3s and t=8s shapes must differ visibly", maxDiff(snapshots[0], snapshots[1]) > 0.12f)
        assertTrue("t=8s and t=13s shapes must differ visibly", maxDiff(snapshots[1], snapshots[2]) > 0.12f)
        assertTrue("Active speech heartbeats must NOT be flagged FROZEN", heartbeats.last().frozen.not())
        assertTrue(
            "1 Hz heartbeat must record firstReactionLatencyMs < 150ms",
            heartbeats.last().firstReactionLatencyMs in 0L..149L
        )

        val frozenTracker = GlowHeightSpanTracker()
        val flatHeights = FloatArray(PixelGlowAnimationEngine.SURFACE_SAMPLES) { 0.62f }
        var frozenEntry: com.princeniithompson.rapcha.diagnostics.GlowHeartbeatLogEntry? = null
        repeat(65) { step ->
            val hb = frozenTracker.recordFrame(
                dtSec = dt,
                heights = flatHeights,
                heightScale = 1f,
                micActive = true,
                state = GlowActivityState.WAITING.name,
                level = 0f,
                noiseFloorDb = -58f,
                energy = 0.28f,
                frameCount = step.toLong() + 1L
            )
            if (hb != null) frozenEntry = hb
        }
        assertTrue("Flat heights with active mic must emit FROZEN", frozenEntry?.frozen == true)
    }

    @Test
    fun round5_startRainbowEnvelope_sequencesContainerRevealTinyBeatBloomHoldAndCrossfade() {
        // Phase 1 (0-180 ms): container opens first with NO rainbow yet
        val t0 = evalStartRainbowEnvelope(0f)
        assertEquals(0f, t0.containerAlpha, 0.001f)
        assertEquals(0f, t0.rainbowAlpha, 0.001f)
        assertEquals(1f, t0.accentSuppress, 0.001f)
        assertTrue("Rainbow thickness never goes below 30%", t0.rainbowHeight >= 0.30f)

        val t90 = evalStartRainbowEnvelope(90f)
        assertTrue("Container opens smoothly during 0-180ms (a=${t90.containerAlpha})", t90.containerAlpha in 0.2f..0.8f)
        assertEquals(0f, t90.rainbowAlpha, 0.001f)

        // Phase 2 (180-250 ms): container 100% visible, 70 ms beat before colors ignite
        for (ms in listOf(180f, 220f, 250f)) {
            val beat = evalStartRainbowEnvelope(ms)
            assertEquals("Container must be 100% visible at $ms ms", 1f, beat.containerAlpha, 0.001f)
            assertEquals("No rainbow yet during 180-250ms beat at $ms ms", 0f, beat.rainbowAlpha, 0.001f)
        }

        // Phase 3a (250-580 ms): center-outward bloom (25% -> 100% width, 34% -> 50% height)
        val t420 = evalStartRainbowEnvelope(420f)
        assertEquals(1f, t420.containerAlpha, 0.001f)
        assertEquals(1f, t420.rainbowAlpha, 0.001f)
        assertEquals(0.50f, t420.rainbowCenterX, 0.001f)
        assertTrue("Rainbow blooms outward from center (w=${t420.rainbowWidth})", t420.rainbowWidth > 0.70f)
        assertTrue("Rainbow thickness stays >= 34% during bloom", t420.rainbowHeight >= 0.34f)

        // Phase 3b (580-920 ms): readable full-width hold >= 45-50%
        for (ms in listOf(580f, 750f, 920f)) {
            val hold = evalStartRainbowEnvelope(ms)
            assertEquals(1f, hold.containerAlpha, 0.001f)
            assertEquals(1f, hold.rainbowAlpha, 0.001f)
            assertEquals(1f, hold.rainbowWidth, 0.001f)
            assertTrue("Hold height >= 45% at $ms ms (was ${hold.rainbowHeight})", hold.rainbowHeight >= 0.45f)
        }

        // Phase 3c (920-1200 ms): smooth crossfade into live voice-reactive glow
        val t1060 = evalStartRainbowEnvelope(1060f)
        assertTrue("Rainbow crossfades midway between 920 and 1200ms", t1060.rainbowAlpha in 0.2f..0.8f)
        assertEquals(0f, t1060.accentSuppress, 0.001f)
        assertTrue("Rainbow stays >= 45% during crossfade", t1060.rainbowHeight >= 0.45f)

        val t1200 = evalStartRainbowEnvelope(1200f)
        assertEquals(1f, t1200.containerAlpha, 0.001f)
        assertEquals(0f, t1200.rainbowAlpha, 0.001f)
        assertEquals(0f, t1200.startAccentFloor, 0.001f)
        assertEquals(0f, t1200.accentSuppress, 0.001f)
    }

    @Test
    fun round5_finishRainbowEnvelope_staysVisible600msRelaxesRightAndFadesOutCleanly() {
        // 0-150 ms: turns into rainbow along bottom at 40%
        val t150 = evalFinishRainbowEnvelope(150f)
        assertEquals(1f, t150.containerAlpha, 0.001f)
        assertEquals(1f, t150.rainbowAlpha, 0.001f)
        assertEquals(0.40f, t150.rainbowHeight, 0.01f)
        assertEquals(1f, t150.accentSuppress, 0.01f)

        // 150-600 ms: relaxes toward right of center into soft 30-35% lump; container stays 100% visible!
        val t550 = evalFinishRainbowEnvelope(550f)
        assertEquals(1f, t550.containerAlpha, 0.001f)
        assertEquals(1f, t550.rainbowAlpha, 0.001f)
        assertTrue("Finish rainbow thickness stays in 30-35% range (was ${t550.rainbowHeight})", t550.rainbowHeight in 0.30f..0.35f)
        assertTrue("Finish lump settles right of center (cx=${t550.rainbowCenterX})", t550.rainbowCenterX > 0.60f)

        // 600-800 ms: rainbow + container fade together cleanly WITHOUT collapsing thickness below 30%
        val t700 = evalFinishRainbowEnvelope(700f)
        assertTrue("Mid-fade container alpha in (0.2, 0.8)", t700.containerAlpha in 0.2f..0.8f)
        assertTrue("Mid-fade rainbow alpha matches fade", t700.rainbowAlpha in 0.2f..0.8f)
        assertTrue("Finish rainbow never collapses to thin line during fade-out (h=${t700.rainbowHeight})", t700.rainbowHeight >= 0.30f)

        val t800 = evalFinishRainbowEnvelope(800f)
        assertEquals(0f, t800.containerAlpha, 0.001f)
        assertEquals(0f, t800.rainbowAlpha, 0.001f)
        assertTrue("Thickness stays >= 30% even at end of fade", t800.rainbowHeight >= 0.30f)
    }

    @Test
    fun round5_finishRainbowEnvelope_holdsFlowingRainbowUntilTextLandsThenFadesOutCleanly() {
        // Long 5-10 minute session still awaiting transcript / injection (isFadeOutReady = false):
        // Container MUST stay 100% visible with a continuously flowing 34-42% Google rainbow!
        val t500 = evalFinishRainbowEnvelope(elapsedMs = 500f, isFadeOutReady = false, fadeOutElapsedMs = 0f)
        val t1500 = evalFinishRainbowEnvelope(elapsedMs = 1500f, isFadeOutReady = false, fadeOutElapsedMs = 0f)
        val t4000 = evalFinishRainbowEnvelope(elapsedMs = 4000f, isFadeOutReady = false, fadeOutElapsedMs = 0f)
        val t8000 = evalFinishRainbowEnvelope(elapsedMs = 8000f, isFadeOutReady = false, fadeOutElapsedMs = 0f)

        for ((label, state) in listOf("500ms" to t500, "1500ms" to t1500, "4000ms" to t4000, "8000ms" to t8000)) {
            assertEquals("Container must stay 100% visible while waiting at $label", 1f, state.containerAlpha, 0.001f)
            assertEquals("Rainbow must stay 100% visible while waiting at $label", 1f, state.rainbowAlpha, 0.001f)
            assertEquals("Full width during finalizing flow at $label", 1f, state.rainbowWidth, 0.001f)
            assertTrue(
                "Breathing rainbow height stays in 34-42% at $label (was ${state.rainbowHeight})",
                state.rainbowHeight in 0.339f..0.421f
            )
        }
        assertTrue(
            "Rainbow color phase must continuously travel horizontally while waiting",
            abs(t1500.rainbowColorPhase - t500.rainbowColorPhase) > 0.10f
        )

        // Once text finally lands at t = 4500 ms -> isFadeOutReady flips true and fadeOutElapsedMs ticks 0..200 ms
        val midFade = evalFinishRainbowEnvelope(elapsedMs = 4600f, isFadeOutReady = true, fadeOutElapsedMs = 100f)
        assertTrue("Container fades cleanly mid-dismiss (a=${midFade.containerAlpha})", midFade.containerAlpha in 0.2f..0.8f)
        assertTrue("Rainbow fades cleanly mid-dismiss (a=${midFade.rainbowAlpha})", midFade.rainbowAlpha in 0.2f..0.8f)
        assertTrue("Height never collapses below 30% during dismiss fade", midFade.rainbowHeight >= 0.30f)

        val endFade = evalFinishRainbowEnvelope(elapsedMs = 4700f, isFadeOutReady = true, fadeOutElapsedMs = 200f)
        assertEquals(0f, endFade.containerAlpha, 0.001f)
        assertEquals(0f, endFade.rainbowAlpha, 0.001f)
        assertEquals(0.66f, endFade.rainbowCenterX, 0.01f)
        assertTrue("Height stays >= 30% at end of dismiss fade", endFade.rainbowHeight >= 0.30f)
    }

    @Test
    fun smartFinishController_shortPhrase_playsClosingWingsThenQuickCenterToRightSwipe() {
        val controller = PixelGlowFinishController()
        val dt = 1f / 60f
        val fastSignal = PixelGlowFinishSignal(PixelGlowFinishStage.FINALIZING_LIVE, estimatedProcessingSec = 0.65f)

        // Frame 0: starts full-width closing wings centered at 0.50
        val startEnv = controller.step(0f, fastSignal)
        assertEquals(PixelGlowFinishPhase.CLOSING_WINGS, controller.phase)
        assertEquals(1.0f, startEnv.rainbowWidth, 0.01f)
        assertEquals(0.50f, startEnv.rainbowCenterX, 0.001f)
        assertEquals(1f, startEnv.containerAlpha, 0.001f)

        // Halfway through closing wings (~120 ms): width narrowed from 1.0 toward center orb
        repeat(7) { controller.step(dt, fastSignal) }
        assertEquals(PixelGlowFinishPhase.CLOSING_WINGS, controller.phase)
        assertTrue("Wings should gather inward toward center (w=${controller.currentEnvelope.rainbowWidth})", controller.currentEnvelope.rainbowWidth in 0.45f..0.90f)
        assertEquals(0.50f, controller.currentEnvelope.rainbowCenterX, 0.001f)

        // Text lands quickly at ~150 ms -> still finishes closing wings cleanly, then swipes immediately right!
        val injectedSignal = PixelGlowFinishSignal(PixelGlowFinishStage.INJECTED, estimatedProcessingSec = 0.65f)
        var frames = 0
        while (!controller.isDismissFinished && frames < 120) {
            val env = controller.step(dt, injectedSignal)
            assertTrue("Rainbow height never collapses to thin line (h=${env.rainbowHeight})", env.rainbowHeight >= 0.30f)
            frames++
        }
        assertTrue("Short phrase must finish briskly once text lands (elapsed=${controller.totalElapsedSec}s)", controller.isDismissFinished)
        assertTrue("Short phrase should finish well under 0.6s total (was ${controller.totalElapsedSec}s)", controller.totalElapsedSec < 0.60f)
        assertEquals(0f, controller.currentEnvelope.containerAlpha, 0.001f)
        assertEquals(0, controller.wrapCount)
    }

    @Test
    fun smartFinishController_longWait_pacesSlowerWrapsLeftToRightAndNeverFinishesBeforeInjection() {
        val shortCtrl = PixelGlowFinishController()
        val longCtrl = PixelGlowFinishController()
        val dt = 1f / 60f
        val shortSig = PixelGlowFinishSignal(PixelGlowFinishStage.FINALIZING_LIVE, estimatedProcessingSec = 0.70f)
        val longSig = PixelGlowFinishSignal(PixelGlowFinishStage.FINALIZING_LIVE, estimatedProcessingSec = 5.0f)

        // Advance both past Closing Wings (~0.25 s) + 0.40 s into GLIDING_WAIT
        repeat(40) {
            shortCtrl.step(dt, shortSig)
            longCtrl.step(dt, longSig)
        }
        assertEquals(PixelGlowFinishPhase.GLIDING_WAIT, shortCtrl.phase)
        assertEquals(PixelGlowFinishPhase.GLIDING_WAIT, longCtrl.phase)
        assertTrue(
            "Long dictation must glide noticeably slower than short dictation (long=${longCtrl.currentSpeed}, short=${shortCtrl.currentSpeed})",
            longCtrl.currentSpeed < shortCtrl.currentSpeed - 0.15f
        )
        assertTrue(
            "Long dictation must still visibly glide rightward (speed=${longCtrl.currentSpeed}, cx=${longCtrl.centerX})",
            longCtrl.currentSpeed >= PixelGlowFinishController.MIN_VISIBLE_SPEED && longCtrl.centerX > 0.54f
        )

        // Simulate a very long 12-second wait (e.g. 5-minute session + batch fallback):
        // MUST stay 100% visible, MUST NOT finish, and MUST wrap seamlessly from right edge back to left!
        val batchSig = PixelGlowFinishSignal(PixelGlowFinishStage.FINALIZING_BATCH, estimatedProcessingSec = 5.0f)
        repeat(12 * 60) {
            val env = longCtrl.step(dt, batchSig)
            assertEquals("Container MUST remain 100% visible until text is injected", 1f, env.containerAlpha, 0.001f)
            assertTrue("Animation MUST NEVER finish before INJECTED", !longCtrl.isDismissFinished)
            assertEquals(PixelGlowFinishPhase.GLIDING_WAIT, longCtrl.phase)
            assertTrue("Orb width stays compact during wrap glides (no re-opening wings, w=${env.rainbowWidth})", env.rainbowWidth <= 0.46f)
            assertTrue("Orb height stays soft & thick (h=${env.rainbowHeight})", env.rainbowHeight >= 0.35f)
        }
        assertTrue("Long 12s wait must seamlessly wrap left-to-right multiple times (wraps=${longCtrl.wrapCount})", longCtrl.wrapCount >= 2)

        // Stage flips to INJECTING -> speed surges smoothly forward
        val speedBeforeInjecting = longCtrl.currentSpeed
        val injectingSig = PixelGlowFinishSignal(PixelGlowFinishStage.INJECTING, estimatedProcessingSec = 5.0f)
        repeat(15) { longCtrl.step(dt, injectingSig) }
        assertTrue(
            "Orb must accelerate when text is about to inject (before=$speedBeforeInjecting, after=${longCtrl.currentSpeed})",
            longCtrl.currentSpeed > speedBeforeInjecting + 0.30f
        )
        assertTrue("Still must NOT finish while INJECTING", !longCtrl.isDismissFinished)

        // Stage finally flips to INJECTED -> swipes cleanly out the right edge and fades container to 0
        val injectedSig = PixelGlowFinishSignal(PixelGlowFinishStage.INJECTED, estimatedProcessingSec = 5.0f)
        var exitFrames = 0
        while (!longCtrl.isDismissFinished && exitFrames < 60) {
            val env = longCtrl.step(dt, injectedSig)
            assertTrue("Height never drops below 30% during exit swipe", env.rainbowHeight >= 0.30f)
            exitFrames++
        }
        assertTrue("Must finish cleanly once INJECTED is signaled", longCtrl.isDismissFinished)
        assertEquals(0f, longCtrl.currentEnvelope.containerAlpha, 0.001f)
    }
}
