package com.princeniithompson.rapcha.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TripOrigin
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth
import com.princeniithompson.rapcha.ui.expressive.BarIcon
import com.princeniithompson.rapcha.ui.expressive.Cookie12
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.FixPill
import com.princeniithompson.rapcha.ui.expressive.LifesaverRing
import com.princeniithompson.rapcha.ui.expressive.LongCookie
import com.princeniithompson.rapcha.ui.expressive.LongPhase
import com.princeniithompson.rapcha.ui.expressive.MorphLoader
import com.princeniithompson.rapcha.ui.expressive.OkBadge
import com.princeniithompson.rapcha.ui.expressive.PillStyle
import com.princeniithompson.rapcha.ui.expressive.RapchaPill
import com.princeniithompson.rapcha.ui.expressive.RapchaRow
import com.princeniithompson.rapcha.ui.expressive.RapchaSheet
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SquareCookie
import com.princeniithompson.rapcha.ui.expressive.rapchaTones
import com.princeniithompson.rapcha.ui.expressive.rememberLongAction
import com.princeniithompson.rapcha.ui.expressive.rememberShortTap
import com.princeniithompson.rapcha.ui.expressive.shortTap
import com.princeniithompson.rapcha.ui.protection.AccessibilityHealthState
import com.princeniithompson.rapcha.ui.protection.DeviceHealthStatus
import com.princeniithompson.rapcha.ui.protection.DeviceProtectionManager
import com.princeniithompson.rapcha.ui.theme.EditorialSerifFontFamily
import com.princeniithompson.rapcha.ui.theme.OnboardingBorderStroke
import com.princeniithompson.rapcha.ui.theme.OnboardingCreamBackground
import com.princeniithompson.rapcha.ui.theme.OnboardingInkBlack
import com.princeniithompson.rapcha.ui.theme.OnboardingMutedText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val OnboardingStatusGreen = Color(0xFF16A34A)
private val OnboardingStatusRed = Color(0xFFDC2626)

@Composable
fun KeepAwakeScreen(
    isOnboarding: Boolean = false,
    onContinue: () -> Unit = {},
    onBack: () -> Unit = {},
    onOpenAccessibilityGuide: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    if (!isOnboarding) {
        BackHandler(onBack = onBack)
    }

    var status by remember { mutableStateOf(DeviceProtectionManager.collectStatus(context)) }
    var notifPromptAttempts by rememberSaveable { mutableIntStateOf(0) }
    var isRefreshing by remember { mutableStateOf(false) }
    var isRestarting by remember { mutableStateOf(false) }
    var showEventsSheet by rememberSaveable { mutableStateOf(false) }

    // Remember previous healthy flags to play long green check when an item gets fixed
    var prevOverlayOk by remember { mutableStateOf(status.overlayGranted) }
    var prevTypingOk by remember { mutableStateOf(status.accessibilityState == AccessibilityHealthState.CONNECTED) }
    var prevAlertsOk by remember { mutableStateOf(!status.notificationsRequired || status.notificationsGranted) }
    var prevBatteryOk by remember { mutableStateOf(status.ignoringBatteryOptimizations && !status.backgroundRestricted) }
    var prevNeedsCount by remember {
        mutableIntStateOf(
            countIssues(status)
        )
    }

    val heroCheck = rememberLongAction()
    val overlayCheck = rememberLongAction()
    val typingCheck = rememberLongAction()
    val alertsCheck = rememberLongAction()
    val batteryCheck = rememberLongAction()
    val restartCheck = rememberLongAction()

    val refreshStatus = remember(context) {
        {
            FloatingBubbleManager.checkPermissions(context)
            status = DeviceProtectionManager.collectStatus(context)
        }
    }

    LaunchedEffect(status) {
        val overlayOk = status.overlayGranted
        val typingOk = status.accessibilityState == AccessibilityHealthState.CONNECTED
        val alertsOk = !status.notificationsRequired || status.notificationsGranted
        val batteryOk = status.ignoringBatteryOptimizations && !status.backgroundRestricted
        val needs = countIssues(status)

        if (!isOnboarding) {
            if (!prevOverlayOk && overlayOk) overlayCheck.play(true) { overlayCheck.reset() }
            if (!prevTypingOk && typingOk) typingCheck.play(true) { typingCheck.reset() }
            if (!prevAlertsOk && alertsOk) alertsCheck.play(true) { alertsCheck.reset() }
            if (!prevBatteryOk && batteryOk) batteryCheck.play(true) { batteryCheck.reset() }
            if (prevNeedsCount > 0 && needs == 0) heroCheck.play(true) { heroCheck.reset() }
        }

        prevOverlayOk = overlayOk
        prevTypingOk = typingOk
        prevAlertsOk = alertsOk
        prevBatteryOk = batteryOk
        prevNeedsCount = needs
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted && notifPromptAttempts >= 2) {
            DeviceProtectionManager.openNotificationSettings(context)
        }
        refreshStatus()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val onFixNotifications: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (notifPromptAttempts >= 2) {
                DeviceProtectionManager.openNotificationSettings(context)
            } else {
                notifPromptAttempts += 1
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            DeviceProtectionManager.openNotificationSettings(context)
        }
    }

    val onFixAccessibility: () -> Unit = {
        when (status.accessibilityState) {
            AccessibilityHealthState.CONNECTED -> {
                DeviceProtectionManager.openAccessibilitySettings(context)
            }
            AccessibilityHealthState.ENABLED_PAUSED -> {
                if (FloatingBubbleManager.canDrawOverlays(context)) {
                    FloatingBubbleManager.startBubbleService(
                        context = context,
                        source = "keep_awake_a11y_repair",
                        bypassThrottle = true
                    )
                }
                DeviceProtectionManager.openAccessibilitySettings(context)
            }
            AccessibilityHealthState.OFF -> {
                if (isOnboarding) {
                    DeviceProtectionManager.openAccessibilitySettings(context)
                } else {
                    onOpenAccessibilityGuide()
                }
            }
        }
    }

    // Keep onboarding version unchanged per §5.8
    if (isOnboarding) {
        KeepAwakeOnboardingContent(
            status = status,
            onContinue = onContinue,
            onFixOverlay = { DeviceProtectionManager.openOverlayPermissionSettings(context) },
            onFixAccessibility = onFixAccessibility,
            onFixNotifications = onFixNotifications,
            onFixBattery = { DeviceProtectionManager.openBatteryOptimizationPrompt(context) },
            onFixBackground = { DeviceProtectionManager.openAppDetailsSettings(context) },
            onFixOem = { DeviceProtectionManager.openOemBatterySettings(context, status.oemGuide) },
            onRestartBubble = {
                if (!FloatingBubbleManager.canDrawOverlays(context)) {
                    DeviceProtectionManager.openOverlayPermissionSettings(context)
                } else {
                    FloatingBubbleManager.setBubbleEnabled(context, true)
                    FloatingBubbleManager.startBubbleService(
                        context = context,
                        source = "keep_awake_manual",
                        bypassThrottle = true
                    )
                    refreshStatus()
                }
            },
            modifier = modifier
        )
        return
    }

    val c = MaterialTheme.colorScheme
    val t = rapchaTones()
    val overlayOk = status.overlayGranted
    val typingOk = status.accessibilityState == AccessibilityHealthState.CONNECTED
    val alertsOk = !status.notificationsRequired || status.notificationsGranted
    val batteryOk = status.ignoringBatteryOptimizations && !status.backgroundRestricted
    val needsCount = countIssues(status)
    val allGood = needsCount == 0

    // Identify the first wrong row for the 2.dp warn highlight
    val firstWrongKey = when {
        !overlayOk -> "overlay"
        !typingOk -> "typing"
        !alertsOk -> "alerts"
        !batteryOk -> "battery"
        else -> null
    }

    val onRefreshWithLoader: () -> Unit = {
        if (!isRefreshing) {
            scope.launch {
                isRefreshing = true
                delay(320L)
                refreshStatus()
                isRefreshing = false
            }
        }
    }

    val onRestartWithFeedback: () -> Unit = {
        if (!FloatingBubbleManager.canDrawOverlays(context)) {
            DeviceProtectionManager.openOverlayPermissionSettings(context)
        } else if (!isRestarting) {
            scope.launch {
                isRestarting = true
                FloatingBubbleManager.setBubbleEnabled(context, true)
                FloatingBubbleManager.startBubbleService(
                    context = context,
                    source = "keep_awake_manual",
                    bypassThrottle = true
                )
                delay(550L)
                refreshStatus()
                isRestarting = false
                restartCheck.play(true) { restartCheck.reset() }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("screen_keep_awake"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = AdaptiveContentMaxWidth)
                .fillMaxSize()
        ) {
            SubScreenTopBar(
                title = "Keep Rapcha working",
                onBack = onBack,
                backTestTag = "keep_awake_back_button",
                trailing = {
                    BarIcon(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "Refresh status",
                        onClick = onRefreshWithLoader,
                        modifier = Modifier.testTag("keep_awake_top_refresh_button")
                    )
                }
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // Hero cookie + status title (S12 / S14)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .testTag("keep_awake_summary_banner"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(modifier = Modifier.size(96.dp), contentAlignment = Alignment.Center) {
                        LongCookie(
                            action = heroCheck,
                            icon = Icons.Rounded.Check,
                            size = 88.dp,
                            iconSize = 36.dp,
                            shape = Cookie12,
                            container = if (allGood) t.goodBox else t.warnBox,
                            content = if (allGood) t.good else t.warn,
                            glyph = {
                                if (isRefreshing) {
                                    MorphLoader(size = 40.dp, color = c.primary)
                                } else {
                                    LifesaverRing(size = 55.dp)
                                }
                            }
                        )
                        if (!isRefreshing) {
                            OkBadge(
                                good = allGood,
                                goodIcon = Icons.Rounded.Check,
                                warnIcon = Icons.Rounded.PriorityHigh,
                                size = 24.dp,
                                edge = c.background,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(2.dp)
                            )
                        }
                    }

                    Text(
                        text = when {
                            allGood -> "All good"
                            needsCount == 1 -> "1 thing needs you"
                            else -> "$needsCount things need you"
                        },
                        style = RapchaType.SheetTitle.copy(fontWeight = FontWeight.Medium),
                        color = c.onBackground,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = if (allGood) "Your bubble can stay on" else "Tap Fix to sort it out",
                        style = RapchaType.Soft,
                        color = c.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                // Connected checks list (5 rows: Bubble, Typing, Alerts, Battery [combined], Phone battery page)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    RapchaRow(
                        icon = Icons.Rounded.Layers,
                        title = "Bubble",
                        line = if (overlayOk) "Shows over your apps" else "Off \u00B7 tap Fix",
                        lineColor = if (overlayOk) c.onSurfaceVariant else t.warn,
                        cookie = if (overlayOk) c.surfaceContainerHigh else t.warnBox,
                        cookieInk = if (overlayOk) c.primary else t.warn,
                        outline = if (firstWrongKey == "overlay") t.warn else null,
                        index = 0,
                        count = 5,
                        onClick = { DeviceProtectionManager.openOverlayPermissionSettings(context) },
                        trailing = {
                            if (overlayOk) {
                                LongCookie(
                                    action = overlayCheck,
                                    icon = Icons.Rounded.Check,
                                    size = 34.dp,
                                    iconSize = 18.dp,
                                    shape = SquareCookie,
                                    container = t.goodBox,
                                    content = t.good
                                )
                            } else {
                                FixPill(
                                    text = "Fix",
                                    icon = Icons.Rounded.Build,
                                    onClick = { DeviceProtectionManager.openOverlayPermissionSettings(context) }
                                )
                            }
                        },
                        modifier = Modifier.testTag("keep_awake_row_overlay")
                    )

                    val typingLine = when (status.accessibilityState) {
                        AccessibilityHealthState.CONNECTED -> "Reads the box you type in"
                        AccessibilityHealthState.ENABLED_PAUSED -> "Paused \u00B7 tap Fix"
                        AccessibilityHealthState.OFF -> "Off \u00B7 tap Fix"
                    }
                    RapchaRow(
                        icon = Icons.Rounded.Keyboard,
                        title = "Typing",
                        line = typingLine,
                        lineColor = if (typingOk) c.onSurfaceVariant else t.warn,
                        cookie = if (typingOk) c.surfaceContainerHigh else t.warnBox,
                        cookieInk = if (typingOk) c.primary else t.warn,
                        outline = if (firstWrongKey == "typing") t.warn else null,
                        index = 1,
                        count = 5,
                        onClick = onFixAccessibility,
                        trailing = {
                            if (typingOk) {
                                LongCookie(
                                    action = typingCheck,
                                    icon = Icons.Rounded.Check,
                                    size = 34.dp,
                                    iconSize = 18.dp,
                                    shape = SquareCookie,
                                    container = t.goodBox,
                                    content = t.good
                                )
                            } else {
                                FixPill(
                                    text = "Fix",
                                    icon = Icons.Rounded.Build,
                                    onClick = onFixAccessibility
                                )
                            }
                        },
                        modifier = Modifier.testTag("keep_awake_row_accessibility")
                    )

                    RapchaRow(
                        icon = Icons.Rounded.NotificationsNone,
                        title = "Alerts",
                        line = if (alertsOk) "Tells you if the bubble stops" else "Off \u00B7 tap Fix",
                        lineColor = if (alertsOk) c.onSurfaceVariant else t.warn,
                        cookie = if (alertsOk) c.surfaceContainerHigh else t.warnBox,
                        cookieInk = if (alertsOk) c.primary else t.warn,
                        outline = if (firstWrongKey == "alerts") t.warn else null,
                        index = 2,
                        count = 5,
                        onClick = onFixNotifications,
                        trailing = {
                            if (alertsOk) {
                                LongCookie(
                                    action = alertsCheck,
                                    icon = Icons.Rounded.Check,
                                    size = 34.dp,
                                    iconSize = 18.dp,
                                    shape = SquareCookie,
                                    container = t.goodBox,
                                    content = t.good
                                )
                            } else {
                                FixPill(
                                    text = "Fix",
                                    icon = Icons.Rounded.Build,
                                    onClick = onFixNotifications
                                )
                            }
                        },
                        modifier = Modifier.testTag("keep_awake_row_notifications")
                    )

                    val onFixCombinedBattery: () -> Unit = {
                        if (!status.ignoringBatteryOptimizations) {
                            DeviceProtectionManager.openBatteryOptimizationPrompt(context)
                        } else {
                            DeviceProtectionManager.openAppDetailsSettings(context)
                        }
                    }
                    RapchaRow(
                        icon = Icons.Rounded.BatteryChargingFull,
                        title = "Battery",
                        line = if (batteryOk) "No limits, so Rapcha stays awake" else "Limited \u00B7 tap Fix",
                        lineColor = if (batteryOk) c.onSurfaceVariant else t.warn,
                        cookie = if (batteryOk) c.surfaceContainerHigh else t.warnBox,
                        cookieInk = if (batteryOk) c.primary else t.warn,
                        outline = if (firstWrongKey == "battery") t.warn else null,
                        index = 3,
                        count = 5,
                        onClick = onFixCombinedBattery,
                        trailing = {
                            if (batteryOk) {
                                LongCookie(
                                    action = batteryCheck,
                                    icon = Icons.Rounded.Check,
                                    size = 34.dp,
                                    iconSize = 18.dp,
                                    shape = SquareCookie,
                                    container = t.goodBox,
                                    content = t.good
                                )
                            } else {
                                FixPill(
                                    text = "Fix",
                                    icon = Icons.Rounded.Build,
                                    onClick = onFixCombinedBattery
                                )
                            }
                        },
                        modifier = Modifier.testTag("keep_awake_row_battery")
                    )

                    RapchaRow(
                        icon = Icons.Rounded.PhoneAndroid,
                        title = "Phone battery page",
                        line = status.oemGuide.actionTitle,
                        index = 4,
                        count = 5,
                        onClick = { DeviceProtectionManager.openOemBatterySettings(context, status.oemGuide) },
                        trailing = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = c.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        modifier = Modifier.testTag("keep_awake_row_oem")
                    )
                }

                // Bubble status card (S12 / S14)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Bubble",
                        style = RapchaType.Section,
                        color = c.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(c.surface, RoundedCornerShape(24.dp))
                            .padding(14.dp)
                            .testTag("keep_awake_service_health_card"),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            LongCookie(
                                action = restartCheck,
                                icon = Icons.Rounded.TripOrigin,
                                size = 42.dp,
                                iconSize = 20.dp,
                                shape = SquareCookie,
                                container = if (status.serviceRunningNow) t.goodBox else t.warnBox,
                                content = if (status.serviceRunningNow) t.good else t.warn
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (status.serviceRunningNow) "Running" else "Stopped",
                                    style = RapchaType.Row.copy(fontWeight = FontWeight.SemiBold),
                                    color = c.onSurface
                                )
                                val plainReason = plainRestartReason(status.lastRestartReason)
                                if (plainReason != null) {
                                    Text(
                                        text = plainReason,
                                        style = RapchaType.Small,
                                        color = c.onSurfaceVariant
                                    )
                                }
                            }
                            RapchaPill(
                                text = "Restart",
                                icon = Icons.Rounded.Refresh,
                                style = if (status.serviceRunningNow) PillStyle.Soft else PillStyle.Main,
                                busyText = if (isRestarting) "Starting\u2026" else null,
                                onClick = onRestartWithFeedback,
                                modifier = Modifier.testTag("keep_awake_restart_bubble_button")
                            )
                        }
                    }

                    // Last line -> tap opens recent events sheet
                    val eventsTap = rememberShortTap()
                    val eventSummary = if (status.recentEvents.isEmpty()) {
                        "No restarts so far"
                    } else {
                        "${status.recentEvents.size} restart${if (status.recentEvents.size == 1) "" else "s"} logged"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .shortTap(eventsTap, after = 100L) { showEventsSheet = true }
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            tint = c.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = eventSummary,
                            style = RapchaType.Small,
                            color = c.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showEventsSheet) {
        val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
        RapchaSheet(onDismiss = { showEventsSheet = false }) { _ ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Recent bubble events",
                    style = RapchaType.SheetTitle,
                    color = c.onSurface
                )
                if (status.recentEvents.isEmpty()) {
                    Text(
                        text = "No restarts so far.",
                        style = RapchaType.Soft,
                        color = c.onSurfaceVariant
                    )
                } else {
                    status.recentEvents.forEachIndexed { idx, entry ->
                        val ts = remember(entry.timestamp) { timeFmt.format(Date(entry.timestamp)) }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(c.surfaceContainerLow, RoundedCornerShape(16.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "$ts \u00B7 ${entry.type.name}",
                                style = RapchaType.Small.copy(fontWeight = FontWeight.SemiBold),
                                color = c.primary
                            )
                            Text(
                                text = entry.message,
                                style = RapchaType.Small.copy(fontFamily = FontFamily.Monospace),
                                color = c.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun countIssues(status: DeviceHealthStatus): Int {
    val overlayOk = status.overlayGranted
    val typingOk = status.accessibilityState == AccessibilityHealthState.CONNECTED
    val alertsOk = !status.notificationsRequired || status.notificationsGranted
    val batteryOk = status.ignoringBatteryOptimizations && !status.backgroundRestricted
    val runningOk = status.serviceRunningNow
    return listOf(!overlayOk, !typingOk, !alertsOk, !batteryOk, !runningOk).count { it }
}

@Composable
private fun KeepAwakeOnboardingContent(
    status: DeviceHealthStatus,
    onContinue: () -> Unit,
    onFixOverlay: () -> Unit,
    onFixAccessibility: () -> Unit,
    onFixNotifications: () -> Unit,
    onFixBattery: () -> Unit,
    onFixBackground: () -> Unit,
    onFixOem: () -> Unit,
    onRestartBubble: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(OnboardingCreamBackground)
            .testTag("screen_keep_awake_onboarding"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = AdaptiveContentMaxWidth)
                .fillMaxSize()
        ) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Keep Rapcha Awake",
                            fontFamily = EditorialSerifFontFamily,
                            fontSize = 30.sp,
                            lineHeight = 36.sp,
                            color = OnboardingInkBlack,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Budget and Samsung phones put apps to sleep to save battery. Check these items so your floating bubble never vanishes.",
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            color = OnboardingMutedText,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }

                item {
                    OnboardingProtectionStatusCard(
                        status = status,
                        onFixOverlay = onFixOverlay,
                        onFixAccessibility = onFixAccessibility,
                        onFixNotifications = onFixNotifications,
                        onFixBattery = onFixBattery,
                        onFixBackground = onFixBackground,
                        onFixOem = onFixOem
                    )
                }

                item {
                    OnboardingServiceHealthCard(
                        status = status,
                        onRestartBubble = onRestartBubble
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onContinue,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.5.dp, OnboardingBorderStroke),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .testTag("btn_keep_awake_continue")
                ) {
                    Text(
                        text = "Continue",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun OnboardingProtectionStatusCard(
    status: DeviceHealthStatus,
    onFixOverlay: () -> Unit,
    onFixAccessibility: () -> Unit,
    onFixNotifications: () -> Unit,
    onFixBattery: () -> Unit,
    onFixBackground: () -> Unit,
    onFixOem: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE5DFD5))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            OnboardingCheckRow(
                title = "Display over other apps",
                subtitle = if (status.overlayGranted) "Allowed — bubble can float over other apps" else "Required — tap to allow Rapcha over other apps",
                isHealthy = status.overlayGranted,
                actionLabel = if (status.overlayGranted) "Settings" else "Fix",
                testTag = "keep_awake_row_overlay",
                onClick = onFixOverlay
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            val a11yHealthy = status.accessibilityState == AccessibilityHealthState.CONNECTED
            val a11ySubtitle = when (status.accessibilityState) {
                AccessibilityHealthState.CONNECTED -> "Connected — watching active text fields"
                AccessibilityHealthState.ENABLED_PAUSED -> "Enabled but paused by system — tap to repair"
                AccessibilityHealthState.OFF -> "Off — tap to enable Rapcha Voice Typing Assistant"
            }
            OnboardingCheckRow(
                title = "Accessibility service",
                subtitle = a11ySubtitle,
                isHealthy = a11yHealthy,
                actionLabel = if (a11yHealthy) "Settings" else "Fix",
                testTag = "keep_awake_row_accessibility",
                onClick = onFixAccessibility
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            val notifHealthy = !status.notificationsRequired || status.notificationsGranted
            val notifSubtitle = when {
                !status.notificationsRequired -> "Allowed on this Android version"
                status.notificationsGranted -> "Allowed — bubble & recovery alerts active"
                else -> "Off — tap to allow notification alerts"
            }
            OnboardingCheckRow(
                title = "Notifications",
                subtitle = notifSubtitle,
                isHealthy = notifHealthy,
                actionLabel = if (notifHealthy) "Settings" else "Allow",
                testTag = "keep_awake_row_notifications",
                onClick = onFixNotifications
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            OnboardingCheckRow(
                title = "Battery optimization",
                subtitle = if (status.ignoringBatteryOptimizations) "Unrestricted — exempted from Doze limits" else "Optimized — tap to set Rapcha to Unrestricted",
                isHealthy = status.ignoringBatteryOptimizations,
                actionLabel = if (status.ignoringBatteryOptimizations) "Settings" else "Fix",
                testTag = "keep_awake_row_battery",
                onClick = onFixBattery
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            OnboardingCheckRow(
                title = "Background restriction",
                subtitle = if (!status.backgroundRestricted) "Not restricted — allowed to stay alive" else "Restricted — tap App Info > Battery > Unrestricted",
                isHealthy = !status.backgroundRestricted,
                actionLabel = if (!status.backgroundRestricted) "App info" else "Fix",
                testTag = "keep_awake_row_background",
                onClick = onFixBackground
            )
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .clickable(onClick = onFixOem)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("keep_awake_row_oem"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.BatteryChargingFull,
                        contentDescription = status.oemGuide.actionTitle,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(status.oemGuide.actionTitle, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = OnboardingInkBlack)
                    Spacer(Modifier.height(2.dp))
                    Text(status.oemGuide.instruction, style = MaterialTheme.typography.bodySmall, color = OnboardingMutedText)
                }
                FilledTonalButton(
                    onClick = onFixOem,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text("Open", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun OnboardingCheckRow(
    title: String,
    subtitle: String,
    isHealthy: Boolean,
    actionLabel: String,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = if (isHealthy) Icons.Filled.CheckCircle else Icons.Filled.Cancel,
            contentDescription = if (isHealthy) "$title ready" else "$title needs fixing",
            tint = if (isHealthy) OnboardingStatusGreen else OnboardingStatusRed,
            modifier = Modifier.size(24.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = OnboardingInkBlack)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = if (isHealthy) OnboardingMutedText else OnboardingStatusRed)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (isHealthy) OnboardingMutedText else MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                contentDescription = null,
                tint = OnboardingMutedText,
                modifier = Modifier.size(12.dp)
            )
        }
    }
}

@Composable
private fun OnboardingServiceHealthCard(
    status: DeviceHealthStatus,
    onRestartBubble: () -> Unit
) {
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("keep_awake_service_health_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(1.dp, Color(0xFFE5DFD5))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (status.serviceRunningNow) Icons.Filled.CheckCircle else Icons.Filled.Cancel,
                        contentDescription = "Bubble service status",
                        tint = if (status.serviceRunningNow) OnboardingStatusGreen else OnboardingStatusRed,
                        modifier = Modifier.size(22.dp)
                    )
                    Text("Bubble Service Health", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = OnboardingInkBlack)
                }
                Text(
                    text = if (status.serviceRunningNow) "Running now: Yes" else "Running now: No",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (status.serviceRunningNow) OnboardingStatusGreen else OnboardingStatusRed
                )
            }
            Text("Last restart reason: ${status.lastRestartReason}", style = MaterialTheme.typography.bodySmall, color = OnboardingMutedText)
            if (!status.serviceRunningNow) {
                Button(
                    onClick = onRestartBubble,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("keep_awake_restart_bubble_button")
                ) {
                    Text("Restart bubble now")
                }
            }
            HorizontalDivider()
            Text("Recent Bubble Health Events", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = OnboardingInkBlack)
            if (status.recentEvents.isEmpty()) {
                Text("No bubble recovery events recorded yet.", style = MaterialTheme.typography.bodySmall, color = OnboardingMutedText)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    status.recentEvents.forEach { entry ->
                        val formattedTime = remember(entry.timestamp) { timeFormatter.format(Date(entry.timestamp)) }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xFFF6F4EF),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                Text("$formattedTime · ${entry.type.name}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = OnboardingInkBlack)
                                Text(entry.message, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = OnboardingMutedText)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun plainRestartReason(raw: String): String? = when {
    raw.isBlank() || raw == "Normal start" -> null
    raw.contains("keep_awake_manual") -> "You restarted it"
    raw.contains("user_enable") -> "You turned it on"
    raw.contains("System START_STICKY restart") -> "Android restarted it"
    else -> "Started by itself"
}
