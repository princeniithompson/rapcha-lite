package com.princeniithompson.rapcha.service.floating

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.RandomAccessFile
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicLong

/**
 * Sends PCM audio chunks strictly in capture order.
 *
 * Low-end phone safe design:
 * - Normal online talking has zero queueing and zero extra disk I/O.
 * - Short drops (up to ~5s / 160 KB) stay in RAM for instant recovery.
 * - Longer drops (up to 60s / 1,200 chunks) spill to small rotating temp files in [spoolDir]
 *   so Java heap stays capped under ~200 KB and disk stays bounded under ~3 MB even on long talks.
 * - Keeps a rolling 2.5s recent-sent ring buffer so an unexpected socket drop can replay the last
 *   2-3 seconds of in-flight audio ahead of queued chunks in exact capture order.
 * - Drains queued catch-up audio gently at ~5x real time (within 4x-6x) so Gemini Live is not
 *   flooded on reconnect.
 */
class OrderedAudioSender(
    private val capacity: Int,
    private val spoolDir: File? = null,
    private val replayWindowChunks: Int = DEFAULT_REPLAY_WINDOW_CHUNKS,
    private val ramBudgetBytes: Long = DEFAULT_RAM_BUDGET_BYTES,
    private val onOfflineQueueNearFull: () -> Unit = {}
) {
    interface Sink {
        val ready: Boolean
        val outboundQueueBytes: Long get() = 0L
        fun send(chunk: ByteArray): Boolean
        fun send(chunk: ByteArray, preBoosted: Boolean): Boolean = send(chunk)
    }

    data class RollbackResult(
        val replayedChunks: Int,
        val replayedBytes: Long,
        val replayedSec: Double,
        val hadUnconfirmedAudio: Boolean
    )

    companion object {
        private const val TAG = "OrderedAudioSender"
        private const val SPOOL_FILE_PREFIX = "rapcha_live_q_"
        private const val SPOOL_ORPHAN_MAX_AGE_MS = 30L * 60L * 1000L
        /** Rotate disk spool segments every 1 MB (~32s of 16 kHz mono PCM). */
        private const val SEGMENT_MAX_BYTES = 1_048_576L
        /** Keep up to ~5s of queued audio in RAM before spilling to disk. */
        const val DEFAULT_RAM_BUDGET_BYTES = 160_000L
        /** 50 chunks * 50ms = 2.5 seconds of recent audio replayed after an unexpected drop (in-memory fallback). */
        const val DEFAULT_REPLAY_WINDOW_CHUNKS = 50
        /** Normal drop rolls back to last confirmed text minus ~3 seconds (96,000 bytes at 16 kHz mono 16-bit PCM). */
        const val NORMAL_DROP_REPLAY_BYTES = 3L * 32_000L
        /** Trigger one quiet vibration alert once offline queue reaches 80% full (~48s of 60s). */
        const val NEAR_FULL_THRESHOLD_RATIO = 0.80
        /** Re-arm the 80% alert once queue drains below 50% so a separate later outage can alert once. */
        const val NEAR_FULL_RESET_RATIO = 0.50
        /** 2 chunks (100ms audio) every 20ms wall time = 5.0x real-time catch-up pace. */
        const val CATCH_UP_BATCH_CHUNKS = 2
        const val CATCH_UP_STEP_DELAY_MS = 20L
        /** Yield briefly if OkHttp's outbound queue exceeds 256 KB on a slow link. */
        const val OUTBOUND_BACKPRESSURE_BYTES = 262_144L
        /** Tiny queues (<= 300ms) drain inline without pacing overhead. */
        const val INLINE_DRAIN_MAX_CHUNKS = 6
        private val segmentSeq = AtomicLong(0L)
    }

    private class SpoolSegment(
        val file: File,
        var raf: RandomAccessFile?,
        var liveCount: Int = 0,
        var writePos: Long = 0L
    )

    private sealed class QueuedChunk {
        abstract val sizeBytes: Int
        abstract val audioStartOffset: Long
        abstract val preBoosted: Boolean
        class InMemory(
            val data: ByteArray,
            override val audioStartOffset: Long = -1L,
            override val preBoosted: Boolean = false
        ) : QueuedChunk() {
            override val sizeBytes: Int get() = data.size
        }
        class OnDisk(
            val segment: SpoolSegment,
            val offset: Long,
            override val sizeBytes: Int,
            override val audioStartOffset: Long = -1L,
            override val preBoosted: Boolean = false
        ) : QueuedChunk()
    }

    private val lock = Any()
    private val flushMutex = Mutex()
    private val queue = ArrayDeque<QueuedChunk>()
    private val recentSentRing = ArrayDeque<ByteArray>()
    private val openSegments = ArrayList<SpoolSegment>(4)
    private var activeWriteSegment: SpoolSegment? = null
    private var queuedRamBytes: Long = 0L
    private var queuedTotalBytes: Long = 0L

    private var totalSubmittedBytes: Long = 0L
    private var lastSentEndOffset: Long = 0L
    private var lastConfirmedAudioOffset: Long = 0L
    private var pendingReplayFloorOffset: Long = Long.MAX_VALUE
    private var nearFullAlertFiredForStretch: Boolean = false

    @Volatile private var pacedFlushActive: Boolean = false

    @Volatile var chunksSent: Int = 0
        private set
    @Volatile var bytesSent: Long = 0L
        private set
    @Volatile var lateChunksSent: Int = 0
        private set
    @Volatile var lateBytesSent: Long = 0L
        private set
    @Volatile var dropped: Int = 0
        private set
    @Volatile var droppedBytes: Long = 0L
        private set
    @Volatile var catchUpSendMs: Long = 0L
        private set
    @Volatile var replayChunksPrepared: Int = 0
        private set
    @Volatile var totalReplayedBytes: Long = 0L
        private set

    val queueOverflowed: Boolean get() = dropped > 0
    val queueOverflowBytes: Long get() = droppedBytes

    val queued: Int get() = synchronized(lock) { queue.size }

    val queuedBytes: Long get() = synchronized(lock) { queuedTotalBytes }

    val confirmedAudioOffset: Long get() = synchronized(lock) { lastConfirmedAudioOffset }

    val sentAudioOffset: Long get() = synchronized(lock) { lastSentEndOffset }

    val submittedAudioOffset: Long get() = synchronized(lock) { totalSubmittedBytes }

    val hasUnconfirmedAudio: Boolean
        get() = synchronized(lock) {
            lastSentEndOffset > lastConfirmedAudioOffset ||
                queue.isNotEmpty() ||
                pendingReplayFloorOffset != Long.MAX_VALUE
        }

    fun reset() {
        synchronized(lock) {
            queue.clear()
            recentSentRing.clear()
            queuedRamBytes = 0L
            queuedTotalBytes = 0L
            totalSubmittedBytes = 0L
            lastSentEndOffset = 0L
            lastConfirmedAudioOffset = 0L
            pendingReplayFloorOffset = Long.MAX_VALUE
            nearFullAlertFiredForStretch = false
            closeAndDeleteAllSegmentsLocked()
            sweepOrphanedSpoolFilesLocked()
            chunksSent = 0
            bytesSent = 0L
            lateChunksSent = 0
            lateBytesSent = 0L
            dropped = 0
            droppedBytes = 0L
            catchUpSendMs = 0L
            replayChunksPrepared = 0
            totalReplayedBytes = 0L
        }
    }

    /**
     * Marks audio up to the latest transmitted position as confirmed by Live text.
     * After a reconnect, audio sent over the new socket is NOT counted as confirmed until
     * this method is called when Live actually returns text.
     */
    fun onTextConfirmed() {
        synchronized(lock) {
            val confirmedPoint = lastSentEndOffset.coerceIn(0L, totalSubmittedBytes)
            if (confirmedPoint > lastConfirmedAudioOffset) {
                lastConfirmedAudioOffset = confirmedPoint
            }
            pendingReplayFloorOffset = Long.MAX_VALUE
        }
    }

    /**
     * Prepends the last 2-3 seconds of recently sent chunks ahead of any queued offline audio
     * after an unexpected socket disconnect so words lost in the dead TCP buffer are resent
     * in strict capture order when the socket reconnects.
     */
    fun prepareReplayAfterDrop(): Int = synchronized(lock) {
        if (recentSentRing.isEmpty() || capacity <= 0) return@synchronized 0
        val replayList = ArrayList<ByteArray>(recentSentRing.size)
        while (recentSentRing.isNotEmpty()) {
            replayList.add(recentSentRing.removeFirst())
        }
        var replayedBytes = 0L
        for (i in replayList.size - 1 downTo 0) {
            val bytes = replayList[i]
            val entry = QueuedChunk.InMemory(bytes)
            queue.addFirst(entry)
            queuedRamBytes += bytes.size.toLong()
            queuedTotalBytes += bytes.size.toLong()
            replayedBytes += bytes.size.toLong()
        }
        // Keep queue bounded to capacity (evict oldest if somehow already near cap).
        while (queue.size > capacity) {
            evictOldestLocked()
        }
        replayChunksPrepared += replayList.size
        totalReplayedBytes += replayedBytes
        replayList.size
    }

    /**
     * Option (a) rollback after an unexpected socket drop:
     * - If the socket broke BEFORE returning text (`!socketReceivedText`), rolls back to the
     *   audio position of the last confirmed text (or an earlier unconfirmed rollback floor)
     *   by reading directly from the complete on-disk recording via [readFromDisk].
     * - On a normal drop (`socketReceivedText == true`), rolls back to the last confirmed text
     *   position minus ~3 seconds (`NORMAL_DROP_REPLAY_BYTES`) so no words are lost in Live's
     *   1.5-3s transcription lag.
     */
    fun prepareRollbackAfterDrop(
        socketReceivedText: Boolean,
        readFromDisk: ((startByte: Long, endByte: Long) -> List<ByteArray>)? = null
    ): RollbackResult {
        if (capacity <= 0) {
            return RollbackResult(0, 0L, 0.0, hadUnconfirmedAudio = false)
        }
        if (readFromDisk == null) {
            val count = prepareReplayAfterDrop()
            val bytes = count.toLong() * 1_600L
            return RollbackResult(
                replayedChunks = count,
                replayedBytes = bytes,
                replayedSec = bytes / 32_000.0,
                hadUnconfirmedAudio = !socketReceivedText && count > 0
            )
        }

        val rollbackStart: Long
        val rollbackEnd: Long
        val hadUnconfirmed: Boolean
        synchronized(lock) {
            val queueHeadOffset = queue.peekFirst()?.audioStartOffset?.takeIf { it >= 0L }
                ?: totalSubmittedBytes
            rollbackEnd = queueHeadOffset.coerceIn(0L, totalSubmittedBytes)
            rollbackStart = if (!socketReceivedText) {
                minOf(lastConfirmedAudioOffset, pendingReplayFloorOffset)
                    .coerceIn(0L, rollbackEnd)
            } else {
                (lastConfirmedAudioOffset - NORMAL_DROP_REPLAY_BYTES)
                    .coerceAtLeast(0L)
                    .coerceAtMost(rollbackEnd)
            }
            pendingReplayFloorOffset = rollbackStart
            lastSentEndOffset = rollbackStart
            hadUnconfirmed = !socketReceivedText && (rollbackEnd > rollbackStart)
            recentSentRing.clear()
        }

        if (rollbackEnd <= rollbackStart) {
            return RollbackResult(0, 0L, 0.0, hadUnconfirmedAudio = hadUnconfirmed)
        }

        val diskChunks = runCatching { readFromDisk(rollbackStart, rollbackEnd) }.getOrDefault(emptyList())
        if (diskChunks.isEmpty()) {
            return RollbackResult(0, 0L, 0.0, hadUnconfirmedAudio = hadUnconfirmed)
        }

        return synchronized(lock) {
            var cursor = rollbackStart
            val offsets = LongArray(diskChunks.size)
            for (i in diskChunks.indices) {
                offsets[i] = cursor
                cursor += diskChunks[i].size.toLong()
            }
            var replayedBytes = 0L
            for (i in diskChunks.size - 1 downTo 0) {
                val bytes = diskChunks[i]
                val entry = createEntryLocked(
                    chunk = bytes,
                    audioStartOffset = offsets[i],
                    preBoosted = true
                )
                queue.addFirst(entry)
                queuedTotalBytes += entry.sizeBytes.toLong()
                if (entry is QueuedChunk.InMemory) {
                    queuedRamBytes += entry.sizeBytes.toLong()
                }
                replayedBytes += bytes.size.toLong()
            }
            while (queue.size > capacity) {
                evictOldestLocked()
            }
            replayChunksPrepared += diskChunks.size
            totalReplayedBytes += replayedBytes
            RollbackResult(
                replayedChunks = diskChunks.size,
                replayedBytes = replayedBytes,
                replayedSec = replayedBytes / 32_000.0,
                hadUnconfirmedAudio = hadUnconfirmed
            )
        }
    }

    fun submit(chunk: ByteArray, sink: Sink?, audioByteOffset: Long = -1L) {
        var shouldNotifyNearFull = false
        synchronized(lock) {
            val startOffset = if (audioByteOffset >= 0L) audioByteOffset else totalSubmittedBytes
            val endOffset = startOffset + chunk.size.toLong()
            if (endOffset > totalSubmittedBytes) {
                totalSubmittedBytes = endOffset
            }

            val canDrainInline = sink != null &&
                sink.ready &&
                !pacedFlushActive &&
                queue.size <= INLINE_DRAIN_MAX_CHUNKS
            if (canDrainInline) {
                drainLocked(sink!!)
                if (queue.isEmpty() && sink.send(chunk, preBoosted = false)) {
                    chunksSent++
                    bytesSent += chunk.size
                    if (endOffset > lastSentEndOffset) {
                        lastSentEndOffset = endOffset
                    }
                    recordRecentSentLocked(chunk)
                    return
                }
            }
            enqueueLocked(chunk, startOffset, preBoosted = false)
            val isOffline = sink == null || !sink.ready
            if (isOffline && capacity > 0 && !nearFullAlertFiredForStretch) {
                val threshold = kotlin.math.ceil(capacity * NEAR_FULL_THRESHOLD_RATIO).toInt().coerceAtLeast(1)
                if (queue.size >= threshold) {
                    nearFullAlertFiredForStretch = true
                    shouldNotifyNearFull = true
                }
            }
        }
        if (shouldNotifyNearFull) {
            runCatching { onOfflineQueueNearFull() }
        }
    }

    /** Synchronous immediate flush (used for tiny queues and deterministic unit tests). */
    fun flush(sink: Sink) = synchronized(lock) {
        if (sink.ready) drainLocked(sink)
    }

    /**
     * Gently drains queued audio at ~5x real time (2 chunks / 100ms audio per 20ms step)
     * with outbound socket backpressure awareness so Gemini Live is not flooded after a drop.
     * Returns how many milliseconds this catch-up send took (0 if nothing was queued).
     */
    suspend fun flushPaced(
        sink: Sink,
        onProgress: () -> Unit = {},
        delayFn: suspend (Long) -> Unit = { delay(it) },
        nowMs: () -> Long = { SystemClock.elapsedRealtime() }
    ): Long = flushMutex.withLock {
        if (!sink.ready) return@withLock 0L
        val initialQueued = synchronized(lock) { queue.size }
        if (initialQueued == 0) return@withLock 0L

        pacedFlushActive = true
        val startedAt = nowMs()
        var sentAny = false
        try {
            while (sink.ready) {
                if (sink.outboundQueueBytes > OUTBOUND_BACKPRESSURE_BYTES) {
                    onProgress()
                    delayFn(CATCH_UP_STEP_DELAY_MS)
                    continue
                }
                var batchSent = 0
                var hasMore = false
                var sendFailed = false
                synchronized(lock) {
                    while (batchSent < CATCH_UP_BATCH_CHUNKS) {
                        val nextEntry = queue.peekFirst() ?: break
                        val payload = readPayloadLocked(nextEntry)
                        if (payload == null) {
                            // Unreadable disk entry (should never happen); discard safely.
                            removeFrontLocked()
                            continue
                        }
                        if (!sink.send(payload, preBoosted = nextEntry.preBoosted)) {
                            sendFailed = true
                            break
                        }
                        removeFrontLocked()
                        chunksSent++
                        bytesSent += payload.size
                        lateChunksSent++
                        lateBytesSent += payload.size.toLong()
                        if (nextEntry.audioStartOffset >= 0L) {
                            val chunkEnd = nextEntry.audioStartOffset + payload.size.toLong()
                            if (chunkEnd > lastSentEndOffset) {
                                lastSentEndOffset = chunkEnd
                            }
                        }
                        recordRecentSentLocked(payload)
                        batchSent++
                        sentAny = true
                    }
                    hasMore = queue.isNotEmpty()
                }
                if (batchSent > 0) {
                    onProgress()
                }
                if (sendFailed || !hasMore) break
                delayFn(CATCH_UP_STEP_DELAY_MS)
            }
        } finally {
            pacedFlushActive = false
            synchronized(lock) {
                if (queue.isEmpty()) {
                    closeAndDeleteAllSegmentsLocked()
                }
            }
        }
        val elapsed = if (sentAny) (nowMs() - startedAt).coerceAtLeast(1L) else 0L
        if (elapsed > 0L) {
            catchUpSendMs += elapsed
        }
        elapsed
    }

    private fun recordRecentSentLocked(chunk: ByteArray) {
        if (replayWindowChunks <= 0) return
        recentSentRing.addLast(chunk.copyOf())
        while (recentSentRing.size > replayWindowChunks) {
            recentSentRing.removeFirst()
        }
    }

    private fun enqueueLocked(chunk: ByteArray, audioStartOffset: Long = -1L, preBoosted: Boolean = false) {
        if (capacity <= 0) {
            dropped++
            droppedBytes += chunk.size.toLong()
            return
        }
        while (queue.size >= capacity) {
            evictOldestLocked()
        }
        val entry = createEntryLocked(chunk, audioStartOffset, preBoosted)
        queue.addLast(entry)
        queuedTotalBytes += entry.sizeBytes.toLong()
        if (entry is QueuedChunk.InMemory) {
            queuedRamBytes += entry.sizeBytes.toLong()
        }
    }

    private fun createEntryLocked(
        chunk: ByteArray,
        audioStartOffset: Long = -1L,
        preBoosted: Boolean = false
    ): QueuedChunk {
        val dir = spoolDir
        val shouldSpillToDisk = dir != null && (queuedRamBytes + chunk.size.toLong() > ramBudgetBytes)
        if (shouldSpillToDisk) {
            val diskEntry = writeToSpoolLocked(dir!!, chunk, audioStartOffset, preBoosted)
            if (diskEntry != null) return diskEntry
        }
        return QueuedChunk.InMemory(chunk.copyOf(), audioStartOffset, preBoosted)
    }

    private fun writeToSpoolLocked(
        dir: File,
        chunk: ByteArray,
        audioStartOffset: Long = -1L,
        preBoosted: Boolean = false
    ): QueuedChunk.OnDisk? {
        return try {
            var seg = activeWriteSegment
            if (seg == null || seg.raf == null || seg.writePos >= SEGMENT_MAX_BYTES) {
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, "${SPOOL_FILE_PREFIX}${System.currentTimeMillis()}_${segmentSeq.incrementAndGet()}.bin")
                seg = SpoolSegment(file = file, raf = RandomAccessFile(file, "rw"))
                openSegments.add(seg)
                activeWriteSegment = seg
            }
            val raf = seg.raf ?: return null
            val offset = seg.writePos
            raf.seek(offset)
            raf.write(chunk)
            seg.writePos = offset + chunk.size.toLong()
            seg.liveCount += 1
            QueuedChunk.OnDisk(
                segment = seg,
                offset = offset,
                sizeBytes = chunk.size,
                audioStartOffset = audioStartOffset,
                preBoosted = preBoosted
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Disk queue spool write failed; falling back to RAM: ${t.message}")
            null
        }
    }

    private fun readPayloadLocked(entry: QueuedChunk): ByteArray? {
        return when (entry) {
            is QueuedChunk.InMemory -> entry.data
            is QueuedChunk.OnDisk -> {
                try {
                    val raf = entry.segment.raf ?: return null
                    val buf = ByteArray(entry.sizeBytes)
                    raf.seek(entry.offset)
                    raf.readFully(buf)
                    buf
                } catch (t: Throwable) {
                    Log.w(TAG, "Disk queue spool read failed: ${t.message}")
                    null
                }
            }
        }
    }

    private fun evictOldestLocked() {
        val evicted = removeFrontLocked() ?: return
        dropped++
        droppedBytes += evicted.sizeBytes.toLong()
    }

    private fun removeFrontLocked(): QueuedChunk? {
        val item = queue.pollFirst() ?: return null
        queuedTotalBytes = (queuedTotalBytes - item.sizeBytes.toLong()).coerceAtLeast(0L)
        when (item) {
            is QueuedChunk.InMemory -> {
                queuedRamBytes = (queuedRamBytes - item.sizeBytes.toLong()).coerceAtLeast(0L)
            }
            is QueuedChunk.OnDisk -> {
                val seg = item.segment
                seg.liveCount = (seg.liveCount - 1).coerceAtLeast(0)
                if (seg.liveCount == 0 && (seg !== activeWriteSegment || queue.isEmpty())) {
                    closeAndDeleteSegmentLocked(seg)
                }
            }
        }
        if (nearFullAlertFiredForStretch && capacity > 0) {
            val resetThreshold = (capacity * NEAR_FULL_RESET_RATIO).toInt()
            if (queue.size <= resetThreshold) {
                nearFullAlertFiredForStretch = false
            }
        }
        return item
    }

    private fun drainLocked(sink: Sink) {
        while (true) {
            val next = queue.peekFirst() ?: break
            val payload = readPayloadLocked(next)
            if (payload == null) {
                removeFrontLocked()
                continue
            }
            if (!sink.send(payload, preBoosted = next.preBoosted)) break
            removeFrontLocked()
            chunksSent++
            bytesSent += payload.size
            lateChunksSent++
            lateBytesSent += payload.size.toLong()
            if (next.audioStartOffset >= 0L) {
                val chunkEnd = next.audioStartOffset + payload.size.toLong()
                if (chunkEnd > lastSentEndOffset) {
                    lastSentEndOffset = chunkEnd
                }
            }
            recordRecentSentLocked(payload)
        }
        if (queue.isEmpty()) {
            closeAndDeleteAllSegmentsLocked()
        }
    }

    private fun closeAndDeleteSegmentLocked(seg: SpoolSegment) {
        if (activeWriteSegment === seg) {
            activeWriteSegment = null
        }
        openSegments.remove(seg)
        try {
            seg.raf?.close()
        } catch (_: Throwable) {
        }
        seg.raf = null
        try {
            if (seg.file.exists()) seg.file.delete()
        } catch (_: Throwable) {
        }
    }

    private fun closeAndDeleteAllSegmentsLocked() {
        val snapshot = ArrayList(openSegments)
        openSegments.clear()
        activeWriteSegment = null
        for (seg in snapshot) {
            try {
                seg.raf?.close()
            } catch (_: Throwable) {
            }
            seg.raf = null
            try {
                if (seg.file.exists()) seg.file.delete()
            } catch (_: Throwable) {
            }
        }
    }

    private fun sweepOrphanedSpoolFilesLocked() {
        val dir = spoolDir ?: return
        try {
            val now = System.currentTimeMillis()
            dir.listFiles { file ->
                file.name.startsWith(SPOOL_FILE_PREFIX) && (now - file.lastModified() > SPOOL_ORPHAN_MAX_AGE_MS)
            }?.forEach { stale ->
                runCatching { stale.delete() }
            }
        } catch (_: Throwable) {
        }
    }
}
