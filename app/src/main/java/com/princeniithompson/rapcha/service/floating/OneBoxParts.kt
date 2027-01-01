package com.princeniithompson.rapcha.service.floating

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import com.princeniithompson.rapcha.ui.components.overlay.WritingWave
import com.princeniithompson.rapcha.ui.components.overlay.rememberWallClockElapsedMs
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.PillStyle
import com.princeniithompson.rapcha.ui.expressive.RapchaMotion
import com.princeniithompson.rapcha.ui.expressive.RapchaPill
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.WholeWords
import com.princeniithompson.rapcha.ui.expressive.connectedShape
import com.princeniithompson.rapcha.ui.expressive.rememberShortTap
import com.princeniithompson.rapcha.ui.expressive.shakeOn
import com.princeniithompson.rapcha.ui.expressive.shortTap
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// The parts of the one box. Their sizes are the approved ones.

private val ROW_HIGH = 70.dp
private val ROW_OPEN = 50.dp
private val COOKIE = 44.dp
private val TAB_WORD = RapchaType.Body.copy(fontWeight = FontWeight.SemiBold, lineHeight = 22.sp)
private val TILE_WORD = RapchaType.Section.copy(fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)

/** A module or a person in the row. */
@Immutable
internal class BoxButton(
    val id: String,
    val word: String,
    val picture: BoxPicture,
    val tag: String,
    val onTap: () -> Unit
)

// ───────────────────────────── the row ─────────────────────────────

/**
 * Many on the left and ✕ on the right stay where they are. The other buttons slide between them.
 *
 * @param openId the button whose tray is open. It becomes a coloured tab.
 * @param active a tray is open: the words under the buttons go away
 * @param dim nothing is picked yet, so the other buttons cannot do anything
 */
@Composable
internal fun OneBoxBar(
    buttons: List<BoxButton>,
    openId: String?,
    active: Boolean,
    colors: OneBoxColors,
    many: TelescopeMultiSelectUiState?,
    dim: Boolean,
    shakes: Int,
    onMany: () -> Unit,
    onClose: () -> Unit
) {
    val high = if (active) ROW_OPEN else ROW_HIGH
    Row(
        Modifier
            .fillMaxWidth()
            .height(high)
            .padding(horizontal = 6.dp)
            .testTag("telescope_action_bar"),
        verticalAlignment = Alignment.Top
    ) {
        ManyButton(many, active, high, colors, shakes, onMany)
        SlidingButtons(
            buttons = buttons,
            openId = openId,
            active = active,
            high = high,
            colors = colors,
            dim = dim,
            modifier = Modifier.weight(1f)
        )
        CloseButton(colors, onClose)
    }
}

@Composable
private fun ManyButton(
    many: TelescopeMultiSelectUiState?,
    active: Boolean,
    high: Dp,
    colors: OneBoxColors,
    shakes: Int,
    onTap: () -> Unit
) {
    val tap = rememberShortTap()
    val on = many != null
    val count = many?.selectedItems?.size ?: 0
    val box by animateColorAsState(Color(if (on) colors.many.on else colors.many.rest), RapchaMotion.smooth(220), label = "many_box")
    val ink by animateColorAsState(Color(if (on) colors.many.onOn else colors.many.onRest), RapchaMotion.smooth(220), label = "many_ink")
    val big by animateFloatAsState(if (on) 1.07f else 1f, RapchaMotion.bounce(350), label = "many_big")
    val beat = remember { Animatable(1f) }
    LaunchedEffect(on, count) {
        if (on) {
            beat.animateTo(1.12f, tween(110))
            beat.animateTo(1f, RapchaMotion.smooth(170))
        }
    }
    val word = if (!on) "Many" else if (count == 0) "Pick" else "Picked"
    Box(
        Modifier
            .width(54.dp)
            .height(high)
            .shakeOn(shakes)
            .shortTap(tap, after = 0L, label = "Pick many messages", onClick = onTap)
            .testTag("action_bar_multi_select")
    ) {
        CookieIcon(
            icon = null,
            size = COOKIE,
            container = box,
            tilt = tap.down,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .graphicsLayer {
                    scaleX = big * beat.value
                    scaleY = big * beat.value
                }
        ) {
            if (count > 0) {
                Text(
                    text = count.toString(),
                    style = RapchaType.Button.copy(fontSize = 18.sp, lineHeight = 22.sp),
                    color = ink,
                    maxLines = 1,
                    softWrap = false
                )
            } else {
                Icon(RapchaIcons.MultiSelect, contentDescription = null, tint = ink, modifier = Modifier.size(27.dp))
            }
        }
        WordBelow(word, shown = !active, color = if (on) colors.text else colors.soft, modifier = Modifier.align(Alignment.TopCenter))
    }
}

/** The word under a button. It goes away softly when a tray opens. */
@Composable
private fun WordBelow(word: String, shown: Boolean, color: Color, modifier: Modifier = Modifier) {
    val seen by animateFloatAsState(if (shown) 1f else 0f, RapchaMotion.smooth(200), label = "word_below")
    Text(
        text = word,
        style = RapchaType.Small.copy(lineHeight = 16.sp),
        color = color,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .offset(y = 48.dp)
            .wrapContentSize(Alignment.TopCenter, unbounded = true)
            .graphicsLayer { alpha = seen }
    )
}

@Composable
private fun CloseButton(colors: OneBoxColors, onClose: () -> Unit) {
    val tap = rememberShortTap()
    Box(
        Modifier
            .size(width = 42.dp, height = 46.dp)
            .shortTap(tap, after = 0L, label = "Close", onClick = onClose)
            .testTag("telescope_result_close"),
        contentAlignment = Alignment.TopEnd
    ) {
        CookieIcon(
            icon = Icons.Rounded.Close,
            contentDescription = "Close",
            size = 40.dp,
            iconSize = 22.dp,
            container = colors.cookie,
            content = colors.text,
            tilt = tap.down,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}

@Composable
private fun SlidingButtons(
    buttons: List<BoxButton>,
    openId: String?,
    active: Boolean,
    high: Dp,
    colors: OneBoxColors,
    dim: Boolean,
    modifier: Modifier
) {
    val ruler = rememberTextMeasurer()
    val density = LocalDensity.current
    val below = remember(buttons.map { it.word }, density) {
        buttons.map { ruler.measure(it.word, RapchaType.Small, softWrap = false, maxLines = 1).size.width / density.density }
    }
    val inTab = remember(buttons.map { it.word }, density) {
        buttons.map { ruler.measure(it.word, TAB_WORD, softWrap = false, maxLines = 1).size.width / density.density }
    }
    val seen by animateFloatAsState(if (dim) 0.38f else 1f, RapchaMotion.smooth(250), label = "buttons_seen")

    BoxWithConstraints(modifier.height(high)) {
        val room = maxWidth
        val padding = remember(below, room) { OneBoxRules.wordPadding(below, room.value - 2 * EDGE_DP) }
        val scroll = rememberScrollState()
        val open = buttons.indexOfFirst { it.id == openId }

        // The open tab glides to the middle. When the tray closes, the row goes back to its start.
        LaunchedEffect(open, room, inTab) {
            if (open >= 0) {
                delay(160)
                val left = EDGE_DP + open * (50f + OneBoxRules.BUTTON_GAP_DP)
                val wide = inTab[open] + TAB_EXTRA_DP
                val goal = ((left - (room.value - wide) / 2f) * density.density).toInt()
                scroll.animateScrollTo(max(0, goal), RapchaMotion.smooth(380))
            } else if (!active && scroll.value > 0) {
                scroll.animateScrollTo(0, RapchaMotion.smooth(380))
            }
        }

        // 70 dp high also while a tray is open, so the words can fade out below.
        Box(
            Modifier
                .fillMaxWidth()
                .wrapContentHeight(Alignment.Top, unbounded = true)
                .height(ROW_HIGH)
                .softSides(EDGE_DP.dp)
                .graphicsLayer { alpha = seen }
        ) {
            Row(
                Modifier
                    .horizontalScroll(scroll)
                    .padding(horizontal = EDGE_DP.dp),
                horizontalArrangement = Arrangement.spacedBy(OneBoxRules.BUTTON_GAP_DP.dp)
            ) {
                buttons.forEachIndexed { i, button ->
                    key(button.id) {
                        SlidingButton(
                            button = button,
                            open = i == open,
                            active = active,
                            high = high,
                            restWidth = OneBoxRules.buttonWidth(below[i], padding).dp,
                            tabWidth = (inTab[i] + TAB_EXTRA_DP).dp,
                            colors = colors
                        )
                    }
                }
            }
        }
    }
}

private const val EDGE_DP = 14f

/** The cookie (44), 5 before it, 3 after it and 14 after the word. */
private const val TAB_EXTRA_DP = 66f

@Composable
private fun SlidingButton(
    button: BoxButton,
    open: Boolean,
    active: Boolean,
    high: Dp,
    restWidth: Dp,
    tabWidth: Dp,
    colors: OneBoxColors
) {
    val tap = rememberShortTap()
    val width by animateDpAsState(
        if (open) tabWidth else if (active) 50.dp else restWidth,
        RapchaMotion.smooth(380),
        label = "button_width"
    )
    val tab by animateFloatAsState(if (open) 1f else 0f, RapchaMotion.smooth(380), label = "button_tab")
    val box by animateColorAsState(if (open) colors.main else colors.cookie, RapchaMotion.smooth(200), label = "button_box")
    val ink by animateColorAsState(if (open) colors.onMain else colors.text, RapchaMotion.smooth(200), label = "button_ink")
    Box(
        Modifier
            .width(width)
            .height(high)
            .drawBehind { if (tab > 0.01f) drawTab(colors.tray, min(1f, tab * 4f)) }
            .shortTap(tap, after = 0L, label = button.word, onClick = button.onTap)
            .testTag(button.tag)
    ) {
        CookieIcon(
            icon = null,
            size = COOKIE,
            container = box,
            tilt = tap.down,
            modifier = Modifier.offset { IntOffset(lerp((width - COOKIE) / 2, 5.dp, tab).roundToPx(), 0) }
        ) { BoxPictureView(button.picture, 24.dp, ink) }
        if (tab > 0.01f) {
            Text(
                text = button.word,
                style = TAB_WORD,
                color = colors.onTray,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .offset(x = 52.dp, y = 11.dp)
                    .wrapContentSize(Alignment.TopStart, unbounded = true)
                    .graphicsLayer { alpha = tab }
                    .clearAndSetSemantics {}
            )
        }
        WordBelow(button.word, shown = !active, color = colors.soft, modifier = Modifier.align(Alignment.TopCenter))
    }
}

/** The coloured tab. Round on top, and at the bottom it flows into the tray. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTab(color: Color, alpha: Float) {
    val round = 18.dp.toPx()
    val flow = 12.dp.toPx()
    val w = size.width
    val h = ROW_OPEN.toPx() + 0.5f
    if (w < round * 2) return
    val path = Path().apply {
        moveTo(-flow, h)
        arcTo(Rect(-2 * flow, h - 2 * flow, 0f, h), 90f, -90f, false)
        lineTo(0f, round)
        arcTo(Rect(0f, 0f, 2 * round, 2 * round), 180f, 90f, false)
        lineTo(w - round, 0f)
        arcTo(Rect(w - 2 * round, 0f, w, 2 * round), 270f, 90f, false)
        lineTo(w, h - flow)
        arcTo(Rect(w, h - 2 * flow, w + 2 * flow, h), 180f, -90f, false)
        close()
    }
    drawPath(path, color, alpha = alpha)
}

/** The buttons at both ends fade out, so the user sees that the row slides. */
private fun Modifier.softSides(edge: Dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val f = (edge.toPx() / size.width).coerceIn(0.001f, 0.45f)
        drawRect(
            Brush.horizontalGradient(0f to Color.Transparent, f to Color.Black, 1f - f to Color.Black, 1f to Color.Transparent),
            blendMode = BlendMode.DstIn
        )
    }

// ───────────────────────────── the tray ─────────────────────────────

/** The coloured part under the open button. It slides down a little while it opens. */
@Composable
internal fun OneBoxTray(colors: OneBoxColors, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val down = remember { Animatable(1f) }
    LaunchedEffect(Unit) { down.animateTo(0f, RapchaMotion.smooth(380)) }
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = 7.dp, end = 7.dp, bottom = 8.dp)
            .graphicsLayer { translationY = down.value * 20.dp.toPx() }
            .clip(RoundedCornerShape(22.dp))
            .background(colors.tray)
            .padding(vertical = 9.dp),
        content = content
    )
}

/** The choices as big pictures. They fill every line, so there is never a hole. */
@Composable
internal fun ColumnScope.TilesTray(choices: BoxChoices, hint: String?, colors: OneBoxColors) {
    if (!hint.isNullOrBlank()) {
        Text(
            text = hint,
            style = RapchaType.Soft,
            color = colors.onTray,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
        )
    }
    if (choices.items.isEmpty()) return
    val ruler = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(
        Modifier
            .weight(1f, fill = false)
            .padding(horizontal = 10.dp)
            .testTag(choices.tag)
    ) {
        val count = choices.items.size + if (choices.onBack != null) 1 else 0
        val widest = remember(choices.items.map { it.word }, density) {
            choices.items
                .flatMap { it.word.split(' ') }
                .maxOfOrNull { ruler.measure(it, TILE_WORD, softWrap = false, maxLines = 1).size.width / density.density }
                ?: 0f
        }
        // Four on one line only when the longest word still fits almost at its full size.
        val quarter = (maxWidth.value - 3 * 8f) / 4f - 6f
        val rows = OneBoxRules.tileRows(count, if (widest * 0.84f <= quarter) 4 else 3)
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            var i = 0
            for (row in rows) {
                val first = i
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (n in first until first + row) {
                        val choice = choices.items.getOrNull(n)
                        val place = Modifier.weight(1f).fillMaxHeight()
                        if (choice != null) {
                            key(choice.id) {
                                ChoiceTile(choice.word, choice.picture, choice.kept, n, colors, choice.tag, choice.onPick, place)
                            }
                        } else {
                            ChoiceTile(
                                word = "Back",
                                picture = BoxPicture.Symbol(Icons.AutoMirrored.Rounded.ArrowBack),
                                kept = false,
                                place = n,
                                colors = colors,
                                tag = "persona_back_to_reply_chip",
                                onPick = { choices.onBack?.invoke() },
                                modifier = place
                            )
                        }
                    }
                }
                i += row
            }
        }
    }
}

@Composable
private fun ChoiceTile(
    word: String,
    picture: BoxPicture,
    kept: Boolean,
    place: Int,
    colors: OneBoxColors,
    tag: String,
    onPick: () -> Unit,
    modifier: Modifier
) {
    val tap = rememberShortTap()
    val corner by animateDpAsState(if (tap.down) 14.dp else 20.dp, RapchaMotion.bounce(350), label = "tile_corner")
    val scale by animateFloatAsState(if (tap.down) 0.95f else 1f, RapchaMotion.bounce(350), label = "tile_scale")
    val come = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(place * 25L)
        come.animateTo(1f, RapchaMotion.smooth(300))
    }
    Box(
        modifier
            .heightIn(min = 70.dp)
            .graphicsLayer {
                alpha = come.value
                translationY = (come.value - 1f) * 8.dp.toPx()
                scaleX = scale
                scaleY = scale
            }
            .background(colors.tile, RoundedCornerShape(corner))
            .shortTap(tap, after = 0L, label = word, onClick = onPick)
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BoxPictureView(picture, 28.dp, colors.onTile)
            WholeWords(word, TILE_WORD, colors.onTile)
        }
        if (kept) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(7.dp)
                    .size(9.dp)
                    .background(colors.main, CircleShape)
            )
        }
    }
}

// ───────────────────────────── the answer ─────────────────────────────

@Composable
internal fun ColumnScope.AnswerTray(
    choices: BoxChoices?,
    state: TelescopeActionUiState,
    colors: OneBoxColors,
    reading: AnswerReader.Reading?,
    onRetry: () -> Unit,
    onCopy: (String) -> Unit,
    onListen: ((String) -> Unit)?,
    onInsert: (String) -> Unit,
    tight: Boolean,
    onWordsAt: (Float) -> Unit
) {
    // With very little room everything scrolls together, so every button can be reached.
    val page = rememberScrollState()
    if (tight) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(page)) {
            AnswerParts(
                choices, state, colors, reading, onRetry, onCopy, onListen, onInsert, page,
                textRoom = Modifier, isPage = true, onWordsAt = onWordsAt
            )
        }
    } else {
        AnswerParts(
            choices, state, colors, reading, onRetry, onCopy, onListen, onInsert, page,
            textRoom = Modifier.weight(1f, fill = false), isPage = false, onWordsAt = onWordsAt
        )
    }
}

/**
 * @param scroll scrolls the words, or everything when [isPage]
 * @param textRoom the words take the room that the buttons leave
 */
@Composable
private fun AnswerParts(
    choices: BoxChoices?,
    state: TelescopeActionUiState,
    colors: OneBoxColors,
    reading: AnswerReader.Reading?,
    onRetry: () -> Unit,
    onCopy: (String) -> Unit,
    onListen: ((String) -> Unit)?,
    onInsert: (String) -> Unit,
    scroll: ScrollState,
    textRoom: Modifier,
    isPage: Boolean,
    onWordsAt: (Float) -> Unit
) {
    if (choices != null && choices.items.isNotEmpty()) ChoiceChips(choices, colors)
    val text = state.resultText
    val error = state.errorMessage
    when {
        error != null -> ProblemText(error, colors, if (isPage) textRoom else textRoom.verticalScroll(scroll))
        text.isNullOrEmpty() -> Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .testTag("telescope_result_loading")
        ) { WritingLines(colors.onTray, Modifier.fillMaxWidth().height(75.dp)) }
        else -> AnswerText(
            text = text,
            writing = state.isLoading,
            reading = reading?.takeIf { it.text == text },
            colors = colors,
            scroll = scroll,
            isPage = isPage,
            modifier = textRoom.onGloballyPositioned { onWordsAt(it.positionInWindow().y) }
        )
    }
    if (error != null) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.End) {
            RapchaPill(
                text = "Try again",
                icon = Icons.Rounded.Refresh,
                style = PillStyle.Main,
                after = 0L,
                onClick = onRetry,
                modifier = Modifier.testTag("telescope_result_retry")
            )
        }
    } else {
        AnswerButtons(
            text = text.orEmpty(),
            busy = state.isLoading || text.isNullOrEmpty(),
            isRead = reading != null && reading.text == text,
            colors = colors,
            onRetry = onRetry,
            onCopy = onCopy,
            onListen = onListen,
            onInsert = onInsert
        )
    }
}

/** The same choices, now small. The chosen one shows its word. */
@Composable
private fun ChoiceChips(choices: BoxChoices, colors: OneBoxColors) {
    val scroll = rememberScrollState()
    val chosen = choices.items.firstOrNull { it.chosen }?.id
    var chosenAt by remember { mutableFloatStateOf(-1f) }
    val density = LocalDensity.current
    LaunchedEffect(chosen, chosenAt >= 0f) {
        if (chosenAt >= 0f) scroll.animateScrollTo(max(0, (chosenAt - with(density) { 60.dp.toPx() }).toInt()), RapchaMotion.smooth(300))
    }
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(scroll)
            .padding(horizontal = 10.dp)
            .testTag(choices.tag),
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        if (choices.onBack != null) {
            ChoiceChip(
                word = "Back",
                picture = BoxPicture.Symbol(Icons.AutoMirrored.Rounded.ArrowBack),
                chosen = false,
                kept = false,
                colors = colors,
                tag = "persona_back_to_reply_chip",
                onPick = { choices.onBack.invoke() }
            )
        }
        for (choice in choices.items) {
            key(choice.id) {
                ChoiceChip(
                    word = choice.word,
                    picture = choice.picture,
                    chosen = choice.chosen,
                    kept = choice.kept,
                    colors = colors,
                    tag = choice.tag,
                    onPick = choice.onPick,
                    modifier = if (choice.chosen) Modifier.onPlaced { chosenAt = it.positionInParent().x } else Modifier
                )
            }
        }
    }
}

@Composable
private fun ChoiceChip(
    word: String,
    picture: BoxPicture,
    chosen: Boolean,
    kept: Boolean,
    colors: OneBoxColors,
    tag: String,
    onPick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tap = rememberShortTap()
    val scale by animateFloatAsState(if (tap.down) 0.93f else 1f, RapchaMotion.bounce(350), label = "chip_scale")
    val box by animateColorAsState(if (chosen) colors.main else colors.tile, RapchaMotion.smooth(220), label = "chip_box")
    val ink by animateColorAsState(if (chosen) colors.onMain else colors.onTile, RapchaMotion.smooth(220), label = "chip_ink")
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(box, RoundedCornerShape(15.dp))
            .shortTap(tap, after = 0L, label = word, onClick = onPick)
            .semantics { if (!chosen) contentDescription = word }
            .testTag(tag)
    ) {
        Row(
            Modifier
                .height(40.dp)
                .widthIn(min = 42.dp)
                .animateContentSize(RapchaMotion.smooth(260))
                .padding(start = if (chosen) 10.dp else 9.dp, end = if (chosen) 13.dp else 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally)
        ) {
            BoxPictureView(picture, 24.dp, ink)
            if (chosen) {
                Text(word, style = RapchaType.Button.copy(fontSize = 15.sp), color = ink, maxLines = 1, softWrap = false)
            }
        }
        if (kept && !chosen) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .size(8.dp)
                    .background(colors.main, CircleShape)
            )
        }
    }
}

@Composable
private fun ProblemText(words: String, colors: OneBoxColors, modifier: Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CookieIcon(
            icon = Icons.Rounded.PriorityHigh,
            size = COOKIE,
            container = colors.clear,
            content = colors.onClear
        )
        Text(words, style = RapchaType.Row, color = colors.onTray, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun AnswerText(
    text: String,
    writing: Boolean,
    reading: AnswerReader.Reading?,
    colors: OneBoxColors,
    scroll: ScrollState,
    isPage: Boolean,
    modifier: Modifier
) {
    var lines by remember { mutableStateOf<TextLayoutResult?>(null) }
    val density = LocalDensity.current
    LaunchedEffect(text, writing) {
        if (writing && !isPage && scroll.maxValue > 0) scroll.scrollTo(scroll.maxValue)
    }
    // While it is read out loud, the lit word stays in view.
    LaunchedEffect(reading?.from) {
        val from = reading?.from ?: return@LaunchedEffect
        val page = lines ?: return@LaunchedEffect
        if (from >= page.layoutInput.text.length || scroll.maxValue == 0) return@LaunchedEffect
        val goal = page.getLineTop(page.getLineForOffset(from)) - with(density) { 26.dp.toPx() }
        scroll.animateScrollTo(goal.toInt().coerceIn(0, scroll.maxValue), RapchaMotion.smooth(300))
    }
    Column(
        modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .then(
                if (isPage) {
                    Modifier
                } else {
                    Modifier
                        .heightIn(min = 25.dp, max = 420.dp)
                        .softEnd(scroll)
                        .verticalScroll(scroll)
                }
            )
            .padding(horizontal = 13.dp)
    ) {
        Text(
            text = text,
            style = RapchaType.Body.copy(lineHeight = 25.sp),
            color = colors.onTray,
            onTextLayout = { lines = it },
            modifier = Modifier
                .drawBehind { if (reading != null) lightUp(lines, reading.from, reading.to, colors.marker) }
                .testTag("telescope_result_text")
        )
        if (writing) {
            WritingWave(
                color = colors.onTray,
                modifier = Modifier
                    .padding(top = 6.dp, bottom = 2.dp)
                    .testTag("telescope_streaming_skeleton_tail")
            )
        }
    }
}

/** A soft light behind the word that is being read. */
private fun DrawScope.lightUp(page: TextLayoutResult?, from: Int, to: Int, color: Color) {
    if (page == null) return
    val end = min(to, page.layoutInput.text.length)
    if (from < 0 || from >= end) return
    val round = CornerRadius(5.dp.toPx())
    val air = 2.dp.toPx()
    for (line in page.getLineForOffset(from)..page.getLineForOffset(end - 1)) {
        val first = page.getBoundingBox(max(from, page.getLineStart(line)))
        val last = page.getBoundingBox(min(end, page.getLineEnd(line, visibleEnd = true)).coerceAtLeast(1) - 1)
        val left = min(first.left, last.left) - air
        val right = max(first.right, last.right) + air
        val top = page.getLineTop(line) + 1.dp.toPx()
        drawRoundRect(color, Offset(left, top), Size(right - left, page.getLineBottom(line) - top - 1.dp.toPx()), round)
    }
}

/** When there is more text below, the last line fades out. */
private fun Modifier.softEnd(scroll: ScrollState): Modifier = this
    .graphicsLayer { compositingStrategy = if (scroll.canScrollForward) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
    .drawWithContent {
        drawContent()
        if (scroll.canScrollForward) {
            val f = (1f - 30.dp.toPx() / size.height).coerceIn(0f, 0.99f)
            drawRect(Brush.verticalGradient(f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
        }
    }

@Composable
private fun AnswerButtons(
    text: String,
    busy: Boolean,
    isRead: Boolean,
    colors: OneBoxColors,
    onRetry: () -> Unit,
    onCopy: (String) -> Unit,
    onListen: ((String) -> Unit)?,
    onInsert: (String) -> Unit
) {
    val seen by animateFloatAsState(if (busy) 0.35f else 1f, RapchaMotion.smooth(200), label = "answer_buttons")
    var copied by remember { mutableIntStateOf(0) }
    var showCheck by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied > 0) {
            showCheck = true
            delay(1_300)
            showCheck = false
        }
    }
    val turn = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .graphicsLayer { alpha = seen }
    ) {
        // On a small phone everything gets a little smaller, so no word is ever cut.
        val narrow = maxWidth < 270.dp
        val size = if (narrow) 40.dp else COOKIE
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (busy) Modifier.testTag("telescope_streaming_action_skeleton") else Modifier),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (narrow) 4.dp else 6.dp)
        ) {
            AnswerButton(
                icon = Icons.Rounded.Refresh,
                label = "Make a new one",
                size = size,
                box = colors.tile,
                ink = colors.onTile,
                enabled = !busy,
                tag = "telescope_result_retry",
                iconModifier = Modifier.graphicsLayer { rotationZ = turn.value },
                onTap = {
                    // The arrow goes round once, like the real thing. Then the new answer is written.
                    scope.launch {
                        turn.snapTo(0f)
                        turn.animateTo(360f, RapchaMotion.smooth(420))
                        turn.snapTo(0f)
                        onRetry()
                    }
                }
            )
            AnswerButton(
                icon = if (showCheck) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                label = "Copy",
                size = size,
                box = colors.tile,
                ink = colors.onTile,
                enabled = !busy,
                tag = "telescope_result_copy",
                onTap = {
                    copied++
                    onCopy(text)
                }
            )
            if (onListen != null) {
                AnswerButton(
                    icon = if (isRead) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp,
                    label = if (isRead) "Stop" else "Listen",
                    size = size,
                    box = if (isRead) colors.main else colors.tile,
                    ink = if (isRead) colors.onMain else colors.onTile,
                    enabled = !busy,
                    tag = "telescope_result_listen",
                    onTap = { onListen(text) }
                )
            }
            Spacer(Modifier.weight(1f))
            RapchaPill(
                text = "Insert",
                icon = RapchaIcons.PutIn,
                style = PillStyle.Main,
                after = 0L,
                enabled = true,
                onClick = { if (!busy) onInsert(text) },
                modifier = if (busy) Modifier else Modifier.testTag("telescope_result_insert")
            )
        }
    }
}

@Composable
private fun AnswerButton(
    icon: ImageVector,
    label: String,
    size: Dp,
    box: Color,
    ink: Color,
    enabled: Boolean,
    tag: String,
    onTap: () -> Unit,
    iconModifier: Modifier = Modifier
) {
    val tap = rememberShortTap()
    val back by animateColorAsState(box, RapchaMotion.smooth(200), label = "answer_button_box")
    CookieIcon(
        icon = null,
        size = size,
        container = back,
        tilt = tap.down,
        modifier = Modifier
            .shortTap(tap, after = 0L, enabled = enabled, label = label, onClick = onTap)
            .testTag(tag)
    ) {
        Icon(icon, contentDescription = label, tint = ink, modifier = iconModifier.size(24.dp))
    }
}

/** Three lines that are written by an invisible pen, again and again, until the answer is there. */
@Composable
private fun WritingLines(color: Color, modifier: Modifier = Modifier) {
    val clock = rememberWallClockElapsedMs(active = true)
    val path = remember { Path() }
    Canvas(modifier) {
        val t = (clock() % WRITING_ROUND_MS).toFloat()
        val leave = ((WRITING_ROUND_MS - t) / 220f).coerceIn(0f, 1f)
        val wave = 21.dp.toPx()
        val high = 3.dp.toPx()
        val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val start = 2.dp.toPx()
        for (line in 0..2) {
            val part = ((t - line * 220f) / 900f).coerceIn(0f, 1f)
            if (part <= 0f) continue
            val eased = part * part * (3f - 2f * part)
            val long = (size.width - 2 * start) * if (line == 2) 0.62f else 1f
            val y = size.height / 2f + (line - 1) * size.height / 4.4f
            path.rewind()
            path.moveTo(start, y)
            var x = 0f
            while (x < long) {
                x = min(long, x + wave / 8f)
                path.lineTo(start + x, y + sin(x / wave * 2f * PI.toFloat()) * high)
            }
            clipRect(right = start + long * eased + stroke.width) {
                drawPath(path, color, alpha = leave, style = stroke)
            }
        }
    }
}

private const val WRITING_ROUND_MS = 1_900L

// ───────────────────────────── the picked messages ─────────────────────────────

/** Every picked message in the order it was tapped. ✕ takes one away, Clear takes all away. */
@Composable
internal fun ColumnScope.PickedTray(
    items: List<SelectedMessageItem>,
    colors: OneBoxColors,
    onRemove: (String) -> Unit,
    onClear: () -> Unit
) {
    Column(
        Modifier
            .weight(1f, fill = false)
            .padding(horizontal = 10.dp)
            .clip(RoundedCornerShape(18.dp))
            .verticalScroll(rememberScrollState())
            .testTag("multiselect_selected_list_card"),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        items.forEachIndexed { i, item ->
            key(item.id) { PickedRow(i, items.size, item, colors, onRemove) }
        }
    }
    RapchaPill(
        text = "Clear",
        icon = Icons.Rounded.Delete,
        style = PillStyle.Skip,
        after = 0L,
        onClick = onClear,
        modifier = Modifier
            .padding(start = 10.dp, top = 9.dp)
            .testTag("multiselect_clear_all")
    )
}

@Composable
private fun PickedRow(
    place: Int,
    count: Int,
    item: SelectedMessageItem,
    colors: OneBoxColors,
    onRemove: (String) -> Unit
) {
    val tap = rememberShortTap()
    val scope = rememberCoroutineScope()
    val stay = remember { Animatable(1f) }
    var leaving by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .glideWhenMoved()
            .graphicsLayer {
                alpha = stay.value
                scaleY = 0.7f + 0.3f * stay.value
            }
            .heightIn(min = 48.dp)
            .background(colors.tile, connectedShape(place, count, big = 18.dp, small = 8.dp))
            .padding(start = 9.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        CookieIcon(icon = null, size = 30.dp, container = Color(colors.many.on)) {
            Text(
                text = (place + 1).toString(),
                style = RapchaType.Button.copy(fontSize = if (place < 99) 15.sp else 12.sp, lineHeight = 18.sp),
                color = Color(colors.many.onOn),
                maxLines = 1,
                softWrap = false
            )
        }
        Text(
            text = item.text,
            style = RapchaType.Soft.copy(lineHeight = 20.sp),
            color = colors.onTile,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(
            Modifier
                .size(44.dp)
                .shortTap(tap, after = 0L, enabled = !leaving, label = "Take away") {
                    leaving = true
                    scope.launch {
                        stay.animateTo(0f, RapchaMotion.smooth(200))
                        onRemove(item.id)
                    }
                }
                .testTag("multiselect_remove_item_${item.id}"),
            contentAlignment = Alignment.Center
        ) {
            CookieIcon(
                icon = Icons.Rounded.Close,
                contentDescription = "Take away",
                size = 38.dp,
                iconSize = 20.dp,
                container = colors.cookie,
                content = colors.text,
                tilt = tap.down
            )
        }
    }
}

/** A row that moves up because another one left glides there. It never jumps. */
private fun Modifier.glideWhenMoved(): Modifier = composed {
    val scope = rememberCoroutineScope()
    var shift by remember { mutableFloatStateOf(0f) }
    val last = remember { floatArrayOf(Float.NaN) }
    onPlaced { at ->
        val y = at.positionInParent().y
        val before = last[0]
        last[0] = y
        if (!before.isNaN() && before != y) {
            val from = shift + before - y
            shift = from
            scope.launch {
                animate(from, 0f, animationSpec = RapchaMotion.smooth(260)) { value, _ -> shift = value }
            }
        }
    }.graphicsLayer { translationY = shift }
}
