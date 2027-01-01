package com.princeniithompson.rapcha.service.floating

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.data.ThemeRepository
import com.princeniithompson.rapcha.service.A11yRepairKind
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.ui.components.FloatingDictationPopup
import com.princeniithompson.rapcha.ui.components.overlay.CompactRecordingBar
import com.princeniithompson.rapcha.ui.components.overlay.FloatingCollapsedBubble
import com.princeniithompson.rapcha.ui.components.overlay.PixelGlowFinishSignal
import com.princeniithompson.rapcha.ui.components.overlay.PixelGlowOverlayPill
import com.princeniithompson.rapcha.ui.components.overlay.comesFromRing
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme

/**
 * Overlay tree. While a session is open it shows the chosen talking box:
 * - Words ([BubbleChromeStyle.ORIGINAL]): two lines of text, ✕, the time and ✓. The ring sits in its corner.
 * - Mini ([BubbleChromeStyle.COMPACT]): ✕, the time, ✓.
 * - Pixel Glow ([BubbleChromeStyle.PIXEL_GLOW]): the long box above the keyboard.
 * Otherwise the collapsed lifebuoy bubble.
 *
 * All three have the same voice light and the same colours, light or dark like the app. The light
 * follows the voice and stops while the window is hidden ([bubbleVisible] false).
 * The system font scale is pinned to 1 here so the boxes keep their size at any font size.
 */
@Composable
fun FloatingOverlayContent(
    recording: Boolean,
    pendingFinalizing: Boolean,
    recheckingRoughTalk: Boolean = false,
    finishSignal: PixelGlowFinishSignal = PixelGlowFinishSignal(),
    onFinishExitComplete: () -> Unit = {},
    isExpanded: Boolean,
    isShrunk: Boolean,
    isSnappedToRight: Boolean,
    elapsedSeconds: Int = 0,
    transcript: String = "",
    audioAmplitude: Float = 0f,
    speechBandDbProvider: () -> Float? = { null },
    bubbleVisible: Boolean = true,
    chrome: BubbleChromeStyle? = null,
    repairKind: A11yRepairKind = A11yRepairKind.NONE,
    lowPower: Boolean = false,
    isDockedAboveKeyboard: Boolean = false,
    compactLandscape: Boolean = false,
    keyboardAway: Boolean = false,
    onKeyboardClick: (() -> Unit)? = null,
    onRepairClick: () -> Unit = {},
    onRingClick: () -> Unit,
    onCancelClick: () -> Unit,
    onCompleteClick: () -> Unit,
    onLongPressBubble: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (dx: Float, dy: Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val density = LocalDensity.current
    val dark by ThemeRepository.isDarkTheme.collectAsState()
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
        MyApplicationTheme(darkTheme = dark, dynamicColor = true) {
            val savedChrome by FloatingBubbleManager.bubbleChrome.collectAsState()
            val activeChrome = chrome ?: savedChrome
            val fillWidth = isExpanded && (
                activeChrome == BubbleChromeStyle.ORIGINAL ||
                    activeChrome == BubbleChromeStyle.PIXEL_GLOW
                )
            val rootModifier = if (fillWidth) Modifier.fillMaxWidth().wrapContentHeight() else Modifier.wrapContentSize()
            Box(modifier = rootModifier) {
                if (isExpanded) {
                    val offline by FloatingBubbleManager.isNetworkProblem.collectAsState()
                    when (activeChrome) {
                        BubbleChromeStyle.ORIGINAL -> {
                            FloatingDictationPopup(
                                modifier = Modifier.comesFromRing(isSnappedToRight),
                                transcriptText = transcript,
                                isRecording = recording,
                                isPendingFinalizing = pendingFinalizing,
                                elapsedSeconds = elapsedSeconds,
                                audioAmplitude = audioAmplitude,
                                bubbleVisible = bubbleVisible,
                                lowPower = lowPower,
                                onCancelClick = onCancelClick,
                                onCompleteClick = onCompleteClick,
                                onLifebuoyClick = onRingClick,
                                onDragStart = onDragStart,
                                onDrag = onDrag,
                                onDragEnd = onDragEnd,
                                compactLandscape = compactLandscape
                            )
                        }
                        BubbleChromeStyle.COMPACT -> {
                            CompactRecordingBar(
                                modifier = Modifier.comesFromRing(isSnappedToRight),
                                elapsedSeconds = elapsedSeconds,
                                audioAmplitude = audioAmplitude,
                                processing = pendingFinalizing,
                                offline = offline,
                                bubbleVisible = bubbleVisible,
                                lowPower = lowPower,
                                onCancel = onCancelClick,
                                onComplete = onCompleteClick,
                                onDragStart = onDragStart,
                                onDrag = onDrag,
                                onDragEnd = onDragEnd
                            )
                        }
                        BubbleChromeStyle.PIXEL_GLOW -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = BubbleChromeGeometry.PIXEL_GLOW_DOCK_PADDING_V_DP.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                PixelGlowOverlayPill(
                                    audioAmplitude = audioAmplitude,
                                    speechBandDbProvider = speechBandDbProvider,
                                    isDockedAboveKeyboard = isDockedAboveKeyboard,
                                    isRecording = recording,
                                    isPendingFinalizing = pendingFinalizing,
                                    isRecheckingRoughTalk = recheckingRoughTalk,
                                    finishSignal = finishSignal,
                                    onFinishExitComplete = onFinishExitComplete,
                                    lowPower = lowPower,
                                    bubbleVisible = bubbleVisible,
                                    offline = offline,
                                    keyboardAway = keyboardAway,
                                    opensFromRight = isSnappedToRight,
                                    onKeyboardClick = onKeyboardClick,
                                    onKeyboardOrCancelClick = onCancelClick,
                                    onCompleteClick = onCompleteClick,
                                    onDragStart = onDragStart,
                                    onDrag = onDrag,
                                    onDragEnd = onDragEnd
                                )
                            }
                        }
                    }
                } else {
                    FloatingCollapsedBubble(
                        isRecording = recording,
                        isShrunk = isShrunk,
                        isSnappedToRight = isSnappedToRight,
                        repairKind = repairKind,
                        onRepairClick = onRepairClick,
                        onClick = onRingClick,
                        onLongPress = onLongPressBubble,
                        onDragStart = onDragStart,
                        onDrag = onDrag,
                        onDragEnd = onDragEnd
                    )
                }
            }
        }
    }
}
