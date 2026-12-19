package com.princeniithompson.rapcha.service.floating

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.BuildConfig
import com.princeniithompson.rapcha.audio.SessionAudioBackup
import com.princeniithompson.rapcha.data.ApiUsageRepository
import com.princeniithompson.rapcha.data.ApiUsageSnapshot
import com.princeniithompson.rapcha.diagnostics.DeviceDiagnosticsCollector
import com.princeniithompson.rapcha.diagnostics.DictationFallbackReason
import com.princeniithompson.rapcha.diagnostics.DictationSessionOutcome
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryEvent
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository
import com.princeniithompson.rapcha.diagnostics.SessionNetworkTracker
import com.princeniithompson.rapcha.websocket.TranscriptSeam
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HybridReconnectV31Test {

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

    private fun pcmChunkWithMarker(marker: Short, sizeBytes: Int = 1_600): ByteArray {
        val buf = ByteArray(sizeBytes)
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 0
        while (pos + 2 <= sizeBytes) {
            bb.putShort(pos, marker)
            pos += 2
        }
        return buf
    }

    @Test
    fun `version is bumped to at least lean-33 code 33`() {
        assertTrue(BuildConfig.VERSION_CODE >= 33)
        assertTrue(BuildConfig.VERSION_NAME.startsWith("lean-"))
    }

    @Test
    fun `option a rolls back full unconfirmed span from disk backup and normal drop rolls back 3s`() = runBlocking {
        val backup = SessionAudioBackup(context)
        backup.startNewSession()
        try {
            val sender = OrderedAudioSender(capacity = FloatingDictationSessionManager.MAX_AUDIO_QUEUE_CHUNKS)
            val sentPreBoostedFlags = ArrayList<Boolean>()
            val sentCount = AtomicInteger(0)

            val sink = object : OrderedAudioSender.Sink {
                override var ready: Boolean = true
                override fun send(chunk: ByteArray): Boolean = send(chunk, false)
                override fun send(chunk: ByteArray, preBoosted: Boolean): Boolean {
                    sentPreBoostedFlags.add(preBoosted)
                    sentCount.incrementAndGet()
                    return true
                }
            }

            // 1. Send 100 chunks (5.0s = 160,000 bytes) cleanly and receive text confirming all 100 chunks.
            for (i in 1..100) {
                val offset = backup.bytesWritten
                val chunk = pcmChunkWithMarker((1000 + i).toShort())
                backup.append(chunk)
                sender.submit(chunk, sink, audioByteOffset = offset)
            }
            sender.onTextConfirmed()
            assertEquals(160_000L, sender.confirmedAudioOffset)
            assertFalse(sender.hasUnconfirmedAudio)

            // 2. Normal drop after text was received -> rolls back lastConfirmed - 3.0s (96,000 bytes = 60 chunks).
            sink.ready = false
            val normalRollback = sender.prepareRollbackAfterDrop(
                socketReceivedText = true,
                readFromDisk = { start, end -> backup.readPcmSlice(start, end) }
            )
            assertEquals(60, normalRollback.replayedChunks)
            assertEquals(96_000L, normalRollback.replayedBytes)
            assertEquals(3.0, normalRollback.replayedSec, 0.05)
            assertFalse(normalRollback.hadUnconfirmedAudio)

            // 3. Reconnect opens, drains the 60 replayed chunks + 20 new chunks (1.0s),
            //    but NEVER receives text before breaking again!
            sentPreBoostedFlags.clear()
            sink.ready = true
            var now = 1_000L
            sender.flushPaced(sink = sink, delayFn = { now += it }, nowMs = { now })
            assertTrue("Replayed disk chunks must be marked preBoosted=true", sentPreBoostedFlags.all { it })
            assertEquals(60, sentPreBoostedFlags.size)

            for (i in 101..120) {
                val offset = backup.bytesWritten
                val chunk = pcmChunkWithMarker((1000 + i).toShort())
                backup.append(chunk)
                sender.submit(chunk, sink, audioByteOffset = offset)
            }
            // Still no text confirmed after reconnect -> confirmedAudioOffset must remain at 160,000L!
            assertEquals(160_000L, sender.confirmedAudioOffset)
            assertTrue(sender.hasUnconfirmedAudio)

            // 4. Flaky socket breaks BEFORE returning text -> must roll back to the earlier replay floor
            //    (64,000L) all the way through the 20 new chunks (192,000L) = 128,000 bytes (80 chunks = 4.0s).
            sink.ready = false
            val flakyRollback = sender.prepareRollbackAfterDrop(
                socketReceivedText = false,
                readFromDisk = { start, end -> backup.readPcmSlice(start, end) }
            )
            assertTrue(flakyRollback.hadUnconfirmedAudio)
            assertEquals(80, flakyRollback.replayedChunks)
            assertEquals(128_000L, flakyRollback.replayedBytes)
            assertEquals(4.0, flakyRollback.replayedSec, 0.05)

            // 5. Once text finally arrives on the next socket, confirmedAudioOffset advances.
            sink.ready = true
            sender.flushPaced(sink = sink, delayFn = { now += it }, nowMs = { now })
            sender.onTextConfirmed()
            assertEquals(192_000L, sender.confirmedAudioOffset)
            assertFalse(sender.hasUnconfirmedAudio)
        } finally {
            backup.cleanup()
        }
    }

    @Test
    fun `transcript seam removes 1-word duplicate and small rewording differences after replay`() {
        // 1-word duplicate right after reconnect ("Xiaomi" + "Xiaomi phone is fast")
        val singleWord = TranscriptSeam.appendDeduplicatedDetailed(
            existing = "I tested the Xiaomi",
            next = "Xiaomi phone is fast",
            allowSingleWordOverlap = true,
            allowFuzzySeam = true
        )
        assertEquals("I tested the Xiaomi phone is fast", singleWord.text)
        assertEquals(1, singleWord.wordsRemoved)

        // Contraction / small rewording difference across replay seam
        val contraction = TranscriptSeam.appendDeduplicatedDetailed(
            existing = "We checked the connection and it is working",
            next = "it's working very smoothly now",
            allowSingleWordOverlap = true,
            allowFuzzySeam = true
        )
        assertEquals("We checked the connection and it is working very smoothly now", contraction.text)
        assertEquals(2, contraction.wordsRemoved)

        // Minor 1-word substitution/skip in a 5-word replay seam ("grocery store to buy some bread" vs "grocery shop to buy bread")
        val fuzzyPhrase = TranscriptSeam.appendDeduplicatedDetailed(
            existing = "We went to the grocery store to buy some bread",
            next = "to the grocery shop to buy bread and two cartons of milk",
            allowSingleWordOverlap = true,
            allowFuzzySeam = true
        )
        assertEquals("We went to the grocery store to buy some bread and two cartons of milk", fuzzyPhrase.text)
        assertEquals(7, fuzzyPhrase.wordsRemoved)
    }

    @Test
    fun `option b gap detection triggers only on unconfirmed reconn_fail, overflow, or no_overlap and keeps 22 of 25 guard`() {
        // Clean talk or frozen pieces with successful overlap (dedup >= 1) -> NOT a gap
        assertFalse(
            FloatingDictationSessionManager.hasPossibleTranscriptGap(
                hadUnconfirmedFailedReconnect = false,
                queueOverflowed = false,
                hadReplayNoOverlap = false
            )
        )
        assertEquals(
            "none",
            FloatingDictationSessionManager.determinePossibleGapTrigger(
                hadUnconfirmedFailedReconnect = false,
                queueOverflowed = false,
                hadReplayNoOverlap = false
            )
        )

        // Trigger 1: failed reconnect whose audio was never confirmed by text -> reconn_fail
        assertTrue(
            FloatingDictationSessionManager.hasPossibleTranscriptGap(
                hadUnconfirmedFailedReconnect = true,
                queueOverflowed = false,
                hadReplayNoOverlap = false
            )
        )
        assertEquals(
            "reconn_fail",
            FloatingDictationSessionManager.determinePossibleGapTrigger(
                hadUnconfirmedFailedReconnect = true,
                queueOverflowed = false,
                hadReplayNoOverlap = false
            )
        )

        // Trigger 2: queue overflowed -> overflow
        assertTrue(
            FloatingDictationSessionManager.hasPossibleTranscriptGap(
                hadUnconfirmedFailedReconnect = false,
                queueOverflowed = true,
                hadReplayNoOverlap = false
            )
        )
        assertEquals(
            "overflow",
            FloatingDictationSessionManager.determinePossibleGapTrigger(
                hadUnconfirmedFailedReconnect = false,
                queueOverflowed = true,
                hadReplayNoOverlap = false
            )
        )

        // Trigger 3: replay after successful reconnect found 0 overlap words -> no_overlap
        assertTrue(
            FloatingDictationSessionManager.hasPossibleTranscriptGap(
                hadUnconfirmedFailedReconnect = false,
                queueOverflowed = false,
                hadReplayNoOverlap = true
            )
        )
        assertEquals(
            "no_overlap",
            FloatingDictationSessionManager.determinePossibleGapTrigger(
                hadUnconfirmedFailedReconnect = false,
                queueOverflowed = false,
                hadReplayNoOverlap = true
            )
        )

        // Free tier quota guard: allowed at 21/25, protected at 22/25 and 25/25
        assertFalse(
            FloatingDictationSessionManager.shouldProtectOfflineQuotaForRecheck(
                ApiUsageSnapshot(offlineUsed = 21, offlineLimit = 25)
            )
        )
        assertTrue(
            FloatingDictationSessionManager.shouldProtectOfflineQuotaForRecheck(
                ApiUsageSnapshot(offlineUsed = 22, offlineLimit = 25)
            )
        )
        assertTrue(
            FloatingDictationSessionManager.shouldProtectOfflineQuotaForRecheck(
                ApiUsageSnapshot(offlineUsed = 25, offlineLimit = 25)
            )
        )
        // Rate-limited free tier protects quota
        assertTrue(
            FloatingDictationSessionManager.shouldProtectOfflineQuotaForRecheck(
                ApiUsageSnapshot(offlineUsed = 10, offlineLimit = 25, offlineRateLimited = true)
            )
        )
        // Paid overflow or unlimited tier is not capped by the 22/25 free guard
        assertFalse(
            FloatingDictationSessionManager.shouldProtectOfflineQuotaForRecheck(
                ApiUsageSnapshot(offlineUsed = 24, offlineLimit = 25, offlinePaidOverflow = true)
            )
        )
        assertFalse(
            FloatingDictationSessionManager.shouldProtectOfflineQuotaForRecheck(
                ApiUsageSnapshot(offlineUsed = 40, offlineLimit = ApiUsageRepository.UNLIMITED_LIMIT)
            )
        )
    }

    @Test
    fun `offline queue 80 percent vibration fires once per offline stretch and re-arms after draining`() = runBlocking {
        val alerts = AtomicInteger(0)
        val sender = OrderedAudioSender(
            capacity = 100, // 80% = 80 chunks, re-arm <= 50 chunks
            onOfflineQueueNearFull = { alerts.incrementAndGet() }
        )

        // Queue 79 chunks offline -> still below 80%, zero alerts
        for (i in 1..79) {
            sender.submit(pcmChunkWithMarker(500, 160), sink = null)
        }
        assertEquals(0, alerts.get())

        // 80th chunk hits 80% -> fires ONCE
        sender.submit(pcmChunkWithMarker(500, 160), sink = null)
        assertEquals(1, alerts.get())

        // 81..105 chunks -> must NOT fire again during the same offline stretch
        for (i in 81..105) {
            sender.submit(pcmChunkWithMarker(500, 160), sink = null)
        }
        assertEquals(1, alerts.get())

        // Drain queue cleanly online -> re-arms the alert for a separate later outage
        val sink = object : OrderedAudioSender.Sink {
            override var ready: Boolean = true
            override fun send(chunk: ByteArray): Boolean = true
        }
        var now = 2_000L
        sender.flushPaced(sink = sink, delayFn = { now += it }, nowMs = { now })
        assertEquals(0, sender.queued)

        // Second offline stretch reaching 80% -> fires once more (total = 2)
        for (i in 1..85) {
            sender.submit(pcmChunkWithMarker(500, 160), sink = null)
        }
        assertEquals(2, alerts.get())
    }

    @Test
    fun `diagnostics log stores up to 120 net events, reconnect details, and recheck summary without text`() {
        var wallMs = 1_700_000_000_000L
        var elapsedMs = 1_000L
        val tracker = SessionNetworkTracker(
            context = context,
            wallClockMs = { wallMs },
            elapsedClockMs = { elapsedMs },
            registerSystemListeners = false
        )
        tracker.start(
            initialSnapshot = DeviceDiagnosticsCollector.NetworkSnapshot(
                transport = "mobile",
                internetWorking = "yes",
                airplaneMode = "no"
            )
        )
        // Log 30 drops + 30 returns = 60 events plus a reconnect detail (all well within 120 cap)
        for (i in 1..30) {
            wallMs += 500L
            elapsedMs += 500L
            tracker.onNetworkLost()
            wallMs += 500L
            elapsedMs += 500L
            tracker.onNetworkStateObserved(hasInternet = true, validated = true, transport = "mobile", cellularGen = "5G")
        }
        tracker.onReconnectDetail(replaySec = 3.2, dedupWords = 0, frozen = true)
        tracker.updateLastReconnectDedup(2)

        val summary = tracker.finishAndSnapshot()
        assertEquals(120, SessionNetworkTracker.MAX_EVENTS_PER_SESSION)
        assertEquals(61, summary.events.size)
        assertEquals(0, summary.overflowCount)
        assertTrue(
            "Expected reconn_detail with updated dedup=2w in events: ${summary.events.last()}",
            summary.events.last().contains("reconn_detail(replay=3.2s,dedup=2w,frozen=yes)")
        )

        val ts = 1_700_000_555_000L
        DictationTelemetryRepository.recordSession(
            context = context,
            event = DictationTelemetryEvent(
                timestampMs = ts,
                outcome = DictationSessionOutcome.BATCH_FALLBACK,
                reason = DictationFallbackReason.OPTION_B_GAP_RECHECK,
                audioSec = 260,
                smartMode = false,
                tailMs = 120L,
                liveMs = 420L,
                liveTimeoutBudgetMs = 8_500L,
                encodeMs = 210L,
                batchMs = 2_800L,
                totalMs = 3_550L,
                hadPreview = true,
                socketState = "open",
                wsReconnects = 12,
                rmsMean = 1350,
                rmsMax = 4900,
                batchMime = "audio/mp4",
                batchBytes = 420_000,
                batchHttpCode = 200,
                batchAttempts = 1,
                networkType = "mobile",
                netReconnectOk = 12,
                netReconnectFail = 11,
                netEvents = summary.events,
                netEventsOverflow = summary.overflowCount,
                piecesJoined = 9,
                frozenPiecesCount = 2,
                possibleGap = true,
                optionBUsed = "yes",
                optionBTrigger = "no_overlap",
                optionBLiveWordCount = 142,
                optionBOfflineWordCount = 158,
                fullBackupStatus = "deleted"
            )
        )
        DictationTelemetryRepository.flushPendingWritesForTest()
        DictationTelemetryRepository.reloadFromPrefsForTest(context)
        val report = DictationTelemetryRepository.buildReportText(context)

        assertTrue(
            "Expected recheck block with trigger and word counts in report:\n$report",
            report.contains("recheck[pieces=9 frozen_pieces=2 reconn_fail=11 possible_gap=yes opt_b=yes trigger=no_overlap live_word_count=142 offline_word_count=158]")
        )
        assertTrue(
            "Expected reconn_detail event persisted in report:\n$report",
            report.contains("reconn_detail(replay=3.2s,dedup=2w,frozen=yes)")
        )
        assertTrue(
            "Expected OPTION_B_GAP_RECHECK reason in report:\n$report",
            report.contains("OPTION_B_GAP_RECHECK")
        )
    }

    @Test
    fun `failed reconnect whose audio is later re-sent and confirmed is not treated as unconfirmed gap`() = runBlocking {
        val backup = SessionAudioBackup(context)
        backup.startNewSession()
        try {
            val sender = OrderedAudioSender(capacity = FloatingDictationSessionManager.MAX_AUDIO_QUEUE_CHUNKS)
            val sink = object : OrderedAudioSender.Sink {
                override var ready: Boolean = true
                override fun send(chunk: ByteArray): Boolean = true
                override fun send(chunk: ByteArray, preBoosted: Boolean): Boolean = true
            }

            // 1. Send 80 chunks (4.0s = 128,000B) and confirm them.
            for (i in 1..80) {
                val off = backup.bytesWritten
                val c = pcmChunkWithMarker(1200)
                backup.append(c)
                sender.submit(c, sink, audioByteOffset = off)
            }
            sender.onTextConfirmed()
            assertEquals(128_000L, sender.confirmedAudioOffset)

            // 2. Socket drops, 20 more chunks queued while offline (160,000B total), and reconnect #1 FAILS.
            sink.ready = false
            sender.prepareRollbackAfterDrop(
                socketReceivedText = true,
                readFromDisk = { s, e -> backup.readPcmSlice(s, e) }
            )
            for (i in 81..100) {
                val off = backup.bytesWritten
                val c = pcmChunkWithMarker(1200)
                backup.append(c)
                sender.submit(c, sink, audioByteOffset = off)
            }
            val failedMark = maxOf(sender.sentAudioOffset, sender.submittedAudioOffset)
            assertEquals(160_000L, failedMark)
            // Before reconnect #2 confirms audio, failedMark is still unconfirmed.
            assertTrue(sender.confirmedAudioOffset < failedMark)

            // 3. Reconnect #2 succeeds, sends all rolled-back + queued audio, and Live returns text confirming it.
            sink.ready = true
            var now = 1_000L
            sender.flushPaced(sink = sink, delayFn = { now += it }, nowMs = { now })
            sender.onTextConfirmed()
            assertEquals(160_000L, sender.confirmedAudioOffset)
            assertFalse(
                "Audio from the failed reconnect was later confirmed by text -> must NOT trigger reconn_fail gap",
                sender.confirmedAudioOffset < failedMark
            )
        } finally {
            backup.cleanup()
        }
    }
}
