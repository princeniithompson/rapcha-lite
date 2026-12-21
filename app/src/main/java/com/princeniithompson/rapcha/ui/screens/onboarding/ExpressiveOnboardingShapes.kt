package com.princeniithompson.rapcha.ui.screens.onboarding

import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import com.princeniithompson.rapcha.ui.theme.GoogleSansFlexFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Fixed semantic status palette kept strictly separate from brand primary/secondary roles.
 */
internal data class OnboardingStatusTokens(
    val good: Color,
    val onGood: Color,
    val goodContainer: Color,
    val warn: Color,
    val onWarn: Color,
    val error: Color,
    val onError: Color
)

@Composable
internal fun rememberOnboardingStatusTokens(): OnboardingStatusTokens {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val error = MaterialTheme.colorScheme.error
    val onError = MaterialTheme.colorScheme.onError
    return remember(isDark, error, onError) {
        if (isDark) {
            OnboardingStatusTokens(
                good = Color(0xFF6DD58C),
                onGood = Color(0xFF00391A),
                goodContainer = Color(0xFF0E3D22),
                warn = Color(0xFFFFB870),
                onWarn = Color(0xFF4A2800),
                error = error,
                onError = onError
            )
        } else {
            OnboardingStatusTokens(
                good = Color(0xFF188038),
                onGood = Color.White,
                goodContainer = Color(0xFFD6F5E0),
                warn = Color(0xFFE8650A),
                onWarn = Color.White,
                error = error,
                onError = onError
            )
        }
    }
}

/**
 * Honors Android's system "Remove animations" accessibility setting (`ANIMATOR_DURATION_SCALE == 0`).
 */
@Composable
internal fun rememberReduceMotionEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
}

/**
 * Material 3 Expressive scalloped organic polygon (mirrors MaterialShapes Cookie / SoftBurst).
 */
internal fun expressiveScallopShape(
    lobes: Int = 8,
    amplitude: Float = 0.085f,
    rotationOffsetRad: Float = 0f
): Shape = GenericShape { size, _ ->
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val baseRadius = minOf(size.width, size.height) * (0.5f - amplitude)
    val steps = (lobes * 20).coerceAtLeast(96)
    for (i in 0..steps) {
        val theta = (2.0 * PI * i / steps) + rotationOffsetRad
        val r = baseRadius * (1f + amplitude * cos(lobes * (theta - rotationOffsetRad)).toFloat())
        val x = cx + r * cos(theta).toFloat()
        val y = cy + r * sin(theta).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

internal val ExpressiveCloverShape: Shape = expressiveScallopShape(
    lobes = 4,
    amplitude = 0.095f,
    rotationOffsetRad = (PI / 4.0).toFloat()
)

internal val ExpressiveSoftBurstShape: Shape = expressiveScallopShape(
    lobes = 8,
    amplitude = 0.072f,
    rotationOffsetRad = (PI / 8.0).toFloat()
)

internal val ExpressiveCookie12Shape: Shape = expressiveScallopShape(
    lobes = 12,
    amplitude = 0.055f,
    rotationOffsetRad = 0f
)

/**
 * Tactile spring press scale using Material 3 Expressive spring physics.
 */
internal fun Modifier.expressivePressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.965f
): Modifier = composed {
    val reduceMotion = rememberReduceMotionEnabled()
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "expressive_press_scale"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Solid-palette luminous rim shown ONLY while a live action (e.g. Automatic Beta key fetch) is running.
 */
internal fun Modifier.expressiveLiveGlow(
    isLive: Boolean,
    cornerRadius: Dp = 28.dp
): Modifier = composed {
    if (!isLive) return@composed this
    val primary = MaterialTheme.colorScheme.primary
    val partner = MaterialTheme.colorScheme.primaryContainer
    this.drawBehind {
        val strokePx = 3.dp.toPx()
        val haloPx = 10.dp.toPx()
        val cornerPx = cornerRadius.toPx()
        val glowBrush = Brush.linearGradient(
            colors = listOf(
                partner.copy(alpha = 0.85f),
                primary.copy(alpha = 0.72f),
                partner.copy(alpha = 0.45f)
            ),
            start = Offset(0f, 0f),
            end = Offset(size.width, size.height)
        )
        drawRoundRect(
            brush = glowBrush,
            topLeft = Offset(-haloPx * 0.35f, -haloPx * 0.35f),
            size = Size(size.width + haloPx * 0.7f, size.height + haloPx * 0.7f),
            cornerRadius = CornerRadius(cornerPx + haloPx * 0.35f),
            style = Stroke(width = haloPx * 0.55f)
        )
        drawRoundRect(
            brush = glowBrush,
            cornerRadius = CornerRadius(cornerPx),
            style = Stroke(width = strokePx)
        )
    }
}

/**
 * Unified visual-first status badge (green check / orange "!" / red "×").
 * Shape always accompanies color, with a screen-reader contentDescription.
 */
@Composable
internal fun ExpressiveStatusBadge(
    status: ChecklistStatus,
    modifier: Modifier = Modifier,
    badgeSize: Dp = 30.dp,
    iconSize: Dp = 17.dp,
    ringColor: Color? = null
) {
    val tokens = rememberOnboardingStatusTokens()
    val containerColor = when (status) {
        ChecklistStatus.DONE -> tokens.good
        ChecklistStatus.NEEDS_ACTION -> tokens.warn
        ChecklistStatus.ERROR -> tokens.error
    }
    val contentColor = when (status) {
        ChecklistStatus.DONE -> tokens.onGood
        ChecklistStatus.NEEDS_ACTION -> tokens.onWarn
        ChecklistStatus.ERROR -> tokens.onError
    }
    val icon = when (status) {
        ChecklistStatus.DONE -> RapchaIcons.Check
        ChecklistStatus.NEEDS_ACTION -> RapchaIcons.Exclamation
        ChecklistStatus.ERROR -> RapchaIcons.Close
    }
    val description = when (status) {
        ChecklistStatus.DONE -> "Done"
        ChecklistStatus.NEEDS_ACTION -> "Needs setup"
        ChecklistStatus.ERROR -> "Needs fix"
    }

    Box(
        modifier = modifier
            .size(badgeSize + if (ringColor != null) 6.dp else 0.dp)
            .then(
                if (ringColor != null) {
                    Modifier
                        .clip(CircleShape)
                        .background(ringColor)
                        .padding(3.dp)
                } else {
                    Modifier
                }
            )
            .clip(CircleShape)
            .background(containerColor)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * Top bar shared across all 4 onboarding steps:
 * ONLY 4 small progress dots (filled = done / current) + a top-right close icon. Nothing else.
 */
@Composable
internal fun OnboardingTopBar(
    currentStep: Int,
    completedSteps: Set<Int>,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    totalSteps: Int = 4
) {
    val colorScheme = MaterialTheme.colorScheme
    val statusTokens = rememberOnboardingStatusTokens()

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .heightIn(min = 48.dp)
    ) {
        // Centered progress dots matching active onboarding flow steps
        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .testTag("onboarding_progress_dots"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (index in 0 until totalSteps) {
                val isCurrent = index == currentStep
                val isDone = index in completedSteps
                val width by animateDpAsState(
                    targetValue = if (isCurrent) 24.dp else 8.dp,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    ),
                    label = "progress_dot_w_$index"
                )
                val dotColor by animateColorAsState(
                    targetValue = when {
                        isCurrent -> colorScheme.primary
                        isDone -> statusTokens.good
                        else -> colorScheme.outlineVariant
                    },
                    animationSpec = spring(stiffness = Spring.StiffnessMedium),
                    label = "progress_dot_c_$index"
                )
                Box(
                    modifier = Modifier
                        .height(8.dp)
                        .width(width)
                        .clip(CircleShape)
                        .background(dotColor)
                        .testTag("onboarding_dot_$index")
                )
            }
        }

        // Single exit: top-right Close icon (48dp touch target)
        IconButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .testTag("onboarding_close_button")
        ) {
            Icon(
                imageVector = RapchaIcons.Close,
                contentDescription = "Close",
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

/**
 * Exact same calm, organized layout skeleton for every onboarding step:
 * - Portrait: Top bar (4 dots + close) -> Center hero (~40% height) -> Short title with 1 colored word ->
 *   Optional compact body -> Bottom pinned pill + at most 1 small text action.
 * - Wide / Foldable / Tablet (`>= 680.dp`): Top bar -> Hero on the left, title + action on the right.
 */
@Composable
internal fun OnboardingStepShell(
    currentStep: Int,
    completedSteps: Set<Int>,
    onClose: () -> Unit,
    hero: @Composable BoxScope.(isWide: Boolean) -> Unit,
    headline: @Composable (TextAlign) -> Unit,
    body: (@Composable () -> Unit)? = null,
    bottomActions: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        val isWide = maxWidth >= 680.dp
        val isShort = maxHeight < 640.dp

        Column(
            modifier = Modifier
                .widthIn(max = if (isWide) 920.dp else 520.dp)
                .fillMaxSize()
        ) {
            OnboardingTopBar(
                currentStep = currentStep,
                completedSteps = completedSteps,
                onClose = onClose
            )

            if (isWide) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(36.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        hero(true)
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.Start,
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        headline(TextAlign.Start)
                        if (body != null) {
                            body()
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        bottomActions()
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .then(if (isShort) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Centered Hero occupying ~42% of available vertical space
                    Box(
                        modifier = if (isShort) {
                            Modifier
                                .fillMaxWidth()
                                .height(220.dp)
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .weight(1.05f)
                        },
                        contentAlignment = Alignment.Center
                    ) {
                        hero(false)
                    }

                    // Short title with one colored word + optional compact rows
                    Column(
                        modifier = if (isShort) {
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp)
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .weight(0.75f)
                        },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Top)
                    ) {
                        headline(TextAlign.Center)
                        if (body != null) {
                            body()
                        }
                    }

                    // Bottom action pinned low in the exact same position on every step
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 420.dp)
                            .padding(bottom = 24.dp, top = 8.dp),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        bottomActions()
                    }
                }
            }
        }
    }
}

/**
 * Short 1-to-3 word Editorial headline with exactly ONE word highlighted in the brand primary color.
 */
@Composable
internal fun OnboardingAccentHeadline(
    prefix: String,
    accentWord: String,
    textAlign: TextAlign,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (textAlign == TextAlign.Start) Alignment.Start else Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = buildAnnotatedString {
                if (prefix.isNotEmpty()) {
                    append(prefix)
                    append(" ")
                }
                withStyle(SpanStyle(color = colorScheme.primary, fontWeight = FontWeight.Bold)) {
                    append(accentWord)
                }
            },
            fontFamily = GoogleSansFlexFontFamily,
            fontSize = 34.sp,
            lineHeight = 42.sp,
            fontWeight = FontWeight.SemiBold,
            color = colorScheme.onBackground,
            textAlign = textAlign,
            modifier = Modifier.semantics { heading() }
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Medium,
                color = colorScheme.onSurfaceVariant,
                textAlign = textAlign,
                maxLines = 1
            )
        }
    }
}

/**
 * Tactile "Slide to start" pill inspired by Liquid Glass's layout & spring momentum,
 * rendered strictly with solid Material 3 Expressive fills (zero glass or blur).
 * - Arrow thumb nudges gently right ONCE after open to show the gesture, then rests still.
 * - Snaps back on early release; confirms on drag > 78% OR flick past 45%.
 * - Also supports a single tap fallback for TalkBack / accessibility.
 */
@Composable
internal fun SlideToStartPill(
    label: String,
    onComplete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.background.luminance() < 0.5f
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val reduceMotion = rememberReduceMotionEnabled()

    val thumbSizeDp = 52.dp
    val trackPaddingDp = 6.dp
    val thumbSizePx = with(density) { thumbSizeDp.toPx() }
    val trackPaddingPx = with(density) { trackPaddingDp.toPx() }

    var trackWidthPx by remember { mutableFloatStateOf(0f) }
    val maxOffsetPx = (trackWidthPx - thumbSizePx - trackPaddingPx * 2f).coerceAtLeast(1f)

    val offsetPx = remember { Animatable(0f) }
    var completed by remember { mutableStateOf(false) }
    var userTouched by remember { mutableStateOf(false) }

    // One-shot directional nudge right after screen opens, then rest completely still
    LaunchedEffect(maxOffsetPx, reduceMotion) {
        if (!reduceMotion && maxOffsetPx > 20f && !userTouched && !completed) {
            delay(480L)
            if (!userTouched && !completed) {
                val nudgePx = with(density) { 18.dp.toPx() }.coerceAtMost(maxOffsetPx * 0.25f)
                offsetPx.animateTo(
                    targetValue = nudgePx,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
                offsetPx.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        }
    }

    val finishSlide: () -> Unit = {
        if (!completed) {
            completed = true
            userTouched = true
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            scope.launch {
                if (!reduceMotion && maxOffsetPx > 1f) {
                    offsetPx.animateTo(
                        targetValue = maxOffsetPx,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMedium
                        )
                    )
                }
                onComplete()
            }
        }
    }

    val progress = (offsetPx.value / maxOffsetPx).coerceIn(0f, 1f)
    val trackBg = if (isDark) colorScheme.surfaceContainerHigh else colorScheme.surfaceContainerLowest
    val trackBorder = colorScheme.outlineVariant

    Surface(
        shape = CircleShape,
        color = trackBg,
        border = BorderStroke(1.dp, trackBorder),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .onSizeChanged { trackWidthPx = it.width.toFloat() }
            .clip(CircleShape)
            .semantics { contentDescription = label }
            .clickable(
                role = Role.Button,
                onClickLabel = label,
                onClick = finishSlide
            )
            .draggable(
                orientation = Orientation.Horizontal,
                state = rememberDraggableState { delta ->
                    if (!completed) {
                        userTouched = true
                        scope.launch {
                            offsetPx.snapTo((offsetPx.value + delta).coerceIn(0f, maxOffsetPx))
                        }
                    }
                },
                onDragStopped = { velocity ->
                    if (!completed) {
                        val currentFraction = offsetPx.value / maxOffsetPx
                        val shouldConfirm = currentFraction >= 0.78f ||
                            (currentFraction >= 0.45f && velocity >= 550f)
                        if (shouldConfirm) {
                            finishSlide()
                        } else {
                            scope.launch {
                                offsetPx.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                        stiffness = Spring.StiffnessMedium
                                    )
                                )
                            }
                        }
                    }
                }
            )
            .testTag("btn_hero_get_started")
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(trackPaddingDp)
        ) {
            // Centered track label fades cleanly as thumb glides across
            Text(
                text = label,
                fontSize = 17.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.onSurface,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(start = 24.dp)
                    .alpha((1f - progress * 1.4f).coerceIn(0f, 1f))
            )

            // Solid M3 Expressive draggable circular thumb
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset { IntOffset(offsetPx.value.roundToInt(), 0) }
                    .size(thumbSizeDp)
                    .clip(CircleShape)
                    .background(colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = RapchaIcons.ArrowForward,
                    contentDescription = null,
                    tint = colorScheme.onPrimary,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

/**
 * Primary XL pill button pinned at the bottom of Steps 2, 3, and 4.
 */
@Composable
internal fun OnboardingPrimaryPillButton(
    label: String,
    onClick: () -> Unit,
    testTag: String,
    enabled: Boolean = true,
    isDestructive: Boolean = false,
    isSoftTonal: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }

    val containerColor = when {
        isDestructive -> colorScheme.error
        isSoftTonal -> colorScheme.primaryContainer
        else -> colorScheme.primary
    }
    val contentColor = when {
        isDestructive -> colorScheme.onError
        isSoftTonal -> colorScheme.onPrimaryContainer
        else -> colorScheme.onPrimary
    }

    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = colorScheme.surfaceContainerHigh,
            disabledContentColor = colorScheme.onSurfaceVariant
        ),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .expressivePressScale(interactionSource)
            .testTag(testTag)
    ) {
        Text(
            text = label,
            fontSize = 18.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
