package com.princeniithompson.rapcha.ui.components.overlay.sections

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.princeniithompson.rapcha.ui.components.overlay.rememberWallClockElapsedMs
import com.princeniithompson.rapcha.ui.components.overlay.wallClockLerp
import com.princeniithompson.rapcha.ui.components.overlay.wallClockReverseFraction

/** What the Words box needs to know besides the words: is it finishing, and how far is it scrolled. */
@Stable
internal class FloatingDictationPopupState(
    val isFinalizing: Boolean,
    val scrollState: ScrollState,
    /** 0..1, for the writing mark and the red dot. */
    val cursorAlphaProvider: () -> Float,
    private val onLocalCompleteTriggered: () -> Unit
) {
    /** ✓ was tapped. The box shows it at once, before the service answers. */
    fun markLocalComplete() {
        onLocalCompleteTriggered()
    }
}

@Composable
internal fun rememberFloatingDictationPopupState(
    isRecording: Boolean,
    isPendingFinalizing: Boolean,
    bubbleVisible: Boolean = true
): FloatingDictationPopupState {
    val elapsedMs = rememberWallClockElapsedMs(active = bubbleVisible)
    val cursorAlphaProvider: () -> Float = remember(bubbleVisible, elapsedMs) {
        if (bubbleVisible) {
            { wallClockLerp(1f, 0f, wallClockReverseFraction(elapsedMs(), 550L, FastOutSlowInEasing)) }
        } else {
            { 1f }
        }
    }

    var isCompletingLocally by remember { mutableStateOf(false) }
    LaunchedEffect(isRecording) {
        if (isRecording) {
            isCompletingLocally = false
        }
    }
    val isFinalizing = isPendingFinalizing || isCompletingLocally

    val scrollState = rememberScrollState()
    // Movie end-credits upward roll: whenever new speech wraps onto a new line (maxValue grows),
    // smoothly glide upward with a critically-damped low-stiffness spring (~435ms, zero bounce,
    // full velocity continuity if speech wraps again mid-roll).
    LaunchedEffect(scrollState.maxValue) {
        val target = scrollState.maxValue
        when {
            target == 0 && scrollState.value != 0 -> scrollState.scrollTo(0)
            target > scrollState.value -> scrollState.animateScrollTo(
                value = target,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = 180f
                )
            )
            target < scrollState.value -> scrollState.scrollTo(target)
        }
    }

    return remember(isFinalizing, scrollState, cursorAlphaProvider) {
        FloatingDictationPopupState(
            isFinalizing = isFinalizing,
            scrollState = scrollState,
            cursorAlphaProvider = cursorAlphaProvider,
            onLocalCompleteTriggered = { isCompletingLocally = true }
        )
    }
}
