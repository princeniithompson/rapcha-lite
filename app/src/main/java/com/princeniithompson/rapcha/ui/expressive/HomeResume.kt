package com.princeniithompson.rapcha.ui.expressive

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.princeniithompson.rapcha.service.floating.FailedDictationRetryManager
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.delay

/*
 * When a talk failed, Home always opens at the top, so the failed talks are the first thing the
 * user sees. The place where the user was reading is not lost: Resume goes back to it.
 *
 * With no failed talk nothing changes: Home stays where the user left it.
 */

/** A place in the Home list: which line, how far it was scrolled, and its number as a spare. */
internal data class HomePlace(val key: String, val offset: Int, val index: Int)

/** Keeps the place, even when the app is closed completely. */
internal object HomePlaceStore {
    private const val PREFS = "rapcha_home_place"

    /** True while the phone is only being turned. That is not "opening the app again". */
    var turning = false
    var shownBeforeTurn: HomePlace? = null

    fun load(context: Context): HomePlace? {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = sp.getString("key", null) ?: return null
        return HomePlace(key, sp.getInt("offset", 0), sp.getInt("index", 0))
    }

    fun save(context: Context, place: HomePlace?) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear()
        if (place != null) {
            edit.putString("key", place.key).putInt("offset", place.offset).putInt("index", place.index)
        }
        edit.apply()
    }

    fun keyText(key: Any): String = if (key is Long) "talk:$key" else "part:$key"
}

@Stable
class HomeResumeState internal constructor(
    private val list: LazyListState,
    private val app: Context
) {
    /** The place Resume goes back to. Null = no Resume button. */
    internal var place by mutableStateOf<HomePlace?>(null)
    internal var order: List<Any> = emptyList()
    internal var topPart: Any = ""

    val visible: Boolean get() = place != null

    internal fun onOpen() {
        if (HomePlaceStore.turning) {
            HomePlaceStore.turning = false
            place = HomePlaceStore.shownBeforeTurn
            return
        }
        FailedDictationRetryManager.init(app)
        val newsWaits = com.princeniithompson.rapcha.kitchen.KitchenLink.state.value.news.isNotEmpty()
        if (FailedDictationRetryManager.talks.value.isEmpty() && !newsWaits) return
        place = HomePlaceStore.load(app)
        list.requestScrollToItem(0)
    }

    internal fun onLeave(onlyTurning: Boolean) {
        HomePlaceStore.turning = onlyTurning
        HomePlaceStore.shownBeforeTurn = place
        // Still at the top: keep the place that Resume is offering.
        HomePlaceStore.save(app, whereNow() ?: place)
    }

    /** Null while the user is still at the top part of Home. */
    private fun whereNow(): HomePlace? {
        val seen = list.layoutInfo.visibleItemsInfo
        val first = seen.firstOrNull() ?: return null
        if (first.index <= order.indexOf(topPart)) return null
        val line = seen.firstOrNull { it.key is Long } ?: first
        return HomePlace(HomePlaceStore.keyText(line.key), -line.offset, line.index)
    }

    internal fun numberOf(place: HomePlace): Int {
        val found = order.indexOfFirst { HomePlaceStore.keyText(it) == place.key }
        return if (found >= 0) found else place.index.coerceIn(0, (order.size - 1).coerceAtLeast(0))
    }

    suspend fun goBack() {
        val target = place ?: return
        place = null
        list.animateScrollToItem(numberOf(target), target.offset)
    }
}

/**
 * @param order the keys of the Home list, in the same order as on the screen.
 * @param topPart the key of the last part that counts as "the top" (the swipe cards).
 */
@Composable
fun rememberHomeResume(
    list: LazyListState,
    order: List<Any>,
    topPart: Any,
    hasFailedTalks: Boolean
): HomeResumeState {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val state = remember(list) { HomeResumeState(list, context.applicationContext ?: context) }
    SideEffect {
        state.order = order
        state.topPart = topPart
    }

    DisposableEffect(owner, state) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> state.onOpen()
                Lifecycle.Event.ON_STOP -> state.onLeave(context.isTurning())
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            state.onLeave(context.isTurning())
        }
    }

    // A talk fails while Home is open near the top: bring the card into view. Never pull the user
    // away from something further down.
    LaunchedEffect(hasFailedTalks) {
        if (hasFailedTalks && list.firstVisibleItemIndex <= order.indexOf(topPart)) {
            list.animateScrollToItem(0)
        }
    }

    // The user scrolled there without the button: the button is not needed any more.
    LaunchedEffect(state) {
        snapshotFlow { list.firstVisibleItemIndex }.collect { first ->
            val target = state.place
            if (target != null && first > 0 && first >= state.numberOf(target)) state.place = null
        }
    }
    return state
}

private fun Context.isTurning(): Boolean {
    var now: Context? = this
    while (now is ContextWrapper) {
        if (now is Activity) return now.isChangingConfigurations
        now = now.baseContext
    }
    return false
}

/**
 * Resume: a calm dark pill with the arrow in a light round cookie. Nothing jumps or grows. The
 * cookie slowly melts from Google's 9-sided cookie into the 12-sided cookie and back, turns a
 * little, and rests.
 */
@Composable
fun ResumeButton(visible: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val riseBy = with(LocalDensity.current) { 14.dp.roundToPx() }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(250)) + slideInVertically(RapchaMotion.smooth(450)) { riseBy },
        exit = fadeOut(tween(180)) + slideOutVertically(RapchaMotion.smooth(260)) { riseBy },
        modifier = modifier
    ) {
        val move = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            delay(900)
            // About one minute, then it stays still and saves battery.
            repeat(16) {
                move.snapTo(0f)
                move.animateTo(1f, tween(MeltCookie.MS, easing = LinearEasing))
                delay(2_000)
            }
        }
        val tap = rememberShortTap()
        val corner by animateDpAsState(if (tap.down) 20.dp else 29.dp, RapchaMotion.smooth(180), label = "resume_corner")
        val tilt by animateFloatAsState(if (tap.down) -12f else 0f, RapchaMotion.smooth(180), label = "resume_tilt")
        Row(
            modifier = Modifier
                .height(58.dp)
                .background(c.primary, RoundedCornerShape(corner))
                .shortTap(tap, after = 60L, label = "Go back to where you were", onClick = onClick)
                .padding(start = 8.dp, end = 20.dp)
                .testTag("home_resume_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .meltCookie(c.background, progress = { move.value }, tilt = { tilt }),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Rounded.ArrowDownward,
                    contentDescription = null,
                    tint = c.primary,
                    modifier = Modifier
                        .graphicsLayer { translationY = 4.dp.toPx() * MeltCookie.dip(move.value) }
                        .size(24.dp)
                )
            }
            Text("Resume", style = RapchaType.Button, color = c.onPrimary, maxLines = 1)
        }
    }
}

/** The two outlines and the timing of the melting cookie. */
internal object MeltCookie {
    const val MS = 1_600
    const val POINTS = 180

    val cosOf = FloatArray(POINTS) { cos(2.0 * PI * it / POINTS).toFloat() }
    val sinOf = FloatArray(POINTS) { sin(2.0 * PI * it / POINTS).toFloat() }

    /** One of the 9 equal parts of Google's Material shape "9-sided cookie", from its real outline. */
    private val nine = floatArrayOf(
        0.940f, 0.925f, 0.908f, 0.897f, 0.890f, 0.888f, 0.890f, 0.897f, 0.908f, 0.925f,
        0.940f, 0.952f, 0.962f, 0.968f, 0.972f, 0.974f, 0.972f, 0.968f, 0.962f, 0.952f
    )

    /** One of the 12 equal parts of Google's Material shape "12-sided cookie". */
    private val twelve = floatArrayOf(
        0.979f, 0.977f, 0.969f, 0.956f, 0.936f, 0.914f, 0.900f, 0.894f,
        0.894f, 0.900f, 0.914f, 0.936f, 0.956f, 0.969f, 0.977f
    )

    /** From the middle to the edge at point [i], when [melt] goes from 9 sides (0) to 12 sides (1). */
    fun edge(i: Int, melt: Float): Float {
        val from = nine[i % nine.size]
        return from + (twelve[i % twelve.size] - from) * melt
    }

    /** Slow start, slow end. No bounce. */
    private fun ease(t: Float, from: Float, to: Float): Float {
        val x = ((t * MS - from) / (to - from)).coerceIn(0f, 1f)
        return if (x < 0.5f) 4f * x * x * x else 1f - (2f - 2f * x).pow(3) / 2f
    }

    fun melt(t: Float): Float = ease(t, 0f, 700f) - ease(t, 800f, 1600f)

    /** Two sides further. The cookie looks the same after it, so the next round starts without a jump. */
    fun turn(t: Float): Float = 80f * ease(t, 0f, 1600f)

    fun dip(t: Float): Float = ease(t, 100f, 700f) - ease(t, 700f, 1400f)
}

/** Draws only the shape behind the icon. The icon itself never turns. */
private fun Modifier.meltCookie(color: Color, progress: () -> Float, tilt: () -> Float): Modifier =
    drawWithCache {
        val path = Path()
        val half = size.minDimension / 2f
        onDrawBehind {
            val t = progress()
            val melt = MeltCookie.melt(t)
            val angle = (MeltCookie.turn(t) + tilt()) * (PI.toFloat() / 180f)
            val ca = cos(angle)
            val sa = sin(angle)
            path.reset()
            for (i in 0 until MeltCookie.POINTS) {
                val r = half * MeltCookie.edge(i, melt)
                val x = r * MeltCookie.cosOf[i]
                val y = r * MeltCookie.sinOf[i]
                val px = center.x + x * ca - y * sa
                val py = center.y + x * sa + y * ca
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
            drawPath(path, color)
        }
    }
