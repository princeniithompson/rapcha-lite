package com.princeniithompson.rapcha.service.floating

import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import com.princeniithompson.rapcha.audio.SessionAudioBackup
import com.princeniithompson.rapcha.data.ApiUsageRepository
import com.princeniithompson.rapcha.data.RecentDictations
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository
import com.princeniithompson.rapcha.websocket.GeminiBatchTranscribeClient
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FailedDictationRetryTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        FailedDictationRetryManager.resetForTest()
        FailedDictationRetryManager.clearPending(context)
        DictationTelemetryRepository.clearAll(context)
        ApiUsageRepository.init(context)
        RecentDictations.load(context)
        RecentDictations.clear()
        GeminiBatchTranscribeClient.httpExecutor = null
    }

    @After
    fun tearDown() {
        GeminiBatchTranscribeClient.httpExecutor = null
        FailedDictationRetryManager.clearPending(context)
        FailedDictationRetryManager.resetForTest()
    }

    @Test
    fun `retry pill duration is 8 seconds`() {
        assertEquals(8_000L, DictationRetryPillOverlay.AUTO_DISMISS_MS)
    }

    @Test
    fun `retry with no internet keeps audio and uses zero quota`() = runBlocking {
        val sampleAudio = SessionAudioBackup.ExportedAudio(
            bytes = ByteArray(16_384) { (it % 120).toByte() },
            mimeType = "audio/mp4",
            durationMs = 5_000L,
            pcmBytes = 160_000L
        )
        val saved = FailedDictationRetryManager.saveFailedAudio(
            context = context,
            exported = sampleAudio,
            audioSec = 5,
            smartMode = true,
            encodeMs = 120L,
            waitMs = 0L,
            rawRmsMean = 700,
            rawRmsMax = 1800,
            boostedRmsMean = 2400,
            boostedRmsMax = 5200,
            audioSource = "MIC"
        )
        assertNotNull(saved)
        val savedFile = File(saved!!.filePath)
        assertTrue("Saved failed audio file must exist", savedFile.exists())

        val httpCalls = AtomicInteger(0)
        GeminiBatchTranscribeClient.httpExecutor = { _, _, _ ->
            httpCalls.incrementAndGet()
            200 to """{"candidates":[{"content":{"parts":[{"text":"Should never run"}]}}]}"""
        }
        FailedDictationRetryManager.networkAvailabilityProvider = { false }
        FailedDictationRetryManager.apiKeyProvider = { "test-valid-key-123456" }

        val offlineUsedBefore = ApiUsageRepository.usage.value.offlineUsed
        val result = FailedDictationRetryManager.retryPending(
            context = context,
            triggerSource = "pill",
            showToast = false
        )

        assertEquals(FailedDictationRetryManager.RetryResult.NoInternet, result)
        assertEquals("Offline HTTP client must not be called when offline", 0, httpCalls.get())
        assertEquals(
            "Offline quota must NOT change when retrying without internet",
            offlineUsedBefore,
            ApiUsageRepository.usage.value.offlineUsed
        )
        assertTrue("Audio file must be kept on disk when offline", savedFile.exists())
        assertNotNull(
            "Pending retry card state must stay visible when offline",
            FailedDictationRetryManager.pendingRetry.value
        )
    }

    @Test
    fun `retry with internet transcribes offline, saves history and clipboard, deletes audio, clears state, and logs timings`() =
        runBlocking {
            val sampleAudio = SessionAudioBackup.ExportedAudio(
                bytes = ByteArray(20_480) { (it % 100).toByte() },
                mimeType = "audio/mp4",
                durationMs = 6_000L,
                pcmBytes = 192_000L
            )
            val saved = FailedDictationRetryManager.saveFailedAudio(
                context = context,
                exported = sampleAudio,
                audioSec = 6,
                smartMode = true,
                encodeMs = 95L,
                waitMs = 2_000L,
                rawRmsMean = 650,
                rawRmsMax = 1900,
                boostedRmsMean = 2500,
                boostedRmsMax = 5400,
                audioSource = "MIC"
            )
            assertNotNull(saved)
            val savedFile = File(saved!!.filePath)
            assertTrue(savedFile.exists())

            GeminiBatchTranscribeClient.httpExecutor = { _, _, _ ->
                Thread.sleep(160)
                200 to """{"candidates":[{"content":{"parts":[{"text":"Recovered offline dictation."}]}}]}"""
            }
            FailedDictationRetryManager.networkAvailabilityProvider = { true }
            FailedDictationRetryManager.apiKeyProvider = { "test-valid-key-123456" }

            val result = FailedDictationRetryManager.retryPending(
                context = context,
                triggerSource = "home",
                showToast = false
            )
            shadowOf(Looper.getMainLooper()).idle()

            assertTrue("Expected retry success, got $result", result is FailedDictationRetryManager.RetryResult.Success)
            assertEquals(
                "Recovered offline dictation.",
                (result as FailedDictationRetryManager.RetryResult.Success).text
            )
            assertFalse("Audio file must be deleted after successful retry", savedFile.exists())
            assertNull(
                "Pending retry state (Home card/pill) must clear after success",
                FailedDictationRetryManager.pendingRetry.value
            )

            // Saved to history
            assertTrue(
                "Retried text must be saved to history",
                RecentDictations.items.value.any { it.text == "Recovered offline dictation." }
            )

            // Saved to clipboard
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clipText = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
            assertEquals("Recovered offline dictation.", clipText)

            // Offline telemetry logged with wait, encode, upload, total, size, and speed
            val report = DictationTelemetryRepository.buildReportText(context)
            assertTrue("Report must include MANUAL_RETRY_OFFLINE", report.contains("MANUAL_RETRY_OFFLINE"))
            assertTrue("Report must include offline waiting/encode/sent/upload/total", report.contains("offline[wait=0ms enc=0ms sent=") && report.contains(" upload="))
            assertTrue("Report must include audio size 20.0KB", report.contains("size=20.0KB"))
            assertTrue("Report must include measured speed in KB/s", report.contains("KB/s"))
        }

    // ───────────── several failed talks ─────────────

    private fun fail(text: String, app: String? = null): FailedDictationRetryManager.PendingRetryDictation {
        FailedDictationRetryManager.noteTalkStarted(app)
        Thread.sleep(3) // two talks never start in the same millisecond
        val saved = FailedDictationRetryManager.saveFailedAudio(
            context = context,
            exported = SessionAudioBackup.ExportedAudio(
                bytes = text.toByteArray(),
                mimeType = "audio/mp4",
                durationMs = 5_000L,
                pcmBytes = 160_000L
            ),
            audioSec = 5,
            smartMode = true,
            encodeMs = 1L,
            waitMs = 0L,
            rawRmsMean = 700,
            rawRmsMax = 1800,
            boostedRmsMean = 2400,
            boostedRmsMax = 5200,
            audioSource = "MIC"
        )
        assertNotNull(saved)
        return saved!!
    }

    private fun waitingIds() = FailedDictationRetryManager.talks.value.map { it.id }

    private fun answerWith(text: String) {
        GeminiBatchTranscribeClient.httpExecutor = { _, _, _ ->
            200 to "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"$text\"}]}}]}"
        }
        FailedDictationRetryManager.networkAvailabilityProvider = { true }
        FailedDictationRetryManager.apiKeyProvider = { "test-valid-key-123456" }
    }

    @Test
    fun `a new failed talk never deletes the older ones`() {
        val first = fail("first", "app.notes")
        val second = fail("second", "app.mail")
        val third = fail("third", "app.chat")

        assertEquals(listOf(third.id, second.id, first.id), waitingIds())
        assertEquals(
            listOf("app.chat", "app.mail", "app.notes"),
            FailedDictationRetryManager.talks.value.map { it.appPackage }
        )
        listOf(first, second, third).forEach { assertTrue(File(it.filePath).exists()) }
    }

    @Test
    fun `retry types only the last talk and leaves the others alone`() = runBlocking {
        val first = fail("first")
        val second = fail("second")
        val third = fail("third")
        answerWith("Third talk.")

        val result = FailedDictationRetryManager.retryPending(context, "pill", showToast = false)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("Expected success, got $result", result is FailedDictationRetryManager.RetryResult.Success)
        assertEquals(listOf(second.id, first.id), waitingIds())
        assertEquals("Third talk.", FailedDictationRetryManager.typed.value[third.id])
        assertFalse(File(third.filePath).exists())
        assertTrue(File(first.filePath).exists() && File(second.filePath).exists())
    }

    @Test
    fun `an older talk can be picked by itself`() = runBlocking {
        val first = fail("first")
        val second = fail("second")
        answerWith("First talk.")

        FailedDictationRetryManager.retryPending(context, "list", showToast = false, id = first.id, copy = false)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf(second.id), waitingIds())
        assertEquals("First talk.", FailedDictationRetryManager.typed.value[first.id])
    }

    @Test
    fun `the 11th talk pushes out only the oldest`() {
        val all = (1..11).map { fail("talk $it") }

        assertEquals(FailedDictationRetryManager.MAX_TALKS, waitingIds().size)
        assertEquals(all.drop(1).map { it.id }.reversed(), waitingIds())
        assertFalse(File(all.first().filePath).exists())
    }

    @Test
    fun `delete removes one talk and its sound file`() {
        val first = fail("first")
        val second = fail("second")

        FailedDictationRetryManager.removeTalk(context, first.id)

        assertEquals(listOf(second.id), waitingIds())
        assertFalse(File(first.filePath).exists())
        assertTrue(File(second.filePath).exists())
    }

    @Test
    fun `talks are still there after the app was closed`() {
        val first = fail("first")
        val second = fail("second")

        FailedDictationRetryManager.resetForTest()
        FailedDictationRetryManager.init(context)

        assertEquals(listOf(second.id, first.id), waitingIds())
    }

    @Test
    fun `delete can be undone and the talk goes back to its place`() {
        val first = fail("first")
        val second = fail("second")
        val third = fail("third")

        assertTrue(FailedDictationRetryManager.takeOut(context, second.id))
        assertEquals(listOf(third.id, first.id), waitingIds())
        assertTrue("The sound must stay while undo is possible", File(second.filePath).exists())

        FailedDictationRetryManager.putBack(context, second)
        assertEquals(listOf(third.id, second.id, first.id), waitingIds())
    }

    @Test
    fun `without undo the sound is deleted and the talk stays away`() {
        val first = fail("first")

        FailedDictationRetryManager.takeOut(context, first.id)
        FailedDictationRetryManager.dropSound(first)
        FailedDictationRetryManager.putBack(context, first)

        assertTrue(waitingIds().isEmpty())
        assertFalse(File(first.filePath).exists())
    }
}
