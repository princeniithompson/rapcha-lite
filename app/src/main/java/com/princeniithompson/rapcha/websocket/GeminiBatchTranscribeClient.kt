package com.princeniithompson.rapcha.websocket

import android.util.Base64
import android.util.Log
import com.princeniithompson.rapcha.core.ApiConfig
import com.princeniithompson.rapcha.data.CustomVocabularyRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * Non-live batch transcription fallback client using Google's dedicated `gemini-3.5-transcribe`
 * REST model (`generateContent`).
 *
 * Used automatically when the live WebSocket (`gemini-3.5-transcribe-live`) drops, fails to
 * connect, or stalls after Complete on slow/unstable mobile networks. Supports Smart Mode
 * (`mode = "SMART"`) and Custom Vocabulary (capped to the top 100 active terms).
 */
object GeminiBatchTranscribeClient {
    private const val TAG = "GeminiBatchTranscribe"
    const val MODEL = "gemini-3.5-transcribe"
    private const val MAX_ATTEMPTS = 2
    private const val RETRY_DELAY_MS = 500L
    private const val LARGE_AUDIO_PAYLOAD_BYTES = 512_000
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    /** Writes faster than 50ms reflect local kernel TCP send-buffer copies, not wire upload time. */
    internal const val MIN_MEASURABLE_UPLOAD_MS = 50L
    /** Payloads under 64KB typically fit inside SO_SNDBUF unless TCP backpressure blocks >= 150ms. */
    internal const val MIN_UNBIASED_BUFFER_BYTES = 65_536L
    internal const val MIN_SMALL_PAYLOAD_UPLOAD_MS = 150L
    /** Single-stream HTTP POST uploads above 100 MB/s indicate local buffer timing rather than WAN throughput. */
    internal const val MAX_PLAUSIBLE_UPLOAD_KBPS = 100_000.0
    private const val UPLOAD_CHUNK_BYTES = 8_192

    internal data class AttemptTimeouts(
        val connectSec: Long,
        val writeSec: Long,
        val readSec: Long,
        val callSec: Long,
        val forceFreshConnection: Boolean
    )

    internal data class HttpExecResult(
        val code: Int,
        val body: String,
        val connectMs: Long = -1L,
        val uploadMs: Long = -1L,
        val serverWaitMs: Long = -1L,
        val uploadedBytes: Long = 0L,
        val uploadSpeedKBps: Double = -1.0
    )

    /**
     * Returns true only when [uploadedBytes] and [uploadNanos] represent a genuine wire-limited
     * upload rather than a local copy into the OS TCP send buffer (`SO_SNDBUF`).
     */
    internal fun isMeasurableUpload(uploadedBytes: Long, uploadNanos: Long): Boolean {
        if (uploadedBytes <= 0L || uploadNanos <= 0L) return false
        if (uploadNanos < MIN_MEASURABLE_UPLOAD_MS * 1_000_000L) return false
        if (uploadedBytes < MIN_UNBIASED_BUFFER_BYTES &&
            uploadNanos < MIN_SMALL_PAYLOAD_UPLOAD_MS * 1_000_000L
        ) {
            return false
        }
        return true
    }

    internal fun computeUploadSpeedKBps(uploadedBytes: Long, uploadNanos: Long): Double {
        if (!isMeasurableUpload(uploadedBytes, uploadNanos)) return -1.0
        val seconds = uploadNanos / 1_000_000_000.0
        if (!seconds.isFinite() || seconds <= 0.0) return -1.0
        val speed = (uploadedBytes / 1024.0) / seconds
        return if (speed.isFinite() && speed > 0.0 && speed <= MAX_PLAUSIBLE_UPLOAD_KBPS) {
            speed
        } else {
            -1.0
        }
    }

    /**
     * Attempt 1 fails fast if a cellular route or pooled socket silently stalls, instead of
     * burning 60s before retrying. Attempt 2 forces a fresh TCP/TLS connection with a patient
     * budget so large payloads on slow networks still complete reliably.
     */
    internal fun resolveAttemptTimeouts(attempt: Int, audioBytesSize: Int): AttemptTimeouts {
        val largePayload = audioBytesSize > LARGE_AUDIO_PAYLOAD_BYTES
        return if (attempt <= 1) {
            AttemptTimeouts(
                connectSec = 10L,
                writeSec = if (largePayload) 25L else 15L,
                readSec = if (largePayload) 28L else 18L,
                callSec = if (largePayload) 35L else 22L,
                forceFreshConnection = false
            )
        } else {
            AttemptTimeouts(
                connectSec = 15L,
                writeSec = 35L,
                readSec = 35L,
                callSec = 45L,
                forceFreshConnection = true
            )
        }
    }

    /** Test seam for unit tests without live network calls. */
    internal var httpExecutor: ((url: String, apiKey: String, bodyJson: String) -> Pair<Int, String>)? = null

    /** Detailed test seam returning separated connect/upload/server-wait timings. */
    internal var httpExecutorWithTiming: ((url: String, apiKey: String, bodyJson: String) -> HttpExecResult)? = null

    fun buildRequestBodyJson(
        audioBytes: ByteArray,
        mimeType: String,
        smartMode: Boolean,
        customVocabulary: List<String>,
        languageCodes: List<String> = emptyList()
    ): String {
        val base64Audio = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
        val trimmedVocab = customVocabulary
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(CustomVocabularyRepository.MAX_GEMINI_ACTIVE_VOCAB_TERMS)
            .toList()
        val cleanLangCodes = languageCodes
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()

        val transcriptionConfig = JSONObject().apply {
            put("mode", if (smartMode) "SMART" else "VERBATIM")
            if (cleanLangCodes.isNotEmpty()) {
                val langArr = JSONArray()
                cleanLangCodes.forEach { langArr.put(it) }
                put("language_codes", langArr)
            }
            if (trimmedVocab.isNotEmpty()) {
                val arr = JSONArray()
                trimmedVocab.forEach { arr.put(it) }
                put("custom_vocabulary", arr)
            }
        }

        return JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put(
                            "parts",
                            JSONArray().put(
                                JSONObject().apply {
                                    put(
                                        "inlineData",
                                        JSONObject().apply {
                                            put("mimeType", mimeType)
                                            put("data", base64Audio)
                                        }
                                    )
                                }
                            )
                        )
                    }
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("audioTranscriptionConfig", transcriptionConfig)
                }
            )
        }.toString()
    }

    fun parseResponseText(responseBody: String): String? {
        return try {
            val root = JSONObject(responseBody)
            val candidates = root.optJSONArray("candidates") ?: return null
            if (candidates.length() == 0) return null
            val parts = candidates.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts") ?: return null
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val text = parts.optJSONObject(i)?.optString("text").orEmpty()
                if (text.isNotEmpty()) sb.append(text)
            }
            sb.toString().trim().takeIf { it.isNotEmpty() }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed parsing batch transcribe response: ${t.message}")
            null
        }
    }

    data class BatchTranscribeResult(
        val text: String?,
        val lastHttpCode: Int,
        val attempts: Int,
        val uploadMs: Long = -1L,
        val serverWaitMs: Long = -1L,
        val totalCallMs: Long = 0L,
        val uploadedBytes: Long = 0L,
        val uploadSpeedKBps: Double = -1.0,
        val connectMs: Long = -1L,
        /** Name of the network error (for example UnknownHostException), or empty. */
        val errorName: String = ""
    )

    /**
     * Uploads [audioBytes] (`audio/mp4` or `audio/wav`) to `gemini-3.5-transcribe` and returns the
     * transcribed text, or `null` if the request fails after retries.
     */
    suspend fun transcribe(
        apiKey: String,
        audioBytes: ByteArray,
        mimeType: String,
        smartMode: Boolean,
        customVocabulary: List<String>,
        languageCodes: List<String> = emptyList()
    ): String? {
        return transcribeDetailed(
            apiKey = apiKey,
            audioBytes = audioBytes,
            mimeType = mimeType,
            smartMode = smartMode,
            customVocabulary = customVocabulary,
            languageCodes = languageCodes
        ).text
    }

    /**
     * Same as [transcribe], also returning HTTP status code, attempt count, and separated
     * connect / upload / server-wait / upload-speed timings for release-safe diagnostics.
     */
    suspend fun transcribeDetailed(
        apiKey: String,
        audioBytes: ByteArray,
        mimeType: String,
        smartMode: Boolean,
        customVocabulary: List<String>,
        languageCodes: List<String> = emptyList()
    ): BatchTranscribeResult {
        val key = apiKey.trim()
        if (ApiConfig.isPlaceholder(key) || audioBytes.isEmpty()) {
            return BatchTranscribeResult(text = null, lastHttpCode = 0, attempts = 0)
        }

        val url = ApiConfig.geminiGenerateContentUrl(MODEL)
        val bodyJson = buildRequestBodyJson(
            audioBytes = audioBytes,
            mimeType = mimeType,
            smartMode = smartMode,
            customVocabulary = customVocabulary,
            languageCodes = languageCodes
        )

        return withContext(Dispatchers.IO) {
            var lastCode = 0
            var attemptsRun = 0
            var totalCallMs = 0L
            var lastConnectMs = -1L
            var lastUploadMs = -1L
            var lastServerWaitMs = -1L
            var lastUploadedBytes = 0L
            var lastUploadSpeedKBps = -1.0
            var lastErrorName = ""

            for (attempt in 1..MAX_ATTEMPTS) {
                attemptsRun = attempt
                val timeouts = resolveAttemptTimeouts(attempt, audioBytes.size)
                val callStartNs = System.nanoTime()
                val timingListener = TimingEventListener()
                try {
                    val execResult = executeHttp(url, key, bodyJson, timeouts, timingListener)
                    totalCallMs += ((System.nanoTime() - callStartNs) / 1_000_000L).coerceAtLeast(0L)
                    lastCode = execResult.code
                    lastConnectMs = execResult.connectMs
                    lastUploadMs = execResult.uploadMs
                    lastServerWaitMs = execResult.serverWaitMs
                    lastUploadedBytes = execResult.uploadedBytes
                    lastUploadSpeedKBps = execResult.uploadSpeedKBps

                    com.princeniithompson.rapcha.data.ApiUsageRepository.recordOfflinePushCall(execResult.code)
                    if (execResult.code in 200..299) {
                        val parsed = parseResponseText(execResult.body)
                        Log.i(
                            TAG,
                            "Batch fallback succeeded on attempt $attempt (mime=$mimeType, bytes=${audioBytes.size}, " +
                                "connectMs=$lastConnectMs, uploadMs=$lastUploadMs, serverWaitMs=$lastServerWaitMs, totalCallMs=$totalCallMs, chars=${parsed?.length ?: 0})"
                        )
                        return@withContext BatchTranscribeResult(
                            text = parsed,
                            lastHttpCode = execResult.code,
                            attempts = attempt,
                            uploadMs = lastUploadMs,
                            serverWaitMs = lastServerWaitMs,
                            totalCallMs = totalCallMs,
                            uploadedBytes = lastUploadedBytes,
                            uploadSpeedKBps = lastUploadSpeedKBps,
                            connectMs = lastConnectMs
                        )
                    }
                    Log.w(TAG, "Batch fallback HTTP ${execResult.code} on attempt $attempt")
                    if (execResult.code == 400 || execResult.code == 401 || execResult.code == 403 || execResult.code == 404 || execResult.code == 429) {
                        return@withContext BatchTranscribeResult(
                            text = null,
                            lastHttpCode = execResult.code,
                            attempts = attempt,
                            uploadMs = lastUploadMs,
                            serverWaitMs = lastServerWaitMs,
                            totalCallMs = totalCallMs,
                            uploadedBytes = lastUploadedBytes,
                            uploadSpeedKBps = lastUploadSpeedKBps,
                            connectMs = lastConnectMs
                        )
                    }
                } catch (t: Throwable) {
                    val failNowNs = System.nanoTime()
                    totalCallMs += ((failNowNs - callStartNs) / 1_000_000L).coerceAtLeast(0L)
                    val snap = timingListener.snapshot()
                    lastConnectMs = snap.connectMs
                    lastUploadMs = snap.uploadMs
                    lastServerWaitMs = snap.serverWaitMs
                    lastUploadedBytes = snap.uploadedBytes
                    lastUploadSpeedKBps = snap.uploadSpeedKBps
                    lastCode = 0
                    lastErrorName = t.javaClass.simpleName
                    Log.w(TAG, "Batch fallback attempt $attempt failed (callTimeout=${timeouts.callSec}s): ${t.javaClass.simpleName}: ${t.message}")
                }
                if (attempt < MAX_ATTEMPTS) {
                    delay(RETRY_DELAY_MS)
                }
            }
            BatchTranscribeResult(
                text = null,
                lastHttpCode = lastCode,
                attempts = attemptsRun,
                uploadMs = lastUploadMs,
                serverWaitMs = lastServerWaitMs,
                totalCallMs = totalCallMs,
                uploadedBytes = lastUploadedBytes,
                uploadSpeedKBps = lastUploadSpeedKBps,
                connectMs = lastConnectMs,
                errorName = if (lastCode == 0) lastErrorName else ""
            )
        }
    }

    private class CountingRequestBody(
        private val payload: ByteArray,
        private val mediaType: MediaType
    ) : RequestBody() {
        @Volatile var bytesWritten: Long = 0L
            private set
        @Volatile var writeStartNs: Long = 0L
            private set
        @Volatile var writeEndNs: Long = 0L
            private set
        @Volatile var completed: Boolean = false
            private set

        override fun contentType(): MediaType = mediaType

        override fun contentLength(): Long = payload.size.toLong()

        override fun writeTo(sink: BufferedSink) {
            bytesWritten = 0L
            completed = false
            writeStartNs = System.nanoTime()
            var offset = 0
            while (offset < payload.size) {
                val len = minOf(UPLOAD_CHUNK_BYTES, payload.size - offset)
                sink.write(payload, offset, len)
                offset += len
                bytesWritten = offset.toLong()
                writeEndNs = System.nanoTime()
            }
            sink.flush()
            writeEndNs = System.nanoTime()
            completed = offset == payload.size
        }
    }

    private data class TimingSnapshot(
        val connectMs: Long,
        val uploadMs: Long,
        val serverWaitMs: Long,
        val uploadedBytes: Long,
        val uploadSpeedKBps: Double
    )

    private class TimingEventListener : EventListener() {
        @Volatile private var connectStartNs: Long = 0L
        @Volatile private var connectEndNs: Long = 0L
        @Volatile private var connectionAcquired: Boolean = false
        @Volatile private var requestBodyStartNs: Long = 0L
        @Volatile private var requestBodyEndNs: Long = 0L
        @Volatile private var uploadedBytes: Long = 0L
        @Volatile private var responseHeadersStartNs: Long = 0L
        @Volatile private var responseBodyEndNs: Long = 0L
        @Volatile var countingBody: CountingRequestBody? = null

        override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
            if (connectStartNs == 0L) {
                connectStartNs = System.nanoTime()
            }
        }

        override fun secureConnectEnd(call: Call, handshake: Handshake?) {
            connectEndNs = System.nanoTime()
        }

        override fun connectEnd(
            call: Call,
            inetSocketAddress: InetSocketAddress,
            proxy: Proxy,
            protocol: Protocol?
        ) {
            connectEndNs = System.nanoTime()
        }

        override fun connectionAcquired(call: Call, connection: Connection) {
            connectionAcquired = true
        }

        override fun requestBodyStart(call: Call) {
            requestBodyStartNs = System.nanoTime()
        }

        override fun requestBodyEnd(call: Call, byteCount: Long) {
            requestBodyEndNs = System.nanoTime()
            uploadedBytes = byteCount
        }

        override fun responseHeadersStart(call: Call) {
            if (responseHeadersStartNs == 0L) {
                responseHeadersStartNs = System.nanoTime()
            }
        }

        override fun responseBodyEnd(call: Call, byteCount: Long) {
            responseBodyEndNs = System.nanoTime()
        }

        fun snapshot(): TimingSnapshot {
            val body = countingBody
            val connectMs = when {
                connectStartNs > 0L && connectEndNs >= connectStartNs ->
                    ((connectEndNs - connectStartNs) / 1_000_000L).coerceAtLeast(0L)
                connectionAcquired -> 0L
                else -> -1L
            }
            val realBytesSent = maxOf(uploadedBytes, body?.bytesWritten ?: 0L).coerceAtLeast(0L)
            val bodyCompleted = (requestBodyEndNs > 0L && uploadedBytes > 0L) || (body?.completed == true)
            val rawUploadNanos = when {
                requestBodyStartNs > 0L && requestBodyEndNs >= requestBodyStartNs && realBytesSent > 0L ->
                    requestBodyEndNs - requestBodyStartNs
                body != null && body.writeStartNs > 0L && body.writeEndNs >= body.writeStartNs && realBytesSent > 0L ->
                    body.writeEndNs - body.writeStartNs
                else -> -1L
            }
            val speedKBps = if (bodyCompleted && rawUploadNanos > 0L && realBytesSent > 0L) {
                computeUploadSpeedKBps(realBytesSent, rawUploadNanos)
            } else {
                -1.0
            }
            // Only report upload duration when we have a real, non-buffer-only measurement.
            val uploadMs = if (speedKBps > 0.0) {
                (rawUploadNanos / 1_000_000L).coerceAtLeast(MIN_MEASURABLE_UPLOAD_MS)
            } else {
                -1L
            }
            val serverWaitEndNs = when {
                responseHeadersStartNs > 0L -> responseHeadersStartNs
                responseBodyEndNs > 0L -> responseBodyEndNs
                else -> 0L
            }
            val bodyDoneNs = when {
                requestBodyEndNs > 0L -> requestBodyEndNs
                body != null && body.completed && body.writeEndNs > 0L -> body.writeEndNs
                else -> 0L
            }
            val serverWaitMs = if (bodyDoneNs > 0L && serverWaitEndNs >= bodyDoneNs) {
                ((serverWaitEndNs - bodyDoneNs) / 1_000_000L).coerceAtLeast(0L)
            } else {
                -1L
            }
            return TimingSnapshot(
                connectMs = connectMs,
                uploadMs = uploadMs,
                serverWaitMs = serverWaitMs,
                uploadedBytes = realBytesSent,
                uploadSpeedKBps = speedKBps
            )
        }
    }

    private fun executeHttp(
        url: String,
        apiKey: String,
        bodyJson: String,
        timeouts: AttemptTimeouts,
        timingListener: TimingEventListener
    ): HttpExecResult {
        httpExecutorWithTiming?.let { return it(url, apiKey, bodyJson) }
        httpExecutor?.let { exec ->
            val startNs = System.nanoTime()
            val (code, body) = exec(url, apiKey, bodyJson)
            val elapsedNs = (System.nanoTime() - startNs).coerceAtLeast(1L)
            val bodyBytes = bodyJson.toByteArray(Charsets.UTF_8).size.toLong()
            val speedKBps = if (code in 200..299 && bodyBytes > 0L) {
                computeUploadSpeedKBps(bodyBytes, elapsedNs)
            } else {
                -1.0
            }
            val measuredUploadMs = if (speedKBps > 0.0) {
                (elapsedNs / 1_000_000L).coerceAtLeast(MIN_MEASURABLE_UPLOAD_MS)
            } else {
                -1L
            }
            return HttpExecResult(
                code = code,
                body = body,
                connectMs = -1L,
                uploadMs = measuredUploadMs,
                serverWaitMs = -1L,
                uploadedBytes = if (code in 200..299) bodyBytes else 0L,
                uploadSpeedKBps = speedKBps
            )
        }
        val client = ApiConfig.createOkHttpClient()
            .newBuilder()
            .eventListener(timingListener)
            .connectTimeout(timeouts.connectSec, TimeUnit.SECONDS)
            .writeTimeout(timeouts.writeSec, TimeUnit.SECONDS)
            .readTimeout(timeouts.readSec, TimeUnit.SECONDS)
            .callTimeout(timeouts.callSec, TimeUnit.SECONDS)
            .build()
        val payloadBytes = bodyJson.toByteArray(Charsets.UTF_8)
        val countingBody = CountingRequestBody(payloadBytes, JSON_MEDIA_TYPE)
        timingListener.countingBody = countingBody
        val reqBuilder = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json")
        if (timeouts.forceFreshConnection) {
            reqBuilder.header("Connection", "close")
        }
        val req = reqBuilder
            .post(countingBody)
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val snap = timingListener.snapshot()
            return HttpExecResult(
                code = resp.code,
                body = body,
                connectMs = snap.connectMs,
                uploadMs = snap.uploadMs,
                serverWaitMs = snap.serverWaitMs,
                uploadedBytes = snap.uploadedBytes,
                uploadSpeedKBps = snap.uploadSpeedKBps
            )
        }
    }
}
