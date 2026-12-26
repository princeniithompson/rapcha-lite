package com.princeniithompson.rapcha.ui.screens.onboarding

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.princeniithompson.rapcha.core.ApiConfig
import com.princeniithompson.rapcha.core.ClipboardKeyGuard
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.service.autokey.AutoKeyFeatureFlags
import com.princeniithompson.rapcha.service.autokey.AutoKeyPhase
import com.princeniithompson.rapcha.service.autokey.AutoKeySessionUiState
import com.princeniithompson.rapcha.ui.VoiceTypingViewModel
import com.princeniithompson.rapcha.ui.expressive.AutomaticSheet
import com.princeniithompson.rapcha.ui.expressive.KeyTry
import com.princeniithompson.rapcha.ui.expressive.ManualSheet
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class ChecklistStatus {
    DONE,
    NEEDS_ACTION,
    ERROR
}

private const val STEP_APPS_PERMISSIONS = 2
private const val STEP_API_KEY = 3

/**
 * Focused 4-step onboarding flow:
 * 0–2. Approved self-contained `rapcha_onboarding.html` WebView (Pouch, Hello, Apps + permissions)
 * 3. Existing Connect key screen (`ApiKeyStepStage`) -> enters main app immediately once connected
 */
@Composable
fun SetupChecklistScreen(
    viewModel: VoiceTypingViewModel,
    onFinishSetup: () -> Unit,
    modifier: Modifier = Modifier,
    isSimulationMode: Boolean = false
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    val hasOverlayFlow by viewModel.hasOverlayPermission.collectAsState()
    val realIsAccessibilityConnected by viewModel.isAccessibilityConnected.collectAsState()
    val customApiKey by viewModel.customApiKey.collectAsState()
    val provisionedApiKey by viewModel.provisionedApiKey.collectAsState()
    val realIsVerifyingApiKey by viewModel.isVerifyingApiKey.collectAsState()
    val realApiKeyErrorReason by viewModel.apiKeyErrorReason.collectAsState()
    val realAutoKeyState by viewModel.autoKeyState.collectAsState()

    // Isolated simulation state for Settings -> Test setup
    var simBubbleGranted by rememberSaveable { mutableStateOf(false) }
    var simTypingGranted by rememberSaveable { mutableStateOf(false) }
    var simApiKey by rememberSaveable { mutableStateOf("") }
    var simAutoKeyPhaseName by rememberSaveable { mutableStateOf(AutoKeyPhase.IDLE.name) }
    var simAutoKeyStatusLabel by rememberSaveable { mutableStateOf("") }
    var awaitingSimOverlayReturn by rememberSaveable { mutableStateOf(false) }
    var showSimManualBrowser by rememberSaveable { mutableStateOf(false) }
    var simJob by remember { mutableStateOf<Job?>(null) }

    val simAutoKeyPhase = AutoKeyPhase.entries.firstOrNull { it.name == simAutoKeyPhaseName }
        ?: AutoKeyPhase.IDLE
    val simAutoKeyState = AutoKeySessionUiState(
        phase = simAutoKeyPhase,
        pillLabel = simAutoKeyStatusLabel,
        isActive = simAutoKeyPhase != AutoKeyPhase.IDLE &&
            simAutoKeyPhase != AutoKeyPhase.SUCCESS &&
            simAutoKeyPhase != AutoKeyPhase.STOPPED &&
            simAutoKeyPhase != AutoKeyPhase.FALLBACK_MANUAL
    )

    val activeApiKey = if (isSimulationMode) {
        simApiKey
    } else {
        remember(customApiKey, provisionedApiKey) {
            customApiKey.ifBlank { provisionedApiKey }.trim()
        }
    }
    val hasOverlayPermission = if (isSimulationMode) {
        simBubbleGranted
    } else {
        hasOverlayFlow || viewModel.canDrawOverlays()
    }
    val isAccessibilityConnected = if (isSimulationMode) simTypingGranted else realIsAccessibilityConnected
    val isVerifyingApiKey = if (isSimulationMode) false else realIsVerifyingApiKey
    val apiKeyErrorReason = if (isSimulationMode) "" else realApiKeyErrorReason
    val autoKeyState = if (isSimulationMode) simAutoKeyState else realAutoKeyState

    val hasApiKey = activeApiKey.isNotEmpty() && !ApiConfig.isPlaceholder(activeApiKey)
    val apiKeyHealthy = hasApiKey && apiKeyErrorReason.isBlank()

    var savedWebStep by rememberSaveable { mutableIntStateOf(ONBOARDING_WEB_STEP_MIN) }
    var showingApiKeyStep by rememberSaveable { mutableStateOf(false) }
    var pasteFeedback by remember { mutableStateOf("") }
    var showAutomaticSheet by rememberSaveable { mutableStateOf(false) }
    var showManualSheet by rememberSaveable { mutableStateOf(false) }
    var manualProblem by rememberSaveable { mutableStateOf<String?>(null) }

    val cancelSimulationJobs: () -> Unit = {
        simJob?.cancel()
        simJob = null
        simAutoKeyPhaseName = AutoKeyPhase.IDLE.name
        simAutoKeyStatusLabel = ""
        awaitingSimOverlayReturn = false
        showSimManualBrowser = false
    }

    val completeAndEnterHome: () -> Unit = {
        if (isSimulationMode) {
            cancelSimulationJobs()
            onFinishSetup()
        } else {
            if (hasOverlayPermission) {
                viewModel.setBubbleEnabled(true)
            }
            viewModel.completeOnboarding()
            onFinishSetup()
        }
    }

    // Enter the main app immediately once API key connects on Step 3 (no extra tutorials)
    LaunchedEffect(showingApiKeyStep, apiKeyHealthy) {
        if (showingApiKeyStep && apiKeyHealthy) {
            pasteFeedback = ""
            completeAndEnterHome()
        }
    }

    LaunchedEffect(autoKeyState.needsAccessibility) {
        if (!isSimulationMode && autoKeyState.needsAccessibility) {
            viewModel.resetAutomaticBetaState()
            if (!viewModel.openAiStudioManual()) {
                Toast.makeText(context, "No browser found", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(showingApiKeyStep, autoKeyState.phase) {
        if (!isSimulationMode && showingApiKeyStep && autoKeyState.phase == AutoKeyPhase.FALLBACK_MANUAL) {
            manualProblem = when (autoKeyState.errorMessage) {
                "Key rejected", "Invalid key" -> "This API key does not work. Get a new one."
                "No browser found" -> "No browser found on this phone."
                else -> null
            }
            showAutomaticSheet = false
            showManualSheet = true
            viewModel.resetAutomaticBetaState()
        }
    }

    DisposableEffect(context, isSimulationMode) {
        if (!isSimulationMode) {
            FloatingBubbleManager.isOnboardingActive = true
            FloatingBubbleManager.stopBubbleService(context)
        }
        onDispose {
            simJob?.cancel()
            if (!isSimulationMode) {
                FloatingBubbleManager.isOnboardingActive = false
            }
        }
    }

    DisposableEffect(lifecycleOwner, isSimulationMode) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (isSimulationMode) {
                    if (awaitingSimOverlayReturn) {
                        awaitingSimOverlayReturn = false
                        viewModel.refreshPermissions()
                        simBubbleGranted = viewModel.hasOverlayPermission.value || viewModel.canDrawOverlays()
                    }
                } else {
                    viewModel.refreshPermissions()
                    if (viewModel.onForegroundResumed()) {
                        pasteFeedback = ""
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    BackHandler(enabled = showingApiKeyStep) {
        savedWebStep = STEP_APPS_PERMISSIONS
        showingApiKeyStep = false
    }

    val completedSteps = remember(hasOverlayPermission, isAccessibilityConnected, apiKeyHealthy) {
        buildSet {
            add(0)
            add(1)
            if (hasOverlayPermission && isAccessibilityConnected) add(STEP_APPS_PERMISSIONS)
            if (apiKeyHealthy) add(STEP_API_KEY)
        }
    }

    val apiKeyStatus = when {
        apiKeyErrorReason.isNotBlank() -> ChecklistStatus.ERROR
        apiKeyHealthy -> ChecklistStatus.DONE
        else -> ChecklistStatus.NEEDS_ACTION
    }

    val openOverlaySettings: () -> Unit = {
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
        )
    }

    val triggerBubblePermission: () -> Unit = {
        if (!hasOverlayPermission) {
            if (isSimulationMode) {
                awaitingSimOverlayReturn = true
            }
            openOverlaySettings()
        }
    }

    val triggerTypingPermission: () -> Unit = {
        if (!isAccessibilityConnected) {
            if (isSimulationMode) {
                simTypingGranted = true
            } else {
                // HTML page already displayed its disclosure sheet and the user tapped Agree.
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                Toast.makeText(
                    context,
                    "Turn on Rapcha Voice Typing Assistant",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val refreshAndGetStatus: () -> Pair<Boolean, Boolean> = {
        if (isSimulationMode) {
            simBubbleGranted to simTypingGranted
        } else {
            viewModel.refreshPermissions()
            (viewModel.hasOverlayPermission.value || viewModel.canDrawOverlays()) to
                viewModel.isAccessibilityConnected.value
        }
    }

    val startAutomaticFlow: () -> Unit = {
        pasteFeedback = ""
        if (isSimulationMode) {
            simJob?.cancel()
            simJob = coroutineScope.launch {
                simAutoKeyPhaseName = AutoKeyPhase.SCANNING_PAGE.name
                simAutoKeyStatusLabel = "Connecting"
                delay(750L)
                simAutoKeyPhaseName = AutoKeyPhase.SUCCESS.name
                simAutoKeyStatusLabel = ""
                simApiKey = SIMULATED_TEST_API_KEY
            }
        } else if (!viewModel.canDrawOverlays()) {
            triggerBubblePermission()
            Toast.makeText(context, "Please grant 'Draw over other apps' permission", Toast.LENGTH_LONG).show()
        } else {
            viewModel.startAutomaticBetaKeyFetch()
        }
    }

    val handleGetKey: () -> Unit = {
        pasteFeedback = ""
        if (isSimulationMode) {
            if (isAccessibilityConnected && AutoKeyFeatureFlags.AUTOMATIC_BETA_ENABLED) {
                showAutomaticSheet = true
            } else {
                showSimManualBrowser = true
            }
        } else {
            if (isAccessibilityConnected && AutoKeyFeatureFlags.AUTOMATIC_BETA_ENABLED) {
                showAutomaticSheet = true
            } else if (!viewModel.openAiStudioManual()) {
                Toast.makeText(context, "No browser found", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val handlePasteKey: () -> Unit = {
        if (isSimulationMode) {
            pasteFeedback = ""
            simApiKey = SIMULATED_TEST_API_KEY
        } else {
            when (viewModel.pasteApiKeyFromClipboard()) {
                VoiceTypingViewModel.ClipboardPasteResult.SAVED -> {
                    pasteFeedback = ""
                }
                VoiceTypingViewModel.ClipboardPasteResult.NOT_A_KEY -> {
                    pasteFeedback = "Not a key"
                }
                VoiceTypingViewModel.ClipboardPasteResult.EMPTY -> {
                    pasteFeedback = "Clipboard empty"
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("setup_checklist_screen")
    ) {
        if (!showingApiKeyStep) {
            OnboardingWebViewStage(
                savedStep = savedWebStep,
                onStepChanged = { step -> savedWebStep = step },
                hasOverlay = hasOverlayPermission,
                hasTyping = isAccessibilityConnected,
                onRefreshAndGetStatus = refreshAndGetStatus,
                onClose = completeAndEnterHome,
                onRequestOverlay = triggerBubblePermission,
                onRequestAccessibility = triggerTypingPermission,
                onPermissionsDone = {
                    savedWebStep = STEP_APPS_PERMISSIONS
                    showingApiKeyStep = true
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            ApiKeyStepStage(
                status = apiKeyStatus,
                isVerifying = isVerifyingApiKey,
                apiKeyErrorReason = apiKeyErrorReason,
                autoKeyState = autoKeyState,
                pasteFeedback = pasteFeedback,
                completedSteps = completedSteps,
                onGetKey = handleGetKey,
                onStopAutoKey = {
                    if (isSimulationMode) {
                        cancelSimulationJobs()
                    } else {
                        viewModel.stopAutomaticBetaKeyFetch()
                    }
                },
                onPasteKey = handlePasteKey,
                onClose = completeAndEnterHome
            )
        }
    }

    if (showAutomaticSheet) {
        AutomaticSheet(
            onStart = startAutomaticFlow,
            onDismiss = { showAutomaticSheet = false }
        )
    }

    if (showManualSheet) {
        ManualSheet(
            maskedKey = if (hasApiKey) ClipboardKeyGuard.maskKeyPreview(activeApiKey) else "",
            problem = manualProblem,
            onGetKey = {
                if (isSimulationMode) {
                    showSimManualBrowser = true
                } else if (!viewModel.openAiStudioManual()) {
                    Toast.makeText(context, "No browser found", Toast.LENGTH_SHORT).show()
                }
            },
            onPaste = {
                if (isSimulationMode) {
                    simApiKey = SIMULATED_TEST_API_KEY
                    KeyTry.Saved
                } else {
                    when (viewModel.pasteApiKeyFromClipboard()) {
                        VoiceTypingViewModel.ClipboardPasteResult.SAVED -> KeyTry.Saved
                        VoiceTypingViewModel.ClipboardPasteResult.NOT_A_KEY -> KeyTry.NotAKey
                        VoiceTypingViewModel.ClipboardPasteResult.EMPTY -> KeyTry.Empty
                    }
                }
            },
            onType = { text ->
                val key = ClipboardKeyGuard.extractGeminiKey(text)
                if (key == null) {
                    KeyTry.NotAKey
                } else {
                    if (isSimulationMode) {
                        simApiKey = key
                    } else {
                        viewModel.setCustomApiKey(key)
                    }
                    KeyTry.Saved
                }
            },
            onDismiss = {
                showManualSheet = false
                manualProblem = null
            }
        )
    }

    if (isSimulationMode && showSimManualBrowser) {
        SimulationManualBrowserDialog(
            onCopyAndReturn = {
                showSimManualBrowser = false
                simApiKey = SIMULATED_TEST_API_KEY
            },
            onCancel = { showSimManualBrowser = false }
        )
    }
}
