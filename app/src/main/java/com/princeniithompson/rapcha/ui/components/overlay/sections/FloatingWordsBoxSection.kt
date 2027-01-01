package com.princeniithompson.rapcha.ui.components.overlay.sections

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.service.floating.SessionClockFormat
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import com.princeniithompson.rapcha.ui.components.overlay.NoInternetCloud
import com.princeniithompson.rapcha.ui.components.overlay.TalkButton
import com.princeniithompson.rapcha.ui.components.overlay.TalkColors
import com.princeniithompson.rapcha.ui.components.overlay.VoiceLight
import com.princeniithompson.rapcha.ui.components.overlay.WordsSizes
import com.princeniithompson.rapcha.ui.components.overlay.WritingWave
import com.princeniithompson.rapcha.ui.components.overlay.createNotchedPath
import com.princeniithompson.rapcha.ui.expressive.Cookie12
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SquareCookie

/**
 * The Words box with the cut-out for the ring: solid, a thin edge, and the voice light along the bottom.
 * Its size and its shape are the same as before.
 */
@Composable
internal fun FloatingWordsBoxSection(
    colors: TalkColors,
    voice: Float,
    writing: Boolean,
    offline: Boolean,
    moving: Boolean,
    lowPower: Boolean,
    sideways: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = rememberNotchedContainerShape()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 19.dp)
            .drawWithCache {
                val edge = createNotchedPath(
                    size = size,
                    density = this,
                    cornerRadius = FloatingNotchedDimensions.CornerRadius,
                    notchRadius = FloatingNotchedDimensions.NotchRadius,
                    notchCenterOffsetX = FloatingNotchedDimensions.NotchCenterOffsetX,
                    notchCenterOffsetY = FloatingNotchedDimensions.NotchCenterOffsetY,
                    filletRadius = FloatingNotchedDimensions.FilletRadius
                )
                val line = Stroke(1.dp.toPx())
                onDrawWithContent {
                    drawContent()
                    drawPath(edge, colors.edge, style = line)
                }
            }
            .testTag("words_box")
    ) {
        Box(
            Modifier
                .matchParentSize()
                .clip(shape)
                .background(colors.box)
        ) {
            VoiceLight(
                voice = voice,
                radius = FloatingNotchedDimensions.CornerRadius,
                colors = colors,
                writing = writing,
                offline = offline,
                moving = moving,
                lowPower = lowPower,
                modifier = Modifier.matchParentSize()
            )
        }
        val vertical = if (sideways) WordsSizes.PADDING_SIDEWAYS_DP.dp else WordsSizes.PADDING_DP.dp
        Box(Modifier.padding(horizontal = 14.dp, vertical = vertical), content = content)
    }
}

/** ✕ on the left, the time in the middle, ✓ on the right. ✕ and ✓ have the same size and no words. */
@Composable
internal fun WordsButtonRow(
    colors: TalkColors,
    elapsedSeconds: Int,
    writing: Boolean,
    offline: Boolean,
    moving: Boolean,
    sideways: Boolean,
    blink: () -> Float,
    onCancelClick: () -> Unit,
    onCompleteClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    // The pictures are 40 dp and the places to tap 54 x 46 dp. Both are bigger than the row, which
    // stays 34 dp high, so the box keeps its height.
    val cookie = if (sideways) WordsSizes.COOKIE_SIDEWAYS_DP.dp else WordsSizes.COOKIE_DP.dp
    val tap = Modifier.requiredSize(width = 54.dp, height = 46.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(WordsSizes.BUTTON_ROW_DP.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .size(width = cookie, height = WordsSizes.BUTTON_ROW_DP.dp)
                .offset(x = (-3).dp),
            contentAlignment = Alignment.Center
        ) {
            TalkButton(
                icon = RapchaIcons.StrongClose,
                label = "Cancel",
                shape = Cookie12,
                size = cookie,
                container = colors.strong,
                content = colors.onStrong,
                enabled = !writing,
                onClick = onCancelClick,
                modifier = tap.testTag("words_cancel_button")
            )
        }

        Row(
            modifier = Modifier.testTag("words_timer_pill"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (writing) {
                WritingWave(colors.text, moving = moving)
            } else {
                if (offline) {
                    NoInternetCloud(colors.warn, 18.dp)
                } else {
                    Box(
                        Modifier
                            .size(9.dp)
                            .graphicsLayer { alpha = (0.2f + 0.8f * blink()).coerceIn(0f, 1f) }
                            .background(colors.recording, CircleShape)
                    )
                }
                Text(
                    text = SessionClockFormat.format(elapsedSeconds),
                    style = RapchaType.Button.copy(
                        fontSize = 17.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = colors.text,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .size(width = cookie, height = WordsSizes.BUTTON_ROW_DP.dp)
                .offset(x = 3.dp),
            contentAlignment = Alignment.Center
        ) {
            TalkButton(
                icon = RapchaIcons.StrongCheck,
                label = "Done",
                shape = SquareCookie,
                size = cookie,
                container = colors.main,
                content = colors.onMain,
                enabled = !writing,
                onClick = onCompleteClick,
                modifier = tap.testTag("words_complete_button")
            )
        }
    }
}
