package com.princeniithompson.rapcha.service.autokey

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.princeniithompson.rapcha.MainActivity
import com.princeniithompson.rapcha.core.ApiKeyVault
import com.princeniithompson.rapcha.core.ClipboardKeyGuard
import com.princeniithompson.rapcha.core.ExternalBrowserLauncher
import com.princeniithompson.rapcha.service.RapchaAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Coordinates the bounded Automatic (Beta) API key flow across any default Android browser.
 *
 * Lifecycle:
 * 1. User taps "Automatic (Beta)" -> opens `https://aistudio.google.com/api-keys` in default browser.
 * 2. Shows compact floating pill with 1–2 word status and an always-on Stop button.
 * 3. Uses RapchaAccessibilityService live node snapshots to:
 *    - Pause cleanly on Google Sign-In ("Sign in") until AI Studio loads.
 *    - Tap Copy (or Create API key -> Create -> Copy) across Chrome, Opera, Brave, Samsung, Edge, Firefox.
 * 4. Brings MainActivity back to the foreground after Copy so foreground clipboard capture works
 *    on Android 10–17, validates strict Gemini key format, encrypts & verifies the key, and masks
 *    clipboard to dots ONLY if the clipboard still holds that Gemini key.
 */
object ExternalBrowserAutoKeyCoordinator {

    private const val TAG = "AutoKeyBeta"
    private const val POLL_INTERVAL_MS = 750L
    private const val ACTIVE_AUTOMATION_BUDGET_MS = 90_000L
    private const val HARD_SESSION_CAP_MS = 180_000L
    private const val CLICK_COOLDOWN_MS = 1_800L
    private const val COPY_SETTLE_DELAY_MS = 450L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(AutoKeySessionUiState())
    val state: StateFlow<AutoKeySessionUiState> = _state.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var pillOverlay: AutoKeyFloatingPillOverlay? = null

    @Volatile
    private var awaitingForegroundClipCapture = false

    fun start(context: Context): Boolean {
        if (!AutoKeyFeatureFlags.AUTOMATIC_BETA_ENABLED) {
            _state.value = AutoKeySessionUiState(
                phase = AutoKeyPhase.FALLBACK_MANUAL,
                pillLabel = AutoKeyPhase.FALLBACK_MANUAL.pillLabel,
                isActive = false
            )
            return false
        }

        val appCtx = context.applicationContext
        if (RapchaAccessibilityService.instance == null) {
            _state.value = AutoKeySessionUiState(
                phase = AutoKeyPhase.IDLE,
                isActive = false,
                needsAccessibility = true
            )
            return false
        }

        cancelInternal()
        awaitingForegroundClipCapture = false

        val overlay = AutoKeyFloatingPillOverlay(appCtx) {
            stop(AutoKeyPhase.STOPPED)
        }
        pillOverlay = overlay
        overlay.show(AutoKeyPhase.OPENING_BROWSER.pillLabel, isPausedForSignIn = false)

        updatePhase(AutoKeyPhase.OPENING_BROWSER, isActive = true)

        val launched = ExternalBrowserLauncher.openAiStudioApiKeys(appCtx)
        if (!launched) {
            overlay.dismiss()
            pillOverlay = null
            _state.value = AutoKeySessionUiState(
                phase = AutoKeyPhase.FALLBACK_MANUAL,
                pillLabel = AutoKeyPhase.FALLBACK_MANUAL.pillLabel,
                isActive = false,
                errorMessage = "No browser found"
            )
            return false
        }

        activeJob = scope.launch {
            runAutomationLoop(appCtx)
        }
        return true
    }

    fun stop(finalPhase: AutoKeyPhase = AutoKeyPhase.STOPPED) {
        cancelInternal()
        awaitingForegroundClipCapture = false
        _state.value = AutoKeySessionUiState(
            phase = finalPhase,
            pillLabel = finalPhase.pillLabel,
            isActive = false
        )
    }

    fun resetToIdle() {
        if (_state.value.isActive) return
        _state.value = AutoKeySessionUiState()
    }

    /**
     * Called when Rapcha returns to the foreground (`ON_RESUME`).
     * Captures the copied Gemini key strictly in foreground and masks clipboard conditionally.
     */
    fun onAppResumedInForeground(context: Context): Boolean {
        if (!awaitingForegroundClipCapture) return false
        awaitingForegroundClipCapture = false
        cancelInternal()

        val appCtx = context.applicationContext
        val captured = ClipboardKeyGuard.captureAndMaskFromClipboard(appCtx)
        if (captured == null) {
            // Active clipboard did NOT hold a valid Gemini key (e.g., an SMS bank OTP arrived).
            // Never overwrite clipboard — cleanly guide to Manual or Paste.
            _state.value = AutoKeySessionUiState(
                phase = AutoKeyPhase.FALLBACK_MANUAL,
                pillLabel = AutoKeyPhase.FALLBACK_MANUAL.pillLabel,
                isActive = false,
                errorMessage = "Copy key manually"
            )
            return false
        }

        finishWithCapturedKey(appCtx, captured.apiKey)
        return true
    }

    private suspend fun runAutomationLoop(appCtx: Context) {
        val startedAt = SystemClock.elapsedRealtime()
        var activeBudgetUsedMs = 0L
        var lastTickAt = startedAt
        var lastClickAt = 0L
        var hasClickedCreateKey = false
        var createKeyClickCount = 0
        var copyClickCount = 0

        // Give the default browser a brief moment to move to foreground.
        delay(1_100L)

        while (scope.isActive) {
            val now = SystemClock.elapsedRealtime()
            val totalElapsed = now - startedAt
            val tickDelta = (now - lastTickAt).coerceAtLeast(0L)
            lastTickAt = now

            if (totalElapsed >= HARD_SESSION_CAP_MS || activeBudgetUsedMs >= ACTIVE_AUTOMATION_BUDGET_MS) {
                Log.w(TAG, "Automatic Beta reached safety timeout; falling back to Manual")
                stop(AutoKeyPhase.FALLBACK_MANUAL)
                bringRapchaToForeground(appCtx)
                return
            }

            val service = RapchaAccessibilityService.instance
            if (service == null) {
                stop(AutoKeyPhase.FALLBACK_MANUAL)
                return
            }

            val dump = service.captureActiveBrowserNodes()
            if (dump == null || !BrowserPageAnalyzer.isSupportedBrowserPackage(dump.packageName)) {
                activeBudgetUsedMs += tickDelta
                delay(POLL_INTERVAL_MS)
                continue
            }

            val action = BrowserPageAnalyzer.analyze(
                nodes = dump.nodes,
                hasClickedCreateKey = hasClickedCreateKey
            )

            when (action) {
                is BrowserPageAction.PauseForGoogleSignIn -> {
                    // Do not consume active budget while the user is signing into Google / 2FA.
                    updatePhase(AutoKeyPhase.WAITING_FOR_SIGN_IN, isActive = true)
                    pillOverlay?.updateStatus(AutoKeyPhase.WAITING_FOR_SIGN_IN.pillLabel, isPausedForSignIn = true)
                }

                is BrowserPageAction.CaptureDirectKey -> {
                    updatePhase(AutoKeyPhase.RETURNING_TO_APP, isActive = true)
                    pillOverlay?.updateStatus(AutoKeyPhase.RETURNING_TO_APP.pillLabel, isPausedForSignIn = false)
                    pillOverlay?.dismiss()
                    pillOverlay = null
                    finishWithCapturedKey(appCtx, action.apiKey)
                    bringRapchaToForeground(appCtx)
                    return
                }

                is BrowserPageAction.ClickCopy -> {
                    activeBudgetUsedMs += tickDelta
                    if (now - lastClickAt >= CLICK_COOLDOWN_MS && copyClickCount < 2) {
                        updatePhase(AutoKeyPhase.COPYING_KEY, isActive = true)
                        pillOverlay?.updateStatus(AutoKeyPhase.COPYING_KEY.pillLabel, isPausedForSignIn = false)
                        val clicked = service.clickBrowserNodeByIndex(action.nodeIndex)
                        lastClickAt = SystemClock.elapsedRealtime()
                        if (clicked) {
                            copyClickCount += 1
                            delay(COPY_SETTLE_DELAY_MS)
                            awaitingForegroundClipCapture = true
                            updatePhase(AutoKeyPhase.RETURNING_TO_APP, isActive = true)
                            pillOverlay?.dismiss()
                            pillOverlay = null
                            bringRapchaToForeground(appCtx)
                            return
                        }
                    }
                }

                is BrowserPageAction.ClickConsent -> {
                    activeBudgetUsedMs += tickDelta
                    if (now - lastClickAt >= CLICK_COOLDOWN_MS) {
                        updatePhase(AutoKeyPhase.SCANNING_PAGE, isActive = true)
                        pillOverlay?.updateStatus(AutoKeyPhase.SCANNING_PAGE.pillLabel, isPausedForSignIn = false)
                        service.clickBrowserNodeByIndex(action.nodeIndex)
                        lastClickAt = SystemClock.elapsedRealtime()
                    }
                }

                is BrowserPageAction.ClickCreateKey -> {
                    activeBudgetUsedMs += tickDelta
                    if (now - lastClickAt >= CLICK_COOLDOWN_MS && createKeyClickCount < 2) {
                        updatePhase(AutoKeyPhase.CREATING_KEY, isActive = true)
                        pillOverlay?.updateStatus(AutoKeyPhase.CREATING_KEY.pillLabel, isPausedForSignIn = false)
                        if (service.clickBrowserNodeByIndex(action.nodeIndex)) {
                            hasClickedCreateKey = true
                            createKeyClickCount += 1
                        }
                        lastClickAt = SystemClock.elapsedRealtime()
                    }
                }

                is BrowserPageAction.ClickConfirmCreate -> {
                    activeBudgetUsedMs += tickDelta
                    if (now - lastClickAt >= CLICK_COOLDOWN_MS) {
                        updatePhase(AutoKeyPhase.CREATING_KEY, isActive = true)
                        pillOverlay?.updateStatus(AutoKeyPhase.CREATING_KEY.pillLabel, isPausedForSignIn = false)
                        service.clickBrowserNodeByIndex(action.nodeIndex)
                        lastClickAt = SystemClock.elapsedRealtime()
                    }
                }

                is BrowserPageAction.ClickKeyRow -> {
                    activeBudgetUsedMs += tickDelta
                    if (now - lastClickAt >= CLICK_COOLDOWN_MS) {
                        updatePhase(AutoKeyPhase.SCANNING_PAGE, isActive = true)
                        pillOverlay?.updateStatus(AutoKeyPhase.SCANNING_PAGE.pillLabel, isPausedForSignIn = false)
                        service.clickBrowserNodeByIndex(action.nodeIndex)
                        lastClickAt = SystemClock.elapsedRealtime()
                    }
                }

                is BrowserPageAction.Wait -> {
                    activeBudgetUsedMs += tickDelta
                    if (_state.value.phase != AutoKeyPhase.SCANNING_PAGE) {
                        updatePhase(AutoKeyPhase.SCANNING_PAGE, isActive = true)
                        pillOverlay?.updateStatus(AutoKeyPhase.SCANNING_PAGE.pillLabel, isPausedForSignIn = false)
                    }
                }
            }

            delay(POLL_INTERVAL_MS)
        }
    }

    private fun finishWithCapturedKey(appCtx: Context, apiKey: String) {
        updatePhase(AutoKeyPhase.VERIFYING_KEY, isActive = true)
        scope.launch {
            val saved = ApiKeyVault.saveUserApiKey(appCtx, apiKey, email = null)
            if (!saved) {
                _state.value = AutoKeySessionUiState(
                    phase = AutoKeyPhase.FALLBACK_MANUAL,
                    pillLabel = AutoKeyPhase.FALLBACK_MANUAL.pillLabel,
                    isActive = false,
                    errorMessage = "Invalid key"
                )
                return@launch
            }
            val result = ApiKeyVault.verifyApiKeyWithGemini(appCtx, apiKey)
            when (result.kind) {
                ApiKeyVault.KeyVerifyKind.VALID -> {
                    _state.value = AutoKeySessionUiState(
                        phase = AutoKeyPhase.SUCCESS,
                        pillLabel = AutoKeyPhase.SUCCESS.pillLabel,
                        isActive = false,
                        capturedKey = apiKey
                    )
                }
                ApiKeyVault.KeyVerifyKind.NETWORK_ERROR -> {
                    // Key is saved locally; user can proceed or verify when online.
                    _state.value = AutoKeySessionUiState(
                        phase = AutoKeyPhase.SUCCESS,
                        pillLabel = AutoKeyPhase.SUCCESS.pillLabel,
                        isActive = false,
                        capturedKey = apiKey
                    )
                }
                ApiKeyVault.KeyVerifyKind.INVALID -> {
                    _state.value = AutoKeySessionUiState(
                        phase = AutoKeyPhase.FALLBACK_MANUAL,
                        pillLabel = AutoKeyPhase.FALLBACK_MANUAL.pillLabel,
                        isActive = false,
                        errorMessage = "Key rejected"
                    )
                }
            }
        }
    }

    private fun bringRapchaToForeground(context: Context) {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        try {
            context.startActivity(intent)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not bring Rapcha to foreground: ${t.javaClass.simpleName}")
        }
    }

    private fun updatePhase(phase: AutoKeyPhase, isActive: Boolean) {
        _state.value = _state.value.copy(
            phase = phase,
            pillLabel = phase.pillLabel,
            isActive = isActive,
            needsAccessibility = false,
            errorMessage = ""
        )
    }

    private fun cancelInternal() {
        activeJob?.cancel()
        activeJob = null
        pillOverlay?.dismiss()
        pillOverlay = null
    }
}

data class BrowserWindowDump(
    val packageName: String,
    val nodes: List<BrowserNodeSnapshot>
)
