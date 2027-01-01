package com.princeniithompson.rapcha.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.ui.components.overlay.WordsSizes
import com.princeniithompson.rapcha.ui.components.overlay.rememberTalkColors
import com.princeniithompson.rapcha.ui.components.overlay.sections.FloatingNotchedCutoutSection
import com.princeniithompson.rapcha.ui.components.overlay.sections.FloatingTranscriptSection
import com.princeniithompson.rapcha.ui.components.overlay.sections.FloatingWordsBoxSection
import com.princeniithompson.rapcha.ui.components.overlay.sections.WordsButtonRow
import com.princeniithompson.rapcha.ui.components.overlay.sections.rememberFloatingDictationPopupState

/**
 * Words: the talking box that shows the words. Two lines of text, then ✕, the time and ✓. The ring sits
 * in the cut-out at the top right corner.
 *
 * The box has the same size as always ([WordsSizes]). Only its look is new.
 */
@Composable
fun FloatingDictationPopup(
    transcriptText: String,
    isRecording: Boolean,
    isPendingFinalizing: Boolean,
    onCancelClick: () -> Unit,
    onCompleteClick: () -> Unit,
    onLifebuoyClick: () -> Unit,
    modifier: Modifier = Modifier,
    audioAmplitude: Float = 0f,
    onDragStart: () -> Unit = {},
    onDrag: (Float, Float) -> Unit = { _, _ -> },
    onDragEnd: () -> Unit = {},
    bubbleVisible: Boolean = true,
    lowPower: Boolean = false,
    elapsedSeconds: Int = 0,
    /** The card on Home: a picture that stands still. Its buttons only move when tapped. */
    staticPreview: Boolean = false,
    /** One line of text, for a phone that is held sideways with the keyboard open. */
    compactLandscape: Boolean = false
) {
    val liveNetworkProblem by FloatingBubbleManager.isNetworkProblem.collectAsState()
    val offline = liveNetworkProblem && !staticPreview
    val moving = bubbleVisible && !staticPreview
    val colors = rememberTalkColors()
    val state = rememberFloatingDictationPopupState(
        isRecording = isRecording,
        isPendingFinalizing = isPendingFinalizing && !staticPreview,
        bubbleVisible = moving
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = if (compactLandscape) 2.dp else 4.dp)
    ) {
        FloatingWordsBoxSection(
            colors = colors,
            voice = audioAmplitude,
            writing = state.isFinalizing,
            offline = offline,
            moving = moving,
            lowPower = lowPower,
            sideways = compactLandscape
        ) {
            Column(Modifier.fillMaxWidth()) {
                FloatingTranscriptSection(
                    transcriptText = transcriptText,
                    cursorAlphaProvider = state.cursorAlphaProvider,
                    colors = colors,
                    scrollState = state.scrollState,
                    staticPreview = staticPreview,
                    compactSingleLine = compactLandscape
                )
                Spacer(
                    Modifier.height(if (compactLandscape) WordsSizes.GAP_SIDEWAYS_DP.dp else WordsSizes.GAP_DP.dp)
                )
                WordsButtonRow(
                    colors = colors,
                    elapsedSeconds = elapsedSeconds,
                    writing = state.isFinalizing,
                    offline = offline,
                    moving = moving,
                    sideways = compactLandscape,
                    blink = state.cursorAlphaProvider,
                    onCancelClick = onCancelClick,
                    onCompleteClick = {
                        if (staticPreview) {
                            onCompleteClick()
                        } else if (!state.isFinalizing) {
                            state.markLocalComplete()
                            onCompleteClick()
                        }
                    }
                )
            }
        }

        FloatingNotchedCutoutSection(
            onLifebuoyClick = onLifebuoyClick,
            onDragStart = onDragStart,
            onDrag = onDrag,
            onDragEnd = onDragEnd,
            spinning = moving && state.isFinalizing,
            bubbleVisible = moving,
            staticPreview = staticPreview,
            modifier = Modifier.align(Alignment.TopEnd)
        )
    }
}
