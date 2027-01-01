package com.princeniithompson.rapcha.ui.components.overlay

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.ui.expressive.RapchaType

/**
 * The words while the user talks: always two lines (one line when the phone is held sideways with the
 * keyboard open). New lines roll up from below. The height never changes, so the box stands still.
 */
@Composable
internal fun FloatingTranscriptBox(
    transcriptText: String,
    cursorAlphaProvider: () -> Float,
    colors: TalkColors,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    staticPreview: Boolean = false,
    compactSingleLine: Boolean = false
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(if (compactSingleLine) WordsSizes.ONE_LINE_DP.dp else WordsSizes.TWO_LINES_DP.dp)
            .padding(end = 42.dp) // free place for the ring in the corner
            .verticalScroll(scrollState, enabled = !staticPreview),
        contentAlignment = Alignment.TopStart
    ) {
        if (transcriptText.isBlank()) {
            // Nothing said yet: only the writing mark. The light and the red dot show that it listens.
            Box(
                Modifier
                    .padding(top = 2.dp)
                    .size(width = 2.5.dp, height = 17.dp)
                    .graphicsLayer { alpha = cursorAlphaProvider() }
                    .background(colors.main, CircleShape)
            )
        } else {
            Text(
                text = transcriptText,
                style = RapchaType.Row.copy(fontSize = 15.sp, lineHeight = WordsSizes.LINE_SP.sp),
                color = colors.text,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/**
 * The inside of the Words box. Together these always add up to the same height as before (101 dp, or
 * 70 dp when the phone is held sideways), so the box itself never changes its size.
 */
internal object WordsSizes {
    const val LINE_SP = 20
    const val TWO_LINES_DP = 40
    const val ONE_LINE_DP = 20
    const val GAP_DP = 7
    const val GAP_SIDEWAYS_DP = 6
    const val BUTTON_ROW_DP = 34
    const val PADDING_DP = 10
    const val PADDING_SIDEWAYS_DP = 5

    /** ✕ and ✓ are a little higher than their row. The free place around them makes that possible. */
    const val COOKIE_DP = 40
    const val COOKIE_SIDEWAYS_DP = 38

    const val BOX_HEIGHT_DP = PADDING_DP * 2 + TWO_LINES_DP + GAP_DP + BUTTON_ROW_DP
    const val BOX_HEIGHT_SIDEWAYS_DP = PADDING_SIDEWAYS_DP * 2 + ONE_LINE_DP + GAP_SIDEWAYS_DP + BUTTON_ROW_DP
}
