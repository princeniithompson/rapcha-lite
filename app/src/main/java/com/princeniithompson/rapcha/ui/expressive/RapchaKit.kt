/*
 * RapchaKit.kt  -  the building blocks for Rapcha's Material 3 Expressive look.
 *
 * Copy this file AS IT IS (without .txt at the end of its name) to:
 *   app/src/main/java/com/princeniithompson/rapcha/ui/expressive/RapchaKit.kt
 *
 * - Plain Jetpack Compose. No new library. No BOM change.
 * - Written for Compose 1.7.0 + Material3 1.3.0 (BOM 2024.09.00).
 * - All colours come from MaterialTheme, so light, dark and dynamic colour just work.
 * - Do not change the numbers: they are the sizes and timings Prince approved in the mockups.
 */
package com.princeniithompson.rapcha.ui.expressive

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.princeniithompson.rapcha.R
import com.princeniithompson.rapcha.ui.theme.GoogleSansFlexFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// ───────────────────────────── 1. COLOURS AND TEXT ─────────────────────────────

/** The few fixed colours that are not in MaterialTheme. Everything else = MaterialTheme.colorScheme. */
@Immutable
data class RapchaTones(
    val good: Color,
    val goodBox: Color,
    val warn: Color,
    val warnBox: Color,
    val onWarn: Color,
    /** Background of text fields inside a card or sheet. */
    val field: Color
)

@Composable
fun rapchaTones(): RapchaTones {
    val c = MaterialTheme.colorScheme
    return if (c.background.luminance() < 0.5f) {
        RapchaTones(
            good = Color(0xFF6DD58C),
            goodBox = Color(0xFF0F3D22),
            warn = Color(0xFFFFB77A),
            warnBox = Color(0xFF4D2A00),
            onWarn = Color(0xFF4D2A00),
            field = c.surfaceContainerHigh
        )
    } else {
        RapchaTones(
            good = Color(0xFF188038),
            goodBox = Color(0xFFD4F5DC),
            warn = Color(0xFF9A4F00),
            warnBox = Color(0xFFFFDCC0),
            onWarn = Color.White,
            field = c.surfaceContainerLow
        )
    }
}

/** Text styles. Big titles are light, never bold. Same font everywhere. */
object RapchaType {
    private fun style(size: Int, line: Int, weight: FontWeight) = TextStyle(
        fontFamily = GoogleSansFlexFontFamily,
        fontSize = size.sp,
        lineHeight = line.sp,
        fontWeight = weight
    )

    val BigNumber = style(48, 52, FontWeight.SemiBold)
    val PageTitle = style(30, 40, FontWeight.Normal)
    val SheetTitle = style(24, 30, FontWeight.Normal)
    val Name = style(22, 28, FontWeight.Medium)
    val BarTitle = style(20, 26, FontWeight.Medium)
    val CardTitle = style(19, 24, FontWeight.Medium)
    val Body = style(17, 26, FontWeight.Normal)
    val Row = style(16, 21, FontWeight.Medium)
    val Button = style(16, 20, FontWeight.SemiBold)
    val Soft = style(15, 22, FontWeight.Normal)
    val Section = style(14, 18, FontWeight.SemiBold)
    val Small = style(13, 18, FontWeight.Medium)
}

// ───────────────────────────── 2. SHAPES ─────────────────────────────
// Always draw a cookie with Modifier.background(color, shape).
// Never use Modifier.clip(shape) on a cookie: clip gives rough, pixelated edges.
// A cookie is always as wide as it is high. Never stretch it.

private class CookieShape(
    private val points: Int,
    private val radiusAt: (Double) -> Double
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val half = min(size.width, size.height) / 2.0
        val cx = size.width / 2.0
        val cy = size.height / 2.0
        val path = Path()
        for (i in 0 until points) {
            val a = 2.0 * PI * i / points
            val r = half * radiusAt(a)
            val x = (cx + r * cos(a)).toFloat()
            val y = (cy + r * sin(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return Outline.Generic(path)
    }
}

private fun squareCookieRadius(a: Double): Double {
    val n = 3.4
    val box = (abs(cos(a)).pow(n) + abs(sin(a)).pow(n)).pow(-1.0 / n)
    val dip = 1.0 - 0.085 * (0.5 + 0.5 * cos(4.0 * a)).pow(1.6)
    return box * dip
}

/** 4-sided cookie: a soft square with gently wavy sides. For icons in buttons, rows, tiles and the bottom bar. */
val SquareCookie: Shape = CookieShape(192) { a -> 0.97 * squareCookieRadius(a) }

/** Round cookie. For things that would normally be a circle: big page icons, dialogs, the round + button. */
fun roundCookie(bumps: Int, depth: Double): Shape =
    CookieShape(240) { a -> 0.92 * (1.0 + depth * cos(bumps * a)) }

/** Round + button, speaker button, send button. */
val Cookie9: Shape = roundCookie(9, 0.06)

/** Dialog icon (72 dp), practice icons (56 dp), empty page icon. */
val Cookie12: Shape = roundCookie(12, 0.06)

/** Big page icon (88 dp). Softer waves. */
val Cookie12Soft: Shape = roundCookie(12, 0.05)

/**
 * Shapes used ONLY for shadows. Android can freeze for more than 30 seconds when it draws the shadow
 * of a wavy shape. So the cookie stays wavy, but its shadow comes from a plain shape hidden under it.
 * Never set a wavy shape together with shadowElevation, and never use Modifier.shadow with one.
 */
private class PlainShadowShape(private val inset: Float, private val corner: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val side = min(size.width, size.height)
        val i = side * inset
        return Outline.Rounded(
            RoundRect(Rect(i, i, size.width - i, size.height - i), CornerRadius(side * corner))
        )
    }
}

private val SquareShadow: Shape = PlainShadowShape(0.08f, 0.24f)
private val RoundShadow: Shape = PlainShadowShape(0.10f, 0.40f)

/** Rows that belong together: big corners outside, small corners between them, 3 dp gap. */
fun connectedShape(index: Int, count: Int, big: Dp = 24.dp, small: Dp = 8.dp): Shape {
    val top = if (index == 0) big else small
    val bottom = if (index == count - 1) big else small
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

// ───────────────────────────── 3. MOTION AND TINY TICKS ─────────────────────────────

object RapchaMotion {
    /** Goes a little past the end, then settles. For shapes, pills and pop-ups. */
    val Bounce: Easing = CubicBezierEasing(0.34f, 1.45f, 0.5f, 1f)

    /** Smooth, no bounce. For colours, pages and sheets. */
    val Smooth: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    const val PRESS_MS = 140L
    const val AFTER_PRESS_MS = 260L
    const val LIFT_MS = 380L
    const val RESULT_MS = 870L

    fun <T> bounce(ms: Int = 450): TweenSpec<T> = tween(ms, easing = Bounce)
    fun <T> smooth(ms: Int = 450): TweenSpec<T> = tween(ms, easing = Smooth)
}

/** One switch for all tiny vibrations in the redesigned pages. */
object RapchaTicks {
    const val ON = true
}

enum class Tick { Light, PickUp, Good, Stop }

/** A very small vibration. Follows the phone's own touch-vibration setting. */
fun View.tick(kind: Tick = Tick.Light) {
    if (!RapchaTicks.ON) return
    val constant = when (kind) {
        Tick.Light -> HapticFeedbackConstants.CLOCK_TICK
        Tick.PickUp -> HapticFeedbackConstants.LONG_PRESS
        Tick.Good ->
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
        Tick.Stop ->
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
    }
    performHapticFeedback(constant, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
}

// ───────────────────────────── 4. THE SHORT ANIMATION ─────────────────────────────
// For quick taps. Press: the pill squares up a little and its cookie tilts 12 degrees left.
// Let go: both settle back. Then, and only then, the action runs.

@Stable
class ShortTap internal constructor(
    private val scope: CoroutineScope,
    private val view: View
) {
    var down by mutableStateOf(false)
        private set
    private var busy = false

    fun fire(after: Long = RapchaMotion.AFTER_PRESS_MS, action: () -> Unit) {
        if (busy) return
        busy = true
        down = true
        view.tick()
        scope.launch {
            delay(RapchaMotion.PRESS_MS)
            down = false
            delay(after)
            busy = false
            action()
        }
    }
}

@Composable
fun rememberShortTap(): ShortTap {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    return remember(scope, view) { ShortTap(scope, view) }
}

/** A tap with the short animation and no grey ripple. Read [tap].down to move your shape. */
fun Modifier.shortTap(
    tap: ShortTap,
    after: Long = RapchaMotion.AFTER_PRESS_MS,
    enabled: Boolean = true,
    label: String? = null,
    onClick: () -> Unit
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    clickable(
        interactionSource = source,
        indication = null,
        enabled = enabled,
        onClickLabel = label,
        role = Role.Button,
        onClick = { tap.fire(after, onClick) }
    )
}

// ───────────────────────────── 5. THE LONG ANIMATION ─────────────────────────────
// For actions that finish something: add, save, permission on, delete, remove.
// Flat -> lifts with a soft shadow -> turns 45 degrees and settles ->
// green box + check (good) or solid red + white X (removed) -> then the screen moves on.

enum class LongPhase { Rest, Lift, Done, Removed }

@Stable
class LongAction internal constructor(
    private val scope: CoroutineScope,
    private val view: View
) {
    var phase by mutableStateOf(LongPhase.Rest)
        private set
    private var job: Job? = null

    /** success = green check. Not success = red X (deleted / removed). [onFinished] runs after 1.25 s. */
    fun play(success: Boolean, onFinished: () -> Unit = {}) {
        if (job?.isActive == true) return
        job = scope.launch {
            phase = LongPhase.Lift
            view.tick()
            delay(RapchaMotion.LIFT_MS)
            phase = if (success) LongPhase.Done else LongPhase.Removed
            view.tick(if (success) Tick.Good else Tick.Stop)
            delay(RapchaMotion.RESULT_MS)
            onFinished()
        }
    }

    /** Back to the normal icon, for cookies that stay on the page. */
    fun reset() {
        job?.cancel()
        job = null
        phase = LongPhase.Rest
    }
}

@Composable
fun rememberLongAction(): LongAction {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    return remember(scope, view) { LongAction(scope, view) }
}

/** A cookie that can play the long animation. Flat (no shadow) while resting. */
@Composable
fun LongCookie(
    action: LongAction,
    icon: ImageVector?,
    modifier: Modifier = Modifier,
    size: Dp = 72.dp,
    iconSize: Dp = 32.dp,
    shape: Shape = Cookie12,
    container: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    content: Color = MaterialTheme.colorScheme.primary,
    glyph: (@Composable () -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val tones = rapchaTones()
    val phase = action.phase
    val turned = phase == LongPhase.Done || phase == LongPhase.Removed
    val turn by animateFloatAsState(
        targetValue = if (turned) 45f else if (phase == LongPhase.Lift) 10f else 0f,
        animationSpec = RapchaMotion.bounce(700),
        label = "long_turn"
    )
    val scale by animateFloatAsState(
        targetValue = if (phase == LongPhase.Lift) 1.08f else 1f,
        animationSpec = RapchaMotion.bounce(700),
        label = "long_scale"
    )
    val shadow by animateDpAsState(
        targetValue = if (phase == LongPhase.Lift) 12.dp else 0.dp,
        animationSpec = RapchaMotion.smooth(350),
        label = "long_shadow"
    )
    val box by animateColorAsState(
        targetValue = when (phase) {
            LongPhase.Done -> tones.goodBox
            LongPhase.Removed -> scheme.error
            else -> container
        },
        animationSpec = RapchaMotion.smooth(450),
        label = "long_box"
    )
    val ink = when (phase) {
        LongPhase.Done -> tones.good
        LongPhase.Removed -> scheme.onError
        else -> content
    }
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                rotationZ = turn
                scaleX = scale
                scaleY = scale
                shadowElevation = shadow.toPx()
                this.shape = if (shape === SquareCookie) SquareShadow else RoundShadow
                clip = false
            }
            .background(box, shape),
        contentAlignment = Alignment.Center
    ) {
        // The check or X counter-turns, so it ends up straight.
        Box(Modifier.graphicsLayer { rotationZ = if (turned) -45f else 0f }) {
            when {
                phase == LongPhase.Done ->
                    Icon(Icons.Rounded.Check, contentDescription = null, tint = ink, modifier = Modifier.size(iconSize))
                phase == LongPhase.Removed ->
                    Icon(Icons.Rounded.Close, contentDescription = null, tint = ink, modifier = Modifier.size(iconSize))
                glyph != null -> glyph()
                icon != null ->
                    Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(iconSize))
            }
        }
    }
}

// ───────────────────────────── 6. SMALL PIECES ─────────────────────────────

/** An icon in a flat cookie. Pass tilt = tap.down to give it the short animation. */
@Composable
fun CookieIcon(
    icon: ImageVector?,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 22.dp,
    shape: Shape = SquareCookie,
    container: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    content: Color = MaterialTheme.colorScheme.primary,
    tilt: Boolean = false,
    contentDescription: String? = null,
    glyph: (@Composable () -> Unit)? = null
) {
    val turn by animateFloatAsState(if (tilt) -12f else 0f, RapchaMotion.bounce(700), label = "tilt")
    val scale by animateFloatAsState(if (tilt) 0.92f else 1f, RapchaMotion.bounce(700), label = "tilt_scale")
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                rotationZ = turn
                scaleX = scale
                scaleY = scale
            }
            .background(container, shape),
        contentAlignment = Alignment.Center
    ) {
        if (glyph != null) {
            glyph()
        } else if (icon != null) {
            Icon(icon, contentDescription = contentDescription, tint = content, modifier = Modifier.size(iconSize))
        }
    }
}

/** 48 dp icon button for the top bar (menu, back, close, refresh). No cookie, just the tilt. */
@Composable
fun BarIcon(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    after: Long = 40L
) {
    val tap = rememberShortTap()
    val turn by animateFloatAsState(if (tap.down) -12f else 0f, RapchaMotion.bounce(450), label = "bar_turn")
    val scale by animateFloatAsState(if (tap.down) 0.88f else 1f, RapchaMotion.bounce(450), label = "bar_scale")
    Box(
        modifier = modifier
            .size(48.dp)
            .shortTap(tap, after = after, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier
                .size(24.dp)
                .graphicsLayer {
                    rotationZ = turn
                    scaleX = scale
                    scaleY = scale
                }
        )
    }
}

/** Draws the real preview at its natural width, then shrinks the whole thing to fit. Nothing gets cut. */
@Composable
fun FitPreview(
    modifier: Modifier = Modifier,
    naturalWidth: Dp = 320.dp,
    content: @Composable () -> Unit
) {
    Layout(content = { Box(contentAlignment = Alignment.Center) { content() } }, modifier = modifier.fillMaxSize()) { items, box ->
        val p = items.first().measure(Constraints(maxWidth = naturalWidth.roundToPx()))
        val fit = minOf(1f, box.maxWidth / p.width.coerceAtLeast(1).toFloat(), box.maxHeight / p.height.coerceAtLeast(1).toFloat())
        layout(box.maxWidth, box.maxHeight) {
            p.placeWithLayer((box.maxWidth - p.width) / 2, (box.maxHeight - p.height) / 2) {
                scaleX = fit
                scaleY = fit
            }
        }
    }
}

/**
 * Use this for EVERY group of buttons. Buttons stand next to each other only when all words fit.
 * If they do not fit, the last ones go to a new line. A word is never broken into two parts.
 * Do not put weight() or fillMaxWidth() on the buttons inside.
 */
@Composable
fun FitButtons(modifier: Modifier = Modifier, gap: Dp = 10.dp, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier.fillMaxWidth()) { items, box ->
        val space = gap.roundToPx()
        val full = box.maxWidth
        val wanted = items.map { it.maxIntrinsicWidth(Constraints.Infinity).coerceAtMost(full) }
        val lines = mutableListOf<MutableList<Int>>()
        var used = 0
        for (i in items.indices) {
            if (lines.isEmpty() || used + space + wanted[i] > full) {
                lines.add(mutableListOf(i))
                used = wanted[i]
            } else {
                lines.last().add(i)
                used += space + wanted[i]
            }
        }
        var y = 0
        val spots = mutableListOf<Triple<Placeable, Int, Int>>()
        for (line in lines) {
            val extra = (full - line.sumOf { wanted[it] } - space * (line.size - 1)).coerceAtLeast(0) / line.size
            val high = line.maxOf { items[it].minIntrinsicHeight(wanted[it] + extra) }
            var x = 0
            var bottom = 0
            for (i in line) {
                val w = wanted[i] + extra
                val placed = items[i].measure(Constraints(minWidth = w, maxWidth = w, minHeight = high))
                spots.add(Triple(placed, x, y))
                x += w + space
                bottom = maxOf(bottom, placed.height)
            }
            y += bottom + space
        }
        layout(full, (y - space).coerceAtLeast(0)) {
            spots.forEach { (placed, x, top) -> placed.placeRelative(x, top) }
        }
    }
}

/** Use this for cards that stand next to each other. All cards get the size of the tallest one. */
@Composable
fun EqualCards(modifier: Modifier = Modifier, columns: Int = 2, gap: Dp = 10.dp, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier.fillMaxWidth()) { items, box ->
        val space = gap.roundToPx()
        val w = ((box.maxWidth - space * (columns - 1)) / columns).coerceAtLeast(0)
        val h = items.maxOfOrNull { it.maxIntrinsicHeight(w) } ?: 0
        val placed = items.map { it.measure(Constraints.fixed(w, h)) }
        val lines = (items.size + columns - 1) / columns
        layout(box.maxWidth, (lines * (h + space) - space).coerceAtLeast(0)) {
            placed.forEachIndexed { i, card ->
                card.placeRelative((i % columns) * (w + space), (i / columns) * (h + space))
            }
        }
    }
}

enum class PillStyle {
    /** Normal button. */
    Soft,

    /** The one main button on a page or sheet. */
    Main,

    /** Solid red: the "yes" in a delete dialog. */
    Danger,

    /** Soft button with a red icon: Delete in a sheet. */
    SoftDanger,

    /** A button that is switched on (Pinned). */
    On,

    /** Red Skip button with an X. */
    Skip
}

private class PillInk(val box: Color, val ink: Color, val cookie: Color, val cookieInk: Color)

@Composable
private fun pillInk(style: PillStyle): PillInk {
    val c = MaterialTheme.colorScheme
    return when (style) {
        PillStyle.Soft -> PillInk(c.surfaceContainerHigh, c.onPrimaryContainer, c.primaryContainer, c.onPrimaryContainer)
        PillStyle.Main -> PillInk(c.primary, c.onPrimary, c.primaryContainer, c.onPrimaryContainer)
        PillStyle.Danger -> PillInk(c.error, c.onError, c.errorContainer, c.error)
        PillStyle.SoftDanger -> PillInk(c.surfaceContainerHigh, c.error, c.errorContainer, c.error)
        PillStyle.On -> PillInk(c.primaryContainer, c.onPrimaryContainer, c.surface, c.primary)
        PillStyle.Skip -> PillInk(c.errorContainer, c.onErrorContainer, c.error, c.onError)
    }
}

/**
 * The approved button: a rounded pill with the icon in a square cookie, plus one word.
 * Pass [busyText] while something is loading: the cookie becomes the moving loader.
 */
@Composable
fun RapchaPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    style: PillStyle = PillStyle.Soft,
    busyText: String? = null,
    enabled: Boolean = true,
    after: Long = RapchaMotion.AFTER_PRESS_MS,
    container: Color = Color.Unspecified,
    trailing: (@Composable () -> Unit)? = null
) {
    val tap = rememberShortTap()
    val ink = pillInk(style)
    val scale by animateFloatAsState(if (tap.down) 0.95f else 1f, RapchaMotion.bounce(350), label = "pill_scale")
    val corner by animateDpAsState(if (tap.down) 14.dp else 24.dp, RapchaMotion.bounce(350), label = "pill_corner")
    val box by animateColorAsState(
        if (container == Color.Unspecified) ink.box else container,
        RapchaMotion.smooth(300),
        label = "pill_box"
    )
    val hasCookie = icon != null || busyText != null
    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.45f
            }
            .heightIn(min = 48.dp)
            .background(box, RoundedCornerShape(corner))
            .shortTap(tap, after = after, enabled = enabled && busyText == null, onClick = onClick)
            .padding(start = if (hasCookie) 6.dp else 20.dp, end = if (hasCookie) 18.dp else 20.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
    ) {
        if (busyText != null) {
            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                MorphLoader(size = 30.dp, color = if (style == PillStyle.Main) ink.ink else MaterialTheme.colorScheme.primary)
            }
        } else if (icon != null) {
            CookieIcon(
                icon = icon,
                size = 36.dp,
                iconSize = 20.dp,
                container = ink.cookie,
                content = ink.cookieInk,
                tilt = tap.down
            )
        }
        Text(
            text = busyText ?: text,
            style = RapchaType.Button,
            color = ink.ink,
            textAlign = if (trailing != null) TextAlign.Start else TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = trailing != null)
        )
        if (trailing != null) trailing()
    }
}

/** The round + button. Flat. Lifts with a shadow, settles, then opens. */
@Composable
fun CookieFab(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val scheme = MaterialTheme.colorScheme
    var lifted by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val turn by animateFloatAsState(if (lifted) 10f else 0f, RapchaMotion.bounce(700), label = "fab_turn")
    val scale by animateFloatAsState(if (lifted) 1.08f else 1f, RapchaMotion.bounce(700), label = "fab_scale")
    val shadow by animateDpAsState(if (lifted) 12.dp else 0.dp, RapchaMotion.smooth(350), label = "fab_shadow")
    val source = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(64.dp)
            .graphicsLayer {
                rotationZ = turn
                scaleX = scale
                scaleY = scale
                shadowElevation = shadow.toPx()
                shape = RoundShadow
                clip = false
            }
            .background(scheme.primary, Cookie9)
            .clickable(interactionSource = source, indication = null, role = Role.Button) {
                if (!busy) {
                    busy = true
                    lifted = true
                    view.tick()
                    scope.launch {
                        delay(340)
                        lifted = false
                        delay(300)
                        busy = false
                        onClick()
                    }
                }
            }
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        // Drawn by hand so the plus is exactly in the middle.
        val ink = scheme.onPrimary
        Canvas(Modifier.size(26.dp)) {
            val w = size.width
            val stroke = w * 0.1f
            drawLine(ink, Offset(w / 2f, w * 0.15f), Offset(w / 2f, w * 0.85f), stroke, StrokeCap.Round)
            drawLine(ink, Offset(w * 0.15f, w / 2f), Offset(w * 0.85f, w / 2f), stroke, StrokeCap.Round)
        }
    }
}

/** On/off switch with a check or X in the thumb. */
@Composable
fun RapchaSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier
) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    Switch(
        checked = checked,
        onCheckedChange = if (onCheckedChange == null) {
            null
        } else {
            { value ->
                view.tick()
                onCheckedChange(value)
            }
        },
        modifier = modifier,
        thumbContent = {
            Icon(
                if (checked) Icons.Rounded.Check else Icons.Rounded.Close,
                contentDescription = null,
                modifier = Modifier.size(SwitchDefaults.IconSize)
            )
        },
        colors = SwitchDefaults.colors(
            checkedThumbColor = c.onPrimary,
            checkedTrackColor = c.primary,
            checkedIconColor = c.primary,
            uncheckedThumbColor = c.outline,
            uncheckedTrackColor = c.surfaceContainerLow,
            uncheckedBorderColor = c.outline,
            uncheckedIconColor = c.surfaceContainerLow
        )
    )
}

/** One row in a connected list: cookie icon, title, optional soft line, optional thing at the end. */
@Composable
fun RapchaRow(
    icon: ImageVector?,
    title: String,
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    line: String? = null,
    lineColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    cookie: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    cookieInk: Color = MaterialTheme.colorScheme.primary,
    outline: Color? = null,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val tap = rememberShortTap()
    val shape = connectedShape(index, count)
    val scale by animateFloatAsState(if (tap.down) 0.98f else 1f, RapchaMotion.bounce(300), label = "row_scale")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .heightIn(min = 64.dp)
            .background(MaterialTheme.colorScheme.surface, shape)
            .then(if (outline != null) Modifier.border(2.dp, outline, shape) else Modifier)
            .then(if (onClick != null) Modifier.shortTap(tap, after = 120L, onClick = onClick) else Modifier)
            .padding(start = 12.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (leading != null) {
            leading()
        } else if (icon != null) {
            CookieIcon(icon, container = cookie, content = cookieInk, tilt = tap.down)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = RapchaType.Row, color = MaterialTheme.colorScheme.onSurface)
            if (line != null) {
                Text(line, style = RapchaType.Small, color = lineColor, modifier = Modifier.padding(top = 2.dp))
            }
        }
        if (trailing != null) trailing()
    }
}

/** Small strong button at the end of a row that needs the user: Fix, Set up, Retry. */
@Composable
fun FixPill(
    text: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    busy: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val t = rapchaTones()
    val c = MaterialTheme.colorScheme
    val ink = if (danger) c.onError else t.onWarn
    val tap = rememberShortTap()
    Row(
        modifier = modifier
            .heightIn(min = 36.dp)
            .background(if (danger) c.error else t.warn, CircleShape)
            .then(if (onClick != null) Modifier.shortTap(tap, after = 120L, enabled = !busy, onClick = onClick) else Modifier)
            .padding(start = 11.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (busy) {
            MorphLoader(size = 18.dp, color = ink)
        } else {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(17.dp))
        }
        Text(text, style = RapchaType.Section, color = ink)
    }
}

/**
 * Dictionary row. Swipe right = edit, swipe left = delete, tap = edit.
 * Past 90 dp the icon tilts and the phone ticks. The row always glides back first, then the action runs.
 */
@Composable
fun SwipeRow(
    shape: Shape,
    editIcon: ImageVector,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.(tilt: Boolean) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val x = remember { Animatable(0f) }
    val side by remember { derivedStateOf { x.value.compareTo(0f) } }
    var armed by remember { mutableIntStateOf(0) } // 1 = edit, -1 = delete, 0 = not far enough
    val limit = with(LocalDensity.current) { 90.dp.toPx() }
    val edit by rememberUpdatedState(onEdit)
    val delete by rememberUpdatedState(onDelete)
    val tap = rememberShortTap()

    fun letGo(run: Boolean) {
        val chosen = if (run) armed else 0
        scope.launch {
            launch { x.animateTo(0f, RapchaMotion.bounce(450)) }
            delay(320)
            armed = 0
            if (chosen > 0) edit() else if (chosen < 0) delete()
        }
    }
    Box(modifier.fillMaxWidth().clip(shape)) {
        if (side > 0) {
            Box(Modifier.matchParentSize().background(c.primaryContainer).padding(start = 14.dp), Alignment.CenterStart) {
                CookieIcon(editIcon, size = 40.dp, iconSize = 20.dp, container = c.primary, content = c.onPrimary, tilt = armed > 0)
            }
        } else if (side < 0) {
            Box(Modifier.matchParentSize().background(c.errorContainer).padding(end = 14.dp), Alignment.CenterEnd) {
                CookieIcon(Icons.Rounded.DeleteOutline, size = 40.dp, iconSize = 20.dp, container = c.error, content = c.onError, tilt = armed < 0)
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = x.value }
                .heightIn(min = 62.dp)
                .background(c.surface)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragEnd = { letGo(run = true) },
                        onDragCancel = { letGo(run = false) }
                    ) { change, amount ->
                        change.consume()
                        val next = x.value + amount
                        scope.launch { x.snapTo(next) }
                        val now = if (next > limit) 1 else if (next < -limit) -1 else 0
                        if (now != armed) {
                            armed = now
                            if (now != 0) view.tick()
                        }
                    }
                }
                .shortTap(tap, after = 160L, onClick = { edit() })
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction("Edit") { edit(); true },
                        CustomAccessibilityAction("Delete") { delete(); true }
                    )
                }
                .padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            content(tap.down)
        }
    }
}

/**
 * One tile in the Modules, Tones, Languages and Reply grids: 64 dp square cookie + name.
 * Switched off = only an outline, faded. While it is held and moved = lifted with a shadow, no name.
 */
@Composable
fun ModuleTile(
    name: String,
    on: Boolean,
    modifier: Modifier = Modifier,
    pressed: Boolean = false,
    lifted: Boolean = false,
    glyph: @Composable (ink: Color) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val turn by animateFloatAsState(if (lifted) 8f else if (pressed) -12f else 0f, RapchaMotion.bounce(700), label = "tile_turn")
    val scale by animateFloatAsState(if (lifted) 1.12f else if (pressed) 0.92f else 1f, RapchaMotion.bounce(700), label = "tile_scale")
    val shadow by animateDpAsState(if (lifted) 14.dp else 0.dp, RapchaMotion.smooth(350), label = "tile_shadow")
    val rim by animateColorAsState(if (on) c.surface else c.outline, RapchaMotion.smooth(400), label = "tile_rim")
    val fill by animateColorAsState(if (on) c.surface else c.background, RapchaMotion.smooth(400), label = "tile_fill")
    Column(
        modifier = modifier.padding(top = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(
            Modifier
                .size(64.dp)
                .graphicsLayer {
                    rotationZ = turn
                    scaleX = scale
                    scaleY = scale
                    shadowElevation = shadow.toPx()
                    shape = SquareShadow
                    clip = false
                }
                .background(rim, SquareCookie)
                .padding(2.5.dp)
                .background(fill, SquareCookie),
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.graphicsLayer { alpha = if (on) 1f else 0.5f }) { glyph(c.primary) }
        }
        Text(
            name,
            style = RapchaType.Small,
            color = if (on) c.onBackground else c.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.graphicsLayer { alpha = if (lifted) 0f else 1f }
        )
    }
}

/** Connected choice buttons (Auto / UK / US, Manual / Automatic). The chosen one becomes a full pill with a check. */
@Composable
fun <T> RapchaChoice(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    onTapSelected: (() -> Unit)? = null,
    container: Color = MaterialTheme.colorScheme.surface,
    optionModifier: (T) -> Modifier = { Modifier },
    label: @Composable RowScope.(T, Color) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        options.forEachIndexed { i, option ->
            val on = option == selected
            val left by animateDpAsState(if (on || i == 0) 26.dp else 10.dp, RapchaMotion.bounce(), label = "choice_l")
            val right by animateDpAsState(if (on || i == options.lastIndex) 26.dp else 10.dp, RapchaMotion.bounce(), label = "choice_r")
            val box by animateColorAsState(if (on) c.primary else container, RapchaMotion.smooth(300), label = "choice_box")
            val ink = if (on) c.onPrimary else c.onSurface
            Row(
                modifier = optionModifier(option)
                    .weight(1f)
                    .heightIn(min = 52.dp)
                    .background(box, RoundedCornerShape(topStart = left, bottomStart = left, topEnd = right, bottomEnd = right))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.RadioButton
                    ) {
                        view.tick()
                        if (on) onTapSelected?.invoke() else onSelect(option)
                    }
                    .semantics { this.selected = on }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
            ) {
                AnimatedVisibility(
                    visible = on,
                    enter = expandHorizontally(RapchaMotion.bounce(300)) + fadeIn(),
                    exit = shrinkHorizontally(RapchaMotion.smooth(200)) + fadeOut()
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
                }
                label(option, ink)
            }
        }
    }
}

/** One bottom-bar item. The square cookie springs in behind the chosen icon. */
@Composable
fun RowScope.NavCookieItem(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    val scale by animateFloatAsState(if (selected) 1f else 0.3f, RapchaMotion.bounce(550), label = "nav_scale")
    val turn by animateFloatAsState(if (selected) 0f else -45f, RapchaMotion.bounce(550), label = "nav_turn")
    val alpha by animateFloatAsState(if (selected) 1f else 0f, RapchaMotion.smooth(250), label = "nav_alpha")
    Column(
        modifier = modifier
            .weight(1f)
            .heightIn(min = 66.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab
            ) {
                if (!selected) view.tick()
                onClick()
            }
            .semantics { this.selected = selected },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        rotationZ = turn
                        this.alpha = alpha
                    }
                    .background(c.primaryContainer, SquareCookie)
            )
            Icon(
                icon,
                contentDescription = null,
                tint = if (selected) c.onPrimaryContainer else c.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
        }
        Text(
            label,
            style = RapchaType.Small,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) c.onBackground else c.onSurfaceVariant,
            maxLines = 1
        )
    }
}

/** The app's own lifesaver ring, the same picture the bubble uses. */
@Composable
fun LifesaverRing(size: Dp, modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.ic_lifebuoy_ring), contentDescription = null, modifier = modifier.size(size))
}

/** Small round badge on a big cookie: green check, or orange "!" when something needs the user. */
@Composable
fun OkBadge(
    good: Boolean,
    goodIcon: ImageVector,
    warnIcon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 26.dp,
    edge: Color = MaterialTheme.colorScheme.surface
) {
    val t = rapchaTones()
    Box(
        modifier = modifier
            .size(size + 6.dp)
            .background(edge, CircleShape)
            .padding(3.dp)
            .background(if (good) t.good else t.warn, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            if (good) goodIcon else warnIcon,
            contentDescription = null,
            tint = if (good) MaterialTheme.colorScheme.surface else t.onWarn,
            modifier = Modifier.size(size * 0.58f)
        )
    }
}

/** New things pop in: small and turned -> normal. */
fun Modifier.popIn(key: Any? = Unit): Modifier = composed {
    val p = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { p.animateTo(1f, RapchaMotion.bounce(700)) }
    graphicsLayer {
        val v = p.value
        scaleX = 0.3f + 0.7f * v
        scaleY = 0.3f + 0.7f * v
        rotationZ = -45f * (1f - v)
        alpha = (v * 3f).coerceIn(0f, 1f)
    }
}

/**
 * For a page that opens from another page: it slides in once from the right and fades in.
 * Put it on the page's root. The old page is not kept alive, so state and back buttons work as before.
 */
fun Modifier.pageIn(): Modifier = composed {
    var played by rememberSaveable { mutableStateOf(false) }
    val p = remember { Animatable(if (played) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!played) {
            played = true
            p.animateTo(1f, RapchaMotion.smooth(450))
        }
    }
    graphicsLayer {
        translationX = (1f - p.value) * size.width * 0.25f
        alpha = p.value
    }
}

/** Shakes side to side each time [count] goes up. Use with a red line of text for "something is missing". */
fun Modifier.shakeOn(count: Int): Modifier = composed {
    val x = remember { Animatable(0f) }
    LaunchedEffect(count) {
        if (count > 0) {
            for (target in listOf(-6f, 6f, -6f, 6f, 0f)) x.animateTo(target, tween(80))
        }
    }
    graphicsLayer { translationX = x.value * density }
}

// ───────────────────────────── 7. ASK FIRST, SHEETS, SNACKBAR ─────────────────────────────

/**
 * "Are you sure?" box. Tapping outside only wiggles it.
 * Yes plays the long animation (solid red + white X), the box fades, and then [onYes] runs.
 */
@Composable
fun AskFirstDialog(
    title: String,
    yes: String,
    onYes: () -> Unit,
    onNo: () -> Unit,
    modifier: Modifier = Modifier,
    line: String? = null,
    no: String = "Cancel",
    icon: ImageVector = Icons.Rounded.DeleteOutline,
    yesModifier: Modifier = Modifier,
    noModifier: Modifier = Modifier
) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val action = rememberLongAction()
    var shown by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(false) }
    val wiggle = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown = true }
    val scale by animateFloatAsState(if (shown) 1f else 0.85f, RapchaMotion.bounce(450), label = "ask_scale")
    val alpha by animateFloatAsState(if (shown) 1f else 0f, RapchaMotion.smooth(250), label = "ask_alpha")

    Dialog(
        onDismissRequest = {
            if (!locked) {
                view.tick()
                scope.launch {
                    for (target in listOf(-2.5f, 2.5f, -2.5f, 0f)) wiggle.animateTo(target, tween(100))
                }
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 320.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    this.alpha = alpha
                    rotationZ = wiggle.value
                }
                .background(c.surface, RoundedCornerShape(28.dp))
                .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
            LongCookie(
                action = action,
                icon = icon,
                container = c.errorContainer,
                content = c.error
            )
            Text(
                title,
                style = RapchaType.Name,
                color = c.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(top = 14.dp)
                    .semantics { heading() }
            )
            if (line != null) {
                Text(
                    line,
                    style = RapchaType.Soft,
                    color = c.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            }
            FitButtons(Modifier.padding(top = 22.dp)) {
                RapchaPill(
                    text = no,
                    onClick = { if (!locked) onNo() },
                    after = 100L,
                    modifier = noModifier
                )
                RapchaPill(
                    text = yes,
                    style = PillStyle.Danger,
                    after = 0L,
                    onClick = {
                        if (!locked) {
                            locked = true
                            action.play(success = false) {
                                shown = false
                                scope.launch {
                                    delay(300)
                                    onYes()
                                }
                            }
                        }
                    },
                    modifier = yesModifier
                )
            }
        }
    }
}

/**
 * Bottom sheet in Rapcha's look. Inside, call close { } to slide it down first and then do the next thing.
 * While [locked] is true (a save animation is playing) it cannot be swiped or tapped away.
 * Long content scrolls. Put Save, Cancel or Delete in [actions]: they stay at the bottom and never scroll away. Pass scroll = false only when you put a lazy list or lazy grid inside.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RapchaSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    locked: Boolean = false,
    scroll: Boolean = true,
    actions: (@Composable (close: (after: () -> Unit) -> Unit) -> Unit)? = null,
    content: @Composable ColumnScope.(close: (after: () -> Unit) -> Unit) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val isLocked by rememberUpdatedState(locked)
    var closing by remember { mutableStateOf(false) }
    // Remembered on purpose: a new lambda would build a new sheet state on every recomposition.
    val mayMove = remember { { value: SheetValue -> value != SheetValue.Hidden || !isLocked || closing } }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = mayMove)
    ModalBottomSheet(
        onDismissRequest = { if (!isLocked || closing) onDismiss() },
        modifier = modifier,
        sheetState = state,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = c.surface,
        contentColor = c.onSurface,
        dragHandle = {
            Box(Modifier.fillMaxWidth().height(30.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(width = 32.dp, height = 4.dp).background(c.outline, CircleShape))
            }
        },
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !locked)
    ) {
        val close: (after: () -> Unit) -> Unit = { after ->
            if (!closing) {
                closing = true
                scope.launch { state.hide() }.invokeOnCompletion {
                    onDismiss()
                    after()
                }
            }
        }
        Column(Modifier.fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .padding(start = 20.dp, end = 20.dp, bottom = if (actions == null) 24.dp else 12.dp)
            ) {
                content(close)
            }
            if (actions != null) {
                FitButtons(Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp)) { actions(close) }
            }
        }
    }
}

enum class SnackKind { Good, Removed, Info }

@Immutable
data class SnackMessage(
    val text: String,
    val icon: ImageVector,
    val kind: SnackKind,
    val id: Int,
    /** A button on the message, for example "Undo". */
    val action: String? = null,
    val onAction: (() -> Unit)? = null
)

@Stable
class RapchaSnackState {
    var message by mutableStateOf<SnackMessage?>(null)
        private set
    private var next = 0

    fun show(
        text: String,
        icon: ImageVector = Icons.Rounded.Check,
        kind: SnackKind = SnackKind.Good,
        action: String? = null,
        onAction: (() -> Unit)? = null
    ) {
        next += 1
        message = SnackMessage(text, icon, kind, next, action, onAction)
    }

    internal fun clear(id: Int) {
        if (message?.id == id) message = null
    }
}

/** Provide one state at the top (VoiceTypingScreen), then call LocalRapchaSnack.current.show("Copied"). */
val LocalRapchaSnack = staticCompositionLocalOf { RapchaSnackState() }

/** Put this once at the bottom of the screen, above the bottom bar. */
@Composable
fun RapchaSnackHost(state: RapchaSnackState, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val t = rapchaTones()
    val now = state.message
    val last = remember { arrayOfNulls<SnackMessage>(1) } // keeps the text while it slides away
    if (now != null) last[0] = now
    LaunchedEffect(now?.id) {
        if (now != null) {
            delay(if (now.action != null) 6000 else 2300)
            state.clear(now.id)
        }
    }
    val on by animateFloatAsState(if (now != null) 1f else 0f, RapchaMotion.bounce(450), label = "snack")
    val shown = last[0] ?: return
    if (now == null && on <= 0.01f) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .graphicsLayer {
                translationY = (1f - on) * 24f * density
                scaleX = 0.96f + 0.04f * on
                scaleY = 0.96f + 0.04f * on
                alpha = on.coerceIn(0f, 1f)
            }
            .heightIn(min = 52.dp)
            .background(c.inverseSurface, RoundedCornerShape(16.dp))
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CookieIcon(
            icon = shown.icon,
            size = 36.dp,
            iconSize = 20.dp,
            container = when (shown.kind) {
                SnackKind.Good -> t.goodBox
                SnackKind.Removed -> c.errorContainer
                SnackKind.Info -> c.primaryContainer
            },
            content = when (shown.kind) {
                SnackKind.Good -> t.good
                SnackKind.Removed -> c.error
                SnackKind.Info -> c.onPrimaryContainer
            }
        )
        Text(
            shown.text,
            style = RapchaType.Soft,
            fontWeight = FontWeight.Medium,
            color = c.inverseOnSurface,
            modifier = Modifier.weight(1f)
        )
        if (shown.action != null) {
            val tap = rememberShortTap()
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        val s = if (tap.down) 0.94f else 1f
                        scaleX = s
                        scaleY = s
                    }
                    .heightIn(min = 44.dp)
                    .background(c.inverseOnSurface, RoundedCornerShape(22.dp))
                    .shortTap(tap, after = 40L) {
                        if (state.message?.id == shown.id) {
                            state.clear(shown.id)
                            shown.onAction?.invoke()
                        }
                    }
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(shown.action, style = RapchaType.Button, color = c.inverseSurface, maxLines = 1)
            }
        }
    }
}

// ───────────────────────────── 8. LOADER, WAVY TEXT LINES, RING ─────────────────────────────

private const val MORPH_POINTS = 96

/** 35 steps = the 7 shapes 5 times = exactly 12 full turns, so the loop has no jump. */
private const val MORPH_STEPS = 35
private const val MORPH_TURN = 12f * 360f / MORPH_STEPS

private fun sampled(radius: (Double) -> Double): FloatArray {
    val raw = DoubleArray(384) { radius(it / 384.0 * 2.0 * PI) }
    val soft = DoubleArray(MORPH_POINTS) { i ->
        var sum = 0.0
        for (j in -5..5) sum += raw[(i * 4 + j + 384) % 384]
        sum / 11.0
    }
    val norm = sqrt(soft.sumOf { it * it } / MORPH_POINTS)
    return FloatArray(MORPH_POINTS) { (soft[it] / norm).toFloat() }
}

private fun pentagonRadius(a: Double): Double {
    val k = 2.0 * PI / 5.0
    val b = (((a + PI / 2.0) % k) + k) % k - k / 2.0
    return cos(k / 2.0) / cos(b)
}

private fun pillRadius(a: Double): Double {
    val c = cos(a - PI / 4.0)
    val s = sin(a - PI / 4.0)
    var low = 0.0
    var high = 2.0
    repeat(22) {
        val m = (low + high) / 2.0
        val x = m * c
        if (hypot(x - x.coerceIn(-0.42, 0.42), m * s) <= 0.5) low = m else high = m
    }
    return low
}

private fun ovalRadius(a: Double): Double =
    1.0 / sqrt(cos(a + PI / 4.0).pow(2) + (sin(a + PI / 4.0) / 0.72).pow(2))

private val MorphShapes: List<FloatArray> by lazy(LazyThreadSafetyMode.NONE) {
    listOf(
        sampled { 1.0 + 0.13 * cos(10.0 * it) },
        sampled { 1.0 + 0.07 * cos(9.0 * it) },
        sampled(::pentagonRadius),
        sampled(::pillRadius),
        sampled { 1.0 + 0.10 * cos(8.0 * it) },
        sampled(::squareCookieRadius),
        sampled(::ovalRadius)
    )
}

/** Google's Expressive loader: one shape keeps changing into the next. Use it instead of a spinning circle. */
@Composable
fun MorphLoader(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    color: Color = MaterialTheme.colorScheme.primary
) {
    val forever = rememberInfiniteTransition(label = "loader")
    val time by forever.animateFloat(
        initialValue = 0f,
        targetValue = MORPH_STEPS.toFloat(),
        animationSpec = infiniteRepeatable(tween(MORPH_STEPS * 650, easing = LinearEasing)),
        label = "loader_time"
    )
    val path = remember { Path() }
    Canvas(modifier.size(size).semantics { contentDescription = "Loading" }) {
        val step = floor(time).toInt()
        val u = ((time - step) / 0.7f).coerceAtMost(1f)
        val v = u - 1f
        val s = 1f + 2.3f * v * v * v + 1.3f * v * v
        val from = MorphShapes[step % 7]
        val to = MorphShapes[(step + 1) % 7]
        val r = this.size.minDimension * 0.4f
        path.rewind()
        for (i in 0 until MORPH_POINTS) {
            val a = 2.0 * PI * i / MORPH_POINTS
            val q = (from[i] + (to[i] - from[i]) * s) * r
            val x = center.x + (q * cos(a)).toFloat()
            val y = center.y + (q * sin(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        rotate(degrees = (time * (MORPH_TURN - 90f) + step * 90f + s * 90f) % 360f) { drawPath(path, color) }
    }
}

/**
 * Wavy lines that look like cartoon writing. Short reply = 2, Medium = 3, Long = 4.
 * Even gaps. The last line is shorter. With draw = true the lines are written one by one.
 */
@Composable
fun WavyLines(
    count: Int,
    modifier: Modifier = Modifier,
    size: Dp = 38.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    draw: Boolean = false
) {
    val p = remember { Animatable(if (draw) 0f else 1f) }
    LaunchedEffect(draw) { if (draw) p.animateTo(1f, tween(400 + 140 * count, delayMillis = 300, easing = LinearEasing)) }
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val gap = 5f
        val first = 12f - (count - 1) * gap / 2f
        val progress = p.value * count
        for (line in 0 until count) {
            val y = first + line * gap
            val waves = if (line == count - 1) 4 else 6
            val bend = if (line % 2 == 0) -1.7f else 1.7f
            val part = (progress - line).coerceIn(0f, 1f)
            if (part <= 0f) continue
            val path = Path().apply {
                moveTo(3f * u, y * u)
                for (w in 0 until waves) {
                    val x = 3f + 3f * w
                    val up = if (w % 2 == 0) bend else -bend
                    quadraticTo((x + 1.5f) * u, (y + up) * u, (x + 3f) * u, y * u)
                }
            }
            val reach = 3f * waves * part
            clipRect(right = (4f + reach) * u) {
                drawPath(path, color, style = Stroke(2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

/** Big round gauge for "Today". [fraction] = how much is LEFT (1 = full). */
@Composable
fun LeftRing(
    fraction: Float,
    modifier: Modifier = Modifier,
    size: Dp = 116.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    track: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    content: @Composable BoxScope.() -> Unit
) {
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(fraction) {
        delay(250)
        sweep.animateTo(fraction.coerceIn(0f, 1f), RapchaMotion.smooth(1100))
    }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 12.dp.toPx()
            val inset = 4.dp.toPx() + w / 2f
            val area = Size(this.size.width - inset * 2, this.size.height - inset * 2)
            val style = Stroke(w, cap = StrokeCap.Round)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), area, style = Stroke(w))
            if (sweep.value > 0f) {
                drawArc(color, -90f, 360f * sweep.value, false, Offset(inset, inset), area, style = style)
            }
        }
        content()
    }
}

// ───────────────────────────── 9. SETTINGS TILES AND "HOLD TO SEE HOW" ─────────────────────────────

/** A title whose words stay whole. With very big text it gets a little smaller before a word would be cut in two. */
@Composable
fun WholeWords(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val fontScale = LocalDensity.current.fontScale
    var size by remember(text, fontScale) { mutableFloatStateOf(1f) }
    Text(
        text = text,
        style = style.copy(
            fontSize = style.fontSize * size,
            lineHeight = if (style.lineHeight.isSpecified) style.lineHeight * size else style.lineHeight
        ),
        color = color,
        onTextLayout = { result ->
            val cut = (0 until result.lineCount - 1).any { line ->
                val end = result.getLineEnd(line)
                end in 1 until text.length && !text[end - 1].isWhitespace() && !text[end].isWhitespace()
            }
            if (cut && size > 0.65f) size -= 0.05f
        },
        modifier = modifier
    )
}

/** Settings tile. Tap = show how it works, with the switch. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ControlTile(
    title: String,
    icon: ImageVector,
    on: Boolean,
    @Suppress("UNUSED_PARAMETER") onToggle: (Boolean) -> Unit = {},
    onExplain: () -> Unit,
    modifier: Modifier = Modifier,
    rowTag: String = "",
    switchTag: String = ""
) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    var tapDown by remember { mutableStateOf(false) }
    val activeDown = pressed || tapDown
    val corner by animateDpAsState(if (on) 28.dp else 18.dp, RapchaMotion.bounce(), label = "tile_corner")
    val scale by animateFloatAsState(if (activeDown) 0.96f else 1f, RapchaMotion.bounce(350), label = "tile_scale")
    val box by animateColorAsState(if (on) c.primaryContainer else c.surface, RapchaMotion.smooth(350), label = "tile_box")
    Box(
        modifier = modifier
            .then(if (rowTag.isEmpty()) Modifier else Modifier.testTag(rowTag))
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .heightIn(min = 116.dp)
            .background(box, RoundedCornerShape(corner)),
        propagateMinConstraints = true
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 116.dp)
                .padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                CookieIcon(
                    icon = icon,
                    container = if (on) c.primary else c.surfaceContainerHigh,
                    content = if (on) c.onPrimary else c.onSurfaceVariant,
                    tilt = activeDown
                )
                Spacer(Modifier.weight(1f))
                if (on) {
                    CookieIcon(
                        icon = Icons.Rounded.Check,
                        size = 24.dp,
                        iconSize = 14.dp,
                        container = c.primary,
                        content = c.onPrimary,
                        modifier = Modifier.popIn()
                    )
                } else {
                    Box(Modifier.size(24.dp).border(2.dp, c.outline, CircleShape))
                }
            }
            WholeWords(
                title,
                style = RapchaType.Soft.copy(fontWeight = FontWeight.SemiBold),
                color = if (on) c.onPrimaryContainer else c.onSurface,
                modifier = Modifier.padding(top = 10.dp)
            )
        }
        Box(
            Modifier
                .matchParentSize()
                .then(if (switchTag.isEmpty()) Modifier else Modifier.testTag(switchTag))
                .combinedClickable(
                    interactionSource = source,
                    indication = null,
                    onLongClickLabel = "See how it works",
                    onLongClick = {
                        view.tick(Tick.PickUp)
                        onExplain()
                    },
                    onClick = {
                        if (!tapDown) {
                            tapDown = true
                            view.tick()
                            scope.launch {
                                delay(120L)
                                tapDown = false
                                onExplain()
                            }
                        }
                    }
                )
                .semantics {
                    role = Role.Button
                    contentDescription = "$title, ${if (on) "On" else "Off"}"
                }
        )
    }
}

enum class Feature { SmartMode, VoiceRing, AlwaysOn, HideInLandscape, HideWhenOffline, PixelGlow }

/**
 * The little moving picture in the "hold to see how" sheet. It plays when it opens, when [on] changes
 * and when it is tapped. ON shows what the feature does, OFF shows what the user will NOT get (red X).
 */
@Composable
fun FeaturePicture(feature: Feature, on: Boolean, modifier: Modifier = Modifier) {
    var round by remember { mutableIntStateOf(0) }
    val c = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(184.dp)
            .background(c.surfaceContainerLow, RoundedCornerShape(24.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = "Play again",
                role = Role.Button
            ) { round += 1 },
        contentAlignment = Alignment.Center
    ) {
        // A new key starts the scene from the beginning.
        key(feature, on, round) {
            when (feature) {
                Feature.SmartMode -> SmartModeScene(on)
                Feature.VoiceRing -> VoiceRingScene(on)
                Feature.AlwaysOn -> AlwaysOnScene(on)
                Feature.HideInLandscape -> HideInLandscapeScene(on)
                Feature.HideWhenOffline -> HideWhenOfflineScene(on)
                Feature.PixelGlow -> PixelGlowScene(on)
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(10.dp)
                .size(32.dp)
                .background(c.surface, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Replay, contentDescription = null, tint = c.primary, modifier = Modifier.size(17.dp))
        }
    }
}

/** Small cookie that appears and then plays the long animation: green check or red X. */
@Composable
private fun VerdictCookie(
    shown: Boolean,
    success: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    icon: ImageVector? = null,
    glyph: (@Composable () -> Unit)? = null
) {
    val action = rememberLongAction()
    val a by animateFloatAsState(if (shown) 1f else 0f, RapchaMotion.bounce(450), label = "verdict")
    LaunchedEffect(shown) {
        if (shown) {
            delay(220)
            action.play(success)
        }
    }
    LongCookie(
        action = action,
        icon = icon,
        glyph = glyph,
        size = size,
        iconSize = size * 0.6f,
        shape = SquareCookie,
        modifier = modifier.graphicsLayer {
            scaleX = 0.4f + 0.6f * a
            scaleY = 0.4f + 0.6f * a
            alpha = a.coerceIn(0f, 1f)
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmartModeScene(on: Boolean) {
    val c = MaterialTheme.colorScheme
    val t = rapchaTones()
    val view = LocalView.current
    var words by remember { mutableStateOf(false) }
    var marked by remember { mutableStateOf(false) }
    var cleaned by remember { mutableStateOf(false) }
    var off by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(250)
        words = true
        if (on) {
            delay(750)
            marked = true
            delay(800)
            cleaned = true
            view.tick(Tick.Good)
        } else {
            delay(950)
            off = true
        }
    }
    val textAlpha by animateFloatAsState(if (words) 1f else 0f, RapchaMotion.smooth(400), label = "words")
    val spark by animateFloatAsState(if (cleaned) 1f else 0f, RapchaMotion.bounce(600), label = "spark")
    val isDark = c.background.luminance() < 0.5f
    val boxBg = if (isDark) c.surfaceContainerHigh else c.surface
    val boxBorder = if (isDark) Modifier.border(1.5.dp, c.outline, RoundedCornerShape(20.dp)) else Modifier
    val fillerBg = if (isDark) t.warn else t.warnBox
    val fillerInk = if (isDark) t.onWarn else t.warn
    Box {
        Row(
            Modifier
                .width(240.dp)
                .background(boxBg, RoundedCornerShape(20.dp))
                .then(boxBorder)
                .padding(start = 10.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CookieIcon(Icons.Rounded.Mic, size = 30.dp, iconSize = 17.dp, container = c.primaryContainer, content = c.onPrimaryContainer)
            FlowRow(Modifier.weight(1f).graphicsLayer { alpha = textAlpha }) {
                val word: @Composable (String) -> Unit = { text ->
                    Text(text, style = RapchaType.Soft, color = c.onSurface, softWrap = false, modifier = Modifier.padding(end = 4.dp))
                }
                val filler: @Composable (String) -> Unit = { text ->
                    AnimatedVisibility(
                        visible = !cleaned,
                        exit = shrinkHorizontally(RapchaMotion.smooth(500)) + fadeOut(tween(350))
                    ) {
                        Text(
                            text,
                            style = RapchaType.Soft,
                            color = if (marked) fillerInk else c.onSurface,
                            softWrap = false,
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .background(if (marked) fillerBg else Color.Transparent, RoundedCornerShape(5.dp))
                                .padding(horizontal = if (marked) 3.dp else 0.dp)
                        )
                    }
                }
                filler("um")
                filler("so")
                word("I'll")
                filler("uh")
                word("call")
                word("you")
                word(if (cleaned) "tomorrow." else "tomorrow")
            }
        }
        Icon(
            Icons.Rounded.AutoAwesome,
            contentDescription = null,
            tint = c.primary,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 8.dp, y = (-12).dp)
                .size(26.dp)
                .graphicsLayer {
                    scaleX = spark
                    scaleY = spark
                    rotationZ = -60f * (1f - spark)
                }
        )
        if (!on) {
            VerdictCookie(
                shown = off,
                success = false,
                icon = Icons.Rounded.AutoAwesome,
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 9.dp, y = (-11).dp)
            )
        }
    }
}

@Composable
private fun DashedCircle(size: Dp, alpha: Float, modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.outline
    Canvas(modifier.size(size).graphicsLayer { this.alpha = alpha }) {
        val w = 2.dp.toPx()
        drawCircle(
            ink,
            radius = (this.size.minDimension - w) / 2f,
            style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
        )
    }
}

@Composable
private fun VoiceRingScene(on: Boolean) {
    val view = LocalView.current
    var ring by remember { mutableStateOf(!on) }
    var verdict by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (on) {
            delay(300)
            ring = true
            view.tick()
            delay(600)
        } else {
            delay(500)
            ring = false
            delay(450)
        }
        verdict = true
    }
    val scale by animateFloatAsState(if (ring) 1f else 0f, RapchaMotion.bounce(550), label = "ring")
    val ghost by animateFloatAsState(if (!on && !ring) 1f else 0f, RapchaMotion.smooth(350), label = "ghost")
    Box(Modifier.size(120.dp), contentAlignment = Alignment.Center) {
        DashedCircle(76.dp, ghost)
        LifesaverRing(
            74.dp,
            Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = scale.coerceIn(0f, 1f)
            }
        )
        VerdictCookie(
            shown = verdict,
            success = on,
            size = 30.dp,
            glyph = { LifesaverRing(18.dp) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp)
        )
    }
}

/** A tiny phone, 98 x 156 dp. Things inside are placed from the bottom left. */
@Composable
private fun MiniPhone(
    keyboard: Boolean,
    lines: Int = 3,
    content: @Composable BoxScope.(keyboardLift: Dp) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val isDark = c.background.luminance() < 0.5f
    val phoneBg = if (isDark) c.surfaceContainerHigh else c.surface
    val phoneBorder = if (isDark) c.onSurfaceVariant.copy(alpha = 0.72f) else c.surfaceContainerHigh
    val lineColor = if (isDark) c.onSurfaceVariant.copy(alpha = 0.65f) else c.surfaceContainerHigh
    val kbBg = if (isDark) c.surfaceContainerHighest else c.surfaceContainerHigh
    val keyBg = if (isDark) c.onSurfaceVariant.copy(alpha = 0.45f) else c.surface
    val up by animateDpAsState(if (keyboard) 52.dp else 0.dp, RapchaMotion.smooth(450), label = "mini_keyboard")
    Box(
        Modifier
            .size(width = 98.dp, height = 156.dp)
            .graphicsLayer {
                shape = RoundedCornerShape(18.dp)
                clip = true
            }
            .background(phoneBg)
            .border(2.dp, phoneBorder, RoundedCornerShape(18.dp))
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (part in listOf(1f, 0.7f, 1f).take(lines)) {
                Box(Modifier.fillMaxWidth(part).height(8.dp).background(lineColor, CircleShape))
            }
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .offset(y = 52.dp - up)
                .fillMaxWidth()
                .height(52.dp)
                .background(kbBg)
                .padding(7.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            repeat(3) { Box(Modifier.fillMaxWidth().weight(1f).background(keyBg, RoundedCornerShape(4.dp))) }
        }
        content(up)
    }
}

@Composable
private fun AlwaysOnScene(on: Boolean) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    var keyboard by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var finger by remember { mutableIntStateOf(0) } // 0 hidden, 1 shown, 2 pressing
    var ringOut by remember { mutableStateOf(false) }
    var notHere by remember { mutableStateOf(false) }

    suspend fun tapTheBox() {
        finger = 1
        delay(350)
        finger = 2
        focused = true
        view.tick()
        delay(210)
        finger = 0
        keyboard = true
    }
    LaunchedEffect(Unit) {
        if (on) {
            delay(600)
            tapTheBox()
            delay(290)
            ringOut = true
            view.tick()
            delay(1550)
            keyboard = false
            focused = false
            delay(250)
            ringOut = false
        } else {
            delay(350)
            notHere = true
            delay(1350)
            tapTheBox()
            delay(290)
            ringOut = true
            view.tick()
            delay(1450)
            keyboard = false
            focused = false
            delay(200)
            ringOut = false
        }
    }
    // ON: resting = half hidden at the edge. OFF: resting = not there at all.
    val out by animateFloatAsState(if (ringOut) 1f else 0f, RapchaMotion.bounce(550), label = "ring_out")
    val ghost by animateFloatAsState(if (notHere) 1f else 0f, RapchaMotion.smooth(350), label = "ghost")
    val fingerAlpha by animateFloatAsState(if (finger > 0) 1f else 0f, tween(250), label = "finger_alpha")
    val fingerScale by animateFloatAsState(
        when (finger) { 0 -> 1.5f; 1 -> 1f; else -> 0.7f },
        RapchaMotion.bounce(300),
        label = "finger_scale"
    )
    val isDark = c.background.luminance() < 0.5f
    MiniPhone(keyboard) { lift ->
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .offset(x = 7.dp, y = -(8.dp + lift))
                .size(width = 55.dp, height = 16.dp)
                .background(if (isDark) c.surfaceContainerLowest else c.surfaceContainerLow, CircleShape)
                .border(
                    if (focused) 2.dp else 1.5.dp,
                    if (focused) c.primary else if (isDark) c.onSurfaceVariant else c.outline,
                    CircleShape
                )
        )
        if (!on) {
            DashedCircle(26.dp, ghost, Modifier.align(Alignment.BottomEnd).offset(x = 14.dp, y = (-88).dp))
        }
        LifesaverRing(
            28.dp,
            Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 14.dp - 18.dp * out, y = -(87.dp - 32.dp * out))
                .graphicsLayer {
                    if (on) {
                        alpha = 0.6f + 0.4f * out.coerceIn(0f, 1f)
                    } else {
                        alpha = out.coerceIn(0f, 1f)
                        scaleX = out
                        scaleY = out
                    }
                }
        )
        if (!on) {
            VerdictCookie(
                shown = notHere,
                success = false,
                glyph = { LifesaverRing(15.dp) },
                modifier = Modifier.align(Alignment.BottomEnd).offset(x = (-4).dp, y = (-89).dp)
            )
        }
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .offset(x = 24.dp, y = (-6).dp)
                .size(20.dp)
                .graphicsLayer {
                    alpha = fingerAlpha
                    scaleX = fingerScale
                    scaleY = fingerScale
                }
                .background(c.onSurface.copy(alpha = 0.35f), CircleShape)
                .border(3.dp, c.surface.copy(alpha = 0.75f), CircleShape)
        )
    }
}

/** The phone turns and a game starts. ON: the ring goes, and only the keyboard brings it. OFF: it stays on the game. */
@Composable
private fun HideInLandscapeScene(on: Boolean) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    var sideways by remember { mutableStateOf(false) }
    var game by remember { mutableStateOf(false) }
    var ring by remember { mutableStateOf(true) }
    var keyboard by remember { mutableStateOf(false) }
    var inTheWay by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(700)
        if (on) ring = false
        sideways = true
        view.tick()
        delay(420)
        game = true
        if (on) {
            delay(1500)
            keyboard = true
            delay(420)
            ring = true
            view.tick()
            delay(1500)
            ring = false
            keyboard = false
        } else {
            delay(800)
            inTheWay = true
        }
    }
    val turn by animateFloatAsState(if (sideways) 1f else 0f, RapchaMotion.bounce(650), label = "turn")
    val gameAlpha by animateFloatAsState(if (game) 1f else 0f, RapchaMotion.smooth(300), label = "game")
    val out by animateFloatAsState(if (ring) 1f else 0f, if (ring) RapchaMotion.bounce(500) else RapchaMotion.smooth(220), label = "ring_out")
    val up by animateDpAsState(if (keyboard) 38.dp else 0.dp, RapchaMotion.smooth(420), label = "wide_keyboard")
    val isDark = c.background.luminance() < 0.5f
    val phoneBg = if (isDark) c.surfaceContainerHigh else c.surface
    val phoneBorder = if (isDark) c.onSurfaceVariant.copy(alpha = 0.72f) else c.surfaceContainerHigh
    val lineColor = if (isDark) c.onSurfaceVariant.copy(alpha = 0.65f) else c.surfaceContainerHigh
    val keyBg = if (isDark) c.onSurfaceVariant.copy(alpha = 0.45f) else c.surface
    Box(Modifier.size(width = 172.dp, height = 160.dp), contentAlignment = Alignment.Center) {
        // The phone itself. It really turns.
        Box(
            Modifier
                .size(width = 98.dp, height = 156.dp)
                .graphicsLayer {
                    rotationZ = -90f * turn
                    shape = RoundedCornerShape(18.dp)
                    clip = true
                }
                .background(phoneBg)
                .border(2.dp, phoneBorder, RoundedCornerShape(18.dp))
        ) {
            Column(
                Modifier
                    .padding(horizontal = 10.dp, vertical = 12.dp)
                    .graphicsLayer { alpha = 1f - gameAlpha },
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (part in listOf(1f, 0.7f, 1f)) {
                    Box(Modifier.fillMaxWidth(part).height(8.dp).background(lineColor, CircleShape))
                }
            }
        }
        // The game on the turned phone.
        Box(
            Modifier
                .size(width = 152.dp, height = 94.dp)
                .graphicsLayer {
                    alpha = gameAlpha
                    shape = RoundedCornerShape(16.dp)
                    clip = true
                }
                .background(c.primaryContainer)
        ) {
            Icon(
                Icons.Rounded.SportsEsports,
                contentDescription = null,
                tint = c.onPrimaryContainer,
                modifier = Modifier.align(Alignment.Center).offset(y = -up / 2).size(40.dp)
            )
            for ((edge, ball) in listOf(Alignment.BottomStart to 24.dp, Alignment.BottomEnd to 16.dp)) {
                Box(
                    Modifier
                        .align(edge)
                        .padding(9.dp)
                        .size(ball)
                        .background(c.onPrimaryContainer.copy(alpha = 0.28f), CircleShape)
                )
            }
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = 38.dp - up)
                    .fillMaxWidth()
                    .height(38.dp)
                    .background(if (isDark) c.surfaceContainerHighest else c.surfaceContainerHigh)
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                repeat(2) { Box(Modifier.fillMaxWidth().weight(1f).background(keyBg, RoundedCornerShape(4.dp))) }
            }
        }
        // The ring stays upright. It moves with the edge of the phone.
        LifesaverRing(
            28.dp,
            Modifier
                .offset(x = 33.dp + 25.dp * turn, y = 6.dp - 22.dp * turn)
                .graphicsLayer {
                    scaleX = out
                    scaleY = out
                    alpha = out.coerceIn(0f, 1f)
                }
        )
        if (!on) {
            VerdictCookie(
                shown = inTheWay,
                success = false,
                icon = Icons.Rounded.SportsEsports,
                modifier = Modifier.offset(x = 74.dp, y = (-36).dp)
            )
        }
    }
}

/** A tap on the text box without internet. ON: no ring until the internet is back. OFF: the ring comes anyway. */
@Composable
private fun HideWhenOfflineScene(on: Boolean) {
    val c = MaterialTheme.colorScheme
    val t = rapchaTones()
    val view = LocalView.current
    var internet by remember { mutableStateOf(false) }
    var keyboard by remember { mutableStateOf(false) }
    var ring by remember { mutableStateOf(false) }
    var missing by remember { mutableStateOf(false) }
    var verdict by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(600)
        keyboard = true
        view.tick()
        if (on) {
            delay(500)
            missing = true
            delay(1500)
            internet = true
            delay(380)
            missing = false
            ring = true
            view.tick(Tick.Good)
        } else {
            delay(450)
            ring = true
            delay(700)
            verdict = true
        }
    }
    val out by animateFloatAsState(if (ring) 1f else 0f, RapchaMotion.bounce(550), label = "ring_out")
    val ghost by animateFloatAsState(if (missing) 1f else 0f, RapchaMotion.smooth(350), label = "ghost")
    val isDark = c.background.luminance() < 0.5f
    Box(Modifier.size(width = 172.dp, height = 160.dp), contentAlignment = Alignment.Center) {
        MiniPhone(keyboard) { lift ->
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = 7.dp, y = -(8.dp + lift))
                    .size(width = 55.dp, height = 16.dp)
                    .background(if (isDark) c.surfaceContainerLowest else c.surfaceContainerLow, CircleShape)
                    .border(
                        if (keyboard) 2.dp else 1.5.dp,
                        if (keyboard) c.primary else if (isDark) c.onSurfaceVariant else c.outline,
                        CircleShape
                    )
            )
            DashedCircle(28.dp, ghost, Modifier.align(Alignment.BottomEnd).offset(x = (-4).dp, y = (-55).dp))
            LifesaverRing(
                28.dp,
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = (-4).dp, y = (-55).dp)
                    .graphicsLayer {
                        scaleX = out
                        scaleY = out
                        alpha = out.coerceIn(0f, 1f)
                    }
            )
        }
        // Internet off or on. A new key lets the icon pop when it changes.
        key(internet) {
            CookieIcon(
                icon = if (internet) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                size = 44.dp,
                iconSize = 24.dp,
                container = if (internet) t.goodBox else c.errorContainer,
                content = if (internet) t.good else c.error,
                modifier = Modifier.align(Alignment.TopStart).popIn()
            )
        }
        if (!on) {
            VerdictCookie(
                shown = verdict,
                success = false,
                icon = Icons.Rounded.WifiOff,
                modifier = Modifier.offset(x = 58.dp, y = (-10).dp)
            )
        }
    }
}

@Composable
private fun PixelGlowScene(on: Boolean) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    var keyboard by remember { mutableStateOf(false) }
    var glow by remember { mutableStateOf(false) }
    var notHere by remember { mutableStateOf(false) }
    var lastPlace by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(300)
        keyboard = true
        if (on) {
            delay(550)
            glow = true
            view.tick()
        } else {
            // Not above the keyboard (red X) ... it opens where you last left it.
            delay(650)
            notHere = true
            delay(1500)
            glow = true
            view.tick()
            delay(600)
            lastPlace = true
        }
    }
    val wide by animateFloatAsState(if (glow) 1f else 0f, RapchaMotion.bounce(900), label = "glow")
    val ghost by animateFloatAsState(if (notHere) 1f else 0f, RapchaMotion.smooth(350), label = "ghost")
    val place by animateFloatAsState(if (lastPlace) 1f else 0f, RapchaMotion.bounce(450), label = "place")
    val glowFromBottom = if (on) 58.dp else 104.dp
    MiniPhone(keyboard, lines = if (on) 3 else 2) {
        if (!on) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = (-57).dp)
                    .size(width = 78.dp, height = 8.dp)
                    .graphicsLayer { alpha = ghost }
                    .drawBehind {
                        val w = 2.dp.toPx()
                        drawRoundRect(
                            c.outline,
                            topLeft = Offset(w / 2f, w / 2f),
                            size = Size(size.width - w, size.height - w),
                            cornerRadius = CornerRadius(size.height / 2f),
                            style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
                        )
                    }
            )
            VerdictCookie(
                shown = notHere,
                success = false,
                icon = Icons.Rounded.Keyboard,
                modifier = Modifier.align(Alignment.BottomCenter).offset(y = (-49).dp)
            )
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .offset(y = -glowFromBottom)
                .size(width = 82.dp, height = 6.dp)
                .graphicsLayer { scaleX = wide }
                .background(
                    Brush.horizontalGradient(
                        if (c.background.luminance() < 0.5f) {
                            listOf(c.primary, c.onPrimaryContainer, c.primary)
                        } else {
                            listOf(c.primary, c.primaryContainer, c.primary)
                        }
                    ),
                    CircleShape
                )
        )
        if (!on) {
            CookieIcon(
                icon = Icons.Rounded.History,
                size = 24.dp,
                iconSize = 15.dp,
                container = c.primaryContainer,
                content = c.onPrimaryContainer,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = -(glowFromBottom - 9.dp))
                    .graphicsLayer {
                        scaleX = place
                        scaleY = place
                        alpha = place.coerceIn(0f, 1f)
                    }
            )
        }
    }
}
