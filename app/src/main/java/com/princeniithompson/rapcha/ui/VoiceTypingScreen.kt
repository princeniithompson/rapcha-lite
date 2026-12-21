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
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Home
import com.princeniithompson.rapcha.ui.components.RapchaIcons
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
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

    var resumeTick by remember { mutableIntStateOf(0) }
    var pasteFeedback by remember { mutableStateOf("") }

    LaunchedEffect(autoKeyState.phase) {
        if (autoKeyState.phase == AutoKeyPhase.SUCCESS) {
            pasteFeedback = ""
            Toast.makeText(context, "API key saved", Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick += 1
                viewModel.refreshPermissions()
                if (viewModel.onForegroundResumed()) {
                    pasteFeedback = ""
                    Toast.makeText(context, "API key saved", Toast.LENGTH_SHORT).show()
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
            Toast.makeText(context, "Turn on Typing first", Toast.LENGTH_SHORT).show()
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
            Toast.makeText(context, "No browser found", Toast.LENGTH_SHORT).show()
        }
    }
    val startAutomaticBeta: () -> Unit = {
        pasteFeedback = ""
        if (!isAccessibilityConnected) {
            showAccessibilityDisclosure = true
            Toast.makeText(context, "Turn on Typing first", Toast.LENGTH_SHORT).show()
        } else {
            viewModel.startAutomaticBetaKeyFetch()
        }
    }
    val pasteFromClipboard: () -> Unit = {
        when (viewModel.pasteApiKeyFromClipboard()) {
            VoiceTypingViewModel.ClipboardPasteResult.SAVED -> {
                pasteFeedback = ""
                Toast.makeText(context, "API key saved", Toast.LENGTH_SHORT).show()
            }
            VoiceTypingViewModel.ClipboardPasteResult.NOT_A_KEY -> {
                pasteFeedback = "Not a key"
            }
            VoiceTypingViewModel.ClipboardPasteResult.EMPTY -> {
                pasteFeedback = "Clipboard empty"
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (showVoicePracticeScreen) {
            OnboardingSandboxScreen(
                viewModel = viewModel,
                isApiKeyReady = apiKeyConfigured && apiKeyErrorReason.isBlank(),
                onComplete = { showVoicePracticeScreen = false },
                modifier = modifier.fillMaxSize()
            )
        } else if (showTelescopePracticeScreen) {
            OnboardingTelescopePracticeScreen(
                isApiKeyReady = apiKeyConfigured && apiKeyErrorReason.isBlank(),
                onComplete = { showTelescopePracticeScreen = false },
                modifier = modifier.fillMaxSize()
            )
        } else if (showVocabReviewScreen) {
            VocabularyReviewScreen(
                initialCandidateId = activeVocabCandidateId,
                onClose = {
                    VocabularySpeechHelper.stop()
                    showVocabReviewScreen = false
                    activeVocabCandidateId = null
                },
                modifier = modifier.fillMaxSize()
            )
        } else if (showKeepAwakeScreen) {
            KeepAwakeScreen(
                isOnboarding = false,
                onBack = { showKeepAwakeScreen = false },
                onOpenAccessibilityGuide = { showAccessibilityDisclosure = true }
            )
        } else if (showUsageDetailsScreen) {
            UsageDetailsScreen(
                onBack = { showUsageDetailsScreen = false },
                modifier = modifier.fillMaxSize()
            )
        } else if (showDiagnosticsScreen) {
            com.princeniithompson.rapcha.ui.screens.DiagnosticsScreen(
                onBack = { showDiagnosticsScreen = false },
                modifier = modifier.fillMaxSize()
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
                        Toast.makeText(context, "API key cleared", Toast.LENGTH_SHORT).show()
                    } else {
                        val valid = ClipboardKeyGuard.extractGeminiKey(trimmed)
                        if (valid != null) {
                            pasteFeedback = ""
                            viewModel.setCustomApiKey(valid)
                            Toast.makeText(context, "API key saved", Toast.LENGTH_SHORT).show()
                        } else {
                            pasteFeedback = "Not a key"
                        }
                    }
                },
                onDisconnectAccount = {
                    // Stay inside app with orange status dot — never kick user back to Setup.
                    viewModel.clearProvisionedCredentialsForAccountSwitch()
                    pasteFeedback = ""
                    Toast.makeText(context, "API key cleared", Toast.LENGTH_SHORT).show()
                },
                autoKeyState = autoKeyState,
                isVerifyingKey = isVerifyingApiKey,
                pasteFeedbackMessage = pasteFeedback,
                onOpenManualBrowser = openManualBrowser,
                onStartAutomaticBeta = startAutomaticBeta,
                onStopAutomaticBeta = { viewModel.stopAutomaticBetaKeyFetch() },
                onPasteFromClipboard = pasteFromClipboard,
                modifier = modifier.fillMaxSize()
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
                isPixelGlowStartAboveKeyboard = isPixelGlowStartAboveKeyboard,
                onPixelGlowStartAboveKeyboardToggle = { enabled ->
                    viewModel.setPixelGlowStartAboveKeyboard(enabled)
                },
                modifier = modifier.fillMaxSize()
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
                                Toast.makeText(
                                    context,
                                    if (newKey.isBlank()) "API key cleared" else "API key saved",
                                    Toast.LENGTH_SHORT
                                ).show()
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
                modifier = modifier.fillMaxSize()
            ) {
                Scaffold(
                    bottomBar = {
                        LeanBottomNav(
                            selectedTab = selectedTab,
                            onTabSelected = { selectedTabName = it.name }
                        )
                    },
                    modifier = modifier.fillMaxSize()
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
                    .padding(vertical = 8.dp, horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomNavItem(
                    icon = Icons.Filled.Home,
                    label = "Home",
                    isSelected = selectedTab == MainScreenTab.HOME,
                    onClick = { onTabSelected(MainScreenTab.HOME) },
                    testTag = "nav_tab_home",
                    modifier = Modifier.weight(1f)
                )
                BottomNavItem(
                    icon = Icons.Filled.Description,
                    label = "Dictionary",
                    isSelected = selectedTab == MainScreenTab.DICTIONARY,
                    onClick = { onTabSelected(MainScreenTab.DICTIONARY) },
                    testTag = "nav_tab_dictionary",
                    modifier = Modifier.weight(1f)
                )
                BottomNavItem(
                    icon = RapchaIcons.Modules,
                    label = "Modules",
                    isSelected = selectedTab == MainScreenTab.MODULES,
                    onClick = { onTabSelected(MainScreenTab.MODULES) },
                    testTag = "nav_tab_modules",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun BottomNavItem(
    icon: ImageVector,
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag(testTag)
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(
                    if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                    else Color.Transparent
                )
                .padding(horizontal = 16.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = if (isSelected) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
