package com.princeniithompson.rapcha.ui.expressive

// RAPCHA HOME CARDS. Finished code. Copy this file as it is.
// TortoiseIcon and RabbitIcon are normal one-colour icons, like the other icons in the app.
// Never redraw them, never use another picture or emoji, and never change a number in the path texts.
// Needs RapchaKit.kt (RapchaType, RapchaMotion).

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ───────────────────────────── 1. THE TWO ANIMAL ICONS ─────────────────────────────

private fun animalIcon(name: String, pathText: String): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 40.dp,
        defaultHeight = 27.5.dp,
        viewportWidth = 64f,
        viewportHeight = 44f
    ).addPath(
        pathData = addPathNodes(pathText),
        pathFillType = PathFillType.EvenOdd,
        fill = SolidColor(Color.Black)
    ).build()

/** Slow. */
val TortoiseIcon: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
    animalIcon("Tortoise", "M17.23 9.82C19.84 8.64 22.75 8 25.89 8C29.03 8 31.94 8.64 34.55 9.82Q34.43 9.9 34.35 10.01L30.83 14.45L20.95 14.45L17.43 10.01Q17.35 9.9 17.23 9.82ZM15.74 10.56C11.28 13.03 7.86 17.14 6.01 22.25L15.35 22.25L19.34 15.48L15.95 11.19Q15.84 11.06 15.79 10.89Q15.73 10.73 15.74 10.56ZM21.03 16.35L16.99 23.21L20.92 30.13Q20.96 30.21 20.99 30.3Q21.02 30.39 21.03 30.48Q21.04 30.58 21.04 30.67Q21.03 30.76 21.01 30.85Q20.98 30.94 20.94 31.03Q20.9 31.11 20.84 31.18Q20.78 31.26 20.71 31.32Q20.64 31.38 20.56 31.43Q20.48 31.47 20.39 31.5Q20.3 31.53 20.21 31.54Q20.11 31.55 20.02 31.55Q19.93 31.54 19.84 31.52Q19.75 31.49 19.66 31.45Q19.58 31.41 19.51 31.35Q19.43 31.29 19.37 31.22Q19.31 31.15 19.26 31.07L15.34 24.15L5.89 24.15Q5.65 24.15 5.44 24.04C4.91 25.92 4.59 27.92 4.49 30C4.39 31.7 5.59 33 7.29 33L44.49 33C46.19 33 47.39 31.7 47.29 30C47.19 27.92 46.87 25.92 46.34 24.04Q46.13 24.15 45.89 24.15L36.44 24.15L32.52 31.07Q32.47 31.15 32.41 31.22Q32.35 31.29 32.27 31.35Q32.2 31.41 32.12 31.45Q32.03 31.49 31.94 31.52Q31.85 31.54 31.76 31.55Q31.67 31.55 31.57 31.54Q31.48 31.53 31.39 31.5Q31.3 31.47 31.22 31.43Q31.14 31.38 31.07 31.32Q31 31.26 30.94 31.18Q30.88 31.11 30.84 31.03Q30.8 30.94 30.77 30.85Q30.75 30.76 30.74 30.67Q30.74 30.58 30.75 30.48Q30.76 30.39 30.79 30.3Q30.82 30.21 30.86 30.13L34.79 23.21L30.75 16.35L21.03 16.35ZM36.43 22.25L45.77 22.25C43.92 17.14 40.5 13.03 36.04 10.56Q36.05 10.73 35.99 10.89Q35.94 11.06 35.83 11.19L32.44 15.48L36.43 22.25ZM36.49 40.6L35.45 34.98L44.49 34.98Q46.63 34.98 48.02 33.49Q49.4 32.01 49.27 29.91Q49.13 26.86 48.4 24.05C49.41 20.12 51.94 17.6 55.49 17.6C59.69 17.6 62.69 20.4 62.69 23.8C62.69 26.8 60.49 28.6 57.29 28.8C56.29 28.9 55.69 29.4 55.29 30.4C53.84 34.2 51.08 36.86 46.86 37.33L47.09 40C47.29 41.6 45.99 43 44.39 43L39.29 43C37.89 43 36.79 42 36.49 40.6ZM1.89 36.2L5.13 34.51Q6.09 34.98 7.29 34.98L20.33 34.98L19.29 40.6C18.99 42 17.89 43 16.49 43L11.49 43C9.89 43 8.79 41.5 9.09 40L9.16 38L2.39 38C1.29 38 0.89 36.8 1.89 36.2Z")
}

/** Fast. */
val RabbitIcon: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
    animalIcon("Rabbit", "M36.65 4.17C37.96 7.64 41.22 11.38 45.74 14.64C43.94 15.68 42.54 17.27 41.81 19.28C38.61 19.42 35.83 18.5 32.9 17.52C29.9 16.52 26.75 15.47 22.85 15.47C14.85 15.47 8.45 20.87 8.45 28.27Q8.45 31.87 10.25 34.27C8.45 36.47 6.25 37.67 3.65 38.27C2.05 38.67 1.25 39.87 1.55 41.17C1.85 42.47 3.05 43.17 4.55 42.97C11.85 42.07 17.85 39.67 22.65 35.87C25.85 34.91 29.05 34.97 32.25 35.04C33.05 35.05 33.85 35.07 34.65 35.07Q40.35 41.37 48.45 42.27C50.05 42.47 51.25 41.57 51.45 40.27C51.65 38.97 50.75 37.97 49.25 37.77Q45.05 37.17 42.05 33.87C44.45 32.67 46.25 31.57 47.45 30.07C49.65 27.47 52.65 27.07 57.05 26.67C60.65 26.27 62.95 24.27 62.45 21.47C61.74 17.57 57.58 14.14 52.88 13.41C49.86 8.91 44.74 4.62 39.05 2.07C37.45 1.37 35.95 2.47 36.65 4.17ZM35.3 5.14C34.49 4.85 33.67 4.59 32.85 4.37C31.05 3.87 29.85 5.27 31.05 6.87C33.76 10.31 38.6 13.42 43.94 15.31Q41.18 13.22 39.1 10.91Q36.48 8 35.3 5.14ZM6.06 19.97Q6.25 19.97 6.43 19.99Q6.61 20.01 6.79 20.05Q6.97 20.09 7.15 20.15Q7.32 20.22 7.49 20.3Q7.66 20.38 7.81 20.48Q7.97 20.57 8.12 20.69Q8.26 20.8 8.39 20.94Q8.52 21.07 8.64 21.21Q8.29 21.79 8 22.41Q7.09 24.36 6.82 26.48Q6.45 26.57 6.06 26.57L6.05 26.57Q5.89 26.57 5.73 26.55Q5.57 26.54 5.41 26.51Q5.25 26.47 5.09 26.43Q4.94 26.38 4.79 26.32Q4.64 26.26 4.49 26.18Q4.35 26.1 4.22 26.01Q4.08 25.92 3.96 25.82Q3.83 25.72 3.72 25.6Q3.6 25.49 3.5 25.36Q3.4 25.24 3.31 25.1Q3.22 24.97 3.14 24.83Q3.06 24.68 3 24.53Q2.94 24.38 2.89 24.23Q2.85 24.07 2.81 23.91Q2.78 23.75 2.77 23.59Q2.75 23.43 2.75 23.27Q2.75 23.11 2.77 22.95Q2.78 22.79 2.81 22.63Q2.85 22.47 2.89 22.31Q2.94 22.16 3 22.01Q3.06 21.86 3.14 21.71Q3.22 21.57 3.31 21.44Q3.4 21.3 3.5 21.18Q3.6 21.05 3.72 20.94Q3.83 20.82 3.96 20.72Q4.08 20.62 4.22 20.53Q4.35 20.44 4.49 20.36Q4.64 20.28 4.79 20.22Q4.94 20.16 5.09 20.11Q5.25 20.07 5.41 20.03Q5.57 20 5.73 19.99Q5.89 19.97 6.05 19.97L6.06 19.97ZM27.91 31.34Q29.87 28.09 28.55 23.98Q28.53 23.89 28.48 23.81Q28.44 23.73 28.38 23.66Q28.31 23.58 28.24 23.53Q28.17 23.47 28.09 23.43Q28 23.38 27.91 23.36Q27.82 23.33 27.73 23.32Q27.64 23.32 27.54 23.33Q27.45 23.34 27.36 23.37Q27.27 23.39 27.19 23.44Q27.11 23.48 27.04 23.54Q26.96 23.61 26.91 23.68Q26.85 23.75 26.81 23.83Q26.76 23.92 26.74 24.01Q26.71 24.1 26.7 24.19Q26.7 24.28 26.71 24.38Q26.72 24.47 26.75 24.56Q27.8 27.85 26.29 30.35Q24.78 32.85 21.17 33.96Q21.08 33.99 21 34.03Q20.92 34.08 20.84 34.14Q20.77 34.2 20.71 34.27Q20.65 34.34 20.61 34.43Q20.57 34.51 20.54 34.6Q20.51 34.69 20.5 34.78Q20.5 34.87 20.5 34.97Q20.51 35.06 20.54 35.15Q20.57 35.24 20.61 35.32Q20.66 35.4 20.72 35.48Q20.78 35.55 20.85 35.61Q20.92 35.67 21.01 35.71Q21.09 35.75 21.18 35.78Q21.27 35.81 21.36 35.82Q21.45 35.82 21.55 35.82Q21.64 35.81 21.73 35.78Q26.03 34.45 27.91 31.34ZM56.75 36.97C55.19 37.23 53.62 37.31 52.05 37.21Q51.06 36.26 49.48 36.05Q47.01 35.7 45.02 34.23Q46.95 33.07 48.12 31.91C50.69 32.81 53.26 33.03 56.05 32.67C57.55 32.47 58.65 33.27 58.85 34.47C59.05 35.67 58.25 36.67 56.75 36.97Z")
}

// ───────────────────────────── 2. THE TWO PICTURES ─────────────────────────────

private val EaseOut = CubicBezierEasing(0.2f, 0.7f, 0.2f, 1f)
private val SoftMove = CubicBezierEasing(0.45f, 0f, 0.25f, 1f)

/** 0 to 1 when the card arrives in the middle, then it rests. Follows the phone's "remove animations". */
@Composable
private fun arrival(play: Boolean, ms: Int): Animatable<Float, *> {
    val rest = if (LocalConfiguration.current.screenWidthDp < 440) 0f else 1f
    val time = remember { Animatable(rest) }
    LaunchedEffect(play, rest) {
        if (play) {
            time.snapTo(0f)
            time.animateTo(1f, tween(ms, easing = EaseOut))
        } else {
            time.snapTo(rest)
        }
    }
    return time
}

/** The bright version of the theme colour. Same hue as primary, in light and dark. */
@Composable
private fun accent(): Color {
    val p = MaterialTheme.colorScheme.primary
    return remember(p) {
        val top = maxOf(p.red, p.green, p.blue)
        val low = minOf(p.red, p.green, p.blue)
        val gap = top - low
        if (gap < 0.04f) {
            Color.hsl(0f, 0f, 0.62f)
        } else {
            val hue = when (top) {
                p.red -> 60f * ((p.green - p.blue) / gap)
                p.green -> 60f * ((p.blue - p.red) / gap + 2f)
                else -> 60f * ((p.red - p.green) / gap + 4f)
            }
            Color.hsl((hue + 360f) % 360f, 0.95f, 0.65f)
        }
    }
}

/** Tortoise = slow, rabbit = fast, the needle shows the user's speed. 0 is left, 200 words is right. */
@Composable
fun SpeedPicture(wordsInMinute: Int, play: Boolean, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val value = accent()
    val time = arrival(play, 900)
    val part = (wordsInMinute / 200f).coerceIn(0f, 1f)
    Box(modifier.size(width = 240.dp, height = 86.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val t = time.value
            scale(size.width / 240f, Offset.Zero) {
                val center = Offset(120f, 78f)
                val r = 54f
                val box = Size(r * 2, r * 2)
                val from = Offset(center.x - r, center.y - r)
                val line = Stroke(13f, cap = StrokeCap.Round)
                drawArc(c.surfaceContainerHigh, 180f, 180f, false, from, box, style = line)
                if (part > 0f) drawArc(value, 180f, 180f * part * t, false, from, box, style = line)
                rotate(-90f + 180f * part * t, center) {
                    drawLine(c.primary, center, Offset(center.x, center.y - 40f), 5f, StrokeCap.Round)
                }
                drawCircle(c.primary, 7f, center)
            }
        }
        val animal = Modifier.size(width = 42.dp, height = 28.875.dp)
        Icon(TortoiseIcon, null, animal.align(Alignment.BottomStart).offset(x = 4.dp), tint = c.onSurfaceVariant)
        Icon(RabbitIcon, null, animal.align(Alignment.BottomEnd).offset(x = (-4).dp), tint = c.onSurfaceVariant)
    }
}

private val MicArm = PathParser().parsePathString("M22 32a10 10 0 0 0 20 0M32 42v5").toPath()
private val Sound1 = PathParser().parsePathString("M65 25q5 8 0 16").toPath()
private val Sound2 = PathParser().parsePathString("M74 19q9 14 0 28").toPath()
private val Speech = PathParser().parsePathString("M102 6h46q14 0 14 14v24q0 14-14 14h-46l-13 6 3-12q-4-3-4-8V20q0-14 14-14z").toPath()
private val Writing = listOf(22, 33, 44).map { y ->
    PathParser().parsePathString("M100 ${y}q4-5 8 0t8 0t8 0t8 0t8 0").toPath()
}

/** Microphone, sound, speech bubble with writing: you talk, words come out. */
@Composable
fun WordsPicture(play: Boolean, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val sound = accent()
    val time = arrival(play, 1100)
    Canvas(modifier.size(width = 170.dp, height = 66.dp)) {
        val t = time.value
        scale(size.width / 170f, Offset.Zero) {
            drawCircle(c.primary, 26f, Offset(32f, 33f))
            drawRoundRect(c.onPrimary, Offset(27f, 19f), Size(10f, 17f), CornerRadius(5f))
            drawPath(MicArm, c.onPrimary, style = Stroke(3f, cap = StrokeCap.Round))
            val wave = Stroke(4f, cap = StrokeCap.Round)
            drawPath(Sound1, sound, alpha = (t * 4f).coerceIn(0.2f, 1f), style = wave)
            drawPath(Sound2, sound, alpha = (t * 4f - 0.8f).coerceIn(0.2f, 1f), style = wave)
            drawPath(Speech, c.surfaceContainerHigh)
            Writing.forEachIndexed { i, line ->
                val shown = (t * 2f - i * 0.4f).coerceIn(0f, 1f)
                if (shown > 0f) {
                    drawPath(
                        line,
                        c.primary,
                        style = Stroke(
                            width = 3f,
                            cap = StrokeCap.Round,
                            pathEffect = if (shown < 1f) PathEffect.dashPathEffect(floatArrayOf(60f, 60f), 60f * (1f - shown)) else null
                        )
                    )
                }
            }
        }
    }
}

// ───────────────────────────── 3. THE TWO NUMBER CARDS ─────────────────────────────

private val CardShape = RoundedCornerShape(28.dp)

@Composable
private fun NumberCard(
    number: Long,
    line: String,
    clock: Boolean,
    play: Boolean,
    modifier: Modifier,
    picture: @Composable () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val time = arrival(play, 900)
    val format = remember { NumberFormat.getIntegerInstance() }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(c.surface, CardShape)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .clearAndSetSemantics { contentDescription = "${format.format(number)} $line" },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        picture()
        Text(
            text = format.format((number * time.value).roundToLong()),
            style = RapchaType.BigNumber,
            color = c.primary,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(top = 2.dp)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (clock) Icon(Icons.Rounded.Schedule, null, Modifier.size(18.dp), tint = c.onSurfaceVariant)
            Text(line, style = RapchaType.Soft, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

/** [play] is true while this card is the one in the middle. */
@Composable
fun WordsCard(words: Long, play: Boolean, modifier: Modifier = Modifier) {
    NumberCard(words, "words you said", clock = false, play = play, modifier = modifier) { WordsPicture(play) }
}

@Composable
fun SpeedCard(wordsInMinute: Int, play: Boolean, modifier: Modifier = Modifier) {
    NumberCard(wordsInMinute.toLong(), "words in 1 minute", clock = true, play = play, modifier = modifier) {
        SpeedPicture(wordsInMinute, play)
    }
}

// ───────────────────────────── 4. THE ROUND OF CARDS ─────────────────────────────

private const val ROUNDS = 1000

/** Starts in the middle of a long round, so there is a card on both sides from the first moment. */
@Composable
fun rememberHomeCardsState(count: Int, start: Int): PagerState =
    rememberPagerState(initialPage = count * (ROUNDS / 2) + start) { count * ROUNDS }

/**
 * The cards on Home. They go round and round. The middle card is lifted, the others are a little smaller.
 * The shadow comes from a plain rounded shape, so it is safe.
 * Give it the full width of the screen, with no padding on the left or right.
 *
 * [autoMoveMs] moves to the next card after this time. Pass 0 to stop it.
 * [card] gets the card number (0 until count) and true while that card is in the middle.
 */
@Composable
fun HomeCards(
    state: PagerState,
    count: Int,
    modifier: Modifier = Modifier,
    autoMoveMs: Long = 0L,
    pagerTag: String = "home_carousel",
    dotsTag: String = "home_carousel_dots",
    card: @Composable (index: Int, inMiddle: Boolean) -> Unit
) {
    val scope = rememberCoroutineScope()
    val toRight = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
    val font = LocalDensity.current.fontScale.coerceIn(1f, 2f)
    val high: Dp = 200.dp + 100.dp * (font - 1f)

    val touched by state.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(autoMoveMs, state.settledPage, touched) {
        if (autoMoveMs <= 0L || touched) return@LaunchedEffect
        delay(autoMoveMs)
        if (!state.isScrollInProgress) {
            state.animateScrollToPage(state.settledPage + 1, animationSpec = tween(1000, easing = SoftMove))
        }
    }

    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = minOf(268.dp, maxWidth - 72.dp)
            HorizontalPager(
                state = state,
                pageSize = PageSize.Fixed(wide),
                contentPadding = PaddingValues(start = (maxWidth - wide) / 2, end = (maxWidth - wide) / 2, top = 14.dp, bottom = 26.dp),
                pageSpacing = 12.dp,
                beyondViewportPageCount = 1,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(high + 40.dp)
                    .testTag(pagerTag)
            ) { page ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val d = (page - state.currentPage) - state.currentPageOffsetFraction
                            val far = abs(d).coerceAtMost(1f)
                            scaleX = 1f - 0.1f * far
                            scaleY = 1f - 0.1f * far
                            translationX = -toRight * d.coerceIn(-1f, 1f) * size.width * 0.05f
                            translationY = -6.dp.toPx() * (1f - far)
                            shadowElevation = 12.dp.toPx() * (1f - far)
                            shape = CardShape
                            clip = false
                        }
                ) {
                    card(page % count, state.settledPage == page)
                    if (state.currentPage != page) {
                        // A tap on a side card brings it to the middle. It does not choose it yet.
                        Box(
                            Modifier
                                .matchParentSize()
                                .pointerInput(page) {
                                    detectTapGestures { scope.launch { state.animateScrollToPage(page, animationSpec = RapchaMotion.smooth(450)) } }
                                }
                        )
                    }
                }
            }
        }
        Row(Modifier.testTag(dotsTag), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(count) { i ->
                val here = state.currentPage % count == i
                val w by animateDpAsState(if (here) 24.dp else 8.dp, RapchaMotion.bounce(350), label = "dot_width")
                val color by animateColorAsState(
                    if (here) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
                    RapchaMotion.smooth(300),
                    label = "dot_color"
                )
                Box(Modifier.width(w).height(8.dp).background(color, CircleShape))
            }
        }
    }
}
