package com.princeniithompson.rapcha.websocket

import android.os.Looper
import com.princeniithompson.rapcha.diagnostics.GlowHeartbeatLogEntry
import com.princeniithompson.rapcha.ui.components.overlay.GlowActivityState
import com.princeniithompson.rapcha.ui.components.overlay.GlowHeightSpanTracker
import com.princeniithompson.rapcha.ui.components.overlay.PixelGlowAnimationEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SlowNetworkFinalizeReliabilityTest {

    @After
    fun tearDown() {
        GeminiBatchTranscribeClient.httpExecutor = null
    }

    private fun openConnectedClient(
        nowMs: AtomicLong,
        queueBytes: AtomicLong = AtomicLong(0L)
    ): Triple<GeminiLiveWebSocketClient, WebSocket, WebSocketListener> {
        lateinit var capturedSocket: WebSocket
        lateinit var capturedListener: WebSocketListener

        val client = GeminiLiveWebSocketClient(
            onSetupComplete = {},
            onInterimTranscription = {},
            onFinalizedTranscription = {},
            onStateChanged = {},
            onLog = { _, _, _, _ -> },
            onError = {},
            okHttpClient = object : OkHttpClient() {
                override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket {
                    capturedListener = listener
                    capturedSocket = object : WebSocket {
                        override fun cancel() {}
                        override fun close(code: Int, reason: String?): Boolean = true
                        override fun queueSize(): Long = queueBytes.get()
                        override fun request(): Request = request
                        override fun send(text: String): Boolean = true
                        override fun send(bytes: ByteString): Boolean = true
                    }
                    return capturedSocket
                }
            }
        )
        client.clock = { nowMs.get() }
        client.connect(apiKey = "test-api-key-valid-12345", smartMode = true)
        val okResponse = Response.Builder()
            .request(Request.Builder().url("https://generativelanguage.googleapis.com").build())
            .protocol(Protocol.HTTP_1_1)
            .code(101)
            .message("Switching Protocols")
            .build()
        capturedListener.onOpen(capturedSocket, okResponse)
        capturedListener.onMessage(capturedSocket, """{"setupComplete":{}}""")
        shadowOf(Looper.getMainLooper()).idle()

        client.sendAudioChunk(InterimPreviewMonitor.speechPcm(sample = 4000, sampleCount = 160))
        capturedListener.onMessage(
            capturedSocket,
            """{"serverContent":{"interimInputTranscription":{"text":"initial live preview"}}}"""
        )
        shadowOf(Looper.getMainLooper()).idle()

        return Triple(client, capturedSocket, capturedListener)
    }

    @Test
    fun `active post-end interims trigger bounded grace extension and collapse post_end tags`() {
        val nowMs = AtomicLong(10_000L)
        val (client, socket, listener) = openConnectedClient(nowMs)

        var returned = ""
        CoroutineScope(Dispatchers.Main).launch {
            returned = client.endActivityAndAwaitFinal(timeoutMs = 8_500L, hasLocalBackup = true)
        }
        shadowOf(Looper.getMainLooper()).idle()

        // Simulate 7 slow-network interims trickling in over 7.5s after activityEnd
        val offsets = listOf(1_000L, 2_000L, 3_000L, 4_000L, 5_000L, 6_200L, 7_500L)
        var elapsed = 0L
        for ((idx, targetOffset) in offsets.withIndex()) {
            val step = targetOffset - elapsed
            elapsed = targetOffset
            nowMs.addAndGet(step)
            shadowOf(Looper.getMainLooper()).idleFor(step, TimeUnit.MILLISECONDS)
            listener.onMessage(
                socket,
                """{"serverContent":{"interimInputTranscription":{"text":"trickle frame $idx"}}}"""
            )
            shadowOf(Looper.getMainLooper()).idle()
        }

        // Advance to 8.5s primary budget -> must NOT time out because interim arrived 1.0s ago
        nowMs.addAndGet(1_000L)
        shadowOf(Looper.getMainLooper()).idleFor(1_000L, TimeUnit.MILLISECONDS)
        assertTrue("Expected one +3.5s grace extension", client.liveFinalizeGraceExtended)
        assertFalse("Must still wait for final inputTrx during grace", client.endpointTimedOut)

        // Final inputTranscription arrives 1.5s into the grace window -> LIVE_OK!
        nowMs.addAndGet(1_500L)
        shadowOf(Looper.getMainLooper()).idleFor(1_500L, TimeUnit.MILLISECONDS)
        listener.onMessage(
            socket,
            """{"serverContent":{"inputTranscription":{"text":"Clean polished MTN transcript."}}}"""
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(client.endpointTimedOut)
        assertTrue(client.finalSettledFromServer)
        assertEquals("Clean polished MTN transcript.", returned)
        assertEquals("interim(x7@7.5s),grace+3.5s,inputTrx", client.postEndFramesSummary)

        client.disconnect()
    }

    @Test
    fun `zero post-end frames with drained queue fails over early at 5s when backup exists`() {
        val nowMs = AtomicLong(20_000L)
        val (client, _, _) = openConnectedClient(nowMs, queueBytes = AtomicLong(0L))

        var returned = ""
        CoroutineScope(Dispatchers.Main).launch {
            returned = client.endActivityAndAwaitFinal(timeoutMs = 8_500L, hasLocalBackup = true)
        }
        shadowOf(Looper.getMainLooper()).idle()

        // Advance 5.0s with zero server frames -> early silent-stall failover instead of waiting 8.5s
        nowMs.addAndGet(GeminiLiveWebSocketClient.POST_END_SILENT_STALL_SHORT_MS)
        shadowOf(Looper.getMainLooper()).idleFor(
            GeminiLiveWebSocketClient.POST_END_SILENT_STALL_SHORT_MS,
            TimeUnit.MILLISECONDS
        )

        assertTrue("Expected early silent-stall failover at 5s", client.endpointTimedOut)
        assertFalse(client.finalSettledFromServer)
        assertEquals("initial live preview", returned)
        assertEquals("silentStall", client.postEndFramesSummary)

        client.disconnect()
    }

    @Test
    fun `silent stall does not cut off early while outbound ws queue is still draining`() {
        val nowMs = AtomicLong(30_000L)
        val queueBytes = AtomicLong(48_000L) // Still uploading slow cellular audio
        val (client, socket, listener) = openConnectedClient(nowMs, queueBytes = queueBytes)

        var returned = ""
        CoroutineScope(Dispatchers.Main).launch {
            returned = client.endActivityAndAwaitFinal(timeoutMs = 8_500L, hasLocalBackup = true)
        }
        shadowOf(Looper.getMainLooper()).idle()

        // At 5.0s, queue is still draining -> must NOT trigger silentStall early failover
        nowMs.addAndGet(GeminiLiveWebSocketClient.POST_END_SILENT_STALL_SHORT_MS)
        shadowOf(Looper.getMainLooper()).idleFor(
            GeminiLiveWebSocketClient.POST_END_SILENT_STALL_SHORT_MS,
            TimeUnit.MILLISECONDS
        )
        assertFalse("Must not fail over early while outbound queue is draining", client.endpointTimedOut)

        // Queue finishes draining and server responds at 6.2s -> LIVE_OK
        queueBytes.set(0L)
        nowMs.addAndGet(1_200L)
        shadowOf(Looper.getMainLooper()).idleFor(1_200L, TimeUnit.MILLISECONDS)
        listener.onMessage(
            socket,
            """{"serverContent":{"inputTranscription":{"text":"Finished after upload drain."}}}"""
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(client.endpointTimedOut)
        assertTrue(client.finalSettledFromServer)
        assertEquals("Finished after upload drain.", returned)

        client.disconnect()
    }

    @Test
    fun `batch fallback does not retry HTTP 429 rate limit responses`() = runBlocking {
        val callCount = AtomicInteger(0)
        GeminiBatchTranscribeClient.httpExecutor = { _, _, _ ->
            callCount.incrementAndGet()
            429 to """{"error":{"code":429,"message":"Quota exceeded"}}"""
        }

        val result = GeminiBatchTranscribeClient.transcribeDetailed(
            apiKey = "test-api-key-valid-12345",
            audioBytes = ByteArray(1024) { 1 },
            mimeType = "audio/mp4",
            smartMode = true,
            customVocabulary = emptyList()
        )

        assertEquals(1, callCount.get())
        assertEquals(1, result.attempts)
        assertEquals(429, result.lastHttpCode)
        assertEquals(null, result.text)
    }

    @Test
    fun `glow heartbeat does not false-flag FROZEN during quiet WAITING before speech`() {
        val tracker = GlowHeightSpanTracker()
        val quietFlatHeights = FloatArray(PixelGlowAnimationEngine.SURFACE_SAMPLES) { 0.23f }
        var quietWaitingEntry: GlowHeartbeatLogEntry? = null
        val dt = 1f / 30f

        repeat(35) { step ->
            val hb = tracker.recordFrame(
                dtSec = dt,
                heights = quietFlatHeights,
                heightScale = 1f,
                micActive = true,
                state = GlowActivityState.WAITING.name,
                level = 0f,
                noiseFloorDb = -52.0f,
                energy = 0.018f,
                frameCount = step.toLong() + 1L
            )
            if (hb != null) quietWaitingEntry = hb
        }
        assertFalse(
            "Quiet WAITING before speech must NOT be flagged FROZEN",
            quietWaitingEntry?.frozen == true
        )

        val speakingTracker = GlowHeightSpanTracker()
        var frozenSpeakingEntry: GlowHeartbeatLogEntry? = null
        repeat(35) { step ->
            val hb = speakingTracker.recordFrame(
                dtSec = dt,
                heights = quietFlatHeights,
                heightScale = 1f,
                micActive = true,
                state = GlowActivityState.SPEAKING.name,
                level = 0.1f,
                noiseFloorDb = -52.0f,
                energy = 0.06f,
                frameCount = step.toLong() + 1L
            )
            if (hb != null) frozenSpeakingEntry = hb
        }
        assertTrue(
            "Flat bars during active SPEAKING must still be flagged FROZEN",
            frozenSpeakingEntry?.frozen == true
        )
    }

    @Test
    fun `endless post-end interims only get one grace extension and hit hard total cap`() {
        val nowMs = AtomicLong(50_000L)
        val (client, socket, listener) = openConnectedClient(nowMs)

        CoroutineScope(Dispatchers.Main).launch {
            client.endActivityAndAwaitFinal(timeoutMs = 11_500L, hasLocalBackup = true)
        }
        shadowOf(Looper.getMainLooper()).idle()

        // Keep sending fresh interims every 1s right past 11.5s and up to the 14.0s hard cap.
        // Step in 500ms ticks so simulated clock() stays aligned with the 11.5s looper timer.
        for (tick in 1..26) {
            nowMs.addAndGet(500L)
            shadowOf(Looper.getMainLooper()).idleFor(500L, TimeUnit.MILLISECONDS)
            if (tick % 2 == 0 && !client.endpointTimedOut) {
                listener.onMessage(
                    socket,
                    """{"serverContent":{"interimInputTranscription":{"text":"endless interim ${tick / 2}"}}}"""
                )
                shadowOf(Looper.getMainLooper()).idle()
            }
        }

        // At 13.0s: grace (+2.5s up to 14.0s cap) should have triggered once, still waiting
        assertTrue("Grace extension should have triggered once", client.liveFinalizeGraceExtended)
        assertFalse("Should not time out before 14.0s hard cap", client.endpointTimedOut)

        // Advance final 1.0s (in 500ms ticks) to 14.0s hard cap -> MUST time out immediately!
        repeat(2) {
            nowMs.addAndGet(500L)
            shadowOf(Looper.getMainLooper()).idleFor(500L, TimeUnit.MILLISECONDS)
        }
        assertTrue("Must hit hard cap at 14.0s and go straight to fallback", client.endpointTimedOut)
        assertFalse(client.finalSettledFromServer)
        assertTrue(
            "Expected grace+2.5s in postEndFramesSummary but got: ${client.postEndFramesSummary}",
            client.postEndFramesSummary.contains("grace+2.5s")
        )

        client.disconnect()
    }

    @Test
    fun `cancelled and abandoned sessions are logged with reason and counted in summary`() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository.clearAll(context)

        val baseEvent = com.princeniithompson.rapcha.diagnostics.DictationTelemetryEvent(
            timestampMs = 1_700_000_000_000L,
            outcome = com.princeniithompson.rapcha.diagnostics.DictationSessionOutcome.LIVE_OK,
            reason = com.princeniithompson.rapcha.diagnostics.DictationFallbackReason.NONE_LIVE_OK,
            audioSec = 10,
            smartMode = true,
            tailMs = 240L,
            liveMs = 500L,
            liveTimeoutBudgetMs = 8_500L,
            encodeMs = 0L,
            batchMs = 0L,
            totalMs = 740L,
            hadPreview = true,
            socketState = "open",
            wsReconnects = 0,
            rmsMean = 1200,
            rmsMax = 5000,
            batchMime = "none",
            batchBytes = 0,
            batchHttpCode = 0,
            batchAttempts = 0,
            networkType = "CELLULAR"
        )
        com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository.recordSession(context, baseEvent)
        com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository.recordSession(
            context,
            baseEvent.copy(
                timestampMs = 1_700_000_010_000L,
                outcome = com.princeniithompson.rapcha.diagnostics.DictationSessionOutcome.CANCELLED,
                reason = com.princeniithompson.rapcha.diagnostics.DictationFallbackReason.CANCELLED_BY_USER,
                audioSec = 2,
                tailMs = 0L,
                liveMs = 0L,
                totalMs = 0L,
                postEndFrames = "user_cancelled"
            )
        )

        val snap = com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository.snapshot.value
        assertEquals(2, snap.totalSessions)
        assertEquals(1, snap.liveOkCount)
        assertEquals(1, snap.cancelledCount)

        val report = com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository.buildReportText(context)
        assertTrue(report.contains("Cancelled / abandoned: 1"))
        assertTrue(report.contains("CANCELLED_BY_USER: 1 (Cancelled by user)"))
        assertTrue(report.contains("| CANCELLED | CANCELLED_BY_USER |"))
        assertTrue(report.contains("Offline fallback rate (non-silent): 0.0% (0/1)"))
    }

    @Test
    fun `speculative backup export aborts cleanly when cancelled before encoding`() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val backup = com.princeniithompson.rapcha.audio.SessionAudioBackup(context)
        backup.startNewSession()
        // Append 250ms of speech PCM
        repeat(5) {
            backup.append(InterimPreviewMonitor.speechPcm(sample = 4000, sampleCount = 800))
        }
        assertTrue(backup.hasSpeech)
        val cancelledResult = backup.exportForFallback(isCancelled = { true })
        assertEquals(null, cancelledResult)
        backup.cleanup()
    }

    @Test
    fun `batch backup applies SpeechGain before export and preserves raw vs boosted RMS`() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val backup = com.princeniithompson.rapcha.audio.SessionAudioBackup(context)
        backup.startNewSession()

        // Simulate realistic quiet A15 speech (noise floor ~60, syllables ~550 with peaks ~1200)
        val noiseChunk = InterimPreviewMonitor.speechPcm(sample = 60, sampleCount = 800)
        val quietSyllable = InterimPreviewMonitor.speechPcm(sample = 550, sampleCount = 800)
        val peakSyllable = InterimPreviewMonitor.speechPcm(sample = 1200, sampleCount = 800)
        val rawBefore = quietSyllable.copyOf()

        backup.append(noiseChunk)
        repeat(3) {
            backup.append(noiseChunk)
            backup.append(quietSyllable)
            backup.append(peakSyllable)
        }
        // Raw caller buffer must stay untouched for Glow meter / raw diagnostics
        assertTrue("Caller PCM buffer must not be mutated", quietSyllable.contentEquals(rawBefore))
        assertTrue("Dynamic quiet A15 speech must register as hasSpeech", backup.hasSpeech)

        val rawMean = backup.rmsMean
        val boostedMean = backup.boostedRmsMean
        assertTrue("Raw RMS should stay in quiet A15 range (~450-750), got $rawMean", rawMean in 450.0..750.0)
        assertTrue(
            "Boosted RMS should lift strongly toward TARGET_RMS=2500 (got raw=$rawMean boosted=$boostedMean)",
            boostedMean > rawMean * 2.0
        )

        val exported = backup.exportForFallback()
        assertTrue("Expected exported audio payload", exported != null && exported.bytes.isNotEmpty())
        // In Robolectric, MediaCodec falls back to WAV so we can verify boosted PCM directly in the payload
        if (exported != null && exported.mimeType == "audio/wav" && exported.bytes.size > 44) {
            val payloadPcm = exported.bytes.copyOfRange(44, exported.bytes.size)
            val exportedRms = InterimPreviewMonitor.pcm16leRms(payloadPcm)
            assertTrue(
                "Exported fallback WAV PCM must carry SpeechGain boost (got $exportedRms vs raw $rawMean)",
                exportedRms > rawMean * 2.0
            )
        }
        backup.cleanup()
    }

    @Test
    fun `low-RAM 90Hz Glow stays 90 when smooth and steps down to 60-capped when over 10 percent frames are late`() {
        val controller = com.princeniithompson.rapcha.ui.components.overlay.AdaptiveGlowFrameRateController()
        val vsync90Nanos = 11_111_111L

        // Case 1: Smooth 90Hz on low-RAM phone (<10% late) -> stays at native 90
        controller.reset(nativeRefreshHzFloat = 90f, lowPower = true)
        repeat(200) {
            assertTrue(controller.onVsyncTick(vsync90Nanos))
        }
        assertTrue(controller.measurementComplete)
        assertFalse("Smooth 90Hz should stay uncapped", controller.isCappedTo60)
        assertEquals("90", controller.fpsDiagnosticLabel)

        // Case 2: Janky 90Hz on low-RAM phone (~20% missed vsyncs at 22.2ms) -> steps down to 60-capped
        controller.reset(nativeRefreshHzFloat = 90f, lowPower = true)
        for (i in 0 until 190) {
            val dt = if (i % 5 == 0) vsync90Nanos * 2 else vsync90Nanos // 20% late frames
            controller.onVsyncTick(dt)
        }
        assertTrue(controller.measurementComplete)
        assertTrue("More than 10% late frames must step down to 60fps cap", controller.isCappedTo60)
        assertEquals("60-capped", controller.fpsDiagnosticLabel)

        // Verify phase-locked 60fps pacing over 90 vsyncs (1 second at 90Hz) -> draws 60 frames (never 30 or 45!)
        var drawnInOneSec = 0
        repeat(90) {
            if (controller.onVsyncTick(vsync90Nanos)) drawnInOneSec++
        }
        assertEquals("60-capped on 90Hz panel must draw 60 frames/sec", 60, drawnInOneSec)

        // Verify 1Hz glow diagnostics report prints fps=60-capped
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository.clearAll(context)
        com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository.recordGlowHeartbeat(
            context = context,
            entry = GlowHeartbeatLogEntry(
                timestampMs = 1_700_000_000_000L,
                state = "SPEAKING",
                level = 0.4f,
                noiseFloorDb = -52f,
                energy = 0.3f,
                frameCount = 180L,
                minH5s = 0.1f,
                maxH5s = 0.6f,
                frozen = false,
                levelDb = -28f,
                timeSinceStartSec = 3.0f,
                firstReactionLatencyMs = 120L,
                fpsMode = controller.fpsDiagnosticLabel
            )
        )
        val report = com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository.buildReportText(context)
        assertTrue("Expected fps=60-capped in report", report.contains("| fps=60-capped |"))
    }

    @Test
    fun `hidden VOICE_RECOGNITION debug toggle defaults to MIC and logs src plus raw and boosted RMS`() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        com.princeniithompson.rapcha.audio.AudioSourcePreference.setForceVoiceRecognitionEnabled(context, false)
        assertFalse(com.princeniithompson.rapcha.audio.AudioSourcePreference.isForceVoiceRecognitionEnabled(context))

        val recorder = com.princeniithompson.rapcha.audio.AudioRecorder(
            onChunkReady = {},
            onAmplitudeChanged = {},
            onError = {}
        )
        val defaultPlan = recorder.buildSourcePlan(forceVoiceRecognition = false)
        assertEquals("MIC", defaultPlan.first().second)
        assertEquals("VOICE_RECOGNITION", defaultPlan.last().second)

        com.princeniithompson.rapcha.audio.AudioSourcePreference.setForceVoiceRecognitionEnabled(context, true)
        assertTrue(com.princeniithompson.rapcha.audio.AudioSourcePreference.isForceVoiceRecognitionEnabled(context))
        val forcedPlan = recorder.buildSourcePlan(forceVoiceRecognition = true)
        assertEquals("VOICE_RECOGNITION", forcedPlan.first().second)
        assertEquals("MIC", forcedPlan.last().second)

        com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository.clearAll(context)
        com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository.recordSession(
            context,
            com.princeniithompson.rapcha.diagnostics.DictationTelemetryEvent(
                timestampMs = 1_700_000_000_000L,
                outcome = com.princeniithompson.rapcha.diagnostics.DictationSessionOutcome.BATCH_FALLBACK,
                reason = com.princeniithompson.rapcha.diagnostics.DictationFallbackReason.LIVE_TIMEOUT_WITH_PREVIEW,
                audioSec = 8,
                smartMode = true,
                tailMs = 120L,
                liveMs = 14_000L,
                liveTimeoutBudgetMs = 11_500L,
                encodeMs = 0L,
                batchMs = 2_400L,
                totalMs = 16_520L,
                hadPreview = true,
                socketState = "open",
                wsReconnects = 0,
                rmsMean = 580,
                rmsMax = 1230,
                batchMime = "audio/mp4",
                batchBytes = 16_000,
                batchHttpCode = 200,
                batchAttempts = 1,
                networkType = "CELLULAR",
                boostedRmsMean = 2420,
                boostedRmsMax = 5100,
                audioSource = "VR"
            )
        )
        val report = com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository.buildReportText(context)
        assertTrue("Expected src=VR in event line", report.contains("src=VR"))
        assertTrue("Expected raw and boosted RMS in event line", report.contains("rms=580/1230 boost_rms=2420/5100"))
        assertTrue("Expected forced audio preference header", report.contains("VOICE_RECOGNITION (forced)"))

        // Reset back to default MIC
        com.princeniithompson.rapcha.audio.AudioSourcePreference.setForceVoiceRecognitionEnabled(context, false)
    }
}
