package com.princeniithompson.rapcha.kitchen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VolunteerActivism
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth
import com.princeniithompson.rapcha.ui.expressive.Cookie12
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.FitButtons
import com.princeniithompson.rapcha.ui.expressive.LifesaverRing
import com.princeniithompson.rapcha.ui.expressive.LongCookie
import com.princeniithompson.rapcha.ui.expressive.LongPhase
import com.princeniithompson.rapcha.ui.expressive.MorphLoader
import com.princeniithompson.rapcha.ui.expressive.PillStyle
import com.princeniithompson.rapcha.ui.expressive.RapchaMotion
import com.princeniithompson.rapcha.ui.expressive.RapchaPill
import com.princeniithompson.rapcha.ui.expressive.RapchaRow
import com.princeniithompson.rapcha.ui.expressive.RapchaSheet
import com.princeniithompson.rapcha.ui.expressive.RapchaSwitch
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.connectedShape
import com.princeniithompson.rapcha.ui.expressive.rapchaTones
import com.princeniithompson.rapcha.ui.expressive.rememberLongAction
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * The pages for the link to the Kitchen: the question (yes or no), the switch in Settings, what is sent, and the news on
 * Home. Everything is made with RapchaKit, so it looks like the rest of Rapcha.
 * "Yes" and "No" look the same on purpose. Nobody is pushed.
 */

// ───────────────────────────── The picture: numbers go, words stay ─────────────────────────────

private val Throw = CubicBezierEasing(0.35f, 0f, 0.6f, 1f)

/**
 * The numbers jump from the phone into the ring, one after the other. Then the words try it too, but they stay on the
 * phone and the lock closes. It plays one time. A tap plays it again. [on] false: nothing goes out.
 */
@Composable
fun NumbersGoWordsStay(on: Boolean, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val jumps = remember { List(3) { Animatable(0f) } }
    val back = remember { Animatable(1f) }
    val words = remember { Animatable(0f) }
    val lock = remember { Animatable(0f) }
    val ring = remember { Animatable(1f) }
    val light = remember { Animatable(if (on) 1f else 0.35f) }
    var again by remember { mutableIntStateOf(0) }

    LaunchedEffect(on, again) {
        jumps.forEach { it.snapTo(0f) }
        back.snapTo(1f)
        words.snapTo(0f)
        lock.snapTo(0f)
        launch { light.animateTo(if (on) 1f else 0.35f, RapchaMotion.smooth(400)) }
        if (!on) return@LaunchedEffect
        delay(500)
        jumps.forEach { jump ->
            launch {
                jump.animateTo(1f, tween(760, easing = Throw))
                ring.snapTo(1f)
                ring.animateTo(1f, keyframes { durationMillis = 480; 1.1f at 170; 1f at 480 })
            }
            delay(430)
        }
        delay(760)
        // The words go to the edge of the phone, cannot get out, and go back.
        words.animateTo(0f, keyframes { durationMillis = 900; -5f at 220; 17f at 500; 17f at 560; -3f at 760; 0f at 900 })
        launch { lock.animateTo(1f, RapchaMotion.bounce(420)) }
        delay(260)
        // The numbers were copied, not taken away: they are still on the phone.
        back.snapTo(0f)
        jumps.forEach { it.snapTo(0f) }
        back.animateTo(1f, RapchaMotion.smooth(400))
    }

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(172.dp)
            .background(c.surface, RoundedCornerShape(28.dp))
            .clickable(remember { MutableInteractionSource() }, indication = null) { again += 1 }
            .clearAndSetSemantics {
                contentDescription = if (on) "Numbers go from the phone to Rapcha. Words stay on the phone." else "Nothing goes out of this phone."
            }
    ) {
        // On a small phone the ring gets smaller, so it never touches the phone.
        val left = maxWidth * 0.1f
        val ringSize = minOf(118.dp, maxWidth * 0.36f)
        val ringLeft = maxWidth * 0.9f - ringSize
        Box(
            Modifier
                .offset(left, 13.dp)
                .size(96.dp, 146.dp)
                .background(c.primaryContainer, RoundedCornerShape(21.dp))
                .border(4.dp, c.onSurface, RoundedCornerShape(21.dp))
        )
        LifesaverRing(
            ringSize,
            Modifier
                .offset(ringLeft, (172.dp - ringSize) / 2)
                .graphicsLayer {
                    scaleX = ring.value
                    scaleY = ring.value
                    rotationZ = (ring.value - 1f) * 70f
                    alpha = light.value
                }
        )
        Icon(
            Icons.Rounded.Chat,
            contentDescription = null,
            tint = c.primary,
            modifier = Modifier
                .offset(left + 21.dp, 21.dp)
                .size(54.dp)
                .graphicsLayer {
                    translationX = words.value * density.density
                    rotationZ = words.value * 0.25f
                }
        )
        CookieIcon(
            icon = Icons.Rounded.Lock,
            size = 32.dp,
            iconSize = 18.dp,
            shape = Cookie12,
            container = c.errorContainer,
            content = c.error,
            modifier = Modifier
                .offset(left + 62.dp, 50.dp)
                .graphicsLayer {
                    scaleX = lock.value
                    scaleY = lock.value
                }
        )
        listOf("42 talks", "0.9 sec", "40 OK").forEachIndexed { i, word ->
            val top = 83.dp + 22.dp * i
            Box(
                Modifier
                    .offset(left + 15.dp, top)
                    .size(66.dp, 19.dp)
                    .graphicsLayer {
                        val t = jumps[i].value
                        val toX = (ringLeft + ringSize / 2 - left - 48.dp).toPx()
                        val toY = (86.dp - top - 9.dp).toPx()
                        translationX = toX * t
                        translationY = 2f * t * (1f - t) * -(top + 24.dp).toPx() + t * t * toY
                        val s = 1f + 0.25f * sin(PI.toFloat() * t) - 0.55f * t * t * t
                        scaleX = s
                        scaleY = s
                        alpha = (if (t > 0.93f) 0f else back.value) * (0.3f + 0.7f * light.value)
                    }
                    .background(c.primary, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                // The words in a picture do not grow with the text size of the phone. The rows below say the same.
                Text(word, style = RapchaType.Small.copy(fontSize = with(density) { 12.dp.toSp() }, lineHeight = with(density) { 14.dp.toSp() }), color = c.onPrimary, maxLines = 1)
            }
        }
    }
}

// ───────────────────────────── The question ─────────────────────────────

/**
 * Comes one time, after the setup or after an update. Nothing goes out before "Yes".
 * The back button is no answer: the page goes away and comes back when Rapcha is opened again.
 */
@Composable
fun HelpImprovePage(onAnswer: (yes: Boolean) -> Unit, onLater: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler(onBack = onLater)
    val c = MaterialTheme.colorScheme
    val t = rapchaTones()
    var showWhat by rememberSaveable { mutableStateOf(false) }
    Box(
        modifier
            .fillMaxSize()
            .background(c.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("help_improve_page"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(Modifier.widthIn(max = AdaptiveContentMaxWidth).fillMaxSize().padding(horizontal = 18.dp)) {
            BoxWithConstraints(Modifier.weight(1f)) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "Help make Rapcha better?",
                        style = RapchaType.PageTitle.copy(lineBreak = LineBreak.Heading),
                        color = c.onBackground,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { heading() }
                    )
                    NumbersGoWordsStay(on = true)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        RapchaRow(
                            icon = Icons.Rounded.Check, title = "Phone model and numbers", line = "Sent once a day to Rapcha\u2019s maker",
                            index = 0, count = 3, cookie = t.goodBox, cookieInk = t.good
                        )
                        RapchaRow(
                            icon = Icons.Rounded.Lock, title = "Your words, voice and key", line = "Never sent",
                            index = 1, count = 3, cookie = c.errorContainer, cookieInk = c.error
                        )
                        RapchaRow(
                            icon = Icons.Rounded.Visibility, title = "See what is sent",
                            index = 2, count = 3, onClick = { showWhat = true }, trailing = { Arrow() },
                            modifier = Modifier.testTag("help_improve_see")
                        )
                    }
                    Text("You can change it in Settings.", style = RapchaType.Soft, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
            FitButtons(Modifier.padding(top = 8.dp, bottom = 16.dp)) {
                RapchaPill("No", { onAnswer(false) }, Modifier.heightIn(min = 56.dp).testTag("help_improve_no"), icon = Icons.Rounded.Close, container = c.surface)
                RapchaPill("Yes", { onAnswer(true) }, Modifier.heightIn(min = 56.dp).testTag("help_improve_yes"), icon = Icons.Rounded.Check, container = c.surface)
            }
        }
    }
    if (showWhat) WhatIsSentSheet(onDismiss = { showWhat = false })
}

@Composable
private fun Arrow() {
    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
}

// ───────────────────────────── What is sent ─────────────────────────────

/** The real next log of this phone. On top in simple words, below every line. */
@Composable
fun WhatIsSentSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = MaterialTheme.colorScheme
    var log by remember { mutableStateOf<KitchenLog?>(null) }
    val phone = remember { KitchenLink.phone() }
    val name = remember { KitchenLink.randomName(context) }
    LaunchedEffect(Unit) { log = withContext(Dispatchers.Default) { KitchenLink.whatIsSent(context) } }

    RapchaSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().testTag("what_is_sent_sheet"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("What is sent", style = RapchaType.SheetTitle, color = c.onSurface, modifier = Modifier.semantics { heading() })
                Text("This is the next one. After sending it starts again from 0", style = RapchaType.Soft, color = c.onSurfaceVariant)
            }
            val l = log
            if (l == null) {
                Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) { MorphLoader(size = 48.dp, color = c.primary) }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    SentRow(0, Icons.Rounded.Smartphone, "${phone.maker} ${phone.model}", "Android ${phone.android}, Rapcha ${phone.app}")
                    SentRow(1, Icons.Rounded.Mic, KitchenWords.talks(l), "How long, how loud, what went wrong")
                    SentRow(2, Icons.Rounded.Timer, KitchenWords.seconds(l.waitMs), "How long you wait for your text")
                    SentRow(3, Icons.Rounded.SignalCellularAlt, "Internet, battery and heat", "How they were at each talk")
                    SentRow(4, Icons.Rounded.Casino, name.take(13).ifEmpty { "Made after you say Yes" }, "A random name for this phone")
                }
                Row(
                    Modifier.fillMaxWidth().background(c.errorContainer, RoundedCornerShape(24.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CookieIcon(Icons.Rounded.Lock, container = c.surface, content = c.error)
                    Text("No words, no voice, no key, no names", style = RapchaType.Row, color = c.onErrorContainer, modifier = Modifier.weight(1f))
                }
                Text("Every line", style = RapchaType.Section, color = c.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
                Text(
                    l.text.trim(),
                    style = RapchaType.Small.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Normal),
                    color = c.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().background(c.surfaceContainerLow, RoundedCornerShape(20.dp)).padding(14.dp).testTag("what_is_sent_lines")
                )
            }
        }
    }
}

@Composable
private fun SentRow(index: Int, icon: ImageVector, title: String, line: String) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(c.surfaceContainerLow, connectedShape(index, 5))
            .heightIn(min = 62.dp)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        CookieIcon(icon, container = c.surface)
        Column(Modifier.weight(1f)) {
            Text(title, style = RapchaType.Row, color = c.onSurface)
            Text(line, style = RapchaType.Small, color = c.onSurfaceVariant)
        }
    }
}

// ───────────────────────────── Settings ─────────────────────────────

/** The row for the group "Help" in Settings. It opens the sheet with the switch. */
@Composable
fun HelpImproveRow(index: Int, count: Int) {
    val t = rapchaTones()
    val state by KitchenLink.state.collectAsState()
    val on = state.choice == KitchenChoice.Yes
    var sheet by rememberSaveable { mutableStateOf("") }
    val c = MaterialTheme.colorScheme
    RapchaRow(
        icon = Icons.Rounded.VolunteerActivism,
        title = "Help improve Rapcha",
        line = if (on) "On" else "Off",
        index = index,
        count = count,
        cookie = if (on) t.goodBox else c.surfaceContainerHigh,
        cookieInk = if (on) t.good else c.primary,
        onClick = { sheet = "switch" },
        trailing = { Arrow() },
        modifier = Modifier.testTag("settings_help_improve_row")
    )
    if (sheet == "switch") HelpImproveSheet(state, onWhat = { sheet = "what" }, onDismiss = { sheet = "" })
    if (sheet == "what") WhatIsSentSheet(onDismiss = { sheet = "" })
}

@Composable
private fun HelpImproveSheet(state: KitchenState, onWhat: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = MaterialTheme.colorScheme
    val t = rapchaTones()
    val on = state.choice == KitchenChoice.Yes
    RapchaSheet(onDismiss = onDismiss) { close ->
        Column(Modifier.fillMaxWidth().testTag("help_improve_sheet"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            NumbersGoWordsStay(on = on, modifier = Modifier.border(2.dp, c.surfaceContainerHigh, RoundedCornerShape(28.dp)))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CookieIcon(
                    Icons.Rounded.VolunteerActivism, size = 48.dp, iconSize = 24.dp,
                    container = if (on) t.goodBox else c.surfaceContainerHigh, content = if (on) t.good else c.onSurfaceVariant
                )
                Column(Modifier.weight(1f)) {
                    Text("Help improve Rapcha", style = RapchaType.CardTitle, color = c.onSurface)
                    Text(if (on) "Numbers go out once a day" else "Nothing goes out", style = RapchaType.Soft, color = c.onSurfaceVariant)
                }
                RapchaSwitch(on, { KitchenLink.choose(context, it) }, Modifier.testTag("help_improve_switch"))
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(c.surfaceContainerLow, RoundedCornerShape(24.dp))
                    .clickable(remember { MutableInteractionSource() }, indication = null) { close(onWhat) }
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("help_improve_see"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                CookieIcon(Icons.Rounded.Visibility, container = c.surface)
                Column(Modifier.weight(1f)) {
                    Text("See what is sent", style = RapchaType.Row, color = c.onSurface)
                    Text(KitchenWords.lastSent(state, System.currentTimeMillis()), style = RapchaType.Small, color = c.onSurfaceVariant, modifier = Modifier.testTag("help_improve_last"))
                }
                Arrow()
            }
        }
    }
}

// ───────────────────────────── News on Home ─────────────────────────────

/** The newest news from the Kitchen. It waits on top of Home until the person taps OK. Without news it shows nothing. */
@Composable
fun NewsCard(modifier: Modifier = Modifier) {
    val state by KitchenLink.state.collectAsState()
    AnimatedContent(
        targetState = state.news.firstOrNull(),
        transitionSpec = {
            (fadeIn(RapchaMotion.smooth(300)) togetherWith fadeOut(RapchaMotion.smooth(200))) using SizeTransform(clip = false) { _, _ -> RapchaMotion.smooth(400) }
        },
        contentKey = { it?.id },
        label = "news_card"
    ) { news -> if (news != null) NewsCardFor(news, modifier) else Box(Modifier.fillMaxWidth()) }
}

@Composable
private fun NewsCardFor(news: KitchenNews, modifier: Modifier) {
    val context = LocalContext.current
    val c = MaterialTheme.colorScheme
    val done = rememberLongAction()
    val owner = LocalLifecycleOwner.current
    // "Seen" is only true when the card was really on the screen for a moment.
    LaunchedEffect(news.id, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(1_000)
            KitchenLink.newsSeen(context, news.id)
        }
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(c.primaryContainer, RoundedCornerShape(28.dp))
            .padding(16.dp)
            .testTag("home_news_card"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            LongCookie(action = done, icon = Icons.Rounded.Campaign, size = 52.dp, iconSize = 26.dp, container = c.surface, content = c.primary)
            Column(Modifier.weight(1f)) {
                Text("News, ${KitchenWords.day(news.sentAtMs, System.currentTimeMillis())}", style = RapchaType.Small, color = c.onPrimaryContainer)
                Text(news.title, style = RapchaType.CardTitle, color = c.onPrimaryContainer)
                if (news.text.isNotEmpty()) {
                    Text(news.text, style = RapchaType.Soft, color = c.onPrimaryContainer, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
        RapchaPill(
            text = "OK",
            icon = Icons.Rounded.Check,
            style = PillStyle.Main,
            enabled = done.phase == LongPhase.Rest,
            after = 0L,
            onClick = {
                // No reset: the check stays until the card is gone.
                done.play(success = true) { KitchenLink.newsOk(context, news.id) }
            },
            modifier = Modifier.align(Alignment.End).testTag("home_news_ok")
        )
    }
}

// ───────────────────────────── Words ─────────────────────────────

/** Small sentences in simple words. Plain Kotlin, so tests can check them. */
internal object KitchenWords {
    fun talks(l: KitchenLog) = (if (l.talks == 1) "1 talk" else "${l.talks} talks") + ", ${l.talksOk} worked"

    fun seconds(ms: Int): String = when {
        ms <= 0 -> "No text yet"
        ms in 950..1049 -> "1 second"
        ms < 10_000 -> String.format(Locale.US, "%.1f", maxOf(ms, 100) / 1000f).removeSuffix(".0") + " seconds"
        else -> "${(ms + 500) / 1000} seconds"
    }

    /** "today", "yesterday" or "28 December". The year only when it is another one. */
    fun day(ms: Long, now: Long): String {
        val a = Calendar.getInstance().apply { timeInMillis = ms }
        val b = Calendar.getInstance().apply { timeInMillis = now }
        fun same() = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        if (same()) return "today"
        val sameYear = a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
        b.add(Calendar.DAY_OF_YEAR, -1)
        if (same()) return "yesterday"
        return SimpleDateFormat(if (sameYear) "d MMMM" else "d MMMM yyyy", Locale.getDefault()).format(Date(ms))
    }

    fun lastSent(s: KitchenState, now: Long): String = when {
        s.problem.isNotEmpty() && s.choice == KitchenChoice.Yes ->
            if (s.problem == "no internet") "Waits for internet" else "Not sent yet (${s.problem})"
        s.lastSentAt > 0L -> "Last sent: ${day(s.lastSentAt, now)}, " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(s.lastSentAt))
        else -> "Nothing was sent yet"
    }
}
