/*
 * RapchaApiKey.kt  -  the API key page, its pop-ups, and the card that shows while Rapcha gets the key.
 *
 * Copy this file AS IT IS (without .txt at the end of its name) to:
 *   app/src/main/java/com/princeniithompson/rapcha/ui/expressive/RapchaApiKey.kt
 *
 * - Needs RapchaKit.kt, which is already in that folder.
 * - Plain Jetpack Compose. No new library. All colours come from MaterialTheme.
 * - Do not change the words, the numbers or the icon paths: Prince approved them in the preview.
 */
package com.princeniithompson.rapcha.ui.expressive

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.data.ThemeRepository
import com.princeniithompson.rapcha.service.autokey.AutoKeyPhase
import com.princeniithompson.rapcha.service.floating.FloatingOverlayLifecycleOwner
import com.princeniithompson.rapcha.service.floating.standStill
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// ───────────────────────────── 1. ICONS ─────────────────────────────
// One-colour icons. Never redraw them and never change a number in the path texts.

private fun keyIcon(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black))
        .build()

object KeyIcons {
    /** Automatic. */
    val Bolt: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        keyIcon("Bolt", "M12.62 2.58Q12.95 2.15 13.5 2.2Q13.69 2.22 13.87 2.32Q14.05 2.41 14.17 2.56Q14.3 2.72 14.36 2.91Q14.41 3.1 14.4 3.3L13.8 9.4H18.6Q18.95 9.4 19.23 9.62Q19.38 9.75 19.48 9.92Q19.57 10.1 19.59 10.29Q19.62 10.49 19.56 10.68Q19.5 10.87 19.38 11.03L10.98 21.43Q10.62 21.87 10.07 21.79Q9.87 21.76 9.7 21.67Q9.53 21.57 9.41 21.41Q9.28 21.25 9.23 21.06Q9.18 20.87 9.21 20.67L10.06 14.3H5.4Q5.05 14.3 4.78 14.08Q4.62 13.96 4.53 13.79Q4.43 13.61 4.41 13.42Q4.38 13.22 4.44 13.03Q4.49 12.84 4.62 12.68Z")
    }
    /** The API key. */
    val Key: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        keyIcon("Key", "M18.75 5.05C20.58 6.92 20.8 9.85 19.26 11.97C17.73 14.1 14.89 14.81 12.53 13.67L11.19 15.02L12.53 16.36C12.98 16.81 12.98 17.54 12.53 17.99L12.04 18.48C11.59 18.93 10.86 18.93 10.41 18.48L9.07 17.14L8.22 17.99L9 18.76C9.44 19.21 9.44 19.94 9 20.39L8.5 20.89C8.05 21.33 7.32 21.33 6.87 20.89L6.1 20.11L6.03 20.18C5.36 20.84 4.29 20.84 3.62 20.18C2.96 19.51 2.96 18.44 3.62 17.77L10.13 11.27C8.99 8.91 9.7 6.07 11.83 4.54C13.95 3 16.88 3.22 18.75 5.05ZM16.49 7.31C15.75 6.57 14.55 6.57 13.8 7.31C13.06 8.05 13.06 9.25 13.8 10C14.55 10.74 15.75 10.74 16.49 10C17.23 9.25 17.23 8.05 16.49 7.31Z")
    }
    /** Remove the API key. */
    val KeyOff: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        keyIcon("KeyOff", "M18.75 5.05C20.58 6.92 20.8 9.85 19.26 11.97C18.76 12.67 18.12 13.21 17.41 13.59L13.93 10.11C14.67 10.74 15.79 10.7 16.49 10C17.23 9.25 17.23 8.05 16.49 7.31C15.75 6.57 14.55 6.57 13.8 7.31C13.1 8.01 13.06 9.13 13.69 9.87L10.21 6.39C10.59 5.68 11.13 5.04 11.83 4.54C13.95 3 16.88 3.22 18.75 5.05ZM4.71 3.29 21.11 19.69Q21.25 19.83 21.32 20.02Q21.4 20.2 21.4 20.4Q21.4 20.6 21.32 20.78Q21.25 20.97 21.11 21.11Q20.97 21.25 20.78 21.32Q20.6 21.4 20.4 21.4Q20.2 21.4 20.02 21.32Q19.83 21.25 19.69 21.11L3.29 4.71Q3.15 4.57 3.08 4.38Q3 4.2 3 4Q3 3.8 3.08 3.62Q3.15 3.43 3.29 3.29Q3.43 3.15 3.62 3.08Q3.8 3 4 3Q4.2 3 4.38 3.08Q4.57 3.15 4.71 3.29ZM8.79 12.61 11.19 15.01 11.19 15.02 12.53 16.36C12.98 16.81 12.98 17.54 12.53 17.99L12.04 18.48C11.59 18.93 10.86 18.93 10.41 18.48L9.07 17.14L8.22 17.99L9 18.76C9.44 19.21 9.44 19.94 9 20.39L8.5 20.89C8.05 21.33 7.32 21.33 6.87 20.89L6.1 20.11L6.03 20.18C5.36 20.84 4.29 20.84 3.62 20.18C2.96 19.51 2.96 18.44 3.62 17.77Z")
    }
    val Finger: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        keyIcon("Finger", "M9.4 5.2C9.4 4.23 10.18 3.45 11.15 3.45C12.12 3.45 12.9 4.23 12.9 5.2V13.2L17.5 14.15C18.86 14.45 19.75 15.78 19.5 17.15L18.9 20.45C18.66 21.67 17.59 22.55 16.35 22.55H12.25C11.5 22.55 10.79 22.23 10.3 21.67L6.1 16.92C5.62 16.35 5.63 15.5 6.14 14.95C6.64 14.39 7.48 14.29 8.1 14.72L9.4 15.62V5.2Z")
    }
    val Person: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        keyIcon("Person", "M9.3 10.93Q8.25 9.88 8.25 8.22Q8.25 6.57 9.3 5.52Q10.35 4.47 12 4.47Q13.65 4.47 14.7 5.52Q15.75 6.57 15.75 8.22Q15.75 9.88 14.7 10.93Q13.65 11.98 12 11.98Q10.35 11.98 9.3 10.93ZM4 18.5V17.65Q4 16.7 4.47 16.03Q4.95 15.35 5.7 15Q7.38 14.25 8.91 13.88Q10.45 13.5 12 13.5Q13.55 13.5 15.08 13.89Q16.6 14.27 18.27 15Q19.05 15.35 19.52 16.03Q20 16.7 20 17.65V18.5Q20 19.12 19.56 19.56Q19.12 20 18.5 20H5.5Q4.88 20 4.44 19.56Q4 19.12 4 18.5Z")
    }
    val Clock: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        keyIcon("Clock", "M12.82 11.7V7.43Q12.82 7.1 12.61 6.89Q12.4 6.68 12.07 6.68Q11.75 6.68 11.54 6.89Q11.32 7.1 11.32 7.43V12Q11.32 12.15 11.38 12.27Q11.43 12.4 11.52 12.52L15.12 16.25Q15.35 16.5 15.69 16.49Q16.02 16.48 16.25 16.25Q16.48 16.02 16.48 15.7Q16.48 15.38 16.25 15.15L12.82 11.7ZM12 22Q9.95 22 8.12 21.21Q6.3 20.42 4.94 19.06Q3.58 17.7 2.79 15.88Q2 14.05 2 12Q2 9.95 2.79 8.12Q3.58 6.3 4.94 4.94Q6.3 3.58 8.12 2.79Q9.95 2 12 2Q14.05 2 15.88 2.79Q17.7 3.58 19.06 4.94Q20.42 6.3 21.21 8.12Q22 9.95 22 12Q22 14.05 21.21 15.88Q20.42 17.7 19.06 19.06Q17.7 20.42 15.88 21.21Q14.05 22 12 22Z")
    }
    val Open: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        keyIcon("Open", "M4.5 21Q3.9 21 3.45 20.55Q3 20.1 3 19.5V4.5Q3 3.9 3.45 3.45Q3.9 3 4.5 3H10.73Q11.04 3 11.26 3.22Q11.48 3.43 11.48 3.75Q11.48 4.07 11.26 4.29Q11.04 4.5 10.73 4.5H4.5V19.5H19.5V13.27Q19.5 12.96 19.72 12.74Q19.93 12.52 20.25 12.52Q20.58 12.52 20.79 12.74Q21 12.96 21 13.27V19.5Q21 20.1 20.55 20.55Q20.1 21 19.5 21H4.5ZM19.5 5.57 10.07 15Q9.85 15.23 9.55 15.21Q9.25 15.2 9.03 14.97Q8.8 14.75 8.8 14.45Q8.8 14.15 9.02 13.93L18.45 4.5H13.73Q13.41 4.5 13.19 4.28Q12.98 4.07 12.98 3.75Q12.98 3.42 13.19 3.21Q13.41 3 13.73 3H20.25Q20.57 3 20.78 3.22Q21 3.43 21 3.75V10.27Q21 10.59 20.78 10.81Q20.57 11.02 20.25 11.02Q19.92 11.02 19.71 10.81Q19.5 10.59 19.5 10.27V5.57Z")
    }
    val Paste: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        keyIcon("Paste", "M4.5 21Q3.85 21 3.42 20.57Q3 20.15 3 19.5V4.5Q3 3.85 3.42 3.42Q3.85 3 4.5 3H9.55Q9.73 2.12 10.41 1.56Q11.1 1 12 1Q12.9 1 13.59 1.56Q14.27 2.12 14.45 3H19.5Q20.15 3 20.57 3.42Q21 3.85 21 4.5V19.5Q21 20.15 20.57 20.57Q20.15 21 19.5 21H4.5ZM4.5 19.5H19.5V4.5H18V6Q18 6.32 17.78 6.53Q17.57 6.75 17.25 6.75H6.75Q6.43 6.75 6.22 6.53Q6 6.32 6 6V4.5H4.5V19.5ZM12.71 4.21Q13 3.92 13 3.5Q13 3.08 12.71 2.79Q12.43 2.5 12 2.5Q11.57 2.5 11.29 2.79Q11 3.08 11 3.5Q11 3.92 11.29 4.21Q11.57 4.5 12 4.5Q12.43 4.5 12.71 4.21Z")
    }
    val Type: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        keyIcon("Type", "M4 5H20C21.1 5 22 5.9 22 7V17C22 18.1 21.1 19 20 19H4C2.9 19 2 18.1 2 17V7C2 5.9 2.9 5 4 5ZM8 14.3V16H16V14.3ZM17.4 8V9.7H19.1V8ZM17.4 11.1V12.8H19.1V11.1ZM5 8V9.7H6.7V8ZM8.1 8V9.7H9.8V8ZM11.2 8V9.7H12.9V8ZM14.3 8V9.7H16V8ZM5 11.1V12.8H6.7V11.1ZM8.1 11.1V12.8H9.8V11.1ZM11.2 11.1V12.8H12.9V11.1ZM14.3 11.1V12.8H16V11.1Z")
    }
    val Stop: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        keyIcon("Stop", "M8.6 5H15.4C17.39 5 19 6.61 19 8.6V15.4C19 17.39 17.39 19 15.4 19H8.6C6.61 19 5 17.39 5 15.4V8.6C5 6.61 6.61 5 8.6 5Z")
    }
}

// ───────────────────────────── 2. THE PAGE ─────────────────────────────

/** What the top of the page shows. "Works" only after Gemini accepted the key. */
enum class KeyStatus { Works, Saved, Checking, Missing, Rejected }

/** What happened after Paste or Save. */
enum class KeyTry { Saved, NotAKey, Empty }

/**
 * Everything under the top bar of the API key page. It scrolls by itself.
 *
 * [openManual] true = open the Manual pop-up by itself (after "Get it manually", or when Automatic could not finish).
 * [manualProblem] = the red line in that pop-up, or null. [onManualOpened] must set both back.
 */
@Composable
fun ApiKeyPage(
    status: KeyStatus,
    maskedKey: String,
    automaticOn: Boolean,
    automaticRunning: Boolean,
    openManual: Boolean,
    manualProblem: String?,
    onManualOpened: () -> Unit,
    onStartAutomatic: () -> Unit,
    onStopAutomatic: () -> Unit,
    onGetKey: () -> Unit,
    onPaste: () -> KeyTry,
    onType: (String) -> KeyTry,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    paidLabel: String? = null
) {
    val c = MaterialTheme.colorScheme
    var showAutomatic by rememberSaveable { mutableStateOf(false) }
    var showManual by rememberSaveable { mutableStateOf(false) }
    var showRemove by rememberSaveable { mutableStateOf(false) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(openManual) {
        if (openManual) {
            problem = manualProblem
            showAutomatic = false
            showManual = true
            onManualOpened()
        }
    }
    // The big key waits until the Manual pop-up is closed, so its animation is always seen.
    var heroStatus by remember { mutableStateOf(status) }
    LaunchedEffect(status, showManual) { if (!showManual) heroStatus = status }
    val hasKey = status != KeyStatus.Missing

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 520.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 32.dp)
        ) {
            KeyHero(heroStatus, maskedKey, paidLabel)
            Text(
                if (hasKey) "Change your API key" else "Add your API key",
                style = RapchaType.Row.copy(fontWeight = FontWeight.Normal),
                color = c.onSurfaceVariant,
                modifier = Modifier
                    .padding(start = 6.dp, top = 30.dp, bottom = 10.dp)
                    .semantics { heading() }
            )
            // Big text: the cards go under each other, so no word is ever broken.
            val columns = if (!automaticOn || LocalDensity.current.fontScale > 1.3f) 1 else 2
            EqualCards(columns = columns) {
                if (automaticOn) {
                    if (automaticRunning) {
                        WayCard(
                            icon = KeyIcons.Stop,
                            title = "Stop",
                            line = "Rapcha is getting your API key",
                            red = true,
                            onClick = onStopAutomatic,
                            modifier = Modifier.testTag("api_key_auto_stop_button")
                        )
                    } else {
                        WayCard(
                            icon = KeyIcons.Bolt,
                            iconSize = 36.dp,
                            title = "Automatic",
                            line = "Rapcha gets your API key for you",
                            beta = true,
                            onClick = { showAutomatic = true },
                            modifier = Modifier.testTag("api_key_auto_beta_button")
                        )
                    }
                }
                WayCard(
                    icon = ManualIcons.Worker,
                    iconSize = 34.dp,
                    title = "Manual",
                    line = "You get your API key and paste it here",
                    onClick = {
                        problem = null
                        showManual = true
                    },
                    modifier = Modifier.testTag("api_key_manual_button")
                )
            }
            if (hasKey) {
                QuietButton(
                    icon = KeyIcons.KeyOff,
                    text = "Remove API key",
                    color = c.error,
                    onClick = { showRemove = true },
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 22.dp)
                        .testTag("account_sign_out_row")
                )
            }
        }
    }

    if (showAutomatic) {
        AutomaticSheet(onStart = onStartAutomatic, onDismiss = { showAutomatic = false })
    }
    if (showManual) {
        ManualSheet(
            maskedKey = maskedKey,
            problem = problem,
            onGetKey = onGetKey,
            onPaste = onPaste,
            onType = onType,
            onDismiss = {
                showManual = false
                problem = null
            }
        )
    }
    if (showRemove) {
        AskFirstDialog(
            title = "Remove your API key?",
            line = "Rapcha stops working until you add a new API key.",
            yes = "Remove",
            icon = KeyIcons.KeyOff,
            onYes = {
                showRemove = false
                onRemove()
            },
            onNo = { showRemove = false },
            modifier = Modifier.testTag("account_sign_out_dialog"),
            yesModifier = Modifier.testTag("account_sign_out_confirm_button"),
            noModifier = Modifier.testTag("account_sign_out_cancel_button")
        )
    }
}

/** The big key on top. When the key starts to work it plays the long animation: lift, turn, green, check. */
@Composable
private fun KeyHero(status: KeyStatus, maskedKey: String, paidLabel: String?) {
    val c = MaterialTheme.colorScheme
    val t = rapchaTones()
    val view = LocalView.current
    val turn = remember { Animatable(0f) }
    var before by remember { mutableStateOf(status) }
    var shown by remember { mutableStateOf(status) } // the colour and badge; waits for the animation
    var lifted by remember { mutableStateOf(false) }
    var changed by remember { mutableStateOf(false) }
    LaunchedEffect(status) {
        val old = before
        before = status
        lifted = false
        if (status == KeyStatus.Works && old != KeyStatus.Works) {
            changed = true
            lifted = true
            view.tick()
            turn.animateTo(turn.value + 10f, RapchaMotion.smooth(380))
            lifted = false
            shown = status
            view.tick(Tick.Good)
            turn.animateTo(turn.value + 35f, RapchaMotion.bounce(700))
        } else {
            shown = status
            if (status == KeyStatus.Checking) {
                val from = turn.value
                val start = withFrameNanos { it }
                while (true) {
                    val now = withFrameNanos { it }
                    turn.snapTo(from + gentleTurn((now - start) / 1_000_000f))
                }
            }
        }
    }
    val good = shown == KeyStatus.Works
    val wrong = shown == KeyStatus.Rejected
    val box by animateColorAsState(
        when {
            good -> t.goodBox
            wrong -> t.warnBox
            else -> c.surfaceContainerHigh
        },
        RapchaMotion.smooth(450),
        label = "key_box"
    )
    val ink = when {
        good -> t.good
        wrong -> t.warn
        else -> c.primary
    }
    val scale by animateFloatAsState(if (lifted) 1.08f else 1f, RapchaMotion.bounce(700), label = "key_scale")
    val shadow by animateDpAsState(if (lifted) 12.dp else 0.dp, RapchaMotion.smooth(350), label = "key_shadow")

    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(116.dp).testTag("account_key_badge"), contentAlignment = Alignment.Center) {
            // The shadow comes from a plain circle under the wavy shape. A wavy shape must never get a shadow.
            Box(
                Modifier
                    .size(92.dp)
                    .graphicsLayer {
                        shadowElevation = shadow.toPx()
                        shape = CircleShape
                        clip = false
                    }
            )
            Box(
                Modifier
                    .size(112.dp)
                    .graphicsLayer {
                        rotationZ = turn.value
                        scaleX = scale
                        scaleY = scale
                    }
                    .background(box, Cookie12)
            )
            Icon(KeyIcons.Key, contentDescription = null, tint = ink, modifier = Modifier.size(58.dp))
            if (good || wrong) {
                OkBadge(
                    good = good,
                    goodIcon = Icons.Rounded.Check,
                    warnIcon = Icons.Rounded.PriorityHigh,
                    size = 32.dp,
                    edge = c.background,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .then(if (changed) Modifier.popIn() else Modifier)
                        .testTag("account_key_status_dot")
                )
            }
        }
        Text(
            when (shown) {
                KeyStatus.Works -> "Your API key works"
                KeyStatus.Saved -> "Your API key is saved"
                KeyStatus.Checking -> "Checking your API key"
                KeyStatus.Missing -> "No API key yet"
                KeyStatus.Rejected -> "Your API key does not work"
            },
            style = RapchaType.PageTitle.copy(fontSize = 27.sp, lineHeight = 34.sp),
            color = c.onBackground,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(top = 18.dp)
                .semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                }
        )
        Text(
            when (shown) {
                KeyStatus.Missing -> "Rapcha needs an API key to work"
                KeyStatus.Rejected -> "Add a new API key below"
                else -> maskedKey.ifBlank { " " }
            },
            style = RapchaType.Row.copy(fontWeight = FontWeight.Normal),
            color = c.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp).testTag("account_key_preview")
        )
        if (!paidLabel.isNullOrBlank()) {
            Text(
                paidLabel,
                style = RapchaType.Small,
                color = c.onPrimaryContainer,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .background(c.primaryContainer, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 5.dp)
                    .testTag("account_paid_badge")
            )
        }
    }
}

/** One of the two equal cards: Automatic or Manual. */
@Composable
private fun WayCard(
    icon: ImageVector,
    title: String,
    line: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconSize: Dp = 32.dp,
    beta: Boolean = false,
    red: Boolean = false
) {
    val c = MaterialTheme.colorScheme
    val tap = rememberShortTap()
    val scale by animateFloatAsState(if (tap.down) 0.95f else 1f, RapchaMotion.bounce(300), label = "way_scale")
    val corner by animateDpAsState(if (tap.down) 22.dp else 28.dp, RapchaMotion.bounce(300), label = "way_corner")
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(c.surface, RoundedCornerShape(corner))
            .shortTap(tap, after = 130L, onClick = onClick)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 30.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CookieIcon(
                icon = icon,
                size = 56.dp,
                iconSize = iconSize,
                container = if (red) c.errorContainer else c.surfaceContainerHigh,
                content = if (red) c.error else c.primary,
                tilt = tap.down
            )
            Text(
                title,
                style = RapchaType.CardTitle.copy(fontWeight = FontWeight.Normal),
                color = c.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 12.dp)
            )
            Text(
                line,
                style = RapchaType.Soft.copy(lineHeight = 20.sp),
                color = c.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        if (beta) BetaChip(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 10.dp))
    }
}

@Composable
private fun BetaChip(modifier: Modifier = Modifier) {
    Text(
        "Beta",
        style = RapchaType.Small,
        color = MaterialTheme.colorScheme.onPrimary,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .testTag("api_key_beta_badge")
    )
}

/** A button without a box: an icon and words in one colour. */
@Composable
private fun QuietButton(
    icon: ImageVector,
    text: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tap = rememberShortTap()
    val turn by animateFloatAsState(if (tap.down) -12f else 0f, RapchaMotion.bounce(450), label = "quiet_turn")
    Row(
        modifier
            .heightIn(min = 48.dp)
            .shortTap(tap, after = 130L, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = turn })
        Text(text, style = RapchaType.Row, color = color)
    }
}

// ───────────────────────────── 3. THE AUTOMATIC POP-UP ─────────────────────────────

/** Tells the user what will happen. Automatic starts only after Start. */
@Composable
fun AutomaticSheet(onStart: () -> Unit, onDismiss: () -> Unit) {
    val c = MaterialTheme.colorScheme
    RapchaSheet(
        onDismiss = onDismiss,
        modifier = Modifier.testTag("api_key_automatic_sheet"),
        actions = { close ->
            RapchaPill(
                text = "Not now",
                onClick = { close {} },
                after = 100L,
                modifier = Modifier.testTag("api_key_auto_not_now_button")
            )
            RapchaPill(
                text = "Start",
                icon = KeyIcons.Bolt,
                style = PillStyle.Main,
                onClick = { close(onStart) },
                modifier = Modifier.testTag("api_key_auto_start_button")
            )
        }
    ) {
        DoNotTouchPicture()
        Row(
            Modifier.align(Alignment.CenterHorizontally).padding(top = 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Automatic", style = RapchaType.SheetTitle, color = c.onSurface, modifier = Modifier.semantics { heading() })
            BetaChip()
        }
        Text(
            "Rapcha creates your API key and pastes it for you. Then the app starts working right away.",
            style = RapchaType.Body.copy(lineHeight = 23.sp),
            color = c.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
        )
        FactRow(ManualIcons.NoHand, "Rapcha taps your screen by itself. Do not interrupt it. Just wait until it is finished.", red = true)
        FactRow(KeyIcons.Person, "If Google asks you to sign in, sign in. Then wait.")
        FactRow(KeyIcons.Clock, "It takes less than 2 minutes. If it takes longer, stop it and get your API key manually.")
    }
}

@Composable
private fun FactRow(icon: ImageVector, text: String, red: Boolean = false) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        CookieIcon(
            icon = icon,
            size = 40.dp,
            iconSize = 24.dp,
            container = if (red) c.errorContainer else c.surfaceContainerHigh,
            content = if (red) c.error else c.primary
        )
        Text(
            text,
            style = RapchaType.Row.copy(fontWeight = FontWeight.Normal, lineHeight = 22.sp),
            color = c.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}

// The picture, 5 seconds: a finger tries to touch the phone, the phone shakes "no", a red X shows,
// the finger goes away, and the green key arrives. Pairs of time (0..1) and value.
private val PhoneShake = floatArrayOf(0.24f, 0f, 0.27f, -7f, 0.30f, 7f, 0.33f, -7f, 0.36f, 7f, 0.40f, 0f)
private val FingerX = floatArrayOf(0f, 50f, 0.22f, -38f, 0.42f, -38f, 0.56f, 0f)
private val FingerY = floatArrayOf(0f, 40f, 0.22f, -6f, 0.42f, -6f, 0.56f, 0f)
private val FingerSeen = floatArrayOf(0f, 0f, 0.10f, 1f)
private val CrossSeen = floatArrayOf(0.24f, 0f, 0.30f, 1f)
private val KeySeen = floatArrayOf(0.64f, 0f, 0.74f, 1f)

private fun FloatArray.at(time: Float): Float {
    if (time <= this[0]) return this[1]
    var i = 0
    while (i + 3 < size) {
        if (time <= this[i + 2]) {
            val p = (time - this[i]) / (this[i + 2] - this[i])
            val soft = p * p * (3f - 2f * p)
            return this[i + 1] + (this[i + 3] - this[i + 1]) * soft
        }
        i += 2
    }
    return this[size - 1]
}

@Composable
private fun DoNotTouchPicture(modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val t = rapchaTones()
    val time = remember { Animatable(0f) }
    var plays by remember { mutableIntStateOf(0) }
    LaunchedEffect(plays) {
        time.snapTo(0f)
        time.animateTo(1f, tween(5000, easing = LinearEasing))
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(150.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(c.surfaceContainerLow)
            .clickable(remember { MutableInteractionSource() }, indication = null) { plays += 1 }
            .clearAndSetSemantics { contentDescription = "Do not touch the screen while Rapcha gets your API key" },
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            Modifier
                .absoluteOffset(y = 14.dp)
                .requiredSize(82.dp, 150.dp)
                .graphicsLayer { translationX = PhoneShake.at(time.value) * density }
                .background(c.surface, RoundedCornerShape(16.dp))
                .border(3.dp, c.outline, RoundedCornerShape(16.dp))
        )
        Box(
            Modifier
                .absoluteOffset(y = 52.dp)
                .size(48.dp)
                .graphicsLayer {
                    val v = KeySeen.at(time.value)
                    scaleX = v
                    scaleY = v
                    rotationZ = -45f * (1f - v)
                }
                .background(t.goodBox, SquareCookie),
            contentAlignment = Alignment.Center
        ) {
            Icon(KeyIcons.Key, contentDescription = null, tint = t.good, modifier = Modifier.size(30.dp))
        }
        Icon(
            KeyIcons.Finger,
            contentDescription = null,
            tint = c.onSurfaceVariant,
            modifier = Modifier
                .absoluteOffset(x = 73.dp, y = 62.dp)
                .size(50.dp)
                .graphicsLayer {
                    translationX = FingerX.at(time.value) * density
                    translationY = FingerY.at(time.value) * density
                    alpha = FingerSeen.at(time.value)
                }
        )
        Box(
            Modifier
                .absoluteOffset(x = 95.dp, y = 56.dp)
                .size(26.dp)
                .graphicsLayer {
                    translationX = FingerX.at(time.value) * density
                    translationY = FingerY.at(time.value) * density
                    val v = CrossSeen.at(time.value)
                    scaleX = v
                    scaleY = v
                }
                .background(c.error, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Close, contentDescription = null, tint = c.onError, modifier = Modifier.size(18.dp))
        }
    }
}

// ───────────────────────────── 4. THE MANUAL POP-UP ─────────────────────────────

/**
 * Two steps: get the key, paste the key. A wrong key makes the big key shake "no" and turn red.
 * A good key turns green, and the pop-up closes by itself. It also closes when the app catches the key alone.
 */
@Composable
fun ManualSheet(
    maskedKey: String,
    problem: String?,
    onGetKey: () -> Unit,
    onPaste: () -> KeyTry,
    onType: (String) -> KeyTry,
    onDismiss: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val action = rememberLongAction()
    val view = LocalView.current
    val firstKey = remember { maskedKey }
    var won by remember { mutableStateOf(false) }
    var redLine by remember { mutableStateOf(problem) }
    var shakes by remember { mutableIntStateOf(if (problem != null) 1 else 0) }
    var alarm by remember { mutableStateOf(false) }
    var typing by rememberSaveable { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    LaunchedEffect(shakes) {
        if (shakes > 0) {
            alarm = true
            delay(1500)
            alarm = false
        }
    }
    RapchaSheet(onDismiss = onDismiss, locked = won, modifier = Modifier.testTag("api_key_manual_sheet")) { close ->
        val win = {
            if (!won) {
                won = true
                redLine = null
                action.play(success = true) { close {} }
            }
        }
        val show = { result: KeyTry, empty: String ->
            if (result == KeyTry.Saved) {
                win()
            } else {
                redLine = if (result == KeyTry.Empty) empty else "This is not an API key. Copy it again."
                shakes += 1
                view.tick(Tick.Stop)
            }
        }
        LaunchedEffect(maskedKey) { if (maskedKey.isNotBlank() && maskedKey != firstKey) win() }

        LongCookie(
            action = action,
            icon = KeyIcons.Key,
            size = 88.dp,
            iconSize = 46.dp,
            shape = Cookie12Soft,
            container = if (alarm) c.errorContainer else c.surfaceContainerHigh,
            content = if (alarm) c.error else c.primary,
            modifier = Modifier.align(Alignment.CenterHorizontally).shakeOn(shakes)
        )
        Text(
            "Manual",
            style = RapchaType.SheetTitle,
            color = c.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp).semantics { heading() }
        )
        Text(
            "Get your API key, then come back here and paste it.",
            style = RapchaType.Body.copy(lineHeight = 23.sp),
            color = c.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            redLine ?: " ",
            style = RapchaType.Soft,
            color = c.error,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Assertive }
                .testTag("api_key_status_cue")
        )
        StepRow(
            index = 0,
            icon = KeyIcons.Open,
            title = "Get API key",
            line = "Google AI Studio opens. Copy your API key there.",
            onClick = {
                redLine = null
                onGetKey()
            },
            modifier = Modifier.testTag("api_key_get_button")
        )
        StepRow(
            index = 1,
            icon = KeyIcons.Paste,
            title = "Paste API key",
            line = "Come back and tap here.",
            onClick = { if (!won) show(onPaste(), "Copy your API key first.") },
            modifier = Modifier.padding(top = 4.dp).testTag("api_key_paste_button")
        )
        if (!typing) {
            QuietButton(
                icon = KeyIcons.Type,
                text = "Type it instead",
                color = c.primary,
                onClick = {
                    redLine = null
                    typing = true
                },
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 6.dp)
                    .testTag("api_key_type_toggle_button")
            )
        } else {
            val save = {
                if (!won) show(if (typed.isBlank()) KeyTry.Empty else onType(typed.trim()), "Type your API key first.")
            }
            KeyField(
                value = typed,
                onChange = {
                    typed = it
                    redLine = null
                },
                wrong = alarm,
                onDone = save,
                modifier = Modifier.padding(top = 12.dp)
            )
            RapchaPill(
                text = "Save",
                icon = Icons.Rounded.Check,
                style = PillStyle.Main,
                after = 0L,
                onClick = save,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp).testTag("settings_save_api_key_button")
            )
        }
    }
}

@Composable
private fun StepRow(
    index: Int,
    icon: ImageVector,
    title: String,
    line: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = MaterialTheme.colorScheme
    val tap = rememberShortTap()
    val scale by animateFloatAsState(if (tap.down) 0.97f else 1f, RapchaMotion.bounce(300), label = "step_scale")
    Row(
        modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(c.surfaceContainerLow, connectedShape(index, 2, 26.dp, 10.dp))
            .shortTap(tap, after = 130L, onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        CookieIcon(icon = icon, size = 48.dp, iconSize = 26.dp, container = c.primary, content = c.onPrimary, tilt = tap.down)
        Column(Modifier.weight(1f)) {
            Text(title, style = RapchaType.CardTitle.copy(fontSize = 18.sp, fontWeight = FontWeight.Normal), color = c.onSurface)
            Text(line, style = RapchaType.Soft.copy(lineHeight = 20.sp), color = c.onSurfaceVariant)
        }
        Box(
            Modifier.defaultMinSize(26.dp, 26.dp).background(c.primary, CircleShape).padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("${index + 1}", style = RapchaType.Soft.copy(lineHeight = 20.sp), color = c.onPrimary)
        }
    }
}

/** The key is hidden while typing, as before. The eye shows it. */
@Composable
private fun KeyField(
    value: String,
    onChange: (String) -> Unit,
    wrong: Boolean,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = MaterialTheme.colorScheme
    var seen by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(rapchaTones().field, shape)
            .border(2.dp, if (wrong) c.error else Color.Transparent, shape)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text("Type your API key", style = RapchaType.Body, color = c.onSurfaceVariant)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = RapchaType.Body.copy(color = c.onSurface),
                cursorBrush = SolidColor(c.primary),
                visualTransformation = if (seen) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { onDone() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("settings_api_key_input")
            )
        }
        Box(
            Modifier
                .size(48.dp)
                .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { seen = !seen },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (seen) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                contentDescription = if (seen) "Hide API key" else "Show API key",
                tint = c.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

// ───────────────────────────── 5. THE CARD WHILE RAPCHA GETS THE KEY ─────────────────────────────

/** Gentle turn: starts softly, then gets slower and slower. [ms] since the start. */
private fun gentleTurn(ms: Float): Float = 95f * (1f - (1f + ms / 720f) * exp(-ms / 720f)) + 7f * ms / 1000f

/**
 * The approved badge movement. gentle(): turns softly and slows down, for as long as a line needs.
 * click(): one line is finished, so the badge clicks back the other way, like a lock. Then gentle() starts again.
 */
@Stable
private class ClickTurn {
    var angle by mutableFloatStateOf(0f)
    var scale by mutableFloatStateOf(1f)
    var tilt by mutableFloatStateOf(0f)

    suspend fun gentle(stop: () -> Boolean) {
        val from = angle
        val start = withFrameNanos { it }
        while (!stop()) {
            val now = withFrameNanos { it }
            angle = from + gentleTurn((now - start) / 1_000_000f)
        }
    }

    suspend fun click() {
        val from = angle
        val to = ((from - 75f) / 30f).roundToInt() * 30f
        val start = withFrameNanos { it }
        var p = 0f
        while (p < 1f) {
            val now = withFrameNanos { it }
            p = ((now - start) / 560_000_000f).coerceAtMost(1f)
            val q = p - 1f
            angle = from + (to - from) * (1f + 3.4f * q * q * q + 2.4f * q * q)
            val hop = sin(PI.toFloat() * min(1f, p * 1.25f))
            scale = 1f + 0.12f * hop
            tilt = -18f * hop
        }
        angle = to
        scale = 1f
        tilt = 0f
    }
}

private val WorkLines = listOf(
    "Opening Google AI Studio",
    "Looking for your API key",
    "Creating your API key",
    "Pasting it in Rapcha"
)

/** What the card shows. Safe to change from any thread. */
@Stable
class KeyWorkState {
    /** How many of the 4 lines are finished. It never goes back. */
    var step by mutableIntStateOf(0)
        private set
    var signIn by mutableStateOf(false)
    var slow by mutableStateOf(false)

    /** true = the page behind the card is dark and cannot be touched. */
    var cover by mutableStateOf(false)
    internal val finished = CompletableDeferred<Unit>()

    fun goTo(lines: Int) {
        if (lines > step) {
            step = lines.coerceAtMost(4)
            slow = false
        }
    }
}

@Composable
fun KeyWorkCard(
    state: KeyWorkState,
    onStop: () -> Unit,
    onWait: () -> Unit,
    onManual: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    val turn = remember(state) { ClickTurn() }
    var seen by remember(state) { mutableIntStateOf(0) } // finished lines on the screen; one click for each
    LaunchedEffect(state) {
        while (seen < 4) {
            if (state.step > seen) {
                seen += 1
                view.tick(if (seen == 4) Tick.Good else Tick.Light)
                turn.click()
            } else if (state.signIn || state.slow) {
                snapshotFlow { state.step > seen || (!state.signIn && !state.slow) }.first { it }
            } else {
                turn.gentle { state.step > seen || state.signIn || state.slow }
            }
        }
        delay(450)
        state.finished.complete(Unit)
    }
    val small = compact || (state.signIn && LocalConfiguration.current.screenWidthDp >= 360)
    Column(
        modifier
            .fillMaxWidth()
            .shadow(12.dp, RoundedCornerShape(28.dp))
            .background(c.surface, RoundedCornerShape(28.dp))
            .padding(18.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        if (state.slow) {
            SlowFace(onWait, onManual)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(
                    Modifier.size(64.dp).graphicsLayer {
                        scaleX = turn.scale
                        scaleY = turn.scale
                    },
                    contentAlignment = Alignment.Center
                ) {
                    Box(Modifier.size(64.dp).graphicsLayer { rotationZ = turn.angle }.background(c.surfaceContainerHigh, Cookie12))
                    Icon(
                        KeyIcons.Bolt,
                        contentDescription = null,
                        tint = c.primary,
                        modifier = Modifier.size(38.dp).graphicsLayer { rotationZ = turn.tilt }
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        if (state.signIn) "Sign in to Google" else "Getting your API key",
                        style = RapchaType.CardTitle.copy(fontWeight = FontWeight.Normal),
                        color = c.onSurface
                    )
                    Text(
                        when {
                            state.signIn -> "Rapcha continues after that"
                            seen >= 4 -> "Finished"
                            else -> WorkLines[max(seen, state.step).coerceAtMost(3)]
                        },
                        style = RapchaType.Soft,
                        color = c.onSurfaceVariant
                    )
                }
                if (small) StopPill(onStop)
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 16.dp).clearAndSetSemantics {},
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (line in 0 until 4) WorkBar(done = line < seen, active = line == seen, modifier = Modifier.weight(1f))
            }
            if (!state.signIn) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 18.dp)
                        .background(c.surfaceContainerLow, RoundedCornerShape(22.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CookieIcon(icon = ManualIcons.NoHand, size = 44.dp, iconSize = 27.dp, container = c.errorContainer, content = c.error)
                    Column(Modifier.weight(1f)) {
                        Text("Do not interrupt", style = RapchaType.Body.copy(lineHeight = 23.sp), color = c.onSurface)
                        if (!compact) {
                            Text(
                                "Rapcha is getting your API key automatically. Just wait until it is finished.",
                                style = RapchaType.Soft.copy(lineHeight = 20.sp),
                                color = c.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            if (!small) StopPill(onStop, Modifier.fillMaxWidth().padding(top = 14.dp))
        }
    }
}

@Composable
private fun StopPill(onStop: () -> Unit, modifier: Modifier = Modifier) {
    RapchaPill(
        text = "Stop",
        icon = KeyIcons.Stop,
        style = PillStyle.Skip,
        after = 60L,
        onClick = onStop,
        modifier = modifier.testTag("api_key_work_stop_button")
    )
}

@Composable
private fun WorkBar(done: Boolean, active: Boolean, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val fill by animateFloatAsState(
        targetValue = if (done) 1f else if (active) 0.55f else 0f,
        animationSpec = if (done) tween(300) else tween(1200, delayMillis = 420, easing = RapchaMotion.Smooth),
        label = "work_bar"
    )
    val ink by animateColorAsState(if (done) rapchaTones().good else c.primary, tween(300), label = "work_ink")
    Canvas(modifier.height(8.dp).clip(CircleShape).background(c.surfaceContainerHigh)) {
        drawRoundRect(ink, size = Size(size.width * fill, size.height), cornerRadius = CornerRadius(size.height / 2f))
    }
}

/** After 2 minutes: wait, or get it manually. Rapcha keeps trying behind this. */
@Composable
private fun SlowFace(onWait: () -> Unit, onManual: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val t = rapchaTones()
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        CookieIcon(
            icon = KeyIcons.Clock,
            size = 72.dp,
            iconSize = 38.dp,
            shape = Cookie12,
            container = t.warnBox,
            content = t.warn,
            modifier = Modifier.popIn()
        )
        Text(
            "It is taking more than 2 minutes",
            style = RapchaType.Name.copy(fontWeight = FontWeight.Normal),
            color = c.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp)
        )
        Text(
            "You can wait, or get your API key manually",
            style = RapchaType.Soft,
            color = c.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        FitButtons(Modifier.padding(top = 18.dp)) {
            RapchaPill(text = "Wait", after = 60L, onClick = onWait, modifier = Modifier.testTag("api_key_work_wait_button"))
            RapchaPill(
                text = "Get it manually",
                style = PillStyle.Main,
                after = 60L,
                onClick = onManual,
                modifier = Modifier.testTag("api_key_work_manual_button")
            )
        }
    }
}

/** The card, and behind it the dark cover. A touch on the cover makes the card shake "no". */
@Composable
fun KeyWorkOverlay(
    state: KeyWorkState,
    onStop: () -> Unit,
    onWait: () -> Unit,
    onManual: () -> Unit,
    bottomSpace: Dp = 0.dp
) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    val covered = state.cover && !state.signIn
    var bumps by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    CompositionLocalProvider(
        // Very big text would push Stop off the screen.
        LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))
    ) {
        Box(if (covered) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
            if (covered) {
                Box(
                    Modifier
                        .matchParentSize()
                        .background(c.scrim.copy(alpha = 0.45f))
                        .pointerInput(Unit) {
                            detectTapGestures(onPress = {
                                bumps += 1
                                view.tick(Tick.Stop)
                            })
                        }
                        .clearAndSetSemantics {}
                )
            }
            KeyWorkCard(
                state = state,
                onStop = onStop,
                onWait = onWait,
                onManual = onManual,
                compact = LocalConfiguration.current.screenHeightDp < 460,
                modifier = Modifier
                    .align(if (state.signIn) Alignment.TopCenter else Alignment.BottomCenter)
                    .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 14.dp + if (state.signIn) 0.dp else bottomSpace)
                    .widthIn(max = 440.dp)
                    .shakeOn(bumps)
            )
        }
    }
}

/**
 * The floating window on top of the browser. It keeps the screen on while it shows.
 * All functions can be called from any thread.
 *
 * - Working: the card is at the bottom, and the page behind it can be covered.
 * - Google sign-in: no cover, and a small card near the top, so the user can type and reach every button.
 */
class KeyWorkWindow(
    context: Context,
    private val onStop: () -> Unit,
    private val onManual: () -> Unit
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val manager = app.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val state = KeyWorkState()
    private var owner: FloatingOverlayLifecycleOwner? = null
    private var closed = false

    @Volatile
    private var view: ComposeView? = null

    fun show() {
        main.post {
            val wm = manager
            if (closed || view != null || wm == null || !Settings.canDrawOverlays(app)) return@post
            val life = FloatingOverlayLifecycleOwner().apply {
                onCreate()
                onStart()
                onResume()
            }
            val compose = ComposeView(app).apply {
                life.attachToView(this)
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(life))
                setContent {
                    val dark by ThemeRepository.isDarkTheme.collectAsState()
                    MyApplicationTheme(darkTheme = dark, dynamicColor = true) {
                        val covered = state.cover && !state.signIn
                        val top = state.signIn
                        LaunchedEffect(covered, top) { place(covered, top) }
                        KeyWorkOverlay(
                            state = state,
                            onStop = onStop,
                            onWait = { state.slow = false },
                            onManual = onManual,
                            bottomSpace = with(LocalDensity.current) { navigationBar().toDp() }
                        )
                    }
                }
            }
            try {
                wm.addView(compose, params(covered = false, top = false))
                view = compose
                owner = life
            } catch (_: Throwable) {
                life.onDestroy()
            }
        }
    }

    fun update(phase: AutoKeyPhase) {
        state.signIn = phase == AutoKeyPhase.WAITING_FOR_SIGN_IN
        when (phase) {
            AutoKeyPhase.WAITING_FOR_SIGN_IN, AutoKeyPhase.SCANNING_PAGE -> state.goTo(1)
            AutoKeyPhase.CREATING_KEY -> state.goTo(2)
            AutoKeyPhase.COPYING_KEY, AutoKeyPhase.RETURNING_TO_APP -> state.goTo(3)
            else -> Unit
        }
    }

    /** Covers the browser page, or takes the cover away. The card stays. */
    fun cover(on: Boolean) {
        if (state.cover != on) state.cover = on
    }

    /** Shows "It is taking more than 2 minutes". */
    fun showSlow() {
        state.slow = true
    }

    /** The last line turns green. Returns after the last click was seen, or after 3.5 seconds at the latest. */
    suspend fun finish() {
        if (view == null) return
        state.signIn = false
        state.goTo(4)
        withTimeoutOrNull(3_500L) { state.finished.await() }
    }

    fun dismiss() {
        main.post {
            closed = true
            view?.let { old -> runCatching { manager?.removeView(old) } }
            view = null
            owner?.let { life ->
                runCatching {
                    life.onPause()
                    life.onStop()
                    life.onDestroy()
                }
            }
            owner = null
        }
    }

    private fun place(covered: Boolean, top: Boolean) {
        val now = view ?: return
        runCatching { manager?.updateViewLayout(now, params(covered, top)) }
    }

    private fun params(covered: Boolean, top: Boolean): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val height = if (covered) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            height,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = if (top) Gravity.TOP else Gravity.BOTTOM
            // 112 dp: under the browser's address bar, so the user can see that the page is from Google.
            y = if (top) (112 * app.resources.displayMetrics.density).toInt() else 0
            windowAnimations = 0
            standStill()
            // The cover also goes behind the status bar and the navigation bar.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
        }
    }

    /** Height of the navigation bar in pixels. The card stays above it. */
    private fun navigationBar(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                manager?.maximumWindowMetrics?.windowInsets
                    ?.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())?.bottom
            }.getOrNull() ?: 0
        } else {
            0
        }
}
