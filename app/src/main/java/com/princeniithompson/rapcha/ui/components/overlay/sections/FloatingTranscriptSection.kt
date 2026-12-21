package com.princeniithompson.rapcha.ui.components.overlay.sections

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.princeniithompson.rapcha.ui.components.overlay.AuroraColorPalette
import com.princeniithompson.rapcha.ui.components.overlay.FloatingTranscriptBox

/**
 * Text formatting and presentation utilities for the floating dictation transcript.
 */
object FloatingTranscriptFormatter {

    private val MULTI_SPACE_REGEX = Regex("[ \\t]{2,}")
    private val WHITESPACE_REGEX = Regex("\\s+")

    /**
     * Sanitizes and normalizes the raw transcript stream for clean display:
     * - Preserves single spaces and newlines while collapsing excess consecutive spaces
     */
    fun formatTranscriptForDisplay(rawText: String): String {
        if (rawText.isEmpty()) return ""
        return rawText.replace(MULTI_SPACE_REGEX, " ")
    }

    /**
     * The compact bubble is only a few lines tall. Showing the tail keeps the
     * words just spoken on screen. The full string stays in session state for
     * injection.
     */
    fun livePreviewText(rawText: String, maxChars: Int = 180): String {
        val normalized = formatTranscriptForDisplay(rawText)
        if (normalized.length <= maxChars) return normalized
        return "…" + normalized.takeLast(maxChars).trimStart()
    }

    /**
     * Computes the word count for user statistics or UI metrics.
     */
    fun countWords(text: String): Int {
        if (text.isBlank()) return 0
        return text.trim().split(WHITESPACE_REGEX).size
    }

    /**
     * Computes total character count excluding trailing whitespace.
     */
    fun countCharacters(text: String): Int {
        return text.trimEnd().length
    }
}

/**
 * Renders the transcript text input area with auto-scrolling, high contrast shadows,
 * placeholder state ("Type your message..."), and blinking cursor.
 */
@Composable
fun FloatingTranscriptSection(
    transcriptText: String,
    cursorAlphaProvider: () -> Float,
    palette: AuroraColorPalette,
    scrollState: ScrollState,
    staticPreview: Boolean = false,
    compactSingleLine: Boolean = false,
    modifier: Modifier = Modifier
) {
    // Keep earlier words intact instead of slicing off the front, so visible lines stay locked
    // horizontally and roll purely upwards like movie end credits as new lines form.
    val formattedText = FloatingTranscriptFormatter.formatTranscriptForDisplay(transcriptText)

    FloatingTranscriptBox(
        transcriptText = formattedText,
        cursorAlphaProvider = cursorAlphaProvider,
        palette = palette,
        scrollState = scrollState,
        staticPreview = staticPreview,
        compactSingleLine = compactSingleLine,
        modifier = modifier
    )
}
