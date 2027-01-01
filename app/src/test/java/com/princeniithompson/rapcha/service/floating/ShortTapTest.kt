package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.audio.SessionAudioBackup
import com.princeniithompson.rapcha.websocket.InterimPreviewMonitor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A tap by mistake must not become a failed talk, and a real short word must never get lost. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShortTapTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** 50 ms of sound. */
    private fun sound(loud: Int) = InterimPreviewMonitor.speechPcm(sample = loud, sampleCount = 800)

    private fun recording(vararg loud: Int): SessionAudioBackup =
        SessionAudioBackup(context).apply {
            startNewSession()
            loud.forEach { append(sound(it)) }
        }

    @Test
    fun `a quick tap is not a talk`() {
        val tap = recording(150, 160, 320, 170, 150, 290, 150, 140)
        assertEquals(400L, tap.totalDurationMs)
        assertEquals(100L, tap.speechMs)
        assertTrue(tap.isJustATap)
        tap.cleanup()
        assertEquals(0L, tap.speechMs)
    }

    @Test
    fun `a short yes is a talk`() {
        val yes = recording(150, 160, 2400, 3100, 2800, 1900, 400, 150)
        assertEquals(250L, yes.speechMs)
        assertFalse(yes.isJustATap)
        yes.cleanup()
    }

    @Test
    fun `a long quiet talk is a talk`() {
        assertFalse(SessionAudioBackup.isJustATap(totalMs = 1_200L, speechMs = 0L))
        assertFalse(SessionAudioBackup.isJustATap(totalMs = 20_000L, speechMs = 100L))
    }

    @Test
    fun `a short talk is only dropped when Google itself found no words`() {
        fun hadNoWords(ms: Long, live: Boolean, http: Int) = FloatingDictationSessionManager.hadNoWords(ms, live, http)
        assertTrue(hadNoWords(900L, live = false, http = 200))
        assertTrue(hadNoWords(4_000L, live = true, http = 0))
        assertFalse("no internet", hadNoWords(900L, live = false, http = 0))
        assertFalse("limit reached", hadNoWords(900L, live = false, http = 429))
        assertFalse("a server problem", hadNoWords(900L, live = false, http = 503))
        assertFalse("a long talk is always kept", hadNoWords(5_000L, live = false, http = 200))
    }

    private fun talk(seconds: Int) = FailedDictationRetryManager.PendingRetryDictation(
        id = "t", filePath = "/none", mimeType = "audio/mp4", audioBytes = 900, audioSec = seconds, smartMode = true,
        encodeMs = 0L, waitMs = 0L, rawRmsMean = 170, rawRmsMax = 380, boostedRmsMean = 900, boostedRmsMax = 2200,
        audioSource = "MIC", createdAtMs = 1L
    )

    @Test
    fun `retry takes a noise away but never a real talk`() {
        val noWords = FailedDictationRetryManager.RetryResult.Failed(200)
        assertTrue(FailedDictationRetryManager.wasOnlyNoise(talk(1), noWords))
        assertFalse(FailedDictationRetryManager.wasOnlyNoise(talk(5), noWords))
        assertFalse(FailedDictationRetryManager.wasOnlyNoise(null, noWords))
        for (code in listOf(0, 401, 429, 500)) {
            val failed = FailedDictationRetryManager.RetryResult.Failed(code)
            assertFalse("code $code", FailedDictationRetryManager.wasOnlyNoise(talk(1), failed))
            assertFalse("code $code", FailedDictationRetryManager.hasNoWords(failed))
        }
        assertFalse(FailedDictationRetryManager.wasOnlyNoise(talk(1), FailedDictationRetryManager.RetryResult.NoInternet))
    }

    @Test
    fun `floating windows do not slide by themselves`() {
        val params = WindowManager.LayoutParams().standStill()
        assertFalse(params.canPlayMoveAnimation())
    }

    @Test
    @Config(sdk = [30])
    fun `floating windows do not slide by themselves on older phones`() {
        val params = WindowManager.LayoutParams().standStill()
        val flags = WindowManager.LayoutParams::class.java.getField("privateFlags").getInt(params)
        assertEquals(0x40, flags and 0x40)
    }
}
