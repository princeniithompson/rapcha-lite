package com.princeniithompson.rapcha.ui.expressive

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.service.floating.FailedDictationRetryManager
import com.princeniithompson.rapcha.service.floating.FailedDictationRetryManager.PendingRetryDictation
import com.princeniithompson.rapcha.service.floating.FailedTalkPlayer
import com.princeniithompson.rapcha.service.floating.FailedTalkRunner
import com.princeniithompson.rapcha.service.floating.FailedTalkTrash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Date

/*
 * Everything the user sees of Retry:
 *  - RetryPill      the small box next to the bubble (outside the app)
 *  - RetryTalkList  the list that opens from it (outside the app)
 *  - FailedTalksCard  the card on Home (inside the app)
 *
 * Do not change sizes, colours, words or timings here. They match the approved design.
 */

/**
 * How see-through the two boxes OUTSIDE the app are. 1f = solid, 0f = invisible.
 * Only the box behind is see-through. Words, pictures and buttons stay solid, so they are easy to read.
 * The list has more words, so it is a little more solid than the pill.
 */
object RetryGlass {
    const val PILL = 0.70f
    const val LIST = 0.86f
}

enum class RetryPhase { Failed, Typing, Problem, Ready }

private val PillShape = RoundedCornerShape(30.dp)
private val TurnEasing = CubicBezierEasing(0.2f, 0.7f, 0.3f, 1f)

// ───────────────────────────── THE PILL ─────────────────────────────

@Composable
fun RetryPill(
    phase: RetryPhase,
    count: Int,
    problem: String,
    onRetry: () -> Unit,
    onSeeAll: () -> Unit,
    onPaste: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = MaterialTheme.colorScheme
    // The box slides open first, then what is inside comes in softly.
    val inside = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(150)
        inside.animateTo(1f, RapchaMotion.smooth(340))
    }
    // No shadow here: a shadow would shine through a see-through box and make it look dirty.
    Row(
        modifier = modifier
            .height(60.dp)
            .background(c.surface.copy(alpha = RetryGlass.PILL), PillShape)
            .border(1.dp, c.onSurface.copy(alpha = 0.12f), PillShape)
            .graphicsLayer {
                alpha = inside.value
                translationX = 12.dp.toPx() * (1f - inside.value)
            }
            .padding(start = 10.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val turn = rememberClickTurn(phase == RetryPhase.Typing)
        when (phase) {
            RetryPhase.Failed -> CountedCloud(count)
            RetryPhase.Problem -> CountedCloud(1)
            RetryPhase.Typing -> TurningCookie(turn, 42.dp)
            RetryPhase.Ready -> DoneCookie(42.dp)
        }
        when (phase) {
            RetryPhase.Failed ->
                if (count > 1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        StrongButton("Retry", Icons.Rounded.Refresh, onRetry, rightCorner = 7.dp)
                        ArrowPart(onSeeAll)
                    }
                } else {
                    StrongButton("Retry", Icons.Rounded.Refresh, onRetry)
                }
            RetryPhase.Typing -> TypingBar(turn)
            RetryPhase.Problem ->
                Text(
                    problem,
                    style = RapchaType.Row,
                    color = c.onSurface,
                    maxLines = 1,
                    modifier = Modifier.padding(end = 12.dp)
                )
            RetryPhase.Ready -> StrongButton("Paste", Icons.Rounded.ContentPaste, onPaste, good = true)
        }
    }
}

/** Cloud with a line through it, and a small red number when more than one talk waits. */
@Composable
private fun CountedCloud(count: Int, size: Dp = 42.dp) {
    val c = MaterialTheme.colorScheme
    Box {
        CookieIcon(
            Icons.Rounded.CloudOff,
            size = size,
            iconSize = 22.dp,
            container = c.errorContainer,
            content = c.error
        )
        if (count > 1) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 5.dp, y = (-5).dp)
                    .size(20.dp)
                    .background(c.error, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(count.toString(), style = RapchaType.Small, color = c.onError, maxLines = 1)
            }
        }
    }
}

/** Turns gently, slows down, then clicks back, again and again. Never a constant spin. */
@Composable
private fun rememberClickTurn(running: Boolean): Animatable<Float, *> {
    val turn = remember { Animatable(0f) }
    LaunchedEffect(running) {
        turn.snapTo(0f)
        while (running) {
            turn.animateTo(80f, tween(1_100, easing = TurnEasing))
            turn.animateTo(0f, tween(280, easing = RapchaMotion.Bounce))
        }
    }
    return turn
}

@Composable
private fun TurningCookie(turn: Animatable<Float, *>, size: Dp) {
    val c = MaterialTheme.colorScheme
    CookieIcon(
        Icons.Rounded.Refresh,
        size = size,
        iconSize = 22.dp,
        container = c.primaryContainer,
        content = c.onPrimaryContainer,
        modifier = Modifier.graphicsLayer { rotationZ = turn.value }
    )
}

/** The long animation: it lifts, turns, and shows a green check. */
@Composable
private fun DoneCookie(size: Dp, onFinished: () -> Unit = {}) {
    val action = rememberLongAction()
    LaunchedEffect(Unit) { action.play(success = true, onFinished = onFinished) }
    LongCookie(
        action = action,
        icon = Icons.Rounded.Check,
        size = size,
        iconSize = 22.dp,
        shape = SquareCookie,
        container = MaterialTheme.colorScheme.primaryContainer,
        content = MaterialTheme.colorScheme.onPrimaryContainer
    )
}

@Composable
private fun TypingBar(turn: Animatable<Float, *>) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.width(92.dp)) {
        Text("Typing", style = RapchaType.Row, color = c.onSurface, maxLines = 1)
        Box(
            Modifier
                .padding(top = 6.dp)
                .fillMaxWidth()
                .height(6.dp)
                .background(c.primaryContainer, CircleShape)
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth((turn.value / 80f).coerceIn(0f, 1f))
                    .background(c.primary, CircleShape)
            )
        }
    }
}

/** Red for Retry, green (the app colour) for Paste. Squares up a little when pressed. */
@Composable
private fun StrongButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    good: Boolean = false,
    height: Dp = 44.dp,
    rightCorner: Dp = 22.dp
) {
    val c = MaterialTheme.colorScheme
    val tap = rememberShortTap()
    val left by animateDpAsState(if (tap.down) 14.dp else 22.dp, RapchaMotion.smooth(180), label = "retry_left")
    val right by animateDpAsState(if (tap.down) 14.dp else rightCorner, RapchaMotion.smooth(180), label = "retry_right")
    val ink = if (good) c.onPrimary else c.onError
    Row(
        modifier = modifier
            .height(height)
            .background(
                if (good) c.primary else c.error,
                RoundedCornerShape(topStart = left, bottomStart = left, topEnd = right, bottomEnd = right)
            )
            .shortTap(tap, after = 120L, onClick = onClick)
            .padding(start = 13.dp, end = if (rightCorner < 22.dp) 12.dp else 17.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
        Text(text, style = RapchaType.Button, color = ink, maxLines = 1, softWrap = false)
    }
}

/**
 * Opens the list. The button itself stays still. Only the small arrow glides down and a new one
 * follows it, slowly and without a bounce, so the user sees that there is more below.
 */
@Composable
private fun ArrowPart(onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val tap = rememberShortTap()
    val glide = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(1_100)
        while (true) {
            glide.animateTo(1f, tween(900, easing = LinearEasing))
            // The second arrow now stands where the first one started, so this is not visible.
            glide.snapTo(0f)
            delay(2_500)
        }
    }
    val left by animateDpAsState(if (tap.down) 14.dp else 7.dp, RapchaMotion.smooth(180), label = "arrow_left")
    val right by animateDpAsState(if (tap.down) 14.dp else 22.dp, RapchaMotion.smooth(180), label = "arrow_right")
    val shape = RoundedCornerShape(topStart = left, bottomStart = left, topEnd = right, bottomEnd = right)
    Box(
        modifier = Modifier
            .size(width = 42.dp, height = 44.dp)
            .clip(shape)
            .background(c.error)
            .shortTap(tap, after = 120L, label = "See all failed talks", onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Rounded.KeyboardArrowDown,
            contentDescription = "See all failed talks",
            tint = c.onError,
            modifier = Modifier
                .graphicsLayer {
                    translationY = 20.dp.toPx() * glideEase(glide.value, 0f, 1f)
                    alpha = 1f - glideEase(glide.value, 0f, 0.5f)
                }
                .size(26.dp)
        )
        Icon(
            Icons.Rounded.KeyboardArrowDown,
            contentDescription = null,
            tint = c.onError,
            modifier = Modifier
                .graphicsLayer {
                    translationY = 20.dp.toPx() * (glideEase(glide.value, 0f, 1f) - 1f)
                    alpha = glideEase(glide.value, 0.39f, 1f)
                }
                .size(26.dp)
        )
    }
}

/** Slow start, slow end, for the part of the glide between [from] and [to]. */
private fun glideEase(t: Float, from: Float, to: Float): Float {
    val x = ((t - from) / (to - from)).coerceIn(0f, 1f)
    return if (x < 0.5f) 4f * x * x * x else 1f - 4f * (1f - x) * (1f - x) * (1f - x)
}

// ───────────────────────────── THE LIST OUTSIDE THE APP ─────────────────────────────

/** Every failed talk on its own line. The user picks one, and only that one is typed and pasted. */
@Composable
fun RetryTalkList(
    maxRowsHeight: Dp,
    onClose: () -> Unit,
    onPaste: (talkId: String, text: String) -> Unit,
    onAllGone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val talks by FailedDictationRetryManager.talks.collectAsState()
    val typed by FailedDictationRetryManager.typed.collectAsState()
    val known = rememberKnownTalks(talks)
    val shown = known.filter { k -> k.id in typed || talks.any { it.id == k.id } }

    LaunchedEffect(shown.isEmpty()) { if (shown.isEmpty()) onAllGone() }

    Column(
        modifier = modifier
            .background(c.surface.copy(alpha = RetryGlass.LIST), RoundedCornerShape(28.dp))
            .border(1.dp, c.onSurface.copy(alpha = 0.12f), RoundedCornerShape(28.dp))
            .padding(top = 6.dp, bottom = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                when (talks.size) {
                    0 -> "All typed"
                    1 -> "1 failed talk"
                    else -> "${talks.size} failed talks"
                },
                style = RapchaType.Row,
                color = c.onSurface,
                modifier = Modifier.weight(1f)
            )
            IconTap(
                icon = Icons.Rounded.KeyboardArrowUp,
                label = "Close the list",
                container = c.error,
                ink = c.onError,
                shape = CircleShape,
                onClick = onClose
            )
        }
        Column(
            Modifier
                .heightIn(max = maxRowsHeight)
                .verticalScroll(rememberScrollState())
        ) {
            shown.forEach { talk ->
                key(talk.id) {
                    val text = typed[talk.id]
                    TalkRow(
                        talk = talk,
                        typedText = text,
                        onRetry = { FailedTalkRunner.retry(context, talk.id, "list", copy = true) },
                        onPaste = { if (text != null) onPaste(talk.id, text) },
                        onDelete = null,
                        onDoneShown = {}
                    )
                }
            }
        }
    }
}

// ───────────────────────────── THE CARD ON HOME ─────────────────────────────

/**
 * Shows nothing when no talk failed. Put it FIRST in the Home list and leave it there.
 *
 * It is always at least 1 dp high. A list skips a part with no height at all, and then the card
 * would grow above the screen, where nobody sees it.
 */
@Composable
fun FailedTalksCard(modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val snack = LocalRapchaSnack.current
    val talks by FailedDictationRetryManager.talks.collectAsState()
    val typed by FailedDictationRetryManager.typed.collectAsState()
    val allRunning by FailedTalkRunner.allRunning.collectAsState()
    val known = rememberKnownTalks(talks)
    val finished = remember { mutableStateListOf<String>() }

    fun stays(t: PendingRetryDictation) =
        talks.any { it.id == t.id } || (t.id in typed && t.id !in finished)

    fun delete(talk: PendingRetryDictation) {
        if (!FailedTalkTrash.delete(context, talk)) return
        snack.show(
            text = "Deleted",
            icon = Icons.Rounded.Delete,
            kind = SnackKind.Removed,
            action = "Undo",
            onAction = { FailedTalkTrash.undo(context, talk) }
        )
    }

    Box(Modifier.fillMaxWidth().heightIn(min = 1.dp)) {
        AnimatedVisibility(
            visible = known.any { stays(it) },
            enter = fadeIn(tween(200)) + expandVertically(RapchaMotion.smooth(300)),
            exit = shrinkVertically(tween(320)) + fadeOut(tween(200))
        ) {
            FailedTalksCardBody(modifier, talks, typed, allRunning, known, ::stays, ::delete) { id ->
                finished.add(id)
                snack.show("Typed")
            }
        }
    }
}

@Composable
private fun FailedTalksCardBody(
    modifier: Modifier,
    talks: List<PendingRetryDictation>,
    typed: Map<String, String>,
    allRunning: Boolean,
    known: List<PendingRetryDictation>,
    stays: (PendingRetryDictation) -> Boolean,
    onDelete: (PendingRetryDictation) -> Unit,
    onDoneShown: (String) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(c.surface, RoundedCornerShape(24.dp))
            .padding(bottom = 6.dp)
            .testTag("home_retry_dictation_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            CountedCloud(talks.size, size = 44.dp)
            Text(
                when {
                    talks.size > 1 -> "Failed talks"
                    talks.isEmpty() && known.any { it.id in typed && stays(it) } -> "All typed"
                    else -> "Failed talk"
                },
                style = RapchaType.Row,
                color = c.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (talks.size > 1 && !allRunning) {
                StrongButton(
                    text = "Retry all",
                    icon = Icons.Rounded.Refresh,
                    onClick = { FailedTalkRunner.retryAll(context, "home_all") },
                    height = 40.dp,
                    modifier = Modifier.testTag("home_retry_all_button")
                )
            }
        }
        known.toList().forEach { talk ->
            key(talk.id) {
                AnimatedVisibility(
                    visible = stays(talk),
                    enter = fadeIn(tween(200)) + expandVertically(RapchaMotion.smooth(300)),
                    exit = shrinkVertically(tween(320)) + fadeOut(tween(200))
                ) {
                    TalkRow(
                        talk = talk,
                        typedText = typed[talk.id],
                        onRetry = { FailedTalkRunner.retry(context, talk.id, "home", copy = true) },
                        onPaste = null,
                        onDelete = { onDelete(talk) },
                        onDoneShown = { onDoneShown(talk.id) }
                    )
                }
            }
        }
    }
}

// ───────────────────────────── ONE TALK ─────────────────────────────

@Composable
private fun TalkRow(
    talk: PendingRetryDictation,
    typedText: String?,
    onRetry: () -> Unit,
    onPaste: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onDoneShown: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val busy by FailedTalkRunner.busy.collectAsState()
    val retryingId by FailedDictationRetryManager.retryingId.collectAsState()
    val problem by FailedTalkRunner.problem.collectAsState()
    val playingId by FailedTalkPlayer.playingId.collectAsState()
    val face = rememberAppFace(talk.appPackage)
    var shakes by remember { mutableIntStateOf(0) }

    val words = problem?.takeIf { it.talkId == talk.id }?.words
    val phase = when {
        typedText != null -> RetryPhase.Ready
        talk.id in busy || retryingId == talk.id -> RetryPhase.Typing
        words != null -> RetryPhase.Problem
        else -> RetryPhase.Failed
    }
    LaunchedEffect(words) { if (words != null) shakes++ }
    LaunchedEffect(phase) {
        if (phase == RetryPhase.Typing && playingId == talk.id) FailedTalkPlayer.stop()
    }
    val turn = rememberClickTurn(phase == RetryPhase.Typing)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .shakeOn(shakes)
            .heightIn(min = 64.dp)
            .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (face.picture != null) {
            Image(face.picture, contentDescription = null, modifier = Modifier.size(40.dp))
        } else {
            CookieIcon(Icons.Rounded.Mic, size = 40.dp, iconSize = 20.dp)
        }

        Column(Modifier.weight(1f)) {
            when {
                phase == RetryPhase.Problem ->
                    Text(words.orEmpty(), style = RapchaType.Row, color = c.error)
                phase == RetryPhase.Ready && onPaste != null ->
                    Text(
                        typedText.orEmpty(),
                        style = RapchaType.Soft,
                        color = c.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                else -> {
                    Text(
                        face.name ?: "Talk",
                        style = RapchaType.Row,
                        color = c.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        talkLine(context, talk),
                        style = RapchaType.Small,
                        color = c.onSurfaceVariant,
                        maxLines = 2
                    )
                }
            }
        }

        when {
            phase == RetryPhase.Ready && onPaste != null ->
                StrongButton("Paste", Icons.Rounded.ContentPaste, onPaste, good = true, height = 40.dp)
            phase == RetryPhase.Ready ->
                Box(Modifier.size(44.dp), Alignment.Center) { DoneCookie(40.dp, onDoneShown) }
            phase == RetryPhase.Typing ->
                Box(Modifier.size(44.dp), Alignment.Center) { TurningCookie(turn, 40.dp) }
            else -> Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                val playing = playingId == talk.id
                IconTap(
                    icon = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    label = if (playing) "Stop" else "Hear this talk",
                    container = c.primaryContainer,
                    ink = c.onPrimaryContainer,
                    onClick = { FailedTalkPlayer.toggle(talk) }
                )
                if (onDelete != null) {
                    IconTap(
                        icon = Icons.Rounded.Delete,
                        label = "Delete this talk",
                        container = c.surfaceContainerHigh,
                        ink = c.onSurface,
                        onClick = onDelete
                    )
                }
                IconTap(
                    icon = Icons.Rounded.Refresh,
                    label = "Retry this talk",
                    container = c.error,
                    ink = c.onError,
                    modifier = Modifier.testTag("home_retry_dictation_button"),
                    onClick = onRetry
                )
            }
        }
    }
}

/** A 40 dp cookie button with a 44 dp touch area. */
@Composable
private fun IconTap(
    icon: ImageVector,
    label: String,
    container: Color,
    ink: Color,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = SquareCookie,
    onClick: () -> Unit
) {
    val tap = rememberShortTap()
    Box(
        modifier = modifier
            .size(44.dp)
            .semantics { contentDescription = label }
            .shortTap(tap, after = 120L, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        CookieIcon(
            icon,
            size = 40.dp,
            iconSize = 22.dp,
            shape = shape,
            container = container,
            content = ink,
            tilt = tap.down
        )
    }
}

/** Keeps a talk's place in the list while it is being finished, even after it left the saved talks. */
@Composable
private fun rememberKnownTalks(talks: List<PendingRetryDictation>): List<PendingRetryDictation> {
    val known = remember { mutableStateListOf<PendingRetryDictation>().apply { addAll(talks) } }
    LaunchedEffect(talks) {
        talks.reversed().forEach { t -> if (known.none { it.id == t.id }) known.add(0, t) }
    }
    return known
}

private class AppFace(val name: String?, val picture: ImageBitmap?)

/** Name and real picture of the app the user was typing in. */
@Composable
private fun rememberAppFace(appPackage: String?): AppFace {
    val context = LocalContext.current
    val face by produceState(AppFace(null, null), appPackage) {
        if (appPackage != null) {
            value = withContext(Dispatchers.IO) { loadAppFace(context.applicationContext ?: context, appPackage) }
        }
    }
    return face
}

private fun loadAppFace(context: Context, appPackage: String): AppFace {
    val pm = context.packageManager
    val name = runCatching {
        pm.getApplicationLabel(pm.getApplicationInfo(appPackage, 0)).toString()
    }.getOrNull()
    val picture = runCatching {
        val size = 144
        val drawable = pm.getApplicationIcon(appPackage)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bitmap))
        bitmap.asImageBitmap()
    }.getOrNull()
    return AppFace(name, picture)
}

/** "31 sec · 2:14 PM", or with the day when it was not today. */
private fun talkLine(context: Context, talk: PendingRetryDictation): String {
    val sec = talk.audioSec
    val long = if (sec < 60) "$sec sec" else "${sec / 60} min ${sec % 60} sec"
    if (talk.createdAtMs <= 0L) return long
    val date = Date(talk.createdAtMs)
    val time = DateFormat.getTimeFormat(context).format(date)
    if (DateUtils.isToday(talk.createdAtMs)) return "$long · $time"
    val day = DateUtils.formatDateTime(
        context,
        talk.createdAtMs,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR
    )
    return "$long · $day"
}
