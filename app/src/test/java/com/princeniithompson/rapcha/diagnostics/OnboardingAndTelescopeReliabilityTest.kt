package com.princeniithompson.rapcha.diagnostics

import android.app.Application
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.core.ApiKeyVault
import com.princeniithompson.rapcha.data.FloatingTextActionsClient
import com.princeniithompson.rapcha.data.ReplyLength
import com.princeniithompson.rapcha.data.TextActionRequest
import com.princeniithompson.rapcha.data.TextActionResult
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.service.floating.TelescopeActionUiState
import com.princeniithompson.rapcha.service.floating.TelescopeWorkspaceContent
import com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingNotificationScreen
import com.princeniithompson.rapcha.ui.screens.onboarding.provisioning.AiStudioAutomationEngine
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OnboardingAndTelescopeReliabilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        FloatingTextActionsClient.httpExecutor = null
        FloatingTextActionsClient.streamExecutor = null
        DictationTelemetryRepository.clearAll(app)
        ToneRepository.init(app)
        app.getSharedPreferences(ApiKeyVault.SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(ApiKeyVault.KEY_CUSTOM_API_KEY, "AIzaSyTestKeyForReliabilityCheck1234567890")
            .apply()
    }

    @After
    fun tearDown() {
        FloatingTextActionsClient.httpExecutor = null
        FloatingTextActionsClient.streamExecutor = null
        DictationTelemetryRepository.clearAll(app)
    }

    @Test
    fun `onboarding notification screen clears stuck spinner on failure and exposes recovery buttons`() {
        val isActivating = mutableStateOf(true)
        val statusMsg = mutableStateOf("")
        var openBrowserTapped = false
        var continueAnywayTapped = false
        var retryTapped = false

        composeRule.setContent {
            OnboardingNotificationScreen(
                isApiKeyReady = false,
                isActivatingKey = isActivating.value,
                statusMessage = statusMsg.value,
                onRetryKeySetup = { retryTapped = true },
                onOpenGoogleBrowser = { openBrowserTapped = true },
                onContinueAnyway = { continueAnywayTapped = true },
                onFinish = {}
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("btn_skip_notifications").performClick()
        composeRule.waitForIdle()

        // Tap primary button while activating, then simulate activation finishing with failure
        composeRule.onNodeWithTag("btn_onboarding_finish").performClick()
        composeRule.waitForIdle()
        assertTrue(retryTapped)

        composeRule.runOnIdle {
            isActivating.value = false
            statusMsg.value = "Could not verify voice key (timeout). Tap Retry."
        }
        composeRule.waitForIdle()

        // Real error message and recovery buttons must appear (never hidden behind an endless spinner!)
        composeRule.onNodeWithText("Could not verify voice key (timeout). Tap Retry.")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("btn_onboarding_open_google").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("btn_onboarding_continue_anyway").assertIsDisplayed().performClick()
        assertTrue(openBrowserTapped)
        assertTrue(continueAnywayTapped)
    }

    @Test
    fun `mid-stream interruption recovers via non-streaming fallback instead of returning cut-off text`() = runBlocking {
        val partials = mutableListOf<String>()
        FloatingTextActionsClient.streamExecutor = { _, _, _, onChunk ->
            onChunk("""{"candidates":[{"content":{"parts":[{"text":"Half finished "}]}}]}""")
            throw IOException("Simulated mobile network drop")
        }
        FloatingTextActionsClient.httpExecutor = { _, _, _ ->
            200 to """{"candidates":[{"content":{"parts":[{"text":"Full complete reply from fallback!"}]},"finishReason":"STOP"}]}"""
        }

        val result = FloatingTextActionsClient.executeStreaming(
            context = app,
            request = TextActionRequest.Reply("Can we meet at 5?", ReplyLength.SHORT),
            onPartialText = { partials.add(it) }
        )

        assertTrue(result is TextActionResult.Success)
        assertEquals("Full complete reply from fallback!", (result as TextActionResult.Success).text)

        val events = DictationTelemetryRepository.recentTelescopeEvents()
        assertEquals(1, events.size)
        assertEquals("FALLBACK_OK", events.first().outcome)
        assertEquals("REPLY_SHORT", events.first().actionType)
        assertEquals("STOP", events.first().finishReason)
    }

    @Test
    fun `mid-stream interruption with failed fallback returns clear error instead of silent truncated reply`() = runBlocking {
        FloatingTextActionsClient.streamExecutor = { _, _, _, onChunk ->
            onChunk("""{"candidates":[{"content":{"parts":[{"text":"Cut off senten"}]}}]}""")
            throw IOException("Connection reset")
        }
        FloatingTextActionsClient.httpExecutor = { _, _, _ ->
            throw IOException("Still offline")
        }

        val result = FloatingTextActionsClient.executeStreaming(
            context = app,
            request = TextActionRequest.Reply("Secret private message content", ReplyLength.SHORT),
            onPartialText = {}
        )

        assertTrue(result is TextActionResult.Error)
        assertTrue((result as TextActionResult.Error).message.contains("interrupted", ignoreCase = true))

        val telescopeEvents = DictationTelemetryRepository.recentTelescopeEvents()
        assertEquals(1, telescopeEvents.size)
        assertEquals("STREAM_INTERRUPTED", telescopeEvents.first().outcome)

        val report = DictationTelemetryRepository.buildReportText(app)
        // Privacy & clean report guarantee: user's highlighted message and Telescope clutter do not appear in voice accuracy report
        assertFalse(report.contains("Secret private message content"))
        assertFalse(report.contains("Cut off senten"))
    }

    @Test
    fun `onboarding telemetry redacts url query params cleanly`() {
        val redacted = AiStudioAutomationEngine.redactUrlForTelemetry(
            "https://aistudio.google.com/apikey?email=secret@example.com&token=abc"
        )
        assertEquals("aistudio.google.com/apikey", redacted)

        DictationTelemetryRepository.recordOnboardingEvent(
            context = app,
            stage = "AUTOMATION_TIMEOUT",
            outcome = "TIMEOUT",
            elapsedMs = 45_000L,
            detail = "cycle=4 url=$redacted"
        )

        val onboardingEvents = DictationTelemetryRepository.recentOnboardingEvents()
        assertEquals(1, onboardingEvents.size)
        assertEquals("AUTOMATION_TIMEOUT", onboardingEvents.first().stage)
        assertTrue(onboardingEvents.first().detail.contains("aistudio.google.com/apikey"))
        assertFalse(onboardingEvents.first().detail.contains("secret@example.com"))
    }

    @Test
    fun `telescope result card transitions from skeleton loader to streaming tail shimmer to final insert button`() {
        val uiState = mutableStateOf(
            TelescopeActionUiState(
                sourceText = "Hey are you free later?",
                activeModuleId = ToneRepository.MODULE_REPLY,
                cardTitle = "Reply · Short",
                isLoading = true,
                resultText = null
            )
        )

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TelescopeWorkspaceContent(
                state = uiState.value,
                enabledModules = ToneRepository.getEnabledModules(),
                enabledLanguages = ToneRepository.getEnabledLanguages(),
                enabledTones = ToneRepository.getEnabledTones(),
                onSelectModule = {},
                onSelectLanguage = {},
                onSelectReplyLength = {},
                onSelectTone = {},
                onCloseCard = {},
                onCopyResult = {},
                onRetry = {},
                onInsertResult = {}
            )
        }
        composeRule.mainClock.advanceTimeBy(120L)

        // Phase 1: Initial skeleton shimmer before first token
        composeRule.onNodeWithTag("telescope_result_loading").assertIsDisplayed()
        composeRule.onNodeWithText("Please wait, your text is coming").assertDoesNotExist()

        // Phase 2: Streaming live tokens with trailing shimmer bar + action pill shimmer
        uiState.value = uiState.value.copy(isLoading = true, resultText = "Yeah I should be free")
        composeRule.mainClock.advanceTimeBy(120L)
        composeRule.onNodeWithTag("telescope_result_text").assertIsDisplayed()
        composeRule.onNodeWithTag("telescope_streaming_skeleton_tail").assertIsDisplayed()
        composeRule.onNodeWithTag("telescope_streaming_action_skeleton").assertIsDisplayed()

        // Phase 3: Completed -> shimmer unmounts cleanly (app becomes idle) and Insert button appears
        uiState.value = uiState.value.copy(isLoading = false, resultText = "Yeah I should be free around 6!")
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("telescope_streaming_skeleton_tail").assertDoesNotExist()
        composeRule.onNodeWithTag("telescope_result_insert").assertIsDisplayed()
    }
}
