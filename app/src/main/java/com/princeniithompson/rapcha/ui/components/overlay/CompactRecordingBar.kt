package com.princeniithompson.rapcha.ui.components.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.service.floating.BubbleChromeGeometry
import com.princeniithompson.rapcha.service.floating.SessionClockFormat
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import com.princeniithompson.rapcha.ui.expressive.Cookie12
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SquareCookie

/**
 * Mini: the small talking box. ✕, the time with the voice light, ✓.
 *
 * All sizes come from [BubbleChromeGeometry] and stay as they are: ✕ 48, pill 90 x 48, ✓ 48, gaps 5.
 * The ring of the bubble becomes the ✓ while talking and comes back afterwards.
 */
@Composable
fun CompactRecordingBar(
    elapsedSeconds: Int,
    audioAmplitude: Float,
    onCancel: () -> Unit,
    onComplete: () -> Unit,
    modifier: Modifier = Modifier,
    processing: Boolean = false,
    offline: Boolean = false,
    bubbleVisible: Boolean = true,
    lowPower: Boolean = false,
    staticPreview: Boolean = false,
    onDragStart: () -> Unit = {},
    onDrag: (Float, Float) -> Unit = { _, _ -> },
    onDragEnd: () -> Unit = {}
) {
    val c = rememberTalkColors()
    val gap = BubbleChromeGeometry.GAP_DP.dp
    val pill = RoundedCornerShape(percent = 50)

    Row(
        modifier = modifier
            .wrapContentSize()
            .padding(BubbleChromeGeometry.WINDOW_PADDING_DP.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        TalkButton(
            icon = RapchaIcons.StrongClose,
            label = "Cancel",
            shape = Cookie12,
            size = BubbleChromeGeometry.CANCEL_DP.dp,
            container = c.strong,
            content = c.onStrong,
            enabled = !processing,
            onClick = onCancel,
            modifier = Modifier
                .size(BubbleChromeGeometry.CANCEL_DP.dp)
                .testTag("compact_bar_cancel_button")
        )

        Spacer(Modifier.width(gap))

        Box(
            modifier = Modifier
                .size(width = BubbleChromeGeometry.PILL_WIDTH_DP.dp, height = BubbleChromeGeometry.PILL_HEIGHT_DP.dp)
                .clip(pill)
                .background(c.box)
                .then(
                    if (staticPreview) {
                        Modifier
                    } else {
                        Modifier.pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { onDragStart() },
                                onDragEnd = { onDragEnd() },
                                onDragCancel = { onDragEnd() }
                            ) { change, drag ->
                                change.consume()
                                onDrag(drag.x, drag.y)
                            }
                        }
                    }
                )
                .testTag("compact_bar_pill"),
            contentAlignment = Alignment.Center
        ) {
            VoiceLight(
                voice = audioAmplitude,
                radius = (BubbleChromeGeometry.PILL_HEIGHT_DP / 2).dp,
                colors = c,
                writing = processing,
                offline = offline,
                moving = bubbleVisible && !staticPreview,
                lowPower = lowPower,
                modifier = Modifier.matchParentSize()
            )
            Row(
                modifier = Modifier.padding(bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (processing) {
                    WritingWave(c.text, moving = bubbleVisible && !staticPreview)
                } else {
                    if (offline) NoInternetCloud(c.warn, 17.dp)
                    Text(
                        text = SessionClockFormat.format(elapsedSeconds),
                        style = RapchaType.Button.copy(
                            fontSize = if (offline) 16.sp else 18.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = c.text,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            Box(Modifier.matchParentSize().border(1.dp, c.edge, pill))
        }

        Spacer(Modifier.width(gap))

        TalkButton(
            icon = RapchaIcons.StrongCheck,
            label = "Done",
            shape = SquareCookie,
            size = BubbleChromeGeometry.COMPLETE_DP.dp,
            container = c.main,
            content = c.onMain,
            enabled = !processing,
            onClick = onComplete,
            modifier = Modifier
                .size(BubbleChromeGeometry.COMPLETE_DP.dp)
                .testTag("compact_bar_complete_button")
        )
    }
}
