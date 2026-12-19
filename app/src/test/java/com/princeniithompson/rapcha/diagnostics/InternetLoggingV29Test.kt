package com.princeniithompson.rapcha.diagnostics

import android.content.Context
import android.telephony.TelephonyManager
import com.princeniithompson.rapcha.BuildConfig
import com.princeniithompson.rapcha.websocket.GeminiBatchTranscribeClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InternetLoggingV29Test {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DeviceDiagnosticsCollector.resetForTest()
        DictationTelemetryRepository.clearAll(context)
        DictationTelemetryRepository.flushPendingWritesForTest()
    }

    @After
    fun tearDown() {
        DeviceDiagnosticsCollector.resetForTest()
        DictationTelemetryRepository.clearAll(context)
        DictationTelemetryRepository.flushPendingWritesForTest()
    }

    @Test
    fun `upload speed rejects kernel-buffer 1ms spikes and computes real speed when measurable`() {
        // Reproduces the exact bug from user diagnostics: 19,081 bytes in ~1ms -> previously 18634.0KB/s.
        val bogus1msSpeed = GeminiBatchTranscribeClient.computeUploadSpeedKBps(
            uploadedBytes = 19_081L,
            uploadNanos = 1_000_000L
        )
        assertEquals("1ms local buffer copy must report unknown (-1.0)", -1.0, bogus1msSpeed, 0.0)
        assertFalse(GeminiBatchTranscribeClient.isMeasurableUpload(19_081L, 1_000_000L))
        assertEquals("unknown", DeviceDiagnosticsCollector.formatSpeedKBpsOrUnknown(bogus1msSpeed))

        // Small payload (< 64KB) finishing in 40ms is still local TCP buffer absorption -> unknown.
        assertEquals(
            -1.0,
            GeminiBatchTranscribeClient.computeUploadSpeedKBps(25_000L, 40_000_000L),
            0.0
        )

        // Small payload (44,000 bytes) genuinely taking 640ms -> measurable (~67.14 KB/s).
        val realSmallSpeed = GeminiBatchTranscribeClient.computeUploadSpeedKBps(
            uploadedBytes = 44_000L,
            uploadNanos = 640_000_000L
        )
        assertTrue("Expected real speed ~67.1 KB/s, got $realSmallSpeed", realSmallSpeed in 66.5..67.8)

        // Larger payload (293 KB) taking 171ms -> measurable (~1713 KB/s).
        val realLargeSpeed = GeminiBatchTranscribeClient.computeUploadSpeedKBps(
            uploadedBytes = 293_000L,
            uploadNanos = 171_000_000L
        )
        assertTrue("Expected real speed ~1673 KB/s, got $realLargeSpeed", realLargeSpeed in 1650.0..1700.0)

        // Zero or negative bytes / nanos -> unknown (-1.0), never NaN or Infinity.
        assertEquals(-1.0, GeminiBatchTranscribeClient.computeUploadSpeedKBps(0L, 500_000_000L), 0.0)
        assertEquals(-1.0, GeminiBatchTranscribeClient.computeUploadSpeedKBps(50_000L, 0L), 0.0)
        assertEquals(-1.0, GeminiBatchTranscribeClient.computeUploadSpeedKBps(-100L, 500_000_000L), 0.0)
    }

    @Test
    fun `session network tracker logs drops, airplane mode, returns, offline duration, and reconnects with timestamps`() {
        var wallMs = 1_700_000_000_000L
        var elapsedMs = 10_000L
        val tracker = SessionNetworkTracker(
            context = context,
            wallClockMs = { wallMs },
            elapsedClockMs = { elapsedMs },
            registerSystemListeners = false
        )

        tracker.start(
            initialSnapshot = DeviceDiagnosticsCollector.NetworkSnapshot(
                transport = "mobile",
                signalBars = 3,
                cellularGen = "4G",
                internetWorking = "yes",
                airplaneMode = "no"
            )
        )

        // 1) Airplane mode ON drops internet at t=+2s
        wallMs += 2_000L
        elapsedMs += 2_000L
        tracker.onAirplaneModeChanged(true)
        tracker.onSocketDropped("eof")

        // 2) Airplane mode OFF at t=+5s, internet returns on 5G at t=+6.5s (offline = 4500ms)
        wallMs += 3_000L
        elapsedMs += 3_000L
        tracker.onAirplaneModeChanged(false)

        wallMs += 1_500L
        elapsedMs += 1_500L
        tracker.onNetworkStateObserved(
            hasInternet = true,
            validated = true,
            transport = "mobile",
            cellularGen = "5G"
        )

        // 3) Reconnect attempt fails once, then succeeds
        wallMs += 500L
        elapsedMs += 500L
        tracker.onReconnectStarted(attempt = 1, trigger = "net_back")
        tracker.onReconnectFailed("timeout")
        tracker.onReconnectStarted(attempt = 2, trigger = "backoff")
        tracker.onReconnectSucceeded(connectMs = 240L)

        // 4) Second drop near end of talk and talk ends while still offline (+1200ms)
        wallMs += 1_000L
        elapsedMs += 1_000L
        tracker.onNetworkLost()
        wallMs += 1_200L
        elapsedMs += 1_200L

        val summary = tracker.finishAndSnapshot()

        assertEquals(2, summary.dropCount)
        assertEquals(1, summary.returnCount)
        assertEquals(2, summary.airplaneEvents)
        assertEquals(5_700L, summary.offlineMs)
        assertEquals(2, summary.reconnectAttempts)
        assertEquals(1, summary.reconnectSuccesses)
        assertEquals(1, summary.reconnectFailures)
        assertTrue(summary.events.any { it.contains("airplane_on") })
        assertTrue(summary.events.any { it.contains("drop(airplane)") })
        assertTrue(summary.events.any { it.contains("airplane_off") })
        assertTrue(summary.events.any { it.contains("back(mobile/5G,+4500ms)") })
        assertTrue(summary.events.any { it.contains("reconn_try(#1,net_back)") })
        assertTrue(summary.events.any { it.contains("reconn_fail(timeout)") })
        assertTrue(summary.events.any { it.contains("reconn_ok(240ms)") })
        assertTrue(summary.events.any { it.contains("drop(net_lost)") })
        // Every event must start with HH:mm:ss timestamp.
        val tsRegex = Regex("""^\d{2}:\d{2}:\d{2} .+$""")
        summary.events.forEach { ev ->
            assertTrue("Event missing HH:mm:ss timestamp: $ev", tsRegex.matches(ev))
        }
    }

    @Test
    fun `session network tracker bounds event list to keep logs small`() {
        var elapsedMs = 1_000L
        val tracker = SessionNetworkTracker(
            context = context,
            wallClockMs = { 1_700_000_000_000L + elapsedMs },
            elapsedClockMs = { elapsedMs },
            registerSystemListeners = false
        )
        tracker.start(
            initialSnapshot = DeviceDiagnosticsCollector.NetworkSnapshot(
                transport = "wifi",
                internetWorking = "yes",
                airplaneMode = "no"
            )
        )
        for (i in 1..75) {
            elapsedMs += 100L
            tracker.onNetworkLost()
            elapsedMs += 100L
            tracker.onNetworkStateObserved(hasInternet = true, validated = true, transport = "wifi")
        }

        val summary = tracker.finishAndSnapshot()
        assertEquals(SessionNetworkTracker.MAX_EVENTS_PER_SESSION, summary.events.size)
        assertEquals(150 - SessionNetworkTracker.MAX_EVENTS_PER_SESSION, summary.overflowCount)
        assertEquals(75, summary.dropCount)
        assertEquals(75, summary.returnCount)
        assertEquals(7_500L, summary.offlineMs)
    }

    @Test
    fun `cellular gen mapping and wifi signal bars handle valid and missing values safely`() {
        assertEquals("2G", DeviceDiagnosticsCollector.mapCellularGen(TelephonyManager.NETWORK_TYPE_EDGE))
        assertEquals("3G", DeviceDiagnosticsCollector.mapCellularGen(TelephonyManager.NETWORK_TYPE_HSPAP))
        assertEquals("4G", DeviceDiagnosticsCollector.mapCellularGen(TelephonyManager.NETWORK_TYPE_LTE))
        assertEquals("5G", DeviceDiagnosticsCollector.mapCellularGen(TelephonyManager.NETWORK_TYPE_NR))
        assertEquals(
            "5G",
            DeviceDiagnosticsCollector.mapCellularGen(TelephonyManager.NETWORK_TYPE_LTE, is5gOverride = true)
        )
        assertEquals("unknown", DeviceDiagnosticsCollector.mapCellularGen(TelephonyManager.NETWORK_TYPE_UNKNOWN))

        assertEquals(4, DeviceDiagnosticsCollector.wifiDbmToBars(-50))
        assertEquals(3, DeviceDiagnosticsCollector.wifiDbmToBars(-60))
        assertEquals(2, DeviceDiagnosticsCollector.wifiDbmToBars(-72))
        assertEquals(1, DeviceDiagnosticsCollector.wifiDbmToBars(-82))
        assertEquals(0, DeviceDiagnosticsCollector.wifiDbmToBars(-95))
        assertNull(DeviceDiagnosticsCollector.wifiDbmToBars(null))
        assertNull(DeviceDiagnosticsCollector.wifiDbmToBars(5))

        assertEquals("0/4", DeviceDiagnosticsCollector.formatSignalBarsOrUnknown(0))
        assertEquals("4/4", DeviceDiagnosticsCollector.formatSignalBarsOrUnknown(4))
        assertEquals("unknown", DeviceDiagnosticsCollector.formatSignalBarsOrUnknown(null))
        assertEquals("unknown", DeviceDiagnosticsCollector.formatSignalBarsOrUnknown(9))

        assertEquals("0ms", DeviceDiagnosticsCollector.formatPcmAudioAmount(0L))
        assertEquals("2.0s(62.5KB)", DeviceDiagnosticsCollector.formatPcmAudioAmount(64_000L))
        assertEquals("500ms(15.6KB)", DeviceDiagnosticsCollector.formatPcmAudioAmount(16_000L))
    }

    @Test
    fun `telemetry persists on background thread, reloads cleanly, and never crashes on corrupt or missing json`() {
        assertTrue(BuildConfig.VERSION_CODE >= 29)
        assertTrue(BuildConfig.VERSION_NAME.startsWith("lean-"))

        DictationTelemetryRepository.recordSession(
            context = context,
            event = DictationTelemetryEvent(
                timestampMs = 1_700_000_050_000L,
                outcome = DictationSessionOutcome.LIVE_OK,
                reason = DictationFallbackReason.NONE_LIVE_OK,
                audioSec = 10,
                smartMode = true,
                tailMs = 200L,
                liveMs = 400L,
                liveTimeoutBudgetMs = 8500L,
                encodeMs = 0L,
                batchMs = 0L,
                totalMs = 600L,
                hadPreview = true,
                socketState = "open",
                wsReconnects = 1,
                rmsMean = 1200,
                rmsMax = 4500,
                batchMime = "none",
                batchBytes = 0,
                batchHttpCode = 0,
                batchAttempts = 0,
                networkType = "mobile",
                signalStrengthDbm = -92,
                signalBars = 3,
                cellularGen = "5G",
                estUpKbps = 12000,
                estDownKbps = 95000,
                internetWorking = "yes",
                airplaneMode = "no",
                connectMs = 180L,
                netDropCount = 1,
                netReturnCount = 1,
                netAirplaneEvents = 0,
                netOfflineMs = 2400L,
                netReconnectOk = 1,
                netReconnectFail = 0,
                lateAudioBytes = 64_000L,
                lostAudioBytes = 32_000L,
                netEvents = listOf("12:00:01 drop(net_lost)", "12:00:03 back(mobile/5G,+2400ms)", "12:00:04 reconn_ok(180ms)"),
                netEventsOverflow = 2
            )
        )
        DictationTelemetryRepository.flushPendingWritesForTest()

        // Must have written on the dedicated background I/O thread, not the caller thread.
        assertEquals("rapcha-telemetry-io", DictationTelemetryRepository.lastPersistThreadName)

        // Reload from SharedPreferences to verify serialization round-trip of all new fields.
        DictationTelemetryRepository.reloadFromPrefsForTest(context)
        val report = DictationTelemetryRepository.buildReportText(context)

        assertTrue("Unexpected summary line in report:\n$report", report.contains("Network in recent talks: drops=1 offline=2400ms reconn_ok=1 reconn_fail=0 late=2.0s(62.5KB) lost=1.0s(31.3KB)"))
        assertTrue("Unexpected net block in report:\n$report", report.contains("net[type=mobile cell=5G bars=3/4 sig=-92dBm up_estimate=12000kbps down_estimate=95000kbps inet=yes air=no conn=180ms]"))
        assertTrue("Unexpected net_talk block in report:\n$report", report.contains("net_talk[drops=1 back=1 offline=2400ms reconn=1(ok=1,fail=0) late=2.0s(62.5KB) lost=1.0s(31.3KB)]"))
        assertTrue("Unexpected net_events block in report:\n$report", report.contains("net_events[12:00:01 drop(net_lost), 12:00:03 back(mobile/5G,+2400ms), 12:00:04 reconn_ok(180ms), +2more]"))

        // Corrupt SharedPreferences JSON must never crash when reloading or building a report.
        val sp = context.getSharedPreferences("rapcha_dictation_telemetry_v1", Context.MODE_PRIVATE)
        sp.edit()
            .putString("events_ring_json", "[{bad_json")
            .putString("retry_events_ring_json", "not-an-array")
            .commit()
        DictationTelemetryRepository.reloadFromPrefsForTest(context)
        val safeReport = DictationTelemetryRepository.buildReportText(context)
        assertTrue(safeReport.contains("=== RAPCHA NETWORK & ACCURACY DIAGNOSTIC REPORT ==="))
    }
}
