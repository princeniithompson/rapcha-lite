package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.BuildConfig
import com.princeniithompson.rapcha.audio.SessionAudioBackup
import com.princeniithompson.rapcha.diagnostics.DictationFallbackReason
import com.princeniithompson.rapcha.diagnostics.DictationSessionOutcome
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryEvent
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository
import com.princeniithompson.rapcha.websocket.GeminiLiveWebSocketClient
import com.princeniithompson.rapcha.websocket.InterimPreviewMonitor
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OfflineRecoveryV30Test {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DictationTelemetryRepository.clearAll(context)
        DictationTelemetryRepository.flushPendingWritesForTest()
    }

    @After
    fun tearDown() {
        DictationTelemetryRepository.clearAll(context)
        DictationTelemetryRepository.flushPendingWritesForTest()
    }

    private fun taggedChunk(seq: Int, sizeBytes: Int = 1600): ByteArray {
        return ByteArray(sizeBytes).also { buf ->
            ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN).putInt(0, seq)
        }
    }

    private fun readSeq(chunk: ByteArray): Int =
        ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN).getInt(0)

    @Test
    fun `version is at least lean-30 code 30`() {
        assertTrue(BuildConfig.VERSION_CODE >= 30)
        assertTrue(BuildConfig.VERSION_NAME.startsWith("lean-"))
    }

    @Test
    fun `60s disk-spilled queue preserves order, bounds RAM, tracks overflow, and cleans spool files`() = runBlocking {
        val spoolDir = File(context.cacheDir, "test_spool_${System.nanoTime()}").apply { mkdirs() }
        try {
            val sender = OrderedAudioSender(
                capacity = FloatingDictationSessionManager.MAX_AUDIO_QUEUE_CHUNKS, // 1200 = 60s
                spoolDir = spoolDir,
                ramBudgetBytes = 16_000L // force spilling after 10 chunks
            )
            // Push 1300 chunks (65s) while offline -> 100 chunks (5.0s) overflow, newest 1200 kept
            for (i in 1..1300) {
                sender.submit(taggedChunk(i), null)
            }
            assertEquals(1200, sender.queued)
            assertTrue(sender.queueOverflowed)
            assertEquals(100, sender.dropped)
            assertEquals(100L * 1600L, sender.queueOverflowBytes)
            val spoolFilesBeforeFlush = spoolDir.listFiles()?.size ?: 0
            assertTrue("Expected disk spool files to be created past RAM budget", spoolFilesBeforeFlush > 0)

            val received = ArrayList<Int>(1200)
            val sink = object : OrderedAudioSender.Sink {
                override val ready: Boolean = true
                override fun send(chunk: ByteArray): Boolean {
                    received.add(readSeq(chunk))
                    return true
                }
            }
            var virtualTime = 1_000L
            var totalDelayMs = 0L
            val catchUpMs = sender.flushPaced(
                sink = sink,
                delayFn = { ms ->
                    totalDelayMs += ms
                    virtualTime += ms
                },
                nowMs = { virtualTime }
            )

            assertEquals(1200, received.size)
            assertEquals(101, received.first())
            assertEquals(1300, received.last())
            for (idx in received.indices) {
                assertEquals(101 + idx, received[idx])
            }
            // 1200 chunks = 60,000 ms audio; at 2 chunks per 20ms step = 599 steps * 20ms = 11,980 ms (~5x real time)
            assertEquals(11_980L, totalDelayMs)
            assertEquals(11_980L, catchUpMs)
            assertEquals(11_980L, sender.catchUpSendMs)
            assertEquals(0, sender.queued)
            assertEquals(0, spoolDir.listFiles()?.size ?: 0)
        } finally {
            spoolDir.deleteRecursively()
        }
    }

    @Test
    fun `sudden drop replays last 2_5s ahead of offline queued audio in exact capture order`() = runBlocking {
        val sender = OrderedAudioSender(
            capacity = 1200,
            replayWindowChunks = OrderedAudioSender.DEFAULT_REPLAY_WINDOW_CHUNKS // 50 chunks = 2.5s
        )
        val delivered = ArrayList<Int>()
        val sink = object : OrderedAudioSender.Sink {
            override var ready: Boolean = true
            override fun send(chunk: ByteArray): Boolean {
                delivered.add(readSeq(chunk))
                return true
            }
        }

        // Send 80 chunks cleanly online (4.0s). Recent-sent ring holds chunks 31..80 (50 chunks = 2.5s).
        for (i in 1..80) {
            sender.submit(taggedChunk(i), sink)
        }
        assertEquals(80, delivered.size)

        // Sudden socket drop!
        sink.ready = false
        val replayedCount = sender.prepareReplayAfterDrop()
        assertEquals(50, replayedCount)

        // 10 more chunks captured while offline (81..90)
        for (i in 81..90) {
            sender.submit(taggedChunk(i), sink)
        }
        assertEquals(60, sender.queued)

        // Reconnect and gently flush -> must receive 31..80 (2.5s replay) then 81..90 in exact order
        delivered.clear()
        sink.ready = true
        var now = 5_000L
        sender.flushPaced(sink = sink, delayFn = { now += it }, nowMs = { now })

        assertEquals((31..90).toList(), delivered)
        assertFalse(sender.queueOverflowed)
        assertTrue(sender.catchUpSendMs > 0L)
    }

    @Test
    fun `SMART 5s stall timer resets while Live is catching up after reconnect`() {
        val nowMs = AtomicLong(10_000L)
        val queueBytes = AtomicLong(0L)
        lateinit var capturedSocket: WebSocket
        lateinit var capturedListener: WebSocketListener
        val disconnectCallbacks = AtomicInteger(0)

        val client = GeminiLiveWebSocketClient(
            onSetupComplete = {},
            onInterimTranscription = {},
            onFinalizedTranscription = {},
            onStateChanged = {},
            onLog = { _, _, _, _ -> },
            onError = {},
            onUnexpectedDisconnect = { disconnectCallbacks.incrementAndGet() },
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
            """{"serverContent":{"interimInputTranscription":{"text":"before complete"}}}"""
        )
        shadowOf(Looper.getMainLooper()).idle()

        // Finalize while catch-up is active -> stall timer must reset at 5s instead of failing over
        client.setCatchUpInProgress(true)
        var finalReturned = ""
        CoroutineScope(Dispatchers.Main).launch {
            finalReturned = client.endActivityAndAwaitFinal(timeoutMs = 11_500L, hasLocalBackup = true)
        }
        shadowOf(Looper.getMainLooper()).idle()

        // Advance 5.0s while still catching up -> must NOT stall
        nowMs.addAndGet(5_000L)
        shadowOf(Looper.getMainLooper()).idleFor(5_000L, TimeUnit.MILLISECONDS)
        assertFalse("Must not stall while catch-up is in progress", client.endpointTimedOut)
        assertFalse(client.stalledNoNewTextAfterEnd)

        // Finish catch-up, then 2s later final SMART transcript arrives -> LIVE_OK
        client.setCatchUpInProgress(false)
        nowMs.addAndGet(2_000L)
        shadowOf(Looper.getMainLooper()).idleFor(2_000L, TimeUnit.MILLISECONDS)
        capturedListener.onMessage(
            capturedSocket,
            """{"serverContent":{"inputTranscription":{"text":"Final SMART sentence."}}}"""
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(client.endpointTimedOut)
        assertTrue(client.finalSettledFromServer)
        assertEquals("Final SMART sentence.", finalReturned)

        client.disconnect()
    }

    @Test
    fun `full audio backup stays on disk after sealWithoutDeleting until deleted or detached`() {
        val backup = SessionAudioBackup(context)
        backup.startNewSession()
        val speech = InterimPreviewMonitor.speechPcm(sample = 3500, sampleCount = 800)
        repeat(5) { backup.append(speech) }

        assertTrue(backup.hasBackupFileOnDisk())
        backup.sealWithoutDeleting()
        assertTrue("Sealed backup must remain on disk until text is confirmed saved", backup.hasBackupFileOnDisk())

        // If saving failed, detaching keeps the file safely even when a new session starts.
        val keptFile = backup.keepAndDetachFile()
        assertNotNull(keptFile)
        assertTrue(keptFile!!.exists())
        backup.startNewSession()
        assertTrue("Detached backup must survive starting a new session", keptFile.exists())

        // Clean up test file and active backup
        keptFile.delete()
        backup.cleanup()
        assertFalse(backup.hasBackupFileOnDisk())
    }

    @Test
    fun `diagnostics log includes queue overflow, catch-up send duration, and backup kept or deleted`() {
        val ts = 1_700_000_099_000L
        DictationTelemetryRepository.recordSession(
            context = context,
            event = DictationTelemetryEvent(
                timestampMs = ts,
                outcome = DictationSessionOutcome.LIVE_OK,
                reason = DictationFallbackReason.NONE_LIVE_OK,
                audioSec = 70,
                smartMode = true,
                tailMs = 120L,
                liveMs = 950L,
                liveTimeoutBudgetMs = 11_500L,
                encodeMs = 0L,
                batchMs = 0L,
                totalMs = 1070L,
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
                queueOverflowed = true,
                queueOverflowBytes = 320_000L, // 10.0s
                catchUpSendMs = 4_250L,
                fullBackupStatus = "kept"
            )
        )
        DictationTelemetryRepository.flushPendingWritesForTest()
        DictationTelemetryRepository.reloadFromPrefsForTest(context)
        val keptReport = DictationTelemetryRepository.buildReportText(context)
        assertTrue(
            "Expected queue_backup block with kept status:\n$keptReport",
            keptReport.contains("queue_backup[overflow=yes(10.0s) catchup=4250ms backup=kept]")
        )

        // Confirm text saved -> backup status updates to deleted and survives reload
        DictationTelemetryRepository.updateSessionBackupStatus(context, ts, "deleted")
        DictationTelemetryRepository.flushPendingWritesForTest()
        DictationTelemetryRepository.reloadFromPrefsForTest(context)
        val deletedReport = DictationTelemetryRepository.buildReportText(context)
        assertTrue(
            "Expected queue_backup block updated to deleted:\n$deletedReport",
            deletedReport.contains("queue_backup[overflow=yes(10.0s) catchup=4250ms backup=deleted]")
        )
        assertTrue(
            "Expected summary queue & backup line:\n$deletedReport",
            deletedReport.contains("Queue & backup in recent talks: overflow_talks=1 overflow=10.0s(312.5KB) catchup_max=4250ms backup_kept=0 backup_deleted=1")
        )
    }
}
