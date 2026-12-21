package com.princeniithompson.rapcha.core

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ClipboardKeyGuardTest {

    private val sampleClassicKey = "AIzaSyD4k9mNpQrStUvWxYz0123456789AbCdEf"
    private val sampleAqKey = "AQ.Ab8Rn6xYz0123456789_abcdefghijkLMNOP"

    @Test
    fun `accepts classic AIzaSy and AQ keys and masks clipboard with sensitive dots`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

        cm.setPrimaryClip(ClipData.newPlainText("key", sampleClassicKey))
        val outcome = ClipboardKeyGuard.captureAndMaskFromClipboard(context)

        assertNotNull(outcome)
        assertEquals(sampleClassicKey, outcome!!.apiKey)
        assertTrue(outcome.clipboardMasked)

        val clipAfter = cm.primaryClip
        assertNotNull(clipAfter)
        val maskedText = clipAfter!!.getItemAt(0).text.toString()
        assertTrue(maskedText.all { it == '\u2022' })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            assertTrue(
                clipAfter.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
            )
        }

        // Also verify AQ. key format
        cm.setPrimaryClip(ClipData.newPlainText("key", sampleAqKey))
        val aqOutcome = ClipboardKeyGuard.captureAndMaskFromClipboard(context)
        assertNotNull(aqOutcome)
        assertEquals(sampleAqKey, aqOutcome!!.apiKey)
        assertTrue(aqOutcome.clipboardMasked)
    }

    @Test
    fun `rejects bank SMS OTP code and never overwrites clipboard`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

        val otpText = "482910"
        cm.setPrimaryClip(ClipData.newPlainText("otp", otpText))

        val outcome = ClipboardKeyGuard.captureAndMaskFromClipboard(context)
        assertNull(outcome)

        // Clipboard must still hold the untouched bank code
        assertEquals(otpText, cm.primaryClip?.getItemAt(0)?.text?.toString())
        assertFalse(ClipboardKeyGuard.scrubClipboardIfStillKey(context))
        assertEquals(otpText, cm.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test
    fun `golden rule refuses to overwrite clipboard when OTP arrives right before scrub`() {
        var currentClip = sampleClassicKey
        var readCount = 0
        var writeCalled = false

        val outcome = ClipboardKeyGuard.captureAndScrub(
            readActiveClip = {
                readCount += 1
                if (readCount == 1) {
                    currentClip
                } else {
                    // Simulate WhatsApp/Bank OTP copied milliseconds later before scrub!
                    currentClip = "903412"
                    currentClip
                }
            },
            writeMaskedDots = {
                writeCalled = true
                true
            }
        )

        assertNotNull(outcome)
        assertEquals(sampleClassicKey, outcome!!.apiKey)
        assertFalse("Must NOT mask clipboard once OTP replaced the key", outcome.clipboardMasked)
        assertFalse("Must NOT write dots over bank OTP", writeCalled)
        assertEquals("903412", currentClip)
    }

    @Test
    fun `maskKeyPreview produces short non-sensitive preview`() {
        assertEquals("AIza...CdEf", ClipboardKeyGuard.maskKeyPreview(sampleClassicKey))
        assertEquals("", ClipboardKeyGuard.maskKeyPreview(""))
        assertEquals("", ClipboardKeyGuard.maskKeyPreview("YOUR_API_KEY_HERE"))
    }
}
