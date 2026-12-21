package com.princeniithompson.rapcha.ui.screens.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.service.autokey.AutoKeyPhase
import com.princeniithompson.rapcha.service.autokey.AutoKeySessionUiState
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import com.princeniithompson.rapcha.ui.theme.GoogleSansFlexFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// ─────────────────────────────────────────────────────────────────────────────
// STAGE 2 — 3D LIFESAVER RING GREETING ("Hi, I'm Rapcha" + drag to spin + Next)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun RingGreetingStage(
    completedSteps: Set<Int>,
    onNext: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    filamentResources: OnboardingFilamentResources? = null
) {
    val reduceMotion = rememberReduceMotionEnabled()
    val isLifecycleActive = rememberIsLifecycleActive()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.background.luminance() < 0.5f

    val controller = rememberDrag3DController(
        initialRotX = -16f,
        initialRotY = 24f,
        maxTiltX = 360f,
        maxTiltY = 360f,
        springBackX = false,
        springBackY = false,
        restRotX = -16f
    )

    // Choreographed entrance matching the video:
    // 1. Gravity drop down to floor shadow -> 2. Impact squash & bounce ->
    // 3. Smooth spring climb back up to center -> 4. "Hi, I'm Rapcha" -> 5. Next pill
    val dropProgress = remember { Animatable(if (reduceMotion) 0f else 0.38f) } // 0 = hero center, 1 = floor impact
    val squashX = remember { Animatable(1f) }
    val squashY = remember { Animatable(1f) }
    val headlineReveal = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val nextButtonReveal = remember { Animatable(if (reduceMotion) 1f else 0f) }

    LaunchedEffect(reduceMotion) {
        if (reduceMotion) {
            dropProgress.snapTo(0f)
            squashX.snapTo(1f)
            squashY.snapTo(1f)
            headlineReveal.snapTo(1f)
            nextButtonReveal.snapTo(1f)
            return@LaunchedEffect
        }

        // Phase 1: Gravity fall from center down toward bottom floor shadow
        launch {
            controller.rotY.animateTo(
                targetValue = 72f,
                animationSpec = tween(
                    durationMillis = 360,
                    easing = CubicBezierEasing(0.35f, 0.0f, 0.90f, 0.50f)
                )
            )
        }
        dropProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = 340,
                easing = CubicBezierEasing(0.55f, 0.0f, 1.0f, 0.45f)
            )
        )

        // Phase 2: Crisp tactile impact squash on the floor shadow
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        launch { squashX.animateTo(1.16f, tween(durationMillis = 75)) }
        squashY.animateTo(0.82f, tween(durationMillis = 75))

        // Phase 3: Rebound & climb smoothly back up into floating center hero spot
        launch {
            squashX.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
        }
        launch {
            squashY.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
        }
        launch {
            controller.rotY.animateTo(
                targetValue = 24f,
                animationSpec = spring(
                    dampingRatio = 0.68f,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
        launch {
            delay(360L)
            headlineReveal.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing)
            )
        }
        launch {
            delay(620L)
            nextButtonReveal.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing)
            )
        }
        dropProgress.animateTo(
            targetValue = 0f,
            animationSpec = spring(
                dampingRatio = 0.62f,
                stiffness = Spring.StiffnessLow
            )
        )
    }

    // Gentle live auto-orbit takes over smoothly once the ring has climbed back up (pauses when hidden)
    AutoOrbitDriver(
        controller = controller,
        reduceMotion = reduceMotion || !isLifecycleActive || nextButtonReveal.value < 0.85f,
        degreesPerSecond = 26f,
        wobbleAmplitudeX = 10f,
        baseTiltX = -16f
    )

    OnboardingStepShell(
        currentStep = 1,
        completedSteps = completedSteps,
        onClose = onClose,
        hero = { isWide ->
            val ringSizeDp = if (isWide) 196.dp else 176.dp
            val floorDropPx = with(density) { (if (isWide) 118.dp else 142.dp).toPx() }
            val dropFrac = dropProgress.value.coerceIn(-0.18f, 1.05f)
            val floorProximity = dropProgress.value.coerceIn(0f, 1f)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drag3DRotate(
                        controller = controller,
                        reduceMotion = reduceMotion,
                        sensitivity = 0.58f
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onNext
                    )
                    .testTag("hero_lifesaver_beacon"),
                contentAlignment = Alignment.Center
            ) {
                // Grounded floor contact shadow that expands & darkens as the ring drops down to hit it
                val radY = Math.toRadians(controller.rotY.value.toDouble())
                val shadowShiftX = with(density) { (ringSizeDp.toPx() * 0.06f * sin(radY)).toFloat() }
                val baseShadowWidth = (0.42f + 0.44f * abs(cos(radY)).toFloat()).coerceIn(0.42f, 0.86f)
                val dynamicShadowWidth = baseShadowWidth * (0.72f + 0.42f * floorProximity)
                val dynamicShadowAlpha = (0.35f + 0.65f * floorProximity).coerceIn(0.28f, 1f)

                SoftBlurredContactShadow(
                    widthDp = ringSizeDp * dynamicShadowWidth,
                    heightDp = (ringSizeDp * (0.14f + 0.05f * floorProximity)).coerceAtLeast(14.dp),
                    alpha = dynamicShadowAlpha,
                    modifier = Modifier.offset {
                        IntOffset(
                            x = shadowShiftX.roundToInt(),
                            y = (floorDropPx * 0.94f + with(density) { (ringSizeDp * 0.44f).toPx() }).roundToInt()
                        )
                    }
                )

                // Standalone real 3D ring falling -> bouncing off floor -> climbing smoothly back to center
                RapchaLifesaverRing3D(
                    ringSize = ringSizeDp,
                    rotationXDeg = controller.rotX.value,
                    rotationYDeg = controller.rotY.value,
                    filamentResources = filamentResources,
                    showFloorShadow = false,
                    modifier = Modifier.graphicsLayer {
                        translationY = floorDropPx * dropFrac
                        scaleX = squashX.value
                        scaleY = squashY.value
                    }
                )
            }
        },
        headline = { align ->
            val reveal = headlineReveal.value
            OnboardingAccentHeadline(
                prefix = "Hi, I'm",
                accentWord = "Rapcha",
                textAlign = align,
                modifier = Modifier.graphicsLayer {
                    alpha = reveal
                    translationY = (1f - reveal) * with(density) { 18.dp.toPx() }
                }
            )
        },
        bottomActions = {
            val reveal = nextButtonReveal.value
            OnboardingPrimaryPillButton(
                label = "Next",
                onClick = onNext,
                testTag = "onboarding_next_button",
                modifier = Modifier.graphicsLayer {
                    alpha = reveal
                    translationY = (1f - reveal) * with(density) { 16.dp.toPx() }
                }
            )
        },
        modifier = modifier.testTag("onboarding_step_ring_greeting")
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// STAGE 3 — 3D 8-APP ORBIT + PERMISSIONS (NO Skip button — Close icon only exit)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun AppsPermissionsStage(
    hasBubble: Boolean,
    hasTyping: Boolean,
    completedSteps: Set<Int>,
    onTapBubble: () -> Unit,
    onTapTyping: () -> Unit,
    onPrimaryAction: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    filamentResources: OnboardingFilamentResources? = null
) {
    val bothReady = hasBubble && hasTyping
    val primaryLabel = if (bothReady) "Next" else "Enable access"

    OnboardingStepShell(
        currentStep = 2,
        completedSteps = completedSteps,
        onClose = onClose,
        hero = { isWide ->
            OrbitingApps3DStage(
                stageSize = if (isWide) 368.dp else 336.dp,
                ringSize = if (isWide) 152.dp else 138.dp,
                filamentResources = filamentResources
            )
        },
        headline = { align ->
            OnboardingAccentHeadline(
                prefix = "Works",
                accentWord = "everywhere",
                textAlign = align
            )
        },
        body = {
            Column(
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OnboardingPermissionRow(
                    icon = RapchaIcons.Bubble,
                    title = "Bubble",
                    status = if (hasBubble) ChecklistStatus.DONE else ChecklistStatus.NEEDS_ACTION,
                    onClick = onTapBubble,
                    rowTestTag = "setup_card_bubble",
                    statusTestTag = "setup_status_bubble"
                )
                OnboardingPermissionRow(
                    icon = RapchaIcons.Typing,
                    title = "Typing",
                    status = if (hasTyping) ChecklistStatus.DONE else ChecklistStatus.NEEDS_ACTION,
                    onClick = onTapTyping,
                    rowTestTag = "setup_card_typing",
                    statusTestTag = "setup_status_typing"
                )
            }
        },
        bottomActions = {
            // Single primary action only (zero "Skip" button; top close icon is the sole exit)
            OnboardingPrimaryPillButton(
                label = primaryLabel,
                onClick = onPrimaryAction,
                testTag = "onboarding_enable_access_button"
            )
        },
        modifier = modifier.testTag("onboarding_step_apps_permissions")
    )
}

@Composable
private fun OnboardingPermissionRow(
    icon: ImageVector,
    title: String,
    status: ChecklistStatus,
    onClick: () -> Unit,
    rowTestTag: String,
    statusTestTag: String
) {
    val colorScheme = MaterialTheme.colorScheme
    val statusTokens = rememberOnboardingStatusTokens()
    val isDark = colorScheme.background.luminance() < 0.5f
    val cardBg = if (isDark) colorScheme.surfaceContainerHigh else colorScheme.surfaceContainerLowest
    val isDone = status == ChecklistStatus.DONE

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = cardBg,
        contentColor = colorScheme.onSurface,
        border = BorderStroke(
            width = if (isDone) 1.5.dp else 1.dp,
            color = if (isDone) statusTokens.good else colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag(rowTestTag)
    ) {
        androidx.compose.foundation.layout.Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isDone) statusTokens.goodContainer else colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isDone) statusTokens.good else colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = title,
                fontFamily = GoogleSansFlexFontFamily,
                fontSize = 18.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            ExpressiveStatusBadge(
                status = status,
                modifier = Modifier.testTag(statusTestTag)
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// STAGE 4 — GET API KEY (Final login step, AFTER permissions)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun ApiKeyStepStage(
    status: ChecklistStatus,
    isVerifying: Boolean,
    apiKeyErrorReason: String,
    autoKeyState: AutoKeySessionUiState,
    pasteFeedback: String,
    completedSteps: Set<Int>,
    onGetKey: () -> Unit,
    onStopAutoKey: () -> Unit,
    onPasteKey: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isLiveWorking = autoKeyState.isActive || isVerifying
    val statusLine = when {
        autoKeyState.isActive && autoKeyState.pillLabel.isNotBlank() -> autoKeyState.pillLabel
        isVerifying -> "Checking key"
        pasteFeedback.isNotBlank() -> pasteFeedback
        autoKeyState.phase == AutoKeyPhase.FALLBACK_MANUAL -> "Try again"
        apiKeyErrorReason.isNotBlank() -> "Key rejected"
        else -> null
    }

    OnboardingStepShell(
        currentStep = 3,
        completedSteps = completedSteps,
        onClose = onClose,
        hero = { isWide ->
            ApiKeyCookieHero(
                status = status,
                isLiveWorking = isLiveWorking,
                shapeSize = if (isWide) 184.dp else 168.dp
            )
        },
        headline = { align ->
            OnboardingAccentHeadline(
                prefix = "Connect",
                accentWord = "key",
                subtitle = statusLine,
                textAlign = align
            )
        },
        bottomActions = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (autoKeyState.isActive) {
                    OnboardingPrimaryPillButton(
                        label = "Stop",
                        isDestructive = true,
                        onClick = onStopAutoKey,
                        testTag = "api_key_auto_stop_button"
                    )
                } else {
                    OnboardingPrimaryPillButton(
                        label = "Get key",
                        onClick = onGetKey,
                        testTag = "onboarding_get_key_button"
                    )
                }

                TextButton(
                    onClick = onPasteKey,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("api_key_paste_button")
                ) {
                    Text(
                        text = "Paste key",
                        fontFamily = GoogleSansFlexFontFamily,
                        fontSize = 16.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        modifier = modifier.testTag("onboarding_step_api_key")
    )
}

@Composable
private fun ApiKeyCookieHero(
    status: ChecklistStatus,
    isLiveWorking: Boolean,
    shapeSize: Dp
) {
    val colorScheme = MaterialTheme.colorScheme
    val statusTokens = rememberOnboardingStatusTokens()
    val fillColor = when (status) {
        ChecklistStatus.DONE -> statusTokens.goodContainer
        ChecklistStatus.ERROR -> colorScheme.errorContainer
        ChecklistStatus.NEEDS_ACTION -> colorScheme.primaryContainer
    }
    val iconColor = when (status) {
        ChecklistStatus.DONE -> statusTokens.good
        ChecklistStatus.ERROR -> colorScheme.onErrorContainer
        ChecklistStatus.NEEDS_ACTION -> colorScheme.onPrimaryContainer
    }

    Box(
        modifier = Modifier.size(shapeSize + 32.dp),
        contentAlignment = Alignment.Center
    ) {
        if (isLiveWorking) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            colorScheme.primary.copy(alpha = 0.36f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = size.minDimension * 0.50f
                    ),
                    radius = size.minDimension * 0.50f,
                    center = center
                )
            }
        }

        Box(
            modifier = Modifier
                .size(shapeSize)
                .clip(ExpressiveCookie12Shape)
                .background(fillColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = RapchaIcons.Key,
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(64.dp)
            )
        }

        ExpressiveStatusBadge(
            status = status,
            badgeSize = 34.dp,
            iconSize = 18.dp,
            ringColor = colorScheme.background,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = (-16).dp, y = (-16).dp)
                .testTag("setup_status_api_key")
        )
    }
}
