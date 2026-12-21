package com.princeniithompson.rapcha.ui.screens.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.R
import com.princeniithompson.rapcha.ui.theme.GoogleSansFlexFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Stage 1 — Solid flat Material 3 3D pouch reveal.
 * - Pure flat M3 tonal colours (zero metallic sheen, zero iridescent foil, zero blur).
 * - Smooth 3D drag tilt with spring return.
 * - Drag the top-left dot across the seam OR tap anywhere on the pouch to tear open
 *   and pop out Rapcha's exact 3D lifesaver ring.
 * - Plays a single one-time drag hint right after launch, then stays calm and still.
 */
@Composable
internal fun PackageRevealStage(
    completedSteps: Set<Int>,
    onOpened: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    filamentResources: OnboardingFilamentResources? = null
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.background.luminance() < 0.5f
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val reduceMotion = rememberReduceMotionEnabled()

    val tiltController = rememberDrag3DController(
        initialRotX = 0f,
        initialRotY = 0f,
        maxTiltX = 28f,
        maxTiltY = 36f,
        springBackX = true,
        springBackY = true,
        restRotX = 0f
    )

    val pouchWidthDp = 244.dp
    val pouchHeightDp = 248.dp
    val tearStripHeightDp = 48.dp
    val dotSizeDp = 36.dp
    val maxTearPx = with(density) { (pouchWidthDp - dotSizeDp - 24.dp).toPx() }.coerceAtLeast(1f)

    val tearDragPx = remember { Animatable(0f) }
    val stripLiftProgress = remember { Animatable(0f) }
    val pouchDropProgress = remember { Animatable(0f) }
    val ringPopProgress = remember { Animatable(0f) }
    var isOpening by remember { mutableStateOf(false) }
    var userInteracted by remember { mutableStateOf(false) }

    // One-time gentle drag-direction hint along the seam, then rest still
    LaunchedEffect(reduceMotion) {
        if (!reduceMotion && !userInteracted && !isOpening) {
            delay(550L)
            if (!userInteracted && !isOpening) {
                val hintPx = with(density) { 46.dp.toPx() }.coerceAtMost(maxTearPx * 0.4f)
                tearDragPx.animateTo(
                    targetValue = hintPx,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
                delay(180L)
                if (!userInteracted && !isOpening) {
                    tearDragPx.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
            }
        }
    }

    val triggerOpen: () -> Unit = {
        if (!isOpening) {
            isOpening = true
            userInteracted = true
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            scope.launch {
                if (reduceMotion) {
                    onOpened()
                    return@launch
                }
                launch { tiltController.settleTo(targetX = 0f, targetY = 0f, reduceMotion = false) }
                tearDragPx.animateTo(
                    targetValue = maxTearPx,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
                launch {
                    stripLiftProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
                launch {
                    delay(45L)
                    ringPopProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMedium
                        )
                    )
                }
                delay(70L)
                // Lift the pouch body cleanly UPWARD off the top (matching the video!)
                pouchDropProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
                // Hand right off to Stage 2 so the ring performs one continuous drop -> bounce -> climb shot
                onOpened()
            }
        }
    }

    val pouchFrontColor = if (isDark) colorScheme.surfaceContainerHigh else colorScheme.primaryContainer
    val pouchBackColor = if (isDark) colorScheme.surfaceContainerHighest else colorScheme.primary
    val stripColor = if (isDark) colorScheme.primaryContainer else colorScheme.surfaceContainerLowest
    val seamColor = if (isDark) colorScheme.onSurfaceVariant else colorScheme.onPrimaryContainer

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("onboarding_package_stage"),
        contentAlignment = Alignment.TopCenter
    ) {
        val isWide = maxWidth >= 680.dp

        Column(
            modifier = Modifier
                .widthIn(max = if (isWide) 920.dp else 520.dp)
                .fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            OnboardingTopBar(
                currentStep = 0,
                completedSteps = completedSteps,
                onClose = onClose
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .drag3DRotate(
                        controller = tiltController,
                        reduceMotion = reduceMotion,
                        sensitivity = 0.25f,
                        enabled = !isOpening
                    ),
                contentAlignment = Alignment.Center
            ) {
                val cameraDist = 14f * density.density
                val rotX = tiltController.rotX.value
                val rotY = tiltController.rotY.value
                val shadowOffsetX = (rotY * 0.45f).roundToInt()

                // Soft flat contact shadow ellipse under the pouch
                Canvas(
                    modifier = Modifier
                        .size(width = 190.dp, height = 20.dp)
                        .offset {
                            IntOffset(
                                x = shadowOffsetX,
                                y = with(density) { (pouchHeightDp * 0.58f).roundToPx() }
                            )
                        }
                        .alpha(1f - pouchDropProgress.value * 0.7f)
                ) {
                    drawOval(
                        color = if (isDark) {
                            Color.Black.copy(alpha = 0.48f)
                        } else {
                            colorScheme.onSurface.copy(alpha = 0.14f)
                        }
                    )
                }

                // Emerging Rapcha real 3D tubular lifesaver ring revealed cleanly at center as pouch lifts up
                val pop = ringPopProgress.value
                if (pop > 0.01f) {
                    RapchaLifesaverRing3D(
                        ringSize = if (isWide) 196.dp else 176.dp,
                        rotationXDeg = -16f + (1f - pop) * 14f,
                        rotationYDeg = 24f + (1f - pop) * -20f,
                        filamentResources = filamentResources,
                        showFloorShadow = false,
                        modifier = Modifier
                            .graphicsLayer {
                                val s = 0.86f + 0.14f * pop
                                scaleX = s
                                scaleY = s
                                alpha = (pop * 1.35f).coerceIn(0f, 1f)
                            }
                    )
                }

                // Solid flat 3D pouch body (lifts UPWARD off-screen when opened)
                Box(
                    modifier = Modifier
                        .size(width = pouchWidthDp, height = pouchHeightDp)
                        .graphicsLayer {
                            rotationX = rotX
                            rotationY = rotY
                            cameraDistance = cameraDist
                            translationY = -with(density) { 290.dp.toPx() } * pouchDropProgress.value
                            scaleX = 1f - 0.08f * pouchDropProgress.value
                            scaleY = 1f - 0.06f * pouchDropProgress.value
                            alpha = (1f - pouchDropProgress.value * 1.25f).coerceIn(0f, 1f)
                        }
                        .semantics { contentDescription = "Drag to open" }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = triggerOpen
                        )
                        .testTag("onboarding_pouch_tap_area")
                ) {
                    // Solid rear depth slab giving clean physical 3D thickness
                    Surface(
                        shape = RoundedCornerShape(30.dp),
                        color = pouchBackColor.copy(alpha = if (isDark) 0.9f else 0.35f),
                        modifier = Modifier
                            .fillMaxSize()
                            .offset(
                                x = (-rotY * 0.18f).dp,
                                y = (8f + rotX * 0.16f).dp
                            )
                    ) {}

                    // Main flat solid pouch body (below the tear seam)
                    Surface(
                        shape = RoundedCornerShape(
                            topStart = 10.dp,
                            topEnd = 10.dp,
                            bottomStart = 30.dp,
                            bottomEnd = 30.dp
                        ),
                        color = pouchFrontColor,
                        border = BorderStroke(1.5.dp, colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(pouchHeightDp - tearStripHeightDp)
                            .align(Alignment.BottomCenter)
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            // Subtle embossed center silhouette fades out immediately when opening so rings never double up
                            val embossedAlpha = (1f - ringPopProgress.value * 4f).coerceIn(0f, 1f) *
                                (if (isDark) 0.30f else 0.24f)
                            if (embossedAlpha > 0.01f) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_lifebuoy_ring),
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(104.dp)
                                        .alpha(embossedAlpha)
                                )
                            }
                        }
                    }

                    // Tear-off top strip (peels upward & tilts away on open)
                    val lift = stripLiftProgress.value
                    val tearFraction = (tearDragPx.value / maxTearPx).coerceIn(0f, 1f)
                    Surface(
                        shape = RoundedCornerShape(
                            topStart = 28.dp,
                            topEnd = 28.dp,
                            bottomStart = 8.dp,
                            bottomEnd = 8.dp
                        ),
                        color = stripColor,
                        border = BorderStroke(1.5.dp, colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(tearStripHeightDp)
                            .align(Alignment.TopCenter)
                            .graphicsLayer {
                                translationY = -lift * with(density) { 120.dp.toPx() }
                                translationX = lift * with(density) { 80.dp.toPx() }
                                rotationZ = -tearFraction * 7f - lift * 24f
                                alpha = (1f - lift * 0.92f).coerceIn(0f, 1f)
                            }
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            // Crisp dashed seam guide along the bottom of the top strip
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 16.dp)
                            ) {
                                drawLine(
                                    color = seamColor.copy(alpha = 0.55f),
                                    start = Offset(0f, size.height * 0.5f),
                                    end = Offset(size.width, size.height * 0.5f),
                                    strokeWidth = 2.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f)
                                )
                            }
                        }
                    }

                    // Draggable solid circular pull-dot on the top-left seam
                    if (lift < 0.25f) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(start = 10.dp, top = tearStripHeightDp - dotSizeDp * 0.5f)
                                .offset { IntOffset(tearDragPx.value.roundToInt(), 0) }
                                .size(dotSizeDp)
                                .clip(CircleShape)
                                .background(colorScheme.primary)
                                .draggable(
                                    orientation = Orientation.Horizontal,
                                    enabled = !isOpening,
                                    state = rememberDraggableState { delta ->
                                        userInteracted = true
                                        scope.launch {
                                            val next = (tearDragPx.value + delta).coerceIn(0f, maxTearPx)
                                            tearDragPx.snapTo(next)
                                            if (next >= maxTearPx * 0.62f) {
                                                triggerOpen()
                                            }
                                        }
                                    },
                                    onDragStopped = { velocity ->
                                        if (!isOpening) {
                                            val frac = tearDragPx.value / maxTearPx
                                            if (frac >= 0.48f || velocity > 550f) {
                                                triggerOpen()
                                            } else {
                                                scope.launch {
                                                    tearDragPx.animateTo(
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
                                .testTag("onboarding_tear_dot"),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(colorScheme.onPrimary)
                            )
                        }
                    }
                }
            }

            // Minimal 3-word instruction pinned cleanly at the bottom
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Drag to open",
                    fontFamily = GoogleSansFlexFontFamily,
                    fontSize = 20.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.width(1.dp))
            }
        }
    }
}
