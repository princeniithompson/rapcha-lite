package com.princeniithompson.rapcha.diagnostics

import android.content.Context
import com.princeniithompson.rapcha.BuildConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Verifies v33 Accuracy & Network diagnostics changes:
 * - Clean report (no Glow, Telescope, or Onboarding clutter).
 * - Raw heard + Final delivered text + delivery target logged per talk in chronological order.
 * - End-of-talk cutoff gap & socket timeout metrics logged accurately.
 * - Rolling BIG audio vault cap (3h / 30 MB), 80% warning threshold, and chronological timestamps.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccuracyLoggingV33Test {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DictationTelemetryRepository.clearAll(context)
        AccuracyAudioVault.clearAll(context)
    }

    @After
    fun tearDown() {
        DictationTelemetryRepository.clearAll(context)
        AccuracyAudioVault.clearAll(context)
    }

    @Test
    fun versionBumpedToLean33() {
        assertEquals(33, BuildConfig.VERSION_CODE)
        assertEquals("lean-33", BuildConfig.VERSION_NAME)
    }

    @Test
    fun buildReportText_logsRawAndFinalAndDeliveryTarget_andExcludesGlowTelescopeOnboarding() {
        // Record legacy Glow / Telescope / Onboarding calls to verify they do NOT pollute report
        DictationTelemetryRepository.recordGlowState(
            context = context,
            state = "SPEAKING",
            level = 0.5f,
            noiseFloor = -55f
        )
        DictationTelemetryRepository.recordGlowHeartbeat(
            context = context,
            entry = GlowHeartbeatLogEntry(
                timestampMs = 1_700_000_000_000L,
                state = "SPEAKING",
                level = 0.5f,
                noiseFloorDb = -55f,
                energy = 0.3f,
                frameCount = 90L,
                minH5s = 0.1f,
                maxH5s = 0.6f,
                frozen = false,
                fpsMode = "90"
            )
        )
        DictationTelemetryRepository.recordTelescopeEvent(
            context = context,
            event = TelescopeTelemetryEvent(
                timestampMs = 1_700_000_000_100L,
                actionType = "POLISH",
                outcome = "OK",
                sourceLen = 40,
                resultLen = 42,
                ttftMs = 200L,
                totalMs = 600L,
                httpCode = 200,
                chunkCount = 4,
                finishReason = "STOP"
            )
        )
        DictationTelemetryRepository.recordOnboardingEvent(
            context = context,
            stage = "FETCH",
            outcome = "OK",
            elapsedMs = 1200L
        )

        // Older talk (#1)
        val ts1 = 1_700_000_010_000L
        DictationTelemetryRepository.recordSession(
            context = context,
            event = DictationTelemetryEvent(
                timestampMs = ts1,
                outcome = DictationSessionOutcome.LIVE_OK,
                reason = DictationFallbackReason.NONE_LIVE_OK,
                audioSec = 12,
                smartMode = true,
                tailMs = 200L,
                liveMs = 400L,
                liveTimeoutBudgetMs = 8000L,
                encodeMs = 0L,
                batchMs = 0L,
                totalMs = 600L,
                hadPreview = true,
                socketState = "open",
                wsReconnects = 0,
                rmsMean = 1200,
                rmsMax = 4000,
                batchMime = "none",
                batchBytes = 0,
                batchHttpCode = 0,
                batchAttempts = 0,
                networkType = "wifi",
                rawHeardText = "um hello how are you doing today",
                finalDeliveredText = "Hello, how are you doing today?",
                deliveryTarget = "text_field",
                socketTimedOut = false,
                lastSpeechMs = 11_400L,
                lastWordMs = 11_100L
            )
        )

        // Newer talk (#2) with socket timeout + cutoff gap (>= 2.5s)
        val ts2 = 1_700_000_050_000L
        DictationTelemetryRepository.recordSession(
            context = context,
            event = DictationTelemetryEvent(
                timestampMs = ts2,
                outcome = DictationSessionOutcome.LIVE_OK,
                reason = DictationFallbackReason.NONE_LIVE_OK,
                audioSec = 30,
                smartMode = false,
                tailMs = 200L,
                liveMs = 500L,
                liveTimeoutBudgetMs = 8000L,
                encodeMs = 0L,
                batchMs = 0L,
                totalMs = 700L,
                hadPreview = true,
                socketState = "open",
                wsReconnects = 0,
                rmsMean = 1200,
                rmsMax = 4000,
                batchMime = "none",
                batchBytes = 0,
                batchHttpCode = 0,
                batchAttempts = 0,
                networkType = "mobile",
                rawHeardText = "first sentence before cutoff",
                finalDeliveredText = "first sentence before cutoff",
                deliveryTarget = "clipboard",
                socketTimedOut = true,
                lastSpeechMs = 29_000L,
                lastWordMs = 24_000L
            )
        )

        val ranges = mapOf(
            ts1 to CombinedClipRange(ts1, talkIndex = 1, startMs = 0L, endMs = 12_000L),
            ts2 to CombinedClipRange(ts2, talkIndex = 2, startMs = 12_800L, endMs = 42_800L)
        )

        val report = DictationTelemetryRepository.buildReportText(
            context = context,
            audioRangesBySession = ranges
        )

        // Clutter sections must be completely gone
        assertFalse(report.contains("GLOW STATE TRANSITIONS"))
        assertFalse(report.contains("GLOW 1HZ DIAGNOSTICS"))
        assertFalse(report.contains("TELESCOPE (HIGHLIGHT & REPLY) TELEMETRY"))
        assertFalse(report.contains("ONBOARDING & KEY SETUP TELEMETRY"))

        // Chronological Talk #1 comes before Talk #2 with matching audio_at timestamps
        val idx1 = report.indexOf("[Talk #1]")
        val idx2 = report.indexOf("[Talk #2]")
        assertTrue("Talk #1 should be present", idx1 >= 0)
        assertTrue("Talk #2 should be present", idx2 > idx1)

        assertTrue(report.contains("audio_at=00:00 - 00:12"))
        assertTrue(report.contains("audio_at=00:12 - 00:42"))

        // Raw + Final + delivery target
        assertTrue(report.contains("RAW: um hello how are you doing today"))
        assertTrue(report.contains("FINAL (text_field): Hello, how are you doing today?"))
        assertTrue(report.contains("FINAL (clipboard): first sentence before cutoff"))

        // Cutoff gap and socket timeout
        assertTrue(report.contains("accuracy[delivery=clipboard sock_timeout=yes last_speech=29.0s last_word=24.0s cutoff_gap=5.0s]"))
        assertTrue(report.contains("accuracy[delivery=text_field sock_timeout=no last_speech=11.4s last_word=11.1s]"))
    }

    @Test
    fun updateSessionDeliveryResult_updatesFinalTextAndDeliveryTarget() {
        val ts = 1_700_000_100_000L
        DictationTelemetryRepository.recordSession(
            context = context,
            event = DictationTelemetryEvent(
                timestampMs = ts,
                outcome = DictationSessionOutcome.LIVE_OK,
                reason = DictationFallbackReason.NONE_LIVE_OK,
                audioSec = 5,
                smartMode = true,
                tailMs = 150L,
                liveMs = 300L,
                liveTimeoutBudgetMs = 8000L,
                encodeMs = 0L,
                batchMs = 0L,
                totalMs = 450L,
                hadPreview = true,
                socketState = "open",
                wsReconnects = 0,
                rmsMean = 1000,
                rmsMax = 3000,
                batchMime = "none",
                batchBytes = 0,
                batchHttpCode = 0,
                batchAttempts = 0,
                networkType = "wifi",
                rawHeardText = "raw heard words",
                finalDeliveredText = "raw heard words",
                deliveryTarget = "pending"
            )
        )

        DictationTelemetryRepository.updateSessionDeliveryResult(
            context = context,
            eventTimestampMs = ts,
            finalDeliveredText = "Final cleaned words.",
            deliveryTarget = "text_field",
            backupStatus = "deleted"
        )

        val report = DictationTelemetryRepository.buildReportText(context)
        assertTrue(report.contains("delivery=text_field"))
        assertTrue(report.contains("RAW: raw heard words"))
        assertTrue(report.contains("FINAL (text_field): Final cleaned words."))
    }

    @Test
    fun accuracyVault_evictsOldestWhenOverDurationOrByteCap() {
        val oneHourMs = 60L * 60L * 1000L
        val clips = listOf(
            AccuracyAudioClip(1000L, "c1.m4a", oneHourMs, 7L * 1024 * 1024),
            AccuracyAudioClip(2000L, "c2.m4a", oneHourMs, 7L * 1024 * 1024),
            AccuracyAudioClip(3000L, "c3.m4a", oneHourMs, 7L * 1024 * 1024),
            AccuracyAudioClip(4000L, "c4.m4a", oneHourMs, 7L * 1024 * 1024)
        )

        // 4 hours total exceeds 3h cap -> oldest (c1) must be evicted
        val durEvict = AccuracyAudioVault.evictOldestToFit(clips)
        assertEquals(listOf("c2.m4a", "c3.m4a", "c4.m4a"), durEvict.kept.map { it.fileName })
        assertEquals(listOf("c1.m4a"), durEvict.evicted.map { it.fileName })

        // Byte cap check: 3 clips of 12 MB each = 36 MB > 30 MB -> oldest evicted
        val bigByteClips = listOf(
            AccuracyAudioClip(1000L, "b1.m4a", 60_000L, 12L * 1024 * 1024),
            AccuracyAudioClip(2000L, "b2.m4a", 60_000L, 12L * 1024 * 1024),
            AccuracyAudioClip(3000L, "b3.m4a", 60_000L, 12L * 1024 * 1024)
        )
        val byteEvict = AccuracyAudioVault.evictOldestToFit(bigByteClips)
        assertEquals(listOf("b2.m4a", "b3.m4a"), byteEvict.kept.map { it.fileName })
        assertEquals(listOf("b1.m4a"), byteEvict.evicted.map { it.fileName })
    }

    @Test
    fun accuracyVault_usageFractionAndEstimatedRanges() {
        // 80% of 30 MB = 24 MB
        val at79Pct = AccuracyAudioVault.computeUsageFraction(
            totalDurationMs = 10_000L,
            totalBytes = (23.5 * 1024 * 1024).toLong()
        )
        assertTrue(at79Pct < AccuracyAudioVault.WARNING_THRESHOLD_RATIO)

        val at81Pct = AccuracyAudioVault.computeUsageFraction(
            totalDurationMs = 10_000L,
            totalBytes = (24.5 * 1024 * 1024).toLong()
        )
        assertTrue(at81Pct >= AccuracyAudioVault.WARNING_THRESHOLD_RATIO)

        val ranges = AccuracyAudioVault.computeEstimatedRanges(
            chronologicalClips = listOf(
                AccuracyAudioClip(2000L, "b.m4a", 10_000L, 20_000L),
                AccuracyAudioClip(1000L, "a.m4a", 5_000L, 10_000L)
            ),
            gapMs = 800L
        )
        assertEquals(2, ranges.size)
        // Sorted chronologically: ts=1000 is Talk #1 (0..5000ms), ts=2000 is Talk #2 (5800..15800ms)
        assertEquals(1000L, ranges[0].sessionTimestampMs)
        assertEquals(0L, ranges[0].startMs)
        assertEquals(5_000L, ranges[0].endMs)
        assertEquals("00:00 - 00:05", AccuracyAudioVault.formatAudioRange(ranges[0].startMs, ranges[0].endMs))

        assertEquals(2000L, ranges[1].sessionTimestampMs)
        assertEquals(5_800L, ranges[1].startMs)
        assertEquals(15_800L, ranges[1].endMs)
        assertEquals("00:05 - 00:15", AccuracyAudioVault.formatAudioRange(ranges[1].startMs, ranges[1].endMs))
    }
}
