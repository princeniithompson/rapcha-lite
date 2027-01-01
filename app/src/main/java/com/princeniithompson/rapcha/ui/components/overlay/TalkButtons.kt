package com.princeniithompson.rapcha.ui.components.overlay

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.ui.expressive.RapchaMotion
import kotlinx.coroutines.delay

/**
 * ✕, ✓ and the keyboard button of the talking boxes.
 *
 * ✕ is always the round wavy shape (Cookie12), ✓ always the square wavy one (SquareCookie). The user
 * knows them by their shape, so never swap them.
 *
 * The button works the moment it is tapped. Its little tilt plays at the same time, so ending a talk
 * is never slower because of it.
 *
 * @param modifier sets the area that can be tapped. It may be bigger than the picture ([size]).
 */
@Composable
internal fun TalkButton(
    icon: ImageVector,
    label: String,
    shape: Shape,
    size: Dp,
    container: Color,
    content: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconSize: Dp = size * 0.5f
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    var tapped by remember { mutableStateOf(false) }
    LaunchedEffect(tapped) {
        if (tapped) {
            delay(RapchaMotion.PRESS_MS)
            tapped = false
        }
    }
    val down = enabled && (pressed || tapped)
    val turn by animateFloatAsState(if (down) -12f else 0f, RapchaMotion.bounce(420), label = "talk_turn")
    val scale by animateFloatAsState(if (down) 0.93f else 1f, RapchaMotion.bounce(420), label = "talk_scale")
    val shown by animateFloatAsState(if (enabled) 1f else 0.4f, RapchaMotion.smooth(220), label = "talk_shown")
    Box(
        modifier = modifier.clickable(
            interactionSource = source,
            indication = null,
            enabled = enabled,
            onClickLabel = label,
            role = Role.Button,
            onClick = {
                tapped = true
                onClick()
            }
        ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .requiredSize(size)
                .graphicsLayer {
                    alpha = shown
                    rotationZ = turn
                    scaleX = scale
                    scaleY = scale
                }
                .background(container, shape),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = content, modifier = Modifier.size(iconSize))
        }
    }
}

/** A cloud with a line through it: no internet. */
@Composable
internal fun NoInternetCloud(color: Color, size: Dp, modifier: Modifier = Modifier) {
    Icon(Icons.Rounded.CloudOff, contentDescription = "No internet", tint = color, modifier = modifier.size(size))
}

/** A wavy line that is written again and again: the words are being written right now. */
@Composable
internal fun WritingWave(
    color: Color,
    modifier: Modifier = Modifier,
    width: Dp = 44.dp,
    moving: Boolean = true
) {
    val clock = rememberWallClockElapsedMs(active = moving)
    val whole = remember { Path() }
    val part = remember { Path() }
    val ruler = remember { PathMeasure() }
    Canvas(modifier.size(width = width, height = width * (14f / 44f))) {
        val u = size.width / 44f
        whole.rewind()
        whole.moveTo(2f * u, 7f * u)
        for (i in 0 until 6) {
            val x = 2f + i * 6.7f
            val bend = if (i % 2 == 0) -7f else 7f
            whole.quadraticTo((x + 3.35f) * u, (7f + bend) * u, (x + 6.7f) * u, 7f * u)
        }
        ruler.setPath(whole, false)
        val long = ruler.length
        val t = if (moving) wallClockRestartFraction(clock(), 1_300L) * 2f else 1f
        part.rewind()
        // First the line is written from the left, then it goes away from the left.
        ruler.getSegment(long * (t - 1f).coerceIn(0f, 1f), long * t.coerceIn(0f, 1f), part, true)
        drawPath(part, color, style = Stroke(3f * u, cap = StrokeCap.Round))
    }
}
