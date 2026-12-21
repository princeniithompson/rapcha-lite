package com.princeniithompson.rapcha.core

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle

/**
 * Strict clipboard safety guard for Gemini API keys.
 *
 * Golden Rule:
 * - Only reads the active foreground primary clip (never touches keyboard pinned history).
 * - Only accepts text that strictly matches a Gemini API key (`AIzaSy...` or `AQ....`).
 * - NEVER overwrites non-key clipboard data (such as 6-digit bank/SMS OTP codes).
 * - Only masks the clipboard to hidden dots when the active clipboard still contains
 *   a valid Gemini API key right at the moment of scrubbing.
 */
object ClipboardKeyGuard {

    private const val MASKED_DOT_CHAR = '\u2022'
    private const val MASKED_DOT_COUNT = 28
    private const val MASKED_LABEL = "Hidden key"

    data class CaptureOutcome(
        val apiKey: String,
        val clipboardMasked: Boolean
    )

    fun isValidGeminiKey(candidate: String?): Boolean =
        ApiKeyFormat.isValidGeminiKey(candidate)

    /**
     * Extracts a Gemini key ONLY when the text actually contains one.
     * Rejects 6-digit OTPs, bank codes, URLs, and general messages.
     */
    fun extractGeminiKey(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return ApiKeyFormat.extractFirstGeminiKey(text.trim())
    }

    /**
     * Short non-sensitive preview for cards, e.g. `AIza...9fK2`.
     */
    fun maskKeyPreview(rawKey: String?): String {
        val clean = rawKey?.trim().orEmpty()
        if (clean.isEmpty() || ApiConfig.isPlaceholder(clean)) return ""
        return if (clean.length >= 12) {
            "${clean.take(4)}...${clean.takeLast(4)}"
        } else {
            "\u2022".repeat(8)
        }
    }

    /**
     * Pure testable decision function: should we replace the current clipboard text with dots?
     * Returns true ONLY if [currentClipboardText] currently holds a valid Gemini key
     * (and, when [expectedKey] is provided, matches that key).
     */
    internal fun shouldScrubClipboardText(
        currentClipboardText: String?,
        expectedKey: String? = null
    ): Boolean {
        val activeKey = extractGeminiKey(currentClipboardText) ?: return false
        if (expectedKey != null && activeKey != expectedKey.trim()) {
            return false
        }
        return true
    }

    /**
     * Pure testable capture + conditional scrub workflow using injected reader/writer.
     */
    internal fun captureAndScrub(
        readActiveClip: () -> String?,
        writeMaskedDots: (String) -> Boolean
    ): CaptureOutcome? {
        val initialText = readActiveClip() ?: return null
        val extractedKey = extractGeminiKey(initialText) ?: return null

        // Re-read right before writing so an incoming SMS/bank OTP copied milliseconds later
        // is NEVER overwritten.
        val latestText = readActiveClip()
        val masked = if (shouldScrubClipboardText(latestText, expectedKey = extractedKey)) {
            writeMaskedDots(MASKED_DOT_CHAR.toString().repeat(MASKED_DOT_COUNT))
        } else {
            false
        }
        return CaptureOutcome(apiKey = extractedKey, clipboardMasked = masked)
    }

    fun readActiveClipboardText(context: Context): String? {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return null
            val clip = cm.primaryClip ?: return null
            for (i in 0 until clip.itemCount) {
                val txt = clip.getItemAt(i)?.coerceToText(context)?.toString()?.trim()
                if (!txt.isNullOrEmpty()) return txt
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    fun readActiveClipboardKey(context: Context): String? {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return null
            val clip = cm.primaryClip ?: return null
            for (i in 0 until clip.itemCount) {
                val txt = clip.getItemAt(i)?.coerceToText(context)?.toString()?.trim().orEmpty()
                val key = extractGeminiKey(txt)
                if (key != null) return key
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Replaces the active clipboard with sensitive hidden dots ONLY if the active clipboard
     * currently holds a valid Gemini API key. Never overwrites non-key content.
     */
    fun scrubClipboardIfStillKey(context: Context, expectedKey: String? = null): Boolean {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return false
            val currentText = readActiveClipboardText(context)
            if (!shouldScrubClipboardText(currentText, expectedKey)) {
                return false
            }
            writeSensitiveDots(cm, MASKED_DOT_CHAR.toString().repeat(MASKED_DOT_COUNT))
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Reads the active foreground clipboard, extracts a strict Gemini key if present,
     * and masks the clipboard to hidden dots only if the active clipboard still contains that key.
     */
    fun captureAndMaskFromClipboard(context: Context): CaptureOutcome? {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return null
        return captureAndScrub(
            readActiveClip = { readActiveClipboardText(context) },
            writeMaskedDots = { dots -> writeSensitiveDots(cm, dots) }
        )
    }

    private fun writeSensitiveDots(cm: ClipboardManager, dots: String): Boolean {
        return try {
            val maskedClip = ClipData.newPlainText(MASKED_LABEL, dots).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    description.extras = PersistableBundle().apply {
                        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                    }
                }
            }
            cm.setPrimaryClip(maskedClip)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
