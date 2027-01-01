package com.princeniithompson.rapcha.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.VolunteerActivism
import androidx.compose.material.icons.rounded.WarningAmber
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import com.princeniithompson.rapcha.ui.expressive.KeyIcons
import com.princeniithompson.rapcha.ui.expressive.KeyTry
import com.princeniithompson.rapcha.ui.expressive.LocalRapchaSnack
import com.princeniithompson.rapcha.ui.expressive.NavCookieItem
import com.princeniithompson.rapcha.ui.expressive.RapchaSnackHost
import com.princeniithompson.rapcha.ui.expressive.RapchaSnackState
import com.princeniithompson.rapcha.ui.expressive.SnackKind
import com.princeniithompson.rapcha.ui.expressive.pageIn
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.princeniithompson.rapcha.core.ClipboardKeyGuard
import com.princeniithompson.rapcha.data.ApiUsageRepository
import com.princeniithompson.rapcha.data.CustomVocabularyRepository
import com.princeniithompson.rapcha.data.DictationStats
import com.princeniithompson.rapcha.data.RecentDictations
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.service.VocabularySpeechHelper
import com.princeniithompson.rapcha.service.autokey.AutoKeyPhase
import com.princeniithompson.rapcha.service.floating.FloatingNotificationManager
import com.princeniithompson.rapcha.ui.protection.DeviceProtectionManager
import com.princeniithompson.rapcha.ui.protection.SystemAnimationStatus
import com.princeniithompson.rapcha.ui.screens.AccountScreen
import com.princeniithompson.rapcha.ui.screens.AppSettingsScreen
import com.princeniithompson.rapcha.ui.screens.DictionaryScreen
import com.princeniithompson.rapcha.ui.screens.HomeScreen
import com.princeniithompson.rapcha.ui.screens.KeepAwakeScreen
import com.princeniithompson.rapcha.ui.screens.ModulesScreen
import com.princeniithompson.rapcha.ui.screens.UsageDetailsScreen
import com.princeniithompson.rapcha.ui.screens.VocabularyReviewScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.AccessibilityDisclosureSheet
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingSandboxScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingTelescopePracticeScreen
import kotlinx.coroutines.launch

enum class MainScreenTab {
    HOME,
    DICTIONARY,
    MODULES
}

/**
 * v25 lean main screen: Home + Dictionary tabs, and a Settings drawer with only
 * the API key, Welcome Tour, Custom Vocabulary, Keep Awake, the Floating Voice Ring
 * switch and the two permission status rows. Every surface scrolls and wraps so
 * it works at large font sizes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceTypingScreen(
    viewModel: VoiceTypingViewModel,
    modifier: Modifier = Modifier,
    dictionaryDraft: String? = null,
    onDictionaryDraftConsumed: () -> Unit = {},
    openDestination: String? = null,
    onOpenDestinationConsumed: () -> Unit = {},
    vocabCandidateId: String? = null,
    onVocabCandidateIdConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val isBubbleEnabled by viewModel.isBubbleEnabled.collectAsState()
    val isAlwaysOnScreen by viewModel.isAlwaysOnScreen.collectAsState()
    val isHideInLandscape by viewModel.hideInLandscape.collectAsState()
    val isHideWhenOffline by viewModel.hideWhenOffline.collectAsState()
    val isPixelGlowStartAboveKeyboard by viewModel.pixelGlowStartAboveKeyboard.collectAsState()
    val isAccessibilityConnected by viewModel.isAccessibilityConnected.collectAsState()
    val hasOverlayPermissionFlow by viewModel.hasOverlayPermission.collectAsState()
    val customApiKey by viewModel.customApiKey.collectAsState()
    val provisionedApiKey by viewModel.provisionedApiKey.collectAsState()
    val isApiKeyVerified by viewModel.isApiKeyVerified.collectAsState()
    val isVerifyingApiKey by viewModel.isVerifyingApiKey.collectAsState()
    val apiKeyErrorReason by viewModel.apiKeyErrorReason.collectAsState()
    val autoKeyState by viewModel.autoKeyState.collectAsState()
    val vocabularyList by CustomVocabularyRepository.vocabulary.collectAsState()
    val isSmartMode by viewModel.isSmartMode.collectAsState()
    val activeChrome by FloatingBubbleManager.bubbleChrome.collectAsState()
    val statsTotals by DictationStats.totals.collectAsState()
    val recentItems by RecentDictations.items.collectAsState()
    LaunchedEffect(Unit) {
        CustomVocabularyRepository.init(context)
        ToneRepository.init(context)
        DictationStats.load(context)
        RecentDictations.load(context)
        ApiUsageRepository.init(context)
    }
    val activeApiKey = remember(customApiKey, provisionedApiKey) {
        customApiKey.ifBlank { provisionedApiKey }.trim()
    }
    val apiKeyConfigured = remember(activeApiKey) {
        !com.princeniithompson.rapcha.core.ApiConfig.isPlaceholder(activeApiKey)
    }

    val lifecycleOwner = LocalLifecycleOwner.current

    val snack = remember { RapchaSnackState() }
    var resumeTick by remember { mutableIntStateOf(0) }
    var pasteFeedback by remember { mutableStateOf("") }

    var showAccessibilityDisclosure by rememberSaveable { mutableStateOf(false) }
    var showKeepAwakeScreen by rememberSaveable { mutableStateOf(false) }
    var showAccountScreen by rememberSaveable { mutableStateOf(false) }
    var showSettingsScreen by rememberSaveable { mutableStateOf(false) }
    var showUsageDetailsScreen by rememberSaveable { mutableStateOf(false) }
    var showDiagnosticsScreen by rememberSaveable { mutableStateOf(false) }
    var showVocabReviewScreen by rememberSaveable { mutableStateOf(false) }
    var showVoicePracticeScreen by rememberSaveable { mutableStateOf(false) }
    var showTelescopePracticeScreen by rememberSaveable { mutableStateOf(false) }
    var activeVocabCandidateId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(autoKeyState.phase) {
        when (autoKeyState.phase) {
            AutoKeyPhase.SUCCESS -> {
                pasteFeedback = ""
                if (!showAccountScreen) snack.show("Key saved")
                viewModel.resetAutomaticBetaState()
            }
            AutoKeyPhase.STOPPED -> {
                snack.show("Stopped", KeyIcons.Stop, SnackKind.Info)
                viewModel.resetAutomaticBetaState()
            }
            else -> Unit
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick += 1
                viewModel.refreshPermissions()
                if (viewModel.onForegroundResumed()) {
                    pasteFeedback = ""
                    if (!showAccountScreen) snack.show("Key saved")
                }
                ApiUsageRepository.refreshIfDayRolledOver()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    var selectedTabName by rememberSaveable {
        mutableStateOf(
            if (!dictionaryDraft.isNullOrBlank()) MainScreenTab.DICTIONARY.name else MainScreenTab.HOME.name
        )
    }
    val selectedTab = MainScreenTab.entries.firstOrNull { it.name == selectedTabName } ?: MainScreenTab.HOME
    LaunchedEffect(dictionaryDraft) {
        if (!dictionaryDraft.isNullOrBlank()) {
            selectedTabName = MainScreenTab.DICTIONARY.name
        }
    }
    val deviceHealthStatus = remember(resumeTick, drawerState.isOpen, showSettingsScreen) {
        DeviceProtectionManager.collectStatus(context)
    }
    val systemAnimationsDisabled = remember(resumeTick, drawerState.isOpen, showSettingsScreen) {
        SystemAnimationStatus.isSystemAnimationsDisabled(context)
    }
    val drawerAlertCount = if (systemAnimationsDisabled) 1 else 0

    LaunchedEffect(autoKeyState.needsAccessibility) {
        if (autoKeyState.needsAccessibility) {
            showAccessibilityDisclosure = true
            snack.show("Turn on Typing first", Icons.Rounded.WarningAmber, SnackKind.Info)
            viewModel.resetAutomaticBetaState()
        }
    }

    LaunchedEffect(openDestination, vocabCandidateId) {
        when (openDestination) {
            FloatingNotificationManager.DEST_KEEP_AWAKE -> {
                showKeepAwakeScreen = true
                onOpenDestinationConsumed()
            }
            FloatingNotificationManager.DEST_ACCESSIBILITY_GUIDE -> {
                showAccessibilityDisclosure = true
                onOpenDestinationConsumed()
            }
            com.princeniithompson.rapcha.kitchen.KitchenLink.DEST_NEWS -> {
                showKeepAwakeScreen = false
                showAccountScreen = false
                showSettingsScreen = false
                showUsageDetailsScreen = false
                showDiagnosticsScreen = false
                showVocabReviewScreen = false
                showVoicePracticeScreen = false
                showTelescopePracticeScreen = false
                selectedTabName = MainScreenTab.HOME.name
                onOpenDestinationConsumed()
            }
            FloatingNotificationManager.DEST_VOCAB_REVIEW -> {
                activeVocabCandidateId = vocabCandidateId
                showVocabReviewScreen = true
                onOpenDestinationConsumed()
                onVocabCandidateIdConsumed()
            }
        }
    }

    LaunchedEffect(drawerState.isOpen, showUsageDetailsScreen) {
        if (drawerState.isOpen || showUsageDetailsScreen) {
            if (drawerState.isOpen) {
                viewModel.tryAutoInjectFromClipboard()
            }
            ApiUsageRepository.refreshIfDayRolledOver()
        }
    }

    androidx.activity.compose.BackHandler(enabled = selectedTab != MainScreenTab.HOME) {
        selectedTabName = MainScreenTab.HOME.name
    }
    androidx.activity.compose.BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }
    androidx.activity.compose.BackHandler(enabled = showSettingsScreen) {
        showSettingsScreen = false
    }
    androidx.activity.compose.BackHandler(enabled = showAccountScreen) {
        showAccountScreen = false
    }
    androidx.activity.compose.BackHandler(enabled = showUsageDetailsScreen) {
        showUsageDetailsScreen = false
    }
    androidx.activity.compose.BackHandler(enabled = showDiagnosticsScreen) {
        showDiagnosticsScreen = false
    }
    androidx.activity.compose.BackHandler(enabled = showKeepAwakeScreen) {
        showKeepAwakeScreen = false
    }
    androidx.activity.compose.BackHandler(enabled = showVocabReviewScreen) {
        VocabularySpeechHelper.stop()
        showVocabReviewScreen = false
    }
    androidx.activity.compose.BackHandler(enabled = showVoicePracticeScreen) {
        showVoicePracticeScreen = false
    }
    androidx.activity.compose.BackHandler(enabled = showTelescopePracticeScreen) {
        showTelescopePracticeScreen = false
    }

    val isOnboardingCompleted by viewModel.isOnboardingCompleted.collectAsState()
    var showOnboardingManual by rememberSaveable { mutableStateOf(false) }
    var showOnboardingSimulation by rememberSaveable { mutableStateOf(false) }

    androidx.activity.compose.BackHandler(enabled = showOnboardingSimulation) {
        showOnboardingSimulation = false
    }

    LaunchedEffect(isOnboardingCompleted, apiKeyConfigured, isApiKeyVerified, apiKeyErrorReason) {
        if (isOnboardingCompleted && apiKeyConfigured && !isApiKeyVerified && apiKeyErrorReason.isBlank()) {
            viewModel.verifyCurrentApiKeyIfNeeded()
        }
    }

    if (!isOnboardingCompleted || showOnboardingManual || showOnboardingSimulation) {
        com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingScreen(
            viewModel = viewModel,
            isSimulationMode = showOnboardingSimulation,
            onFinishOnboarding = {
                showOnboardingManual = false
                showOnboardingSimulation = false
            }
        )
        return
    }

    // The question of the Kitchen comes one time, after the setup or after an update.
    val kitchen by com.princeniithompson.rapcha.kitchen.KitchenLink.state.collectAsState()
    var askKitchenLater by rememberSaveable { mutableStateOf(false) }
    if (kitchen.ready && kitchen.choice == com.princeniithompson.rapcha.kitchen.KitchenChoice.NotAsked && !askKitchenLater) {
        com.princeniithompson.rapcha.kitchen.HelpImprovePage(
            onAnswer = { yes ->
                com.princeniithompson.rapcha.kitchen.KitchenLink.choose(context.applicationContext, yes)
                if (yes) snack.show("Thank you", Icons.Rounded.VolunteerActivism)
                else snack.show("Nothing is sent", Icons.Rounded.Lock, SnackKind.Info)
            },
            onLater = { askKitchenLater = true }
        )
        return
    }

    // Safety net: onboarding's voice test asks for the microphone; if it was skipped or the
    // permission was later removed, ask once each time the app opens (Android 11 and 13+).
    val micPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) micPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
    }

    val openOverlaySettings = {
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
        )
    }
    val hasOverlayPermission = hasOverlayPermissionFlow || viewModel.canDrawOverlays()

    val openManualBrowser: () -> Unit = {
        pasteFeedback = ""
        if (!viewModel.openAiStudioManual()) {
            snack.show("No browser found", Icons.Rounded.WarningAmber, SnackKind.Removed)
        }
    }
    val startAutomaticBeta: () -> Unit = {
        pasteFeedback = ""
        when {
            !isAccessibilityConnected -> {
                showAccessibilityDisclosure = true
                snack.show("Turn on Typing first", Icons.Rounded.WarningAmber, SnackKind.Info)
            }
            !viewModel.canDrawOverlays() -> {
                openOverlaySettings()
                snack.show("Allow drawing over other apps first", Icons.Rounded.WarningAmber, SnackKind.Info)
            }
            else -> {
                viewModel.startAutomaticBetaKeyFetch()
            }
        }
    }
    val pasteFromClipboard: () -> Unit = {
        when (viewModel.pasteApiKeyFromClipboard()) {
            VoiceTypingViewModel.ClipboardPasteResult.SAVED -> {
                pasteFeedback = ""
                snack.show("Key saved")
            }
            VoiceTypingViewModel.ClipboardPasteResult.NOT_A_KEY -> {
                pasteFeedback = "What you copied isn't a key. Copy the key again."
            }
            VoiceTypingViewModel.ClipboardPasteResult.EMPTY -> {
                pasteFeedback = "Nothing copied yet."
            }
        }
    }

    val isOnSubPage = showVoicePracticeScreen ||
        showTelescopePracticeScreen ||
        showVocabReviewScreen ||
        showKeepAwakeScreen ||
        showUsageDetailsScreen ||
        showDiagnosticsScreen ||
        showAccountScreen ||
        showSettingsScreen

    CompositionLocalProvider(LocalRapchaSnack provides snack) {
    Box(modifier = modifier.fillMaxSize()) {
        if (showVoicePracticeScreen) {
            OnboardingSandboxScreen(
                viewModel = viewModel,
                isApiKeyReady = apiKeyConfigured && apiKeyErrorReason.isBlank(),
                onComplete = { showVoicePracticeScreen = false },
                modifier = Modifier.fillMaxSize()
            )
        } else if (showTelescopePracticeScreen) {
            OnboardingTelescopePracticeScreen(
                isApiKeyReady = apiKeyConfigured && apiKeyErrorReason.isBlank(),
                onComplete = { showTelescopePracticeScreen = false },
                modifier = Modifier.fillMaxSize()
            )
        } else if (showVocabReviewScreen) {
            VocabularyReviewScreen(
                initialCandidateId = activeVocabCandidateId,
                onClose = {
                    VocabularySpeechHelper.stop()
                    showVocabReviewScreen = false
                    activeVocabCandidateId = null
                },
                modifier = Modifier.fillMaxSize().pageIn()
            )
        } else if (showKeepAwakeScreen) {
            KeepAwakeScreen(
                isOnboarding = false,
                onBack = { showKeepAwakeScreen = false },
                onOpenAccessibilityGuide = { showAccessibilityDisclosure = true },
                modifier = Modifier.fillMaxSize().pageIn()
            )
        } else if (showUsageDetailsScreen) {
            UsageDetailsScreen(
                onBack = { showUsageDetailsScreen = false },
                modifier = Modifier.fillMaxSize().pageIn()
            )
        } else if (showDiagnosticsScreen) {
            com.princeniithompson.rapcha.ui.screens.DiagnosticsScreen(
                onBack = { showDiagnosticsScreen = false },
                onOpenSimulateSetup = {
                    showDiagnosticsScreen = false
                    showOnboardingSimulation = true
                },
                modifier = Modifier.fillMaxSize().pageIn()
            )
        } else if (showAccountScreen) {
            AccountScreen(
                apiKey = activeApiKey,
                apiKeyConfigured = apiKeyConfigured,
                isProvisioning = autoKeyState.isActive,
                apiKeyErrorReason = apiKeyErrorReason,
                totals = statsTotals,
                onBack = { showAccountScreen = false },
                onSaveApiKey = { newKey ->
                    val trimmed = newKey.trim()
                    if (trimmed.isEmpty()) {
                        viewModel.setCustomApiKey("")
                        pasteFeedback = ""
                        snack.show("API key removed", KeyIcons.KeyOff, SnackKind.Removed)
                    } else {
                        val valid = ClipboardKeyGuard.extractGeminiKey(trimmed)
                        if (valid != null) {
                            pasteFeedback = ""
                            viewModel.setCustomApiKey(valid)
                        } else {
                            pasteFeedback = "This is not an API key. Copy it again."
                        }
                    }
                },
                onDisconnectAccount = {
                    viewModel.clearProvisionedCredentialsForAccountSwitch()
                    pasteFeedback = ""
                    snack.show("API key removed", KeyIcons.KeyOff, SnackKind.Removed)
                },
                autoKeyState = autoKeyState,
                isVerifyingKey = isVerifyingApiKey,
                isApiKeyVerified = isApiKeyVerified,
                pasteFeedbackMessage = pasteFeedback,
                onOpenManualBrowser = openManualBrowser,
                onStartAutomaticBeta = startAutomaticBeta,
                onStopAutomaticBeta = { viewModel.stopAutomaticBetaKeyFetch() },
                onPasteFromClipboard = pasteFromClipboard,
                onManualOpened = { viewModel.resetAutomaticBetaState() },
                onPasteKeyResult = {
                    when (viewModel.pasteApiKeyFromClipboard()) {
                        VoiceTypingViewModel.ClipboardPasteResult.SAVED -> KeyTry.Saved
                        VoiceTypingViewModel.ClipboardPasteResult.NOT_A_KEY -> KeyTry.NotAKey
                        VoiceTypingViewModel.ClipboardPasteResult.EMPTY -> KeyTry.Empty
                    }
                },
                onTypeKeyResult = { text ->
                    val key = ClipboardKeyGuard.extractGeminiKey(text)
                    if (key == null) {
                        KeyTry.NotAKey
                    } else {
                        viewModel.setCustomApiKey(key)
                        KeyTry.Saved
                    }
                },
                modifier = Modifier.fillMaxSize().pageIn()
            )
        } else if (showSettingsScreen) {
            AppSettingsScreen(
                hasOverlayPermission = hasOverlayPermission,
                isAccessibilityConnected = isAccessibilityConnected,
                keepAwakeNeedsFix = deviceHealthStatus.hasAnyRed,
                onBack = { showSettingsScreen = false },
                onGrantOverlay = openOverlaySettings,
                onTurnOnAccessibility = { showAccessibilityDisclosure = true },
                onOpenKeepAwake = { showKeepAwakeScreen = true },
                onOpenWelcomeTour = {
                    showSettingsScreen = false
                    showOnboardingManual = true
                },
                onOpenSimulateSetup = {
                    showSettingsScreen = false
                    showOnboardingSimulation = true
                },
                onOpenUsageDetails = { showUsageDetailsScreen = true },
                onOpenDiagnostics = { showDiagnosticsScreen = true },
                onOpenVoicePractice = { showVoicePracticeScreen = true },
                onOpenTelescopePractice = { showTelescopePracticeScreen = true },
                isSmartMode = isSmartMode,
                onSmartModeToggle = { viewModel.setSmartMode(it) },
                isBubbleEnabled = isBubbleEnabled,
                onBubbleToggle = { enabled ->
                    if (enabled && !viewModel.canDrawOverlays()) {
                        openOverlaySettings()
                        Toast.makeText(
                            context,
                            "Please grant 'Draw over other apps' permission",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    viewModel.setBubbleEnabled(enabled)
                },
                isAlwaysOnScreen = isAlwaysOnScreen,
                onAlwaysOnScreenToggle = { enabled ->
                    if (enabled && !isBubbleEnabled) {
                        if (!viewModel.canDrawOverlays()) {
                            openOverlaySettings()
                            Toast.makeText(
                                context,
                                "Please grant 'Draw over other apps' permission",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        viewModel.setBubbleEnabled(true)
                    }
                    viewModel.setAlwaysOnScreen(enabled)
                },
                isHideInLandscape = isHideInLandscape,
                onHideInLandscapeToggle = { viewModel.setHideInLandscape(it) },
                isHideWhenOffline = isHideWhenOffline,
                onHideWhenOfflineToggle = { viewModel.setHideWhenOffline(it) },
                isPixelGlowStartAboveKeyboard = isPixelGlowStartAboveKeyboard,
                onPixelGlowStartAboveKeyboardToggle = { enabled ->
                    viewModel.setPixelGlowStartAboveKeyboard(enabled)
                },
                modifier = Modifier.fillMaxSize().pageIn()
            )
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(
                        drawerContainerColor = MaterialTheme.colorScheme.background,
                        drawerContentColor = MaterialTheme.colorScheme.onBackground,
                        drawerShape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.88f)
                            .widthIn(max = 360.dp)
                    ) {
                        SettingsContent(
                            apiKey = activeApiKey,
                            apiKeyConfigured = apiKeyConfigured,
                            signedInEmail = "",
                            isProvisioning = autoKeyState.isActive,
                            vocabularyCount = vocabularyList.size,
                            dictionarySelected = selectedTab == MainScreenTab.DICTIONARY,
                            keepAwakeNeedsFix = deviceHealthStatus.hasAnyRed,
                            isBubbleEnabled = isBubbleEnabled,
                            hasOverlayPermission = hasOverlayPermission,
                            isAccessibilityConnected = isAccessibilityConnected,
                            onSaveApiKey = { newKey ->
                                viewModel.setCustomApiKey(newKey)
                                if (newKey.isBlank()) {
                                    snack.show("Key removed", Icons.Rounded.KeyOff, SnackKind.Removed)
                                } else {
                                    snack.show("Key saved")
                                }
                            },
                            onAutoGetWithGoogle = openManualBrowser,
                            onOpenWelcomeTour = {
                                scope.launch {
                                    drawerState.close()
                                    showOnboardingManual = true
                                }
                            },
                            onOpenDictionary = {
                                scope.launch {
                                    drawerState.close()
                                    selectedTabName = MainScreenTab.DICTIONARY.name
                                }
                            },
                            onOpenKeepAwake = {
                                scope.launch {
                                    drawerState.close()
                                    showKeepAwakeScreen = true
                                }
                            },
                            onBubbleToggle = { enabled ->
                                if (enabled && !viewModel.canDrawOverlays()) {
                                    openOverlaySettings()
                                    Toast.makeText(
                                        context,
                                        "Please grant 'Draw over other apps' permission",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                                viewModel.setBubbleEnabled(enabled)
                            },
                            isAlwaysOnScreen = isAlwaysOnScreen,
                            onAlwaysOnScreenToggle = { enabled ->
                                if (enabled && !isBubbleEnabled) {
                                    if (!viewModel.canDrawOverlays()) {
                                        openOverlaySettings()
                                        Toast.makeText(
                                            context,
                                            "Please grant 'Draw over other apps' permission",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                    viewModel.setBubbleEnabled(true)
                                }
                                viewModel.setAlwaysOnScreen(enabled)
                            },
                            onGrantOverlay = openOverlaySettings,
                            onTurnOnAccessibility = { showAccessibilityDisclosure = true },
                            isSmartMode = isSmartMode,
                            onSmartModeToggle = { viewModel.setSmartMode(it) },
                            apiKeyErrorReason = apiKeyErrorReason,
                            onCloseDrawer = { scope.launch { drawerState.close() } },
                            onOpenAccount = {
                                scope.launch {
                                    drawerState.close()
                                    showAccountScreen = true
                                }
                            },
                            onOpenSettings = {
                                scope.launch {
                                    drawerState.close()
                                    showSettingsScreen = true
                                }
                            },
                            onOpenUsageDetails = {
                                scope.launch {
                                    drawerState.close()
                                    showUsageDetailsScreen = true
                                }
                            },
                            systemAnimationsDisabled = systemAnimationsDisabled,
                            onOpenAnimationSettings = {
                                scope.launch {
                                    drawerState.close()
                                    SystemAnimationStatus.openReduceAnimationsSettings(context)
                                }
                            }
                        )
                    }
                },
                modifier = Modifier.fillMaxSize()
            ) {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    bottomBar = {
                        LeanBottomNav(
                            selectedTab = selectedTab,
                            onTabSelected = { selectedTabName = it.name }
                        )
                    },
                    modifier = Modifier.fillMaxSize()
                ) { innerPadding ->
                    val openMenu: () -> Unit = {
                        scope.launch {
                            if (drawerState.isClosed) drawerState.open() else drawerState.close()
                        }
                    }
                    when (selectedTab) {
                        MainScreenTab.HOME -> {
                            HomeScreen(
                                activeChrome = activeChrome,
                                onChooseChrome = { style ->
                                    FloatingBubbleManager.setBubbleChrome(context, style)
                                },
                                totals = statsTotals,
                                recentItems = recentItems,
                                keepAwakeNeedsFix = deviceHealthStatus.hasAnyRed,
                                onOpenMenu = openMenu,
                                onOpenKeepAwake = { showKeepAwakeScreen = true },
                                onDeleteItem = { RecentDictations.delete(it) },
                                apiKeyMissingOrInvalid = !apiKeyConfigured || apiKeyErrorReason.isNotBlank(),
                                isProvisioningKey = autoKeyState.isActive || isVerifyingApiKey,
                                onConnectApiKey = {
                                    showAccountScreen = true
                                },
                                onOpenVoiceReview = { candidateId ->
                                    activeVocabCandidateId = candidateId
                                    showVocabReviewScreen = true
                                },
                                drawerAlertCount = drawerAlertCount,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding)
                            )
                        }
                        MainScreenTab.DICTIONARY -> {
                            DictionaryScreen(
                                onOpenMenu = openMenu,
                                draftTerm = dictionaryDraft,
                                onDraftConsumed = onDictionaryDraftConsumed,
                                onOpenVoiceReview = { candidateId ->
                                    activeVocabCandidateId = candidateId
                                    showVocabReviewScreen = true
                                },
                                drawerAlertCount = drawerAlertCount,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding)
                            )
                        }
                        MainScreenTab.MODULES -> {
                            ModulesScreen(
                                onOpenMenu = openMenu,
                                drawerAlertCount = drawerAlertCount,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding)
                            )
                        }
                    }
                }
            }
        }

        RapchaSnackHost(
            state = snack,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = AdaptiveContentMaxWidth)
                .navigationBarsPadding()
                .padding(bottom = if (isOnSubPage) 24.dp else 96.dp)
        )
    }
    }

    if (showAccessibilityDisclosure) {
        AccessibilityDisclosureSheet(
            onAgree = {
                showAccessibilityDisclosure = false
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                Toast.makeText(
                    context,
                    "Find 'Rapcha Voice Typing Assistant' and turn it ON",
                    Toast.LENGTH_LONG
                ).show()
            },
            onDecline = { showAccessibilityDisclosure = false }
        )
    }
}

@Composable
private fun LeanBottomNav(
    selectedTab: MainScreenTab,
    onTabSelected: (MainScreenTab) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wispr_bottom_nav")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .widthIn(max = AdaptiveContentMaxWidth)
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 8.dp, start = 8.dp, end = 8.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                NavCookieItem(
                    selected = selectedTab == MainScreenTab.HOME,
                    icon = Icons.Rounded.Home,
                    label = "Home",
                    onClick = { onTabSelected(MainScreenTab.HOME) },
                    modifier = Modifier.testTag("nav_tab_home")
                )
                NavCookieItem(
                    selected = selectedTab == MainScreenTab.DICTIONARY,
                    icon = Icons.Rounded.MenuBook,
                    label = "Dictionary",
                    onClick = { onTabSelected(MainScreenTab.DICTIONARY) },
                    modifier = Modifier.testTag("nav_tab_dictionary")
                )
                NavCookieItem(
                    selected = selectedTab == MainScreenTab.MODULES,
                    icon = RapchaIcons.Modules,
                    label = "Modules",
                    onClick = { onTabSelected(MainScreenTab.MODULES) },
                    modifier = Modifier.testTag("nav_tab_modules")
                )
            }
        }
    }
}
