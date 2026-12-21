package com.princeniithompson.rapcha.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.TripOrigin
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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
import androidx.compose.ui.window.DialogProperties
import com.princeniithompson.rapcha.BuildConfig
import com.princeniithompson.rapcha.R
import com.princeniithompson.rapcha.core.ClipboardKeyGuard
import com.princeniithompson.rapcha.data.ApiUsageRepository
import com.princeniithompson.rapcha.data.DictationStats
import com.princeniithompson.rapcha.data.ThemeRepository
import com.princeniithompson.rapcha.service.autokey.AutoKeySessionUiState
import com.princeniithompson.rapcha.ui.DrawerSectionHeading
import com.princeniithompson.rapcha.ui.ExpressiveSwitch
import com.princeniithompson.rapcha.ui.TonalIconWell
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth
import com.princeniithompson.rapcha.ui.components.ApiKeyPickerPanel
import com.princeniithompson.rapcha.ui.components.DailyUsageCard
import com.princeniithompson.rapcha.ui.components.elevatedCardBorder
import com.princeniithompson.rapcha.ui.components.elevatedCardSurfaceColor
import java.util.Locale

/**
 * Full-screen API Key & Stats page opened when tapping the top Key Card in the Hamburger Drawer.
 * Zero Google profile, zero name, zero email — displays live key status, lifetime dictation stats,
 * Manual / Automatic (Beta) / Paste controls, and a non-dismissible Clear Key dialog.
 */
@Composable
fun AccountScreen(
    apiKey: String,
    apiKeyConfigured: Boolean,
    @Suppress("UNUSED_PARAMETER") signedInEmail: String = "",
    isProvisioning: Boolean = false,
    apiKeyErrorReason: String = "",
    totals: DictationStats.Totals,
    onBack: () -> Unit,
    onSaveApiKey: (String) -> Unit,
    onAutoGetWithGoogle: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onSyncProfileAndLimits: () -> Unit = {},
    onDisconnectAccount: () -> Unit,
    modifier: Modifier = Modifier,
    autoKeyState: AutoKeySessionUiState = AutoKeySessionUiState(),
    isVerifyingKey: Boolean = false,
    pasteFeedbackMessage: String = "",
    onOpenManualBrowser: () -> Unit = onAutoGetWithGoogle,
    onStartAutomaticBeta: () -> Unit = onAutoGetWithGoogle,
    onStopAutomaticBeta: () -> Unit = {},
    onPasteFromClipboard: () -> Unit = {}
) {
    val usage by ApiUsageRepository.usage.collectAsState()
    val formattedWords = remember(totals.words) { "%,d".format(totals.words) }
    val formattedWpm = remember(totals.wpm) { "%,d".format(totals.wpm) }
    val maskedPreview = remember(apiKey, apiKeyConfigured) {
        if (apiKeyConfigured) ClipboardKeyGuard.maskKeyPreview(apiKey) else ""
    }
    val hasError = apiKeyErrorReason.isNotBlank()
    val isKeyGood = apiKeyConfigured && !hasError
    val statusDotColor = when {
        hasError -> Color(0xFFDC2626)
        isKeyGood -> Color(0xFF16A34A)
        else -> Color(0xFFEA580C)
    }
    var showClearKeyDialog by rememberSaveable { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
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

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Spacer(modifier = Modifier.height(2.dp))

                // Hero Key & Stats Card (no email, no profile photo, big numbers)
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = elevatedCardSurfaceColor(),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = elevatedCardBorder(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("account_hero_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .testTag("account_key_badge")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .align(Alignment.Center)
                                    .clip(CircleShape)
                                    .background(
                                        if (hasError) {
                                            MaterialTheme.colorScheme.errorContainer
                                        } else {
                                            MaterialTheme.colorScheme.primaryContainer
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Key,
                                    contentDescription = null,
                                    tint = if (hasError) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(statusDotColor)
                                    .border(
                                        width = 2.dp,
                                        color = elevatedCardSurfaceColor(),
                                        shape = CircleShape
                                    )
                                    .semantics {
                                        contentDescription = when {
                                            hasError -> "Key error"
                                            isKeyGood -> "Key ready"
                                            else -> "Key needed"
                                        }
                                    }
                                    .testTag("account_key_status_dot"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isKeyGood) Icons.Rounded.Check else Icons.Rounded.PriorityHigh,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = maskedPreview.ifBlank { "Not set" },
                            fontSize = 18.sp,
                            lineHeight = 26.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("account_key_preview")
                        )

                        if (usage.isConfirmedPaid) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.testTag("account_paid_badge")
                            ) {
                                Text(
                                    text = usage.tierLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("account_stats_row"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AccountStatBlock(
                                value = formattedWords,
                                label = "Words",
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("account_stat_words")
                            )
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .height(32.dp)
                                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                            )
                            AccountStatBlock(
                                value = formattedWpm,
                                label = "WPM",
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("account_stat_wpm")
                            )
                        }
                    }
                }

                // Gemini API key setup controls (Manual, Automatic Beta, Paste, Enter key)
                Column {
                    DrawerSectionHeading(title = "Connection")
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = elevatedCardSurfaceColor(),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        border = elevatedCardBorder(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_api_key_card")
                    ) {
                        ApiKeyPickerPanel(
                            apiKey = apiKey,
                            apiKeyConfigured = apiKeyConfigured,
                            isVerifying = isVerifyingKey || isProvisioning,
                            apiKeyErrorReason = apiKeyErrorReason,
                            autoKeyState = autoKeyState,
                            onOpenManual = onOpenManualBrowser,
                            onStartAutomaticBeta = onStartAutomaticBeta,
                            onStopAutomaticBeta = onStopAutomaticBeta,
                            onPasteFromClipboard = onPasteFromClipboard,
                            onSaveApiKey = onSaveApiKey,
                            pasteFeedbackMessage = pasteFeedbackMessage,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }

                // Clear key row (keeps user inside app with orange status dot after confirm)
                if (apiKeyConfigured) {
                    Surface(
                        onClick = { showClearKeyDialog = true },
                        shape = RoundedCornerShape(20.dp),
                        color = elevatedCardSurfaceColor(),
                        contentColor = MaterialTheme.colorScheme.error,
                        border = elevatedCardBorder(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .testTag("account_sign_out_row")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 15.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = "Clear key",
                                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Start
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (showClearKeyDialog) {
        AlertDialog(
            onDismissRequest = { /* Non-dismissible; only Cancel or Clear closes. */ },
            properties = DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false
            ),
            shape = RoundedCornerShape(28.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            iconContentColor = MaterialTheme.colorScheme.error,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("account_sign_out_warning_icon")
                )
            },
            title = {
                Text(
                    text = "Clear key?",
                    fontSize = 22.sp,
                    lineHeight = 33.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Text(
                    text = "Your key will be removed.",
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { showClearKeyDialog = false },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("account_sign_out_cancel_button")
                    ) {
                        Text(
                            text = "Cancel",
                            fontSize = 16.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Button(
                        onClick = {
                            showClearKeyDialog = false
                            onDisconnectAccount()
                        },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("account_sign_out_confirm_button")
                    ) {
                        Text(
                            text = "Clear",
                            fontSize = 16.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            },
            modifier = Modifier.testTag("account_sign_out_dialog")
        )
    }
}

/**
 * Dedicated full-screen Daily Usage page opened when tapping the standalone usage lines
 * in the Hamburger Drawer (or the Daily usage row in Settings).
 * Single source of truth for used/remaining counts, local reset schedule, and manual sync.
 */
@Composable
fun UsageDetailsScreen(
    onBack: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onSyncProfileAndLimits: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val usage by ApiUsageRepository.usage.collectAsState()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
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
                title = "Daily usage",
                onBack = onBack,
                backTestTag = "usage_details_back_button"
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Spacer(modifier = Modifier.height(4.dp))

                DailyUsageCard(
                    snapshot = usage,
                    isSyncing = false,
                    onSyncClick = null
                )

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

/**
 * Dedicated full-screen Settings page opened from the pinned bottom row in the Hamburger Drawer.
 * Houses Controls, Access, and More (including optional Practice screens & Setup).
 */
@Composable
fun AppSettingsScreen(
    hasOverlayPermission: Boolean,
    isAccessibilityConnected: Boolean,
    keepAwakeNeedsFix: Boolean,
    onBack: () -> Unit,
    onGrantOverlay: () -> Unit,
    onTurnOnAccessibility: () -> Unit,
    onOpenKeepAwake: () -> Unit,
    onOpenWelcomeTour: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onSyncProfileAndLimits: () -> Unit = {},
    onOpenUsageDetails: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onOpenVoicePractice: () -> Unit = {},
    onOpenTelescopePractice: () -> Unit = {},
    onOpenSimulateSetup: () -> Unit = {},
    isSmartMode: Boolean = true,
    onSmartModeToggle: (Boolean) -> Unit = {},
    isBubbleEnabled: Boolean = false,
    onBubbleToggle: (Boolean) -> Unit = {},
    isAlwaysOnScreen: Boolean = false,
    onAlwaysOnScreenToggle: (Boolean) -> Unit = {},
    isPixelGlowStartAboveKeyboard: Boolean = true,
    onPixelGlowStartAboveKeyboardToggle: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isDarkTheme by ThemeRepository.isDarkTheme.collectAsState()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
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
        SubScreenTopBar(
            title = "Settings",
            onBack = onBack,
            backTestTag = "app_settings_back_button"
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Spacer(modifier = Modifier.height(2.dp))

            // Group 1: Controls
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsGroupHeading(title = "Controls")
                SettingsSwitchCardRow(
                    icon = Icons.Rounded.AutoAwesome,
                    label = "Smart mode",
                    checked = isSmartMode,
                    onCheckedChange = onSmartModeToggle,
                    rowTestTag = "smart_mode_row",
                    switchTestTag = "smart_mode_switch"
                )
                SettingsSwitchCardRow(
                    icon = Icons.Rounded.TripOrigin,
                    label = "Voice ring",
                    checked = isBubbleEnabled,
                    onCheckedChange = onBubbleToggle,
                    rowTestTag = "floating_bubble_row",
                    switchTestTag = "floating_bubble_switch"
                )
                SettingsSwitchCardRow(
                    icon = Icons.Rounded.PushPin,
                    label = "Always on",
                    checked = isAlwaysOnScreen,
                    onCheckedChange = onAlwaysOnScreenToggle,
                    rowTestTag = "always_on_screen_row",
                    switchTestTag = "always_on_screen_switch"
                )
                SettingsSwitchCardRow(
                    icon = Icons.Rounded.Keyboard,
                    label = stringResource(R.string.settings_pixel_glow_above_keyboard_title),
                    subtitle = stringResource(
                        if (isPixelGlowStartAboveKeyboard) {
                            R.string.settings_pixel_glow_above_keyboard_on_desc
                        } else {
                            R.string.settings_pixel_glow_above_keyboard_off_desc
                        }
                    ),
                    checked = isPixelGlowStartAboveKeyboard,
                    onCheckedChange = onPixelGlowStartAboveKeyboardToggle,
                    rowTestTag = "pixel_glow_start_above_keyboard_row",
                    switchTestTag = "pixel_glow_start_above_keyboard_switch"
                )
                ColorModeCardRow(
                    isDarkTheme = isDarkTheme,
                    onSelectDarkTheme = { dark -> ThemeRepository.setDarkTheme(context, dark) }
                )
            }

            // Group 2: Access
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsGroupHeading(title = "Access")
                SettingsAccessCardRow(
                    icon = Icons.Rounded.Layers,
                    label = "Draw over apps",
                    isGood = hasOverlayPermission,
                    showChevron = false,
                    onClick = if (hasOverlayPermission) null else onGrantOverlay,
                    rowTestTag = "settings_overlay_permission_row",
                    statusTestTag = "settings_overlay_status_icon"
                )
                SettingsAccessCardRow(
                    icon = Icons.Rounded.AccessibilityNew,
                    label = "Keyboard detector",
                    isGood = isAccessibilityConnected,
                    showChevron = false,
                    onClick = if (isAccessibilityConnected) null else onTurnOnAccessibility,
                    rowTestTag = "settings_accessibility_permission_row",
                    statusTestTag = "settings_accessibility_status_icon"
                )
                SettingsAccessCardRow(
                    icon = Icons.Rounded.Shield,
                    label = "Stay awake",
                    isGood = !keepAwakeNeedsFix,
                    showChevron = true,
                    onClick = onOpenKeepAwake,
                    rowTestTag = "settings_keep_awake_row",
                    statusTestTag = "settings_keep_awake_status_icon"
                )
            }

            // Group 3: More (optional Practice + Usage + Diagnostics + Setup)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsGroupHeading(title = "More")
                SettingsNavCardRow(
                    icon = Icons.Rounded.Mic,
                    iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    label = "Voice practice",
                    onClick = onOpenVoicePractice,
                    testTag = "settings_voice_practice_row"
                )
                SettingsNavCardRow(
                    icon = Icons.Rounded.Search,
                    iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    label = "Highlight practice",
                    onClick = onOpenTelescopePractice,
                    testTag = "settings_telescope_practice_row"
                )
                SettingsNavCardRow(
                    icon = Icons.Rounded.BarChart,
                    iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    label = "Usage",
                    onClick = onOpenUsageDetails,
                    testTag = "settings_usage_row"
                )
                SettingsNavCardRow(
                    icon = Icons.Rounded.MonitorHeart,
                    iconContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    iconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    label = "Diagnostics",
                    onClick = onOpenDiagnostics,
                    testTag = "settings_diagnostics_row"
                )
                SettingsNavCardRow(
                    icon = Icons.Rounded.Explore,
                    iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    iconContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    label = "Setup",
                    onClick = onOpenWelcomeTour,
                    testTag = "settings_welcome_tour_row"
                )
                SettingsNavCardRow(
                    icon = Icons.Rounded.PlayArrow,
                    iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    label = "Test setup",
                    onClick = onOpenSimulateSetup,
                    testTag = "settings_simulate_setup_row"
                )
            }

            // Version footer (normal lowercase, left-aligned, gray)
            Text(
                text = "v ${BuildConfig.VERSION_NAME.lowercase(Locale.US)}",
                fontSize = 16.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Start,
                modifier = Modifier
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("settings_app_version")
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
    }
}

@Composable
private fun SettingsGroupHeading(title: String) {
    Text(
        text = title,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        textAlign = TextAlign.Start,
        modifier = Modifier
            .padding(horizontal = 8.dp)
            .semantics { heading() }
    )
}

@Composable
private fun SettingsSwitchCardRow(
    icon: ImageVector,
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    rowTestTag: String,
    switchTestTag: String,
    subtitle: String? = null
) {
    val iconBg by animateColorAsState(
        targetValue = if (checked) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        animationSpec = spring(dampingRatio = 1f, stiffness = 1600f),
        label = "${rowTestTag}_icon_bg"
    )
    val iconFg by animateColorAsState(
        targetValue = if (checked) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = spring(dampingRatio = 1f, stiffness = 1600f),
        label = "${rowTestTag}_icon_fg"
    )

    Surface(
        onClick = { onCheckedChange(!checked) },
        shape = RoundedCornerShape(20.dp),
        color = elevatedCardSurfaceColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = elevatedCardBorder(),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag(rowTestTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            TonalIconWell(
                icon = icon,
                containerColor = iconBg,
                contentColor = iconFg
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = label,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Start
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Start
                    )
                }
            }
            ExpressiveSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                testTag = switchTestTag
            )
        }
    }
}

@Composable
private fun ColorModeCardRow(
    isDarkTheme: Boolean,
    onSelectDarkTheme: (Boolean) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = elevatedCardSurfaceColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = elevatedCardBorder(),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag("color_mode_row")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            TonalIconWell(
                icon = Icons.Rounded.DarkMode,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                text = "Color mode",
                fontSize = 16.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Start,
                modifier = Modifier.weight(1f)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PhoneThemePreviewTile(
                    isDarkPreview = false,
                    isSelected = !isDarkTheme,
                    onClick = { onSelectDarkTheme(false) },
                    testTag = "color_mode_light_tile"
                )
                PhoneThemePreviewTile(
                    isDarkPreview = true,
                    isSelected = isDarkTheme,
                    onClick = { onSelectDarkTheme(true) },
                    testTag = "color_mode_dark_tile"
                )
            }
        }
    }
}

@Composable
private fun PhoneThemePreviewTile(
    isDarkPreview: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val tileShape = RoundedCornerShape(12.dp)
    val screenBg = if (isDarkPreview) Color(0xFF0F1923) else Color(0xFFEAF1F8)
    val cardBarColor = if (isDarkPreview) Color(0xFF243547) else Color.White
    val notchColor = if (isDarkPreview) Color(0xFF3E5369) else Color(0xFFB8C7D9)
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val borderWidth = if (isSelected) 3.dp else 1.dp

    Box(
        modifier = Modifier
            .size(width = 48.dp, height = 54.dp)
            .clip(tileShape)
            .background(screenBg)
            .border(width = borderWidth, color = borderColor, shape = tileShape)
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = if (isDarkPreview) "Dark mode" else "Light mode"
                role = Role.RadioButton
                selected = isSelected
            }
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Mini phone status pill
            Box(
                modifier = Modifier
                    .width(14.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(notchColor)
            )
            // Mini hero card preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(cardBarColor)
            )
            // Mini secondary row preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(cardBarColor)
            )
        }

        if (isSelected) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .testTag("${testTag}_check"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(11.dp)
                )
            }
        }
    }
}

@Composable
private fun SettingsAccessCardRow(
    icon: ImageVector,
    label: String,
    isGood: Boolean,
    showChevron: Boolean,
    onClick: (() -> Unit)?,
    rowTestTag: String,
    statusTestTag: String
) {
    val cardShape = RoundedCornerShape(20.dp)
    val surfaceModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 64.dp)
        .testTag(rowTestTag)

    val content: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            TonalIconWell(
                icon = icon,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                text = label,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Start,
                modifier = Modifier.weight(1f)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AccessStatusBadge(
                    isGood = isGood,
                    testTag = statusTestTag
                )
                if (showChevron) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }

    if (onClick != null) {
        Surface(
            onClick = onClick,
            shape = cardShape,
            color = elevatedCardSurfaceColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = elevatedCardBorder(),
            modifier = surfaceModifier,
            content = content
        )
    } else {
        Surface(
            shape = cardShape,
            color = elevatedCardSurfaceColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = elevatedCardBorder(),
            modifier = surfaceModifier,
            content = content
        )
    }
}

@Composable
private fun AccessStatusBadge(
    isGood: Boolean,
    testTag: String
) {
    val badgeColor = if (isGood) Color(0xFF16A34A) else Color(0xFFEA580C)
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(badgeColor)
            .semantics {
                contentDescription = if (isGood) "Active" else "Needs action"
            }
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isGood) Icons.Rounded.Check else Icons.Rounded.PriorityHigh,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun SettingsNavCardRow(
    icon: ImageVector,
    iconContainerColor: Color,
    iconContentColor: Color,
    label: String,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = elevatedCardSurfaceColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = elevatedCardBorder(),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            TonalIconWell(
                icon = icon,
                containerColor = iconContainerColor,
                contentColor = iconContentColor
            )
            Text(
                text = label,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Start,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SubScreenTopBar(
    title: String,
    onBack: () -> Unit,
    backTestTag: String
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .testTag(backTestTag)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                tint = MaterialTheme.colorScheme.onBackground
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.semantics { heading() }
        )
    }
}

@Composable
private fun AccountStatBlock(
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false
        )
    }
}
