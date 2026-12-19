package com.princeniithompson.rapcha.diagnostics

import android.content.Context
import com.princeniithompson.rapcha.BuildConfig
import com.princeniithompson.rapcha.audio.SessionAudioBackup
import com.princeniithompson.rapcha.service.floating.FailedDictationRetryManager
import com.princeniithompson.rapcha.websocket.GeminiBatchTranscribeClient
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiagnosticsTelemetryV28Test {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DeviceDiagnosticsCollector.resetForTest()
        FailedDictationRetryManager.resetForTest()
        FailedDictationRetryManager.clearPending(context)
        DictationTelemetryRepository.clearAll(context)
        GeminiBatchTranscribeClient.httpExecutor = null
        GeminiBatchTranscribeClient.httpExecutorWithTiming = null
    }

    @After
    fun tearDown() {
        GeminiBatchTranscribeClient.httpExecutor = null
        GeminiBatchTranscribeClient.httpExecutorWithTiming = null
        DeviceDiagnosticsCollector.resetForTest()
        FailedDictationRetryManager.clearPending(context)
        FailedDictationRetryManager.resetForTest()
        DictationTelemetryRepository.clearAll(context)
    }

    @Test
    fun `version bumped and printed in every entry across active sections`() {
        val expectedCode = BuildConfig.VERSION_CODE
        val expectedName = BuildConfig.VERSION_NAME
        assertTrue(expectedCode >= 33)
        val expectedVersionTag = "v=$expectedName($expectedCode)"

        DictationTelemetryRepository.recordSession(
            context = context,
            event = DictationTelemetryEvent(
                timestampMs = 1_700_000_001_000L,
                outcome = DictationSessionOutcome.LIVE_OK,
                reason = DictationFallbackReason.NONE_LIVE_OK,
                audioSec = 12,
                smartMode = true,
                tailMs = 200L,
                liveMs = 540L,
                liveTimeoutBudgetMs = 8500L,
                encodeMs = 0L,
                batchMs = 0L,
                totalMs = 740L,
                hadPreview = true,
                socketState = "open",
                wsReconnects = 0,
                rmsMean = 1500,
                rmsMax = 6200,
                batchMime = "none",
                batchBytes = 0,
                batchHttpCode = 0,
                batchAttempts = 0,
                networkType = "wifi",
                signalStrengthDbm = -58,
                signalBars = 3,
                estUpKbps = 25000,
                estDownKbps = 80000,
                internetWorking = "yes",
                airplaneMode = "no",
                connectMs = 142L,
                thermalStart = "none",
                thermalEnd = "light",
                batteryTempStartC = 32.4f,
                batteryTempEndC = 33.1f,
                batteryPctEnd = 84,
                chargingEnd = "no",
                afterEndMic = "no",
                afterEndSocket = "no",
                afterEndWakeLock = "no",
                afterEndBubbleAnim = "no"
            )
        )
        DictationTelemetryRepository.recordRetryEvent(
            context = context,
            event = RetryTelemetryEvent(
                timestampMs = 1_700_000_002_000L,
                triggerSource = "pill",
                durationMs = 1820L,
                outcome = "worked",
                reason = "ok",
                audioSec = 6,
                audioBytes = 20_480,
                uploadMs = 420L,
                serverWaitMs = 1310L,
                speedKBps = 64.5,
                connectMs = 95L,
                netTransport = "mobile",
                internetWorking = "yes",
                httpCode = 200
            )
        )
        DictationTelemetryRepository.recordGlowState(
            context = context,
            state = "SPEAKING",
            level = 0.42f,
            noiseFloor = -58.0f,
            timestampMs = 1_700_000_003_000L
        )
        DictationTelemetryRepository.recordGlowHeartbeat(
            context = context,
            entry = GlowHeartbeatLogEntry(
                timestampMs = 1_700_000_004_000L,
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

        val report = DictationTelemetryRepository.buildReportText(context)

        // Header version
        assertTrue(report.contains("App: $expectedName (code $expectedCode"))

        // Talk entry and Retry entry must carry the current version tag (Glow/Telescope/Onboarding removed)
        val entryLines = report.lines().filter { it.startsWith("[Talk #1] ") || it.startsWith("[1] ") }
        assertEquals("Expected 2 active section entries (talk session + retry)", 2, entryLines.size)
        entryLines.forEach { line ->
            assertTrue("Entry missing version tag: $line", line.contains(expectedVersionTag))
        }

        // Verify network fields on the session entry
        assertTrue(report.contains("net[type=wifi bars=3/4 sig=-58dBm up_estimate=25000kbps down_estimate=80000kbps inet=yes air=no conn=142ms]"))
    }

    @Test
    fun `missing values and unmeasured speed print unknown instead of 0_0KB_s`() {
        DictationTelemetryRepository.recordSession(
            context = context,
            event = DictationTelemetryEvent(
                timestampMs = 1_700_000_010_000L,
                outcome = DictationSessionOutcome.BATCH_FALLBACK,
                reason = DictationFallbackReason.LIVE_TIMEOUT_WITH_PREVIEW,
                audioSec = 25,
                smartMode = true,
                tailMs = 200L,
                liveMs = 6000L,
                liveTimeoutBudgetMs = 10000L,
                encodeMs = 110L,
                batchMs = 4200L,
                totalMs = 10510L,
                hadPreview = true,
                socketState = "open",
                wsReconnects = 0,
                rmsMean = 900,
                rmsMax = 4000,
                batchMime = "audio/mp4",
                batchBytes = 40_960,
                batchHttpCode = 200,
                batchAttempts = 1,
                networkType = "",
                offlineSpeedKBps = 0.0,
                offlineUploadMs = -1L,
                offlineServerWaitMs = -1L,
                appVersion = ""
            )
        )

        val report = DictationTelemetryRepository.buildReportText(context)

        assertFalse("Report must NEVER print speed=0.0KB/s", report.contains("0.0KB/s"))
        assertTrue(report.contains("v=unknown"))
        assertTrue(report.contains("net[type=unknown bars=unknown sig=unknown up_estimate=unknown down_estimate=unknown inet=unknown air=unknown conn=unknown]"))
        assertTrue(report.contains("offline[wait=6000ms enc=110ms sent=unknown upload=unknown server_wait=unknown total=10510ms size=40.0KB speed=unknown]"))
    }

    @Test
    fun `retries log separated upload, server_wait, speed, duration, worked and failed without leaking dictated text`() =
        runBlocking {
            val secretPhrase = "TOP_SECRET_DICTATED_PHRASE_NEVER_LOG_THIS"
            val sampleAudio = SessionAudioBackup.ExportedAudio(
                bytes = ByteArray(32_768) { (it % 90).toByte() },
                mimeType = "audio/mp4",
                durationMs = 8_000L,
                pcmBytes = 256_000L
            )
            FailedDictationRetryManager.saveFailedAudio(
                context = context,
                exported = sampleAudio,
                audioSec = 8,
                smartMode = true,
                encodeMs = 130L,
                waitMs = 2_000L,
                rawRmsMean = 800,
                rawRmsMax = 2100,
                boostedRmsMean = 2400,
                boostedRmsMax = 5500,
                audioSource = "MIC"
            )

            // 1) Offline retry -> fails with no_internet
            DeviceDiagnosticsCollector.networkSnapshotProvider = {
                DeviceDiagnosticsCollector.NetworkSnapshot(
                    transport = "none",
                    signalStrengthDbm = null,
                    signalBars = null,
                    cellularGen = "none",
                    estUpKbps = null,
                    estDownKbps = null,
                    internetWorking = "no",
                    airplaneMode = "yes"
                )
            }
            FailedDictationRetryManager.networkAvailabilityProvider = { false }
            FailedDictationRetryManager.apiKeyProvider = { "valid-test-key-abcdef123456" }
            val offlineResult = FailedDictationRetryManager.retryPending(
                context = context,
                triggerSource = "pill",
                showToast = false
            )
            assertEquals(FailedDictationRetryManager.RetryResult.NoInternet, offlineResult)

            // 2) Online retry -> succeeds with separated upload & server_wait timings
            DeviceDiagnosticsCollector.networkSnapshotProvider = {
                DeviceDiagnosticsCollector.NetworkSnapshot(
                    transport = "mobile",
                    signalStrengthDbm = -101,
                    signalBars = 2,
                    cellularGen = "4G",
                    estUpKbps = 3200,
                    estDownKbps = 14000,
                    internetWorking = "yes",
                    airplaneMode = "no"
                )
            }
            DeviceDiagnosticsCollector.thermalBatteryProvider = {
                DeviceDiagnosticsCollector.ThermalBatterySnapshot(
                    thermalStatus = "moderate",
                    batteryTempC = 37.5f,
                    batteryPct = 51,
                    charging = "yes"
                )
            }
            FailedDictationRetryManager.networkAvailabilityProvider = { true }
            GeminiBatchTranscribeClient.httpExecutorWithTiming = { _, _, _ ->
                GeminiBatchTranscribeClient.HttpExecResult(
                    code = 200,
                    body = """{"candidates":[{"content":{"parts":[{"text":"$secretPhrase"}]}}]}""",
                    connectMs = 210L,
                    uploadMs = 640L,
                    serverWaitMs = 1850L,
                    uploadedBytes = 44_000L,
                    uploadSpeedKBps = 67.1
                )
            }

            val onlineResult = FailedDictationRetryManager.retryPending(
                context = context,
                triggerSource = "home",
                showToast = false
            )
            assertTrue(onlineResult is FailedDictationRetryManager.RetryResult.Success)

            val report = DictationTelemetryRepository.buildReportText(context)

            // Privacy: dictated phrase must NEVER appear in the diagnostic report
            assertFalse("Dictated text must NEVER be recorded in diagnostics", report.contains(secretPhrase))

            // Both retries (failed + worked) must appear in Retry Log and summary
            assertTrue(report.contains("Retries logged: 2 (worked=1, failed=1)"))
            assertTrue(report.contains("--- RETRY LOG (NEWEST FIRST, MAX 60) ---"))
            assertTrue(report.contains("| worked | src=home |"))
            assertTrue(report.contains("sent=43.0KB | upload=640ms server_wait=1850ms speed=67.1KB/s conn=210ms | net=mobile cell=4G bars=2/4 up_estimate=3200kbps down_estimate=14000kbps inet=yes air=no http=200"))
            assertTrue(report.contains("| failed | src=pill |"))
            assertTrue(report.contains("reason=no_internet"))
            assertTrue(report.contains("sent=unknown | upload=unknown server_wait=unknown speed=unknown conn=unknown | net=none bars=unknown up_estimate=unknown down_estimate=unknown inet=no air=yes http=0"))

            // Session event must also carry separated upload & server_wait and never 0.0KB/s
            assertTrue(report.contains("offline[wait=0ms enc=0ms sent=43.0KB upload=640ms server_wait=1850ms"))
            assertTrue(report.contains("speed=67.1KB/s"))
            assertTrue(report.contains("net[type=mobile cell=4G bars=2/4 sig=-101dBm up_estimate=3200kbps down_estimate=14000kbps inet=yes air=no conn=210ms]"))
            assertFalse(report.contains("0.0KB/s"))
        }

    @Test
    fun `updateSessionPostEndCheck records leaked vs stopped resources accurately`() {
        val ts = 1_700_000_020_000L
        DictationTelemetryRepository.recordSession(
            context = context,
            event = DictationTelemetryEvent(
                timestampMs = ts,
                outcome = DictationSessionOutcome.LIVE_OK,
                reason = DictationFallbackReason.NONE_LIVE_OK,
                audioSec = 5,
                smartMode = true,
                tailMs = 180L,
                liveMs = 450L,
                liveTimeoutBudgetMs = 8500L,
                encodeMs = 0L,
                batchMs = 0L,
                totalMs = 630L,
                hadPreview = true,
                socketState = "open",
                wsReconnects = 0,
                rmsMean = 1200,
                rmsMax = 4100,
                batchMime = "none",
                batchBytes = 0,
                batchHttpCode = 0,
                batchAttempts = 0,
                networkType = "wifi"
            )
        )

        DictationTelemetryRepository.updateSessionPostEndCheck(
            context = context,
            eventTimestampMs = ts,
            micRunning = "no",
            socketRunning = "no",
            wakeLockHeld = "no",
            bubbleAnimRunning = "yes"
        )

        val updated = DictationTelemetryRepository.snapshot.value.recentEvents.first { it.timestampMs == ts }
        assertEquals("no", updated.afterEndMic)
        assertEquals("no", updated.afterEndSocket)
        assertEquals("no", updated.afterEndWakeLock)
        assertEquals("yes", updated.afterEndBubbleAnim)
    }
}
