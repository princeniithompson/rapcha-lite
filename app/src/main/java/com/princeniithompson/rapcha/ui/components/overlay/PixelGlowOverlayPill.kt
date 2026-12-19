package com.princeniithompson.rapcha.ui.components.overlay

import android.app.WallpaperManager
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.princeniithompson.rapcha.R
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max

private const val TAG = "PixelGlow"

private val SmoothEaseOut = CubicBezierEasing(0.18f, 1.0f, 0.32f, 1.0f)
private val GracefulEaseInOut = CubicBezierEasing(0.40f, 0.0f, 0.20f, 1.0f)

/**
 * Reads `android.R.color.system_accent1_*` directly via `getColor()` from the live
 * application context (avoiding any stale `createConfigurationContext` snapshot).
 */
private fun readLiveAccent1Palette(
    liveContext: Context,
    themeFallback: ColorScheme
): LiveAccent1Palette {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        try {
            return LiveAccent1Palette(
                accent100 = liveContext.getColor(android.R.color.system_accent1_100),
                accent200 = liveContext.getColor(android.R.color.system_accent1_200),
                accent300 = liveContext.getColor(android.R.color.system_accent1_300),
                accent500 = liveContext.getColor(android.R.color.system_accent1_500),
                accent700 = liveContext.getColor(android.R.color.system_accent1_700),
                accent800 = liveContext.getColor(android.R.color.system_accent1_800),
                accent900 = liveContext.getColor(android.R.color.system_accent1_900)
            )
        } catch (_: Throwable) {
            // Fall through to MaterialTheme.colorScheme only if system resources are unavailable
        }
    }
    return LiveAccent1Palette(
        accent100 = themeFallback.onPrimaryContainer.toArgb(),
        accent200 = themeFallback.primary.toArgb(),
        accent300 = themeFallback.primary.toArgb(),
        accent500 = themeFallback.inversePrimary.toArgb(),
        accent700 = themeFallback.primaryContainer.toArgb(),
        accent800 = themeFallback.primaryContainer.toArgb(),
        accent900 = themeFallback.onPrimary.toArgb()
    )
}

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
    onKeyboardOrCancelClick: () -> Unit,
    onCompleteClick: () -> Unit,
    onDragStart: () -> Unit = {},
    onDrag: (dragX: Float, dragY: Float) -> Unit = { _, _ -> },
    onDragEnd: () -> Unit = {}
) {
    val context = LocalContext.current
    val appContext = context.applicationContext ?: context
    val themeFallback = MaterialTheme.colorScheme
    @Suppress("UNUSED_VARIABLE")
    val currentConfig = LocalConfiguration.current

    // Live wallpaper & configuration change listener: never requires app restart after wallpaper change
    var colorEpoch by remember { mutableIntStateOf(0) }
    DisposableEffect(appContext) {
        val mainHandler = Handler(Looper.getMainLooper())
        val delayedRefresh = Runnable { colorEpoch++ }

        val componentCallbacks = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                colorEpoch++
            }

            override fun onLowMemory() = Unit
        }
        runCatching { appContext.registerComponentCallbacks(componentCallbacks) }

        var wallpaperListener: WallpaperManager.OnColorsChangedListener? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching {
                val wm = WallpaperManager.getInstance(appContext)
                val listener = WallpaperManager.OnColorsChangedListener { _, _ ->
                    colorEpoch++
                    // Re-read once more after Monet overlay finishes committing to Resources
                    mainHandler.removeCallbacks(delayedRefresh)
                    mainHandler.postDelayed(delayedRefresh, 350L)
                }
                wm.addOnColorsChangedListener(listener, mainHandler)
                wallpaperListener = listener
            }
        }

        onDispose {
            mainHandler.removeCallbacks(delayedRefresh)
            runCatching { appContext.unregisterComponentCallbacks(componentCallbacks) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                wallpaperListener?.let { listener ->
                    runCatching {
                        WallpaperManager.getInstance(appContext).removeOnColorsChangedListener(listener)
                    }
                }
            }
        }
    }

    // Bump colorEpoch every time the popup opens so colors are ALWAYS read fresh
    LaunchedEffect(bubbleVisible, isRecording) {
        if (bubbleVisible || isRecording) {
            colorEpoch++
        }
    }

    // Read live `android.R.color.system_accent1_*` fresh on every pass (never cached)
    @Suppress("UNUSED_VARIABLE")
    val epochTrigger = colorEpoch
    val palette = readLiveAccent1Palette(appContext, themeFallback)

    val containerTopColor = Color(withAlpha(palette.accent800, 1f))
    val checkButtonColor = Color(withAlpha(palette.accent300, 1f))
    val checkIconColor = Color(withAlpha(palette.accent900, 1f))
    val keyboardButtonColor = Color(withAlpha(palette.accent900, 1f))
    val keyboardIconColor = Color(withAlpha(palette.accent100, 1f))

    // 1. Sequenced Fixed-Envelope START Animation ("Opening Wings": 1200 ms total).
    // Driven by wall-clock withFrameNanos so live voice reactivity and opening/closing wings
    // stay smooth even when Samsung "Reduce animations" (ANIMATOR_DURATION_SCALE == 0) is enabled.
    val instantCalm = staticPreview
    val glowReveal = remember(instantCalm) { mutableFloatStateOf(1f) }
    val startElapsedMs = remember(instantCalm) { mutableFloatStateOf(if (instantCalm) 1250f else 0f) }
    val finishController = remember { PixelGlowFinishController() }
    val finishEnvelopeState = remember { mutableStateOf<RainbowEnvelopeState?>(null) }
    val buttonReveal = remember(instantCalm) { mutableFloatStateOf(if (instantCalm) 1f else 0f) }
    val latestFinishSignal by rememberUpdatedState(finishSignal)
    val latestOnFinishExitComplete by rememberUpdatedState(onFinishExitComplete)

    LaunchedEffect(instantCalm) {
        if (!instantCalm) {
            launch {
                animateWallClockProgress(durationMs = 180L, easing = SmoothEaseOut) { eased ->
                    buttonReveal.floatValue = eased
                }
            }
            launch {
                startElapsedMs.floatValue = 0f
                animateWallClockProgress(durationMs = 1200L) { raw ->
                    startElapsedMs.floatValue = raw * 1200f
                }
            }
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
            finishEnvelopeState.value = finishController.step(0f, initialSignal)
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
                val env = finishController.step(dtSec, activeSignal)
                finishEnvelopeState.value = env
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
                startElapsedMs.floatValue = 0f
                launch {
                    animateWallClockProgress(durationMs = 1200L) { raw ->
                        startElapsedMs.floatValue = raw * 1200f
                    }
                }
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

    val pillShape = RoundedCornerShape(23.dp)

    val maxPillWidth = 520.dp

    Box(
        modifier = modifier
            .widthIn(min = 240.dp, max = maxPillWidth)
            .fillMaxWidth()
            .height(46.dp)
            .graphicsLayer {
                alpha = currentRainbowEnvelope().containerAlpha
            }
            .clip(pillShape)
            // Opaque dark tint of system_accent1_800 — NEVER black, NEVER transparent
            .background(containerTopColor)
            .testTag("pixel_glow_pill")
    ) {
        AndroidView(
            factory = { viewContext ->
                PixelGlowSurfaceView(viewContext).apply {
                    bind(
                        engine = engine,
                        palette = palette,
                        lowPower = lowPower,
                        shouldAnimate = shouldAnimate,
                        isRecording = isRecording,
                        isPendingFinalizing = isPendingFinalizing,
                        audioAmplitudeProvider = { latestAmplitude },
                        speechBandDbProvider = { latestSpeechBandDbProvider() },
                    glowRevealProvider = { glowReveal.floatValue },
                    rainbowEnvelopeProvider = { currentRainbowEnvelope() },
                    onHeartbeat = { entry ->
                        if (!staticPreview) {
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
                            DictationTelemetryRepository.recordGlowHeartbeat(appContext, entry)
                        }
                    }
                )
            }
        },
        update = { view ->
            view.bind(
                engine = engine,
                palette = palette,
                lowPower = lowPower,
                shouldAnimate = shouldAnimate,
                isRecording = isRecording,
                isPendingFinalizing = isPendingFinalizing,
                audioAmplitudeProvider = { latestAmplitude },
                speechBandDbProvider = { latestSpeechBandDbProvider() },
                glowRevealProvider = { glowReveal.floatValue },
                rainbowEnvelopeProvider = { currentRainbowEnvelope() }
            )
        },
        modifier = Modifier.fillMaxSize()
    )

    // Foreground corner buttons (pure `system_accent1_*` tones, zero black)
    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 6.dp)
            .graphicsLayer {
                val reveal = buttonReveal.floatValue
                alpha = reveal
                val s = 0.88f + 0.12f * reveal
                scaleX = s
                scaleY = s
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(keyboardButtonColor)
                    .clickable(enabled = !isPendingFinalizing, role = Role.Button, onClick = onKeyboardOrCancelClick)
                    .testTag("pixel_glow_cancel_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Cancel dictation",
                    tint = keyboardIconColor,
                    modifier = Modifier.size(18.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(checkButtonColor)
                    .clickable(enabled = !isPendingFinalizing, role = Role.Button, onClick = onCompleteClick)
                    .testTag("pixel_glow_complete_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Done",
                    tint = checkIconColor,
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        // Small, calm, non-distracting finishing mark shown only while a rough talk is rechecked.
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
                    .clip(RoundedCornerShape(12.dp))
                    .background(keyboardButtonColor)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .testTag("pixel_glow_finishing_mark"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(checkButtonColor)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.overlay_rechecking_finishing),
                    color = keyboardIconColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}
