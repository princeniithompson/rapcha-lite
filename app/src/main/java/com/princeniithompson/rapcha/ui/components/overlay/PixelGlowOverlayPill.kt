package com.princeniithompson.rapcha.ui.components.overlay

import android.content.Context
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.princeniithompson.rapcha.R
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository
import com.princeniithompson.rapcha.diagnostics.GlowHeartbeatLogEntry
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import com.princeniithompson.rapcha.ui.expressive.Cookie12
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SquareCookie
import kotlinx.coroutines.launch
import kotlin.math.min

private const val TAG = "PixelGlow"

/**
 * Pixel Glow: the long talking box above the keyboard, like the one of Google's keyboard. ✕, the
 * button that puts the keyboard away, the voice light, ✓.
 *
 * It is 46 dp high and as wide as before. The light opens like two wings in Google's colours, follows
 * the voice, and at the end it gathers in the middle and runs out to the right ([PixelLightMath]).
 * The box is dark when the phone is dark and light when the phone is light, like the keyboard under it.
 *
 * @param opensFromRight the ring stood on the right side, so the box grows from there
 * @param onKeyboardClick puts the keyboard away or brings it back. Null = no keyboard, no button.
 * @param keyboardAway the user has put the keyboard away with that button
 */
@Composable
fun PixelGlowOverlayPill(
    audioAmplitude: Float,
    isDockedAboveKeyboard: Boolean,
    modifier: Modifier = Modifier,
    speechBandDbProvider: () -> Float? = { null },
    isRecording: Boolean = true,
    isPendingFinalizing: Boolean = false,
    isRecheckingRoughTalk: Boolean = false,
    finishSignal: PixelGlowFinishSignal = PixelGlowFinishSignal(),
    onFinishExitComplete: () -> Unit = {},
    lowPower: Boolean = false,
    bubbleVisible: Boolean = true,
    staticPreview: Boolean = false,
    offline: Boolean = false,
    keyboardAway: Boolean = false,
    opensFromRight: Boolean = true,
    onKeyboardClick: (() -> Unit)? = null,
    onKeyboardOrCancelClick: () -> Unit,
    onCompleteClick: () -> Unit,
    onDragStart: () -> Unit = {},
    onDrag: (dragX: Float, dragY: Float) -> Unit = { _, _ -> },
    onDragEnd: () -> Unit = {}
) {
    val context = LocalContext.current
    val appContext = context.applicationContext ?: context
    val colors = rememberTalkColors(dark = isSystemInDarkTheme())

    // 1. Sequenced Fixed-Envelope START Animation ("Opening Wings": 1200 ms total).
    // Driven by wall-clock withFrameNanos so live voice reactivity and opening/closing wings
    // stay smooth even when Samsung "Reduce animations" (ANIMATOR_DURATION_SCALE == 0) is enabled.
    val instantCalm = staticPreview
    val startElapsedMs = remember(instantCalm) { mutableFloatStateOf(if (instantCalm) 1250f else WINGS_START_AT_MS) }
    val opened = remember(instantCalm) { mutableFloatStateOf(if (instantCalm) 1f else 0f) }
    val finishController = remember { PixelGlowFinishController() }
    val finishEnvelopeState = remember { mutableStateOf<RainbowEnvelopeState?>(null) }
    val buttonReveal = remember(instantCalm) { mutableFloatStateOf(if (instantCalm) 1f else 0f) }
    val latestFinishSignal by rememberUpdatedState(finishSignal)
    val latestOnFinishExitComplete by rememberUpdatedState(onFinishExitComplete)

    LaunchedEffect(instantCalm) {
        if (!instantCalm) {
            launch {
                animateWallClockProgress(durationMs = BOX_OPENS_MS, easing = BoxEase) { eased ->
                    opened.floatValue = eased
                    buttonReveal.floatValue = ((eased - 0.55f) / 0.45f).coerceIn(0f, 1f)
                }
            }
            launch { openWings(startElapsedMs) }
        }
    }

    // 2. Smart Adaptive FINISH Animation:
    //    - Closing Wings (reverse of Opening Wings) gathers from both sides to center.
    //    - If text hasn't landed yet, glides center -> right at speed paced to real workload,
    //      seamlessly wrapping left -> right if wait is long, keeping container 100% visible.
    //    - ONLY AFTER text has actually landed (INJECTED), accelerates into right exit swipe +
    //      fade-out and fires onFinishExitComplete() on the exact dismiss frame.
    var hadFinalizing by remember { mutableStateOf(false) }
    LaunchedEffect(isPendingFinalizing, instantCalm) {
        if (instantCalm) {
            finishController.reset()
            finishEnvelopeState.value = null
            return@LaunchedEffect
        }
        if (isPendingFinalizing) {
            hadFinalizing = true
            finishController.reset()
            // Stopped while the wings still open: the closing step goes on from exactly this picture.
            val opening = evalStartRainbowEnvelope(startElapsedMs.floatValue)
            fun closing(next: RainbowEnvelopeState) = handOver(
                from = opening,
                to = next,
                t = finishController.totalElapsedSec / PixelGlowFinishController.CLOSING_WINGS_DURATION_SEC
            )
            var exitNotified = false
            var lastNanos = withFrameNanos { it }
            // Step frame 0 immediately so the first drawn frame starts Closing Wings cleanly
            val initialSignal = latestFinishSignal.let { sig ->
                if (sig.stage == PixelGlowFinishStage.NONE) {
                    PixelGlowFinishSignal(PixelGlowFinishStage.FINALIZING_LIVE, sig.estimatedProcessingSec)
                } else {
                    sig
                }
            }
            finishEnvelopeState.value = closing(finishController.step(0f, initialSignal))
            while (true) {
                val frameNanos = withFrameNanos { it }
                val dtSec = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 1f / 20f)
                lastNanos = frameNanos
                val rawSignal = latestFinishSignal
                val activeSignal = if (rawSignal.stage == PixelGlowFinishStage.NONE) {
                    PixelGlowFinishSignal(PixelGlowFinishStage.FINALIZING_LIVE, rawSignal.estimatedProcessingSec)
                } else {
                    rawSignal
                }
                finishEnvelopeState.value = closing(finishController.step(dtSec, activeSignal))
                if (finishController.isDismissFinished) {
                    if (!exitNotified) {
                        exitNotified = true
                        latestOnFinishExitComplete()
                    }
                    break
                }
            }
        } else {
            finishController.reset()
            finishEnvelopeState.value = null
            if (hadFinalizing) {
                hadFinalizing = false
                launch { openWings(startElapsedMs) }
            }
        }
    }

    // Ensure static preview still notifies collapse if ever triggered
    LaunchedEffect(instantCalm, isPendingFinalizing, finishSignal.stage) {
        if (instantCalm && isPendingFinalizing && finishSignal.stage == PixelGlowFinishStage.INJECTED) {
            latestOnFinishExitComplete()
        }
    }

    fun currentRainbowEnvelope(): RainbowEnvelopeState {
        val finEnv = finishEnvelopeState.value
        if (finEnv != null) {
            return finEnv
        }
        if (instantCalm) {
            return RainbowEnvelopeState()
        }
        return evalStartRainbowEnvelope(startElapsedMs.floatValue)
    }

    // 3. Single Fluid Physics & dB Voice Engine (60fps normal, ~30fps adaptive pacing on lowPower)
    val engine = remember(staticPreview) {
        PixelGlowAnimationEngine(
            onStateChanged = if (staticPreview) {
                null
            } else {
                { state, x, floorDb ->
                    Log.i(TAG, "state=${state.name} x=${"%.3f".format(x)} floorDb=${"%.1f".format(floorDb)}dB")
                    DictationTelemetryRepository.recordGlowState(
                        context = appContext,
                        state = state.name,
                        level = x,
                        noiseFloor = floorDb
                    )
                }
            }
        )
    }
    val latestAmplitude by rememberUpdatedState(audioAmplitude)
    val latestSpeechBandDbProvider by rememberUpdatedState(speechBandDbProvider)

    LaunchedEffect(isRecording, instantCalm) {
        if (instantCalm) {
            engine.snapToSettled()
        } else if (isRecording) {
            val initialDb = latestSpeechBandDbProvider()
                ?: PixelGlowAnimationEngine.meterValueToDb(latestAmplitude)
            engine.resetSession(initialDb)
        }
    }

    // Keep voice-reactive animation running smoothly at native refresh rate (stepping down to 60fps
    // on low-RAM phones only if >10% of frames arrive late in the first 2s) and even when Reduce animations is on.
    val shouldAnimate = !staticPreview && bubbleVisible &&
        (isRecording || isPendingFinalizing)

    val canTap = !isPendingFinalizing

    Box(
        modifier = modifier
            .widthIn(min = 240.dp, max = 520.dp)
            .fillMaxWidth()
            .height(PIXEL_GLOW_HEIGHT_DP.dp)
            .graphicsLayer {
                val grown = opened.floatValue
                // At the end the finishing step fades the box. While it opens it is there at once.
                alpha = if (finishEnvelopeState.value != null) currentRainbowEnvelope().containerAlpha else min(1f, grown * 6f)
                clip = true
                shape = GrowingPill(grown, opensFromRight)
            }
            .background(Color(colors.pixel.box))
            .testTag("pixel_glow_pill")
    ) {
        if (staticPreview) {
            // The card on Home: the same light, standing still.
            PixelLightPicture(colors = colors, offline = offline, modifier = Modifier.fillMaxSize())
        } else {
            AndroidView(
                factory = { viewContext ->
                    PixelGlowSurfaceView(viewContext).apply {
                        bind(
                            engine = engine,
                            colors = colors,
                            offline = offline,
                            lowPower = lowPower,
                            shouldAnimate = shouldAnimate,
                            isRecording = isRecording,
                            isPendingFinalizing = isPendingFinalizing,
                            audioAmplitudeProvider = { latestAmplitude },
                            speechBandDbProvider = { latestSpeechBandDbProvider() },
                            rainbowEnvelopeProvider = { currentRainbowEnvelope() },
                            onHeartbeat = { entry -> recordHeartbeat(appContext, entry) }
                        )
                    }
                },
                update = { view ->
                    view.bind(
                        engine = engine,
                        colors = colors,
                        offline = offline,
                        lowPower = lowPower,
                        shouldAnimate = shouldAnimate,
                        isRecording = isRecording,
                        isPendingFinalizing = isPendingFinalizing,
                        audioAmplitudeProvider = { latestAmplitude },
                        speechBandDbProvider = { latestSpeechBandDbProvider() },
                        rainbowEnvelopeProvider = { currentRainbowEnvelope() }
                    )
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        // ✕, keyboard and ✓ on top of the light. Every place to tap is as high as the whole box.
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 2.dp)
                .graphicsLayer {
                    val reveal = buttonReveal.floatValue
                    alpha = reveal
                    val s = 0.88f + 0.12f * reveal
                    scaleX = s
                    scaleY = s
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            TalkButton(
                icon = RapchaIcons.StrongClose,
                label = "Cancel",
                shape = Cookie12,
                size = PIXEL_GLOW_COOKIE_DP.dp,
                iconSize = 19.dp,
                container = colors.strong,
                content = colors.onStrong,
                enabled = canTap,
                onClick = onKeyboardOrCancelClick,
                modifier = Modifier
                    .size(width = 46.dp, height = PIXEL_GLOW_HEIGHT_DP.dp)
                    .testTag("pixel_glow_cancel_button")
            )
            if (onKeyboardClick != null || staticPreview) {
                TalkButton(
                    icon = if (keyboardAway) Icons.Rounded.Keyboard else RapchaIcons.HideKeyboard,
                    label = if (keyboardAway) "Show the keyboard" else "Hide the keyboard",
                    shape = CircleShape,
                    size = 34.dp,
                    iconSize = 20.dp,
                    container = colors.quiet,
                    content = colors.onQuiet,
                    enabled = canTap,
                    onClick = { onKeyboardClick?.invoke() },
                    modifier = Modifier
                        .size(width = 42.dp, height = PIXEL_GLOW_HEIGHT_DP.dp)
                        .testTag("pixel_glow_keyboard_button")
                )
            }
            Spacer(Modifier.weight(1f))
            if (offline && canTap) {
                NoInternetCloud(
                    color = colors.warn,
                    size = 20.dp,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .testTag("pixel_glow_offline")
                )
            }
            TalkButton(
                icon = RapchaIcons.StrongCheck,
                label = "Done",
                shape = SquareCookie,
                size = PIXEL_GLOW_COOKIE_DP.dp,
                iconSize = 20.dp,
                container = colors.strong,
                content = colors.onStrong,
                enabled = canTap,
                onClick = onCompleteClick,
                modifier = Modifier
                    .size(width = 46.dp, height = PIXEL_GLOW_HEIGHT_DP.dp)
                    .testTag("pixel_glow_complete_button")
            )
        }

        // Small, calm mark shown only while a rough talk is checked again.
        AnimatedVisibility(
            visible = isRecheckingRoughTalk &&
                isPendingFinalizing &&
                finishSignal.stage != PixelGlowFinishStage.INJECTED &&
                !staticPreview,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Row(
                modifier = Modifier
                    .background(colors.quiet, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .testTag("pixel_glow_finishing_mark"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                WritingWave(colors.onQuiet, width = 28.dp)
                Text(
                    text = stringResource(R.string.overlay_rechecking_finishing),
                    style = RapchaType.Small,
                    color = colors.onQuiet,
                    maxLines = 1
                )
            }
        }
    }
}

/** The wings open while the box still grows, so nothing waits for anything. */
private suspend fun openWings(elapsedMs: MutableFloatState) {
    elapsedMs.floatValue = WINGS_START_AT_MS
    animateWallClockProgress(durationMs = (WINGS_DONE_MS - WINGS_START_AT_MS).toLong()) { t ->
        elapsedMs.floatValue = WINGS_START_AT_MS + (WINGS_DONE_MS - WINGS_START_AT_MS) * t
    }
}

/** The light standing still, for the card on Home. */
@Composable
private fun PixelLightPicture(colors: TalkColors, offline: Boolean, modifier: Modifier) {
    val density = LocalDensity.current.density
    val light = remember { PixelLightMotion() }
    val renderer = remember { PixelLightRenderer() }
    Spacer(
        modifier.drawBehind {
            light.still(offline)
            drawIntoCanvas {
                renderer.draw(it.nativeCanvas, size.width, size.height, density, light.frame, colors.pixel, colors.pixelOrange)
            }
        }
    )
}

/** One line per second for Diagnostics. Only numbers about the light, never words. */
private fun recordHeartbeat(context: Context, entry: GlowHeartbeatLogEntry) {
    val span = (entry.maxH5s - entry.minH5s).coerceAtLeast(0f)
    val latencyStr = if (entry.firstReactionLatencyMs >= 0L) "${entry.firstReactionLatencyMs}ms" else "pending"
    val fpsPart = if (entry.fpsMode.isNotBlank()) " fps=${entry.fpsMode}" else ""
    val msg = "t=${"%.1f".format(entry.timeSinceStartSec)}s state=${entry.state} " +
        "level=${"%.1f".format(entry.levelDb)}dB floor=${"%.1f".format(entry.noiseFloorDb)}dB " +
        "energy=${"%.3f".format(entry.energy)} firstReact=$latencyStr " +
        "frames=${entry.frameCount}$fpsPart h5s=[${"%.3f".format(entry.minH5s)}..${"%.3f".format(entry.maxH5s)}] " +
        "span=${"%.3f".format(span)}"
    if (entry.frozen) {
        Log.w(TAG, "FROZEN $msg")
    } else {
        Log.i(TAG, "tick $msg")
    }
    DictationTelemetryRepository.recordGlowHeartbeat(context, entry)
}

/** The height of the box. It must stay the same as BubbleChromeGeometry.PIXEL_GLOW_PILL_HEIGHT_DP. */
internal const val PIXEL_GLOW_HEIGHT_DP = 46

/** The opening steps of [evalStartRainbowEnvelope] begin with an empty box. Most of that is skipped. */
private const val WINGS_START_AT_MS = 120f
private const val WINGS_DONE_MS = 1200f
private const val PIXEL_GLOW_COOKIE_DP = 38
