package com.princeniithompson.rapcha.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SignalCellularAlt2Bar
import androidx.compose.material.icons.rounded.StayCurrentLandscape
import androidx.compose.material.icons.rounded.TripOrigin
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.princeniithompson.rapcha.BuildConfig
import com.princeniithompson.rapcha.R
import com.princeniithompson.rapcha.core.ClipboardKeyGuard
import com.princeniithompson.rapcha.data.ApiUsageRepository
import com.princeniithompson.rapcha.data.DictationStats
import com.princeniithompson.rapcha.data.ThemeRepository
import com.princeniithompson.rapcha.service.autokey.AutoKeyFeatureFlags
import com.princeniithompson.rapcha.service.autokey.AutoKeyPhase
import com.princeniithompson.rapcha.service.autokey.AutoKeySessionUiState
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.princeniithompson.rapcha.ui.expressive.ApiKeyPage
import com.princeniithompson.rapcha.ui.expressive.AskFirstDialog
import com.princeniithompson.rapcha.ui.expressive.BarIcon
import com.princeniithompson.rapcha.ui.expressive.ControlTile
import com.princeniithompson.rapcha.ui.expressive.Cookie12
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.EqualCards
import com.princeniithompson.rapcha.ui.expressive.Feature
import com.princeniithompson.rapcha.ui.expressive.KeyStatus
import com.princeniithompson.rapcha.ui.expressive.KeyTry
import com.princeniithompson.rapcha.ui.expressive.LeftRing
import com.princeniithompson.rapcha.ui.expressive.LifesaverRing
import com.princeniithompson.rapcha.ui.expressive.OkBadge
import com.princeniithompson.rapcha.ui.expressive.PillStyle
import com.princeniithompson.rapcha.ui.expressive.RapchaMotion
import com.princeniithompson.rapcha.ui.expressive.RapchaPill
import com.princeniithompson.rapcha.ui.expressive.RapchaRow
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SquareCookie
import com.princeniithompson.rapcha.ui.expressive.Tick
import com.princeniithompson.rapcha.ui.expressive.popIn
import com.princeniithompson.rapcha.ui.expressive.rapchaTones
import com.princeniithompson.rapcha.ui.expressive.rememberShortTap
import com.princeniithompson.rapcha.ui.expressive.shortTap
import com.princeniithompson.rapcha.ui.expressive.tick
import com.princeniithompson.rapcha.ui.protection.DeviceProtectionManager
import java.util.Locale

/**
 * Full-screen API Key page opened when tapping the top Key Card in the Side menu.
 * Words and WPM live on Home. Zero full key exposure.
 */
@Composable
fun AccountScreen(
    apiKey: String,
    apiKeyConfigured: Boolean,
    @Suppress("UNUSED_PARAMETER") signedInEmail: String = "",
    @Suppress("UNUSED_PARAMETER") isProvisioning: Boolean = false,
    apiKeyErrorReason: String = "",
    @Suppress("UNUSED_PARAMETER") totals: DictationStats.Totals = DictationStats.Totals(),
    onBack: () -> Unit,
    onSaveApiKey: (String) -> Unit,
    onAutoGetWithGoogle: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onSyncProfileAndLimits: () -> Unit = {},
    onDisconnectAccount: () -> Unit,
    modifier: Modifier = Modifier,
    autoKeyState: AutoKeySessionUiState = AutoKeySessionUiState(),
    isVerifyingKey: Boolean = false,
    isApiKeyVerified: Boolean = false,
    @Suppress("UNUSED_PARAMETER") pasteFeedbackMessage: String = "",
    onOpenManualBrowser: () -> Unit = onAutoGetWithGoogle,
    onStartAutomaticBeta: () -> Unit = onAutoGetWithGoogle,
    onStopAutomaticBeta: () -> Unit = {},
    onPasteFromClipboard: () -> Unit = {},
    onManualOpened: () -> Unit = {},
    onPasteKeyResult: () -> KeyTry = {
        onPasteFromClipboard()
        KeyTry.Saved
    },
    onTypeKeyResult: (String) -> KeyTry = { text ->
        val key = ClipboardKeyGuard.extractGeminiKey(text)
        if (key == null) {
            KeyTry.NotAKey
        } else {
            onSaveApiKey(key)
            KeyTry.Saved
        }
    }
) {
    BackHandler(onBack = onBack)

    val c = MaterialTheme.colorScheme
    val usage by ApiUsageRepository.usage.collectAsState()
    val maskedKey = remember(apiKey, apiKeyConfigured) {
        if (apiKeyConfigured) ClipboardKeyGuard.maskKeyPreview(apiKey) else ""
    }
    val keyStatus = when {
        isVerifyingKey || autoKeyState.phase == AutoKeyPhase.VERIFYING_KEY -> KeyStatus.Checking
        !apiKeyConfigured -> KeyStatus.Missing
        apiKeyErrorReason.isNotBlank() -> KeyStatus.Rejected
        isApiKeyVerified -> KeyStatus.Works
        else -> KeyStatus.Saved
    }
    val manualProblem = when (autoKeyState.errorMessage) {
        "Key rejected", "Invalid key" -> "This API key does not work. Get a new one."
        "No browser found" -> "No browser found on this phone."
        else -> null
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("account_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = AdaptiveContentMaxWidth)
                .fillMaxSize()
        ) {
            SubScreenTopBar(
                title = "API key",
                onBack = onBack,
                backTestTag = "account_back_button"
            )

            ApiKeyPage(
                status = keyStatus,
                maskedKey = maskedKey,
                automaticOn = AutoKeyFeatureFlags.AUTOMATIC_BETA_ENABLED,
                automaticRunning = autoKeyState.isActive && autoKeyState.phase != AutoKeyPhase.VERIFYING_KEY,
                openManual = autoKeyState.phase == AutoKeyPhase.FALLBACK_MANUAL,
                manualProblem = manualProblem,
                onManualOpened = onManualOpened,
                onStartAutomatic = onStartAutomaticBeta,
                onStopAutomatic = onStopAutomaticBeta,
                onGetKey = onOpenManualBrowser,
                onPaste = onPasteKeyResult,
                onType = onTypeKeyResult,
                onRemove = onDisconnectAccount,
                paidLabel = if (usage.isConfirmedPaid) usage.tierLabel else null,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/**
 * Dedicated full-screen Today usage page (S22–S23) showing two LeftRing gauges
 * (how much is LEFT), unlimited/paid handling, and local reset schedule.
 */
@Composable
fun UsageDetailsScreen(
    onBack: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onSyncProfileAndLimits: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val c = MaterialTheme.colorScheme
    val usage by ApiUsageRepository.usage.collectAsState()
    val localResetTime = remember(usage.pacificDayKey) { ApiUsageRepository.formatLocalResetTime() }
    val countdown = remember(usage.pacificDayKey, usage.modulesUsed, usage.offlineUsed) {
        ApiUsageRepository.formatResetCountdown()
    }
    val largeFont = LocalDensity.current.fontScale >= 1.45f
    var explainUsage by rememberSaveable { mutableStateOf<UsageExplainKind?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("usage_details_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = AdaptiveContentMaxWidth)
                .fillMaxSize()
        ) {
            SubScreenTopBar(
                title = "Today",
                onBack = onBack,
                backTestTag = "usage_details_back_button"
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Spacer(Modifier.height(2.dp))

                if (usage.isConfirmedPaid) {
                    Row(
                        modifier = Modifier
                            .background(c.secondaryContainer, CircleShape)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("usage_paid_badge")
                    ) {
                        Text(
                            text = usage.tierLabel,
                            style = RapchaType.Section,
                            color = c.onSecondaryContainer
                        )
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("usage_details_card")
                ) {
                    val stack = largeFont || maxWidth < 310.dp
                    if (stack) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            UsageGaugeCard(
                                icon = RapchaIcons.Modules,
                                label = "Modules",
                                used = usage.modulesUsed,
                                limit = usage.modulesLimit,
                                remaining = usage.modulesRemaining,
                                usedProgress = usage.modulesProgress,
                                rateLimited = usage.modulesRateLimited,
                                unlimited = usage.modulesUnlimited,
                                paidOverflow = usage.modulesPaidOverflow,
                                testTag = "usage_detail_bar_modules",
                                onClick = { explainUsage = UsageExplainKind.Modules },
                                modifier = Modifier.fillMaxWidth()
                            )
                            UsageGaugeCard(
                                icon = Icons.Rounded.SignalCellularAlt2Bar,
                                label = "Backup",
                                used = usage.offlineUsed,
                                limit = usage.offlineLimit,
                                remaining = usage.offlineRemaining,
                                usedProgress = usage.offlineProgress,
                                rateLimited = usage.offlineRateLimited,
                                unlimited = usage.offlineUnlimited,
                                paidOverflow = usage.offlinePaidOverflow,
                                testTag = "usage_detail_bar_offline",
                                onClick = { explainUsage = UsageExplainKind.Backup },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    } else {
                        EqualCards(columns = 2, gap = 12.dp) {
                            UsageGaugeCard(
                                icon = RapchaIcons.Modules,
                                label = "Modules",
                                used = usage.modulesUsed,
                                limit = usage.modulesLimit,
                                remaining = usage.modulesRemaining,
                                usedProgress = usage.modulesProgress,
                                rateLimited = usage.modulesRateLimited,
                                unlimited = usage.modulesUnlimited,
                                paidOverflow = usage.modulesPaidOverflow,
                                testTag = "usage_detail_bar_modules",
                                onClick = { explainUsage = UsageExplainKind.Modules }
                            )
                            UsageGaugeCard(
                                icon = Icons.Rounded.SignalCellularAlt2Bar,
                                label = "Backup",
                                used = usage.offlineUsed,
                                limit = usage.offlineLimit,
                                remaining = usage.offlineRemaining,
                                usedProgress = usage.offlineProgress,
                                rateLimited = usage.offlineRateLimited,
                                unlimited = usage.offlineUnlimited,
                                paidOverflow = usage.offlinePaidOverflow,
                                testTag = "usage_detail_bar_offline",
                                onClick = { explainUsage = UsageExplainKind.Backup }
                            )
                        }
                    }
                }

                // Reset schedule card
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.surface, RoundedCornerShape(24.dp))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CookieIcon(
                        icon = Icons.Rounded.Schedule,
                        container = c.surfaceContainerHigh,
                        content = c.primary
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Resets at $localResetTime",
                            style = RapchaType.Row.copy(fontFeatureSettings = "tnum"),
                            color = c.onSurface,
                            modifier = Modifier.testTag("usage_reset_time")
                        )
                        Text(
                            text = "in $countdown",
                            style = RapchaType.Small.copy(fontFeatureSettings = "tnum"),
                            color = c.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    explainUsage?.let { kind ->
        UsageExplainSheet(
            kind = kind,
            usage = usage,
            localResetTime = localResetTime,
            onDismiss = { explainUsage = null }
        )
    }
}

@Composable
private fun UsageGaugeCard(
    icon: ImageVector,
    label: String,
    used: Int,
    limit: Int,
    remaining: Int,
    usedProgress: Float,
    rateLimited: Boolean,
    unlimited: Boolean,
    paidOverflow: Boolean,
    testTag: String,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val c = MaterialTheme.colorScheme
    val isDark = c.background.luminance() < 0.5f
    val tap = rememberShortTap()
    val scale by animateFloatAsState(
        targetValue = if (onClick != null && tap.down) 0.96f else 1f,
        animationSpec = RapchaMotion.smooth(RapchaMotion.PRESS_MS.toInt()),
        label = "${testTag}_scale"
    )
    val ringColor = when {
        rateLimited || (!unlimited && !paidOverflow && usedProgress >= 0.95f) -> c.error
        !unlimited && !paidOverflow && usedProgress >= 0.70f ->
            if (isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
        else -> c.primary
    }
    val leftFraction = when {
        rateLimited -> 1f // Full red ring per S23
        unlimited || paidOverflow -> 1f
        else -> (1f - usedProgress).coerceIn(0f, 1f)
    }
    val centerValue = when {
        rateLimited -> "0"
        unlimited -> "\u221E"
        paidOverflow -> used.toString()
        else -> remaining.toString()
    }
    val centerSub = when {
        rateLimited -> "left"
        unlimited -> "Unlimited"
        paidOverflow -> "used today"
        else -> "left"
    }
    val bottomLine = when {
        rateLimited -> "Limit reached"
        unlimited -> "$used used"
        paidOverflow -> "Paid tier active"
        else -> "$used of $limit used"
    }
    val tapMod = if (onClick != null) {
        Modifier.shortTap(tap, after = 120L, onClick = onClick)
    } else {
        Modifier
    }

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(c.surface, RoundedCornerShape(28.dp))
            .then(tapMod)
            .padding(horizontal = 14.dp, vertical = 20.dp)
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        LeftRing(
            fraction = leftFraction,
            size = 122.dp,
            color = ringColor,
            track = c.surfaceContainerHigh
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = centerValue,
                    style = RapchaType.BigNumber.copy(
                        fontSize = 36.sp,
                        lineHeight = 40.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = if (rateLimited) c.error else c.onSurface,
                    maxLines = 1
                )
                Text(
                    text = centerSub,
                    style = RapchaType.Small,
                    color = c.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = c.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = label,
                    style = RapchaType.Row,
                    color = c.onSurface
                )
            }
            Text(
                text = bottomLine,
                style = RapchaType.Small.copy(fontFeatureSettings = "tnum"),
                color = if (rateLimited) c.error else c.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * Full-screen Settings page (S1–S11, S13, S28).
 * Order: Ready card, Controls (2x2 ControlTile + hold-to-explain),
 * Look (light/dark mock phones), Practice, Help (Diagnostics, Run setup again), Version.
 */
@Composable
fun AppSettingsScreen(
    hasOverlayPermission: Boolean,
    isAccessibilityConnected: Boolean,
    keepAwakeNeedsFix: Boolean,
    onBack: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onGrantOverlay: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onTurnOnAccessibility: () -> Unit,
    onOpenKeepAwake: () -> Unit,
    onOpenWelcomeTour: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onSyncProfileAndLimits: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenUsageDetails: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onOpenVoicePractice: () -> Unit = {},
    onOpenTelescopePractice: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenSimulateSetup: () -> Unit = {},
    isSmartMode: Boolean = true,
    onSmartModeToggle: (Boolean) -> Unit = {},
    isBubbleEnabled: Boolean = false,
    onBubbleToggle: (Boolean) -> Unit = {},
    isAlwaysOnScreen: Boolean = false,
    onAlwaysOnScreenToggle: (Boolean) -> Unit = {},
    isHideInLandscape: Boolean = true,
    onHideInLandscapeToggle: (Boolean) -> Unit = {},
    isHideWhenOffline: Boolean = true,
    onHideWhenOfflineToggle: (Boolean) -> Unit = {},
    isPixelGlowStartAboveKeyboard: Boolean = true,
    onPixelGlowStartAboveKeyboardToggle: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingPoster.warm(context)
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val c = MaterialTheme.colorScheme
    val isDarkTheme by ThemeRepository.isDarkTheme.collectAsState()
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val fadePx = with(density) { 44.dp.toPx() }
    val barTitleAlpha by animateFloatAsState(
        targetValue = (scrollState.value / fadePx).coerceIn(0f, 1f),
        animationSpec = RapchaMotion.smooth(200),
        label = "settings_bar_title_alpha"
    )

    var deviceStatus by remember { mutableStateOf(DeviceProtectionManager.collectStatus(context)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                deviceStatus = DeviceProtectionManager.collectStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val bubbleOk = hasOverlayPermission
    val typingOk = isAccessibilityConnected
    val alertsOk = !deviceStatus.notificationsRequired || deviceStatus.notificationsGranted
    val batteryOk = deviceStatus.ignoringBatteryOptimizations && !deviceStatus.backgroundRestricted
    val runningOk = deviceStatus.serviceRunningNow
    val rawNeedsCount = listOf(!bubbleOk, !typingOk, !alertsOk, !batteryOk, !runningOk).count { it }
    val needsCount = if (keepAwakeNeedsFix && rawNeedsCount == 0) 1 else rawNeedsCount

    var explainingFeature by rememberSaveable { mutableStateOf<Feature?>(null) }

    val pixelGlowTitle = stringResource(R.string.settings_pixel_glow_above_keyboard_title)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("app_settings_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = AdaptiveContentMaxWidth)
                .fillMaxSize()
        ) {
            // Top bar: back icon + small title that fades in as the big title scrolls away
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                BarIcon(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    onClick = onBack,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .testTag("app_settings_back_button")
                )
                Text(
                    text = "Settings",
                    style = RapchaType.BarTitle,
                    color = c.onBackground,
                    modifier = Modifier
                        .graphicsLayer { alpha = barTitleAlpha }
                        .semantics { heading() }
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Text(
                    text = "Settings",
                    style = RapchaType.PageTitle,
                    color = c.onBackground,
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .semantics { heading() }
                )

                // 1. Ready card (S1 / S13) — replaces old Access rows
                SettingsReadyCard(
                    needsCount = needsCount,
                    bubbleOk = bubbleOk,
                    typingOk = typingOk,
                    alertsOk = alertsOk,
                    batteryOk = batteryOk,
                    onClick = onOpenKeepAwake
                )

                // 2. Controls (2x3 ControlTile, tap to see how it works and to switch it)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsGroupHeading(title = "Controls")
                    EqualCards(columns = 2, gap = 8.dp) {
                        ControlTile(
                            title = "Smart mode",
                            icon = Icons.Rounded.AutoAwesome,
                            on = isSmartMode,
                            onToggle = onSmartModeToggle,
                            onExplain = { explainingFeature = Feature.SmartMode },
                            rowTag = "smart_mode_row",
                            switchTag = "smart_mode_switch"
                        )
                        ControlTile(
                            title = "Voice ring",
                            icon = Icons.Rounded.TripOrigin,
                            on = isBubbleEnabled,
                            onToggle = onBubbleToggle,
                            onExplain = { explainingFeature = Feature.VoiceRing },
                            rowTag = "floating_bubble_row",
                            switchTag = "floating_bubble_switch"
                        )
                        ControlTile(
                            title = "Always on",
                            icon = Icons.Rounded.PushPin,
                            on = isAlwaysOnScreen,
                            onToggle = onAlwaysOnScreenToggle,
                            onExplain = { explainingFeature = Feature.AlwaysOn },
                            rowTag = "always_on_screen_row",
                            switchTag = "always_on_screen_switch"
                        )
                        ControlTile(
                            title = "Hide in landscape",
                            icon = Icons.Rounded.StayCurrentLandscape,
                            on = isHideInLandscape,
                            onToggle = onHideInLandscapeToggle,
                            onExplain = { explainingFeature = Feature.HideInLandscape },
                            rowTag = "hide_in_landscape_row",
                            switchTag = "hide_in_landscape_switch"
                        )
                        ControlTile(
                            title = "Hide when internet is off",
                            icon = Icons.Rounded.WifiOff,
                            on = isHideWhenOffline,
                            onToggle = onHideWhenOfflineToggle,
                            onExplain = { explainingFeature = Feature.HideWhenOffline },
                            rowTag = "hide_when_offline_row",
                            switchTag = "hide_when_offline_switch"
                        )
                        ControlTile(
                            title = pixelGlowTitle,
                            icon = Icons.Rounded.Keyboard,
                            on = isPixelGlowStartAboveKeyboard,
                            onToggle = onPixelGlowStartAboveKeyboardToggle,
                            onExplain = { explainingFeature = Feature.PixelGlow },
                            rowTag = "pixel_glow_start_above_keyboard_row",
                            switchTag = "pixel_glow_start_above_keyboard_switch"
                        )
                    }
                }

                // 3. Look (two mock phones: Light / Dark)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsGroupHeading(title = "Look")
                    SettingsLookSection(
                        isDarkTheme = isDarkTheme,
                        onSelectDarkTheme = { dark -> ThemeRepository.setDarkTheme(context, dark) }
                    )
                }

                // 4. Practice (two Cookie12 cards)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsGroupHeading(title = "Practice")
                    EqualCards(columns = 2, gap = 10.dp) {
                        SettingsPracticeCard(
                            icon = Icons.Rounded.Mic,
                            label = "Voice practice",
                            onClick = onOpenVoicePractice,
                            testTag = "settings_voice_practice_row"
                        )
                        SettingsPracticeCard(
                            icon = Icons.Rounded.Search,
                            label = "Highlight practice",
                            onClick = onOpenTelescopePractice,
                            testTag = "settings_telescope_practice_row"
                        )
                    }
                }

                // 6. Help (Help improve + Diagnostics + Run setup again)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    SettingsGroupHeading(
                        title = "Help",
                        modifier = Modifier.padding(bottom = 7.dp)
                    )
                    com.princeniithompson.rapcha.kitchen.HelpImproveRow(index = 0, count = 3)
                    RapchaRow(
                        icon = Icons.Rounded.MonitorHeart,
                        title = "Diagnostics",
                        line = "Logs and voice clips",
                        index = 1,
                        count = 3,
                        onClick = onOpenDiagnostics,
                        trailing = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = c.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        modifier = Modifier.testTag("settings_diagnostics_row")
                    )
                    RapchaRow(
                        icon = Icons.Rounded.Refresh,
                        title = "Run setup again",
                        line = "Play the welcome steps again",
                        index = 2,
                        count = 3,
                        onClick = onOpenWelcomeTour,
                        trailing = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = c.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        modifier = Modifier.testTag("settings_welcome_tour_row")
                    )
                }

                Text(
                    text = "v ${BuildConfig.VERSION_NAME.lowercase(Locale.US)}",
                    style = RapchaType.Soft,
                    color = c.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .testTag("settings_app_version")
                )

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    explainingFeature?.let { feature ->
        val spec = controlExplainSpec(
            feature = feature,
            pixelGlowTitle = pixelGlowTitle,
            smartIcon = Icons.Rounded.AutoAwesome,
            ringIcon = Icons.Rounded.TripOrigin,
            pinIcon = Icons.Rounded.PushPin,
            landscapeIcon = Icons.Rounded.StayCurrentLandscape,
            offlineIcon = Icons.Rounded.WifiOff,
            keyboardIcon = Icons.Rounded.Keyboard
        )
        val isOn = when (feature) {
            Feature.SmartMode -> isSmartMode
            Feature.VoiceRing -> isBubbleEnabled
            Feature.AlwaysOn -> isAlwaysOnScreen
            Feature.HideInLandscape -> isHideInLandscape
            Feature.HideWhenOffline -> isHideWhenOffline
            Feature.PixelGlow -> isPixelGlowStartAboveKeyboard
        }
        val onToggle: (Boolean) -> Unit = when (feature) {
            Feature.SmartMode -> onSmartModeToggle
            Feature.VoiceRing -> onBubbleToggle
            Feature.AlwaysOn -> onAlwaysOnScreenToggle
            Feature.HideInLandscape -> onHideInLandscapeToggle
            Feature.HideWhenOffline -> onHideWhenOfflineToggle
            Feature.PixelGlow -> onPixelGlowStartAboveKeyboardToggle
        }
        ControlExplainSheet(
            spec = spec,
            isOn = isOn,
            onToggle = onToggle,
            onDismiss = { explainingFeature = null }
        )
    }
}

@Composable
private fun SettingsReadyCard(
    needsCount: Int,
    bubbleOk: Boolean,
    typingOk: Boolean,
    alertsOk: Boolean,
    batteryOk: Boolean,
    onClick: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val t = rapchaTones()
    val allGood = needsCount == 0
    val tap = rememberShortTap()
    val title = when {
        allGood -> "Rapcha is ready"
        needsCount == 1 -> "1 thing needs you"
        else -> "$needsCount things need you"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.surface, RoundedCornerShape(28.dp))
            .shortTap(tap, after = 120L, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("settings_keep_awake_row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(modifier = Modifier.size(68.dp), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(if (allGood) t.goodBox else t.warnBox, Cookie12),
                contentAlignment = Alignment.Center
            ) {
                LifesaverRing(size = 40.dp)
            }
            OkBadge(
                good = allGood,
                goodIcon = Icons.Rounded.Check,
                warnIcon = Icons.Rounded.PriorityHigh,
                size = 22.dp,
                edge = c.surface,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .testTag("settings_keep_awake_status_icon")
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = RapchaType.CardTitle.copy(fontWeight = FontWeight.Medium),
                color = c.onSurface
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniStatusCookie(icon = Icons.Rounded.Layers, ok = bubbleOk, desc = "Bubble")
                MiniStatusCookie(icon = Icons.Rounded.Keyboard, ok = typingOk, desc = "Typing")
                MiniStatusCookie(icon = Icons.Rounded.NotificationsNone, ok = alertsOk, desc = "Alerts")
                MiniStatusCookie(icon = Icons.Rounded.BatteryChargingFull, ok = batteryOk, desc = "Battery")
            }
        }

        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = "Open Keep Rapcha working",
            tint = c.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun MiniStatusCookie(icon: ImageVector, ok: Boolean, desc: String) {
    val t = rapchaTones()
    Box(
        modifier = Modifier
            .size(26.dp)
            .background(if (ok) t.goodBox else t.warnBox, SquareCookie)
            .semantics { contentDescription = if (ok) "$desc ready" else "$desc needs fix" },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (ok) t.good else t.warn,
            modifier = Modifier.size(14.dp)
        )
    }
}

@Composable
private fun SettingsGroupHeading(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = RapchaType.Section,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .padding(horizontal = 4.dp)
            .semantics { heading() }
    )
}

@Composable
private fun SettingsLookSection(
    isDarkTheme: Boolean,
    onSelectDarkTheme: (Boolean) -> Unit
) {
    EqualCards(
        columns = 2,
        gap = 10.dp,
        modifier = Modifier.testTag("color_mode_row")
    ) {
        LookPhoneOptionCard(
            isDarkPreview = false,
            label = "Light",
            icon = Icons.Rounded.LightMode,
            isSelected = !isDarkTheme,
            onClick = { onSelectDarkTheme(false) },
            testTag = "color_mode_light_tile"
        )
        LookPhoneOptionCard(
            isDarkPreview = true,
            label = "Dark",
            icon = Icons.Rounded.DarkMode,
            isSelected = isDarkTheme,
            onClick = { onSelectDarkTheme(true) },
            testTag = "color_mode_dark_tile"
        )
    }
}

@Composable
private fun LookPhoneOptionCard(
    isDarkPreview: Boolean,
    label: String,
    icon: ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    val shape = RoundedCornerShape(24.dp)
    val screenBg = if (isDarkPreview) Color(0xFF0E1621) else Color(0xFFEAF2FA)
    val barBg = if (isDarkPreview) Color(0xFF213142) else Color.White
    val accent = c.primary
    val borderMod = if (isSelected) {
        Modifier.border(3.dp, c.primary, shape)
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .background(c.surface, shape)
            .then(borderMod)
            .clickable {
                view.tick(Tick.Light)
                onClick()
            }
            .padding(14.dp)
            .semantics {
                contentDescription = if (isDarkPreview) "Dark mode" else "Light mode"
                role = Role.RadioButton
                selected = isSelected
            }
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Mock phone illustration
            Box(
                modifier = Modifier
                    .size(width = 62.dp, height = 88.dp)
                    .background(screenBg, RoundedCornerShape(14.dp))
                    .border(2.dp, if (isDarkPreview) Color(0xFF334457) else Color(0xFFC2D1E0), RoundedCornerShape(14.dp))
                    .padding(7.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        Modifier
                            .size(width = 20.dp, height = 4.dp)
                            .background(if (isDarkPreview) Color(0xFF3A4D62) else Color(0xFFB5C4D4), CircleShape)
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(14.dp)
                            .background(accent.copy(alpha = 0.85f), RoundedCornerShape(5.dp))
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(16.dp)
                            .background(barBg, RoundedCornerShape(5.dp))
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(16.dp)
                            .background(barBg, RoundedCornerShape(5.dp))
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(icon, contentDescription = null, tint = if (isSelected) c.primary else c.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Text(
                    text = label,
                    style = RapchaType.Row,
                    color = if (isSelected) c.primary else c.onSurface
                )
            }
        }

        if (isSelected) {
            CookieIcon(
                icon = Icons.Rounded.Check,
                size = 24.dp,
                iconSize = 14.dp,
                container = c.primary,
                content = c.onPrimary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .popIn()
                    .testTag("${testTag}_check")
            )
        } else {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(22.dp)
                    .border(2.dp, c.outline, CircleShape)
            )
        }
    }
}

@Composable
private fun SettingsPracticeCard(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val c = MaterialTheme.colorScheme
    val isDark = c.background.luminance() < 0.5f
    val tap = rememberShortTap()
    Column(
        modifier = modifier
            .background(c.surface, RoundedCornerShape(24.dp))
            .shortTap(tap, after = 120L, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 18.dp)
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        CookieIcon(
            icon = icon,
            size = 56.dp,
            iconSize = 26.dp,
            shape = Cookie12,
            container = if (isDark) c.primary else c.surfaceContainerHigh,
            content = if (isDark) c.onPrimary else c.primary,
            tilt = tap.down
        )
        Text(
            text = label,
            style = RapchaType.Row,
            color = c.onSurface,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
internal fun SubScreenTopBar(
    title: String,
    onBack: () -> Unit,
    backTestTag: String,
    trailing: (@Composable () -> Unit)? = null
) {
    val c = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        BarIcon(
            icon = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = "Back",
            onClick = onBack,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .testTag(backTestTag)
        )
        Text(
            text = title,
            style = RapchaType.BarTitle,
            color = c.onBackground,
            modifier = Modifier.semantics { heading() }
        )
        if (trailing != null) {
            Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                trailing()
            }
        }
    }
}
