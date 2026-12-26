package com.princeniithompson.rapcha.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.princeniithompson.rapcha.data.DictationStats
import com.princeniithompson.rapcha.service.autokey.BrowserNodeSnapshot
import com.princeniithompson.rapcha.service.autokey.BrowserPageAction
import com.princeniithompson.rapcha.service.autokey.BrowserPageAnalyzer
import com.princeniithompson.rapcha.ui.SettingsContent
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import androidx.compose.ui.test.performScrollTo
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class NoLoginSetupAndAutoKeyTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `browser analyzer supports all major Android browsers and skips Rapcha`() {
        assertTrue(BrowserPageAnalyzer.isSupportedBrowserPackage("com.android.chrome"))
        assertTrue(BrowserPageAnalyzer.isSupportedBrowserPackage("com.opera.browser"))
        assertTrue(BrowserPageAnalyzer.isSupportedBrowserPackage("com.opera.mini.native"))
        assertTrue(BrowserPageAnalyzer.isSupportedBrowserPackage("com.brave.browser"))
        assertTrue(BrowserPageAnalyzer.isSupportedBrowserPackage("com.sec.android.app.sbrowser"))
        assertTrue(BrowserPageAnalyzer.isSupportedBrowserPackage("com.microsoft.emmx"))
        assertTrue(BrowserPageAnalyzer.isSupportedBrowserPackage("org.mozilla.firefox"))
        assertFalse(BrowserPageAnalyzer.isSupportedBrowserPackage("com.princeniithompson.rapcha"))
        assertFalse(BrowserPageAnalyzer.isSupportedBrowserPackage("com.android.systemui"))
    }

    @Test
    fun `browser analyzer pauses on Google Sign-In and never clicks`() {
        val nodes = listOf(
            BrowserNodeSnapshot(0, text = "accounts.google.com/v3/signin"),
            BrowserNodeSnapshot(1, text = "Choose an account"),
            BrowserNodeSnapshot(2, text = "Use another account", clickable = true)
        )
        assertEquals(BrowserPageAction.PauseForGoogleSignIn, BrowserPageAnalyzer.analyze(nodes))
    }

    @Test
    fun `browser analyzer clicks Copy when AI Studio key copy button is visible`() {
        val nodes = listOf(
            BrowserNodeSnapshot(0, text = "Google AI Studio"),
            BrowserNodeSnapshot(1, text = "API keys"),
            BrowserNodeSnapshot(2, text = "AIza...9fK2"),
            BrowserNodeSnapshot(3, text = "Copy API key", clickable = true)
        )
        assertEquals(BrowserPageAction.ClickCopy(3), BrowserPageAnalyzer.analyze(nodes))
    }

    @Test
    fun `browser analyzer captures direct visible Gemini key immediately`() {
        val key = "AIzaSyD4k9mNpQrStUvWxYz0123456789AbCdEf"
        val nodes = listOf(
            BrowserNodeSnapshot(0, text = "API key created"),
            BrowserNodeSnapshot(1, text = key)
        )
        assertEquals(BrowserPageAction.CaptureDirectKey(key), BrowserPageAnalyzer.analyze(nodes))
    }

    @Test
    fun `browser analyzer clicks Create API key then Confirm when no key exists yet`() {
        val pageNodes = listOf(
            BrowserNodeSnapshot(0, text = "Google AI Studio"),
            BrowserNodeSnapshot(1, text = "API keys"),
            BrowserNodeSnapshot(2, text = "Create API key", clickable = true)
        )
        assertEquals(
            BrowserPageAction.ClickCreateKey(2),
            BrowserPageAnalyzer.analyze(pageNodes, hasClickedCreateKey = false)
        )

        val modalNodes = listOf(
            BrowserNodeSnapshot(0, text = "Create API key"),
            BrowserNodeSnapshot(1, text = "Create API key in new project", clickable = true)
        )
        assertEquals(
            BrowserPageAction.ClickConfirmCreate(1),
            BrowserPageAnalyzer.analyze(modalNodes, hasClickedCreateKey = true)
        )
    }

    @Test
    fun `drawer shows key icon badge and masked preview with zero email or profile name`() {
        val key = "AIzaSyD4k9mNpQrStUvWxYz0123456789AbCdEf"
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, dynamicColor = false) {
                SettingsContent(
                    apiKey = key,
                    apiKeyConfigured = true,
                    signedInEmail = "secret@example.com",
                    isProvisioning = false,
                    vocabularyCount = 0,
                    dictionarySelected = false,
                    keepAwakeNeedsFix = false,
                    isBubbleEnabled = true,
                    hasOverlayPermission = true,
                    isAccessibilityConnected = true,
                    onSaveApiKey = {},
                    onAutoGetWithGoogle = {},
                    onOpenWelcomeTour = {},
                    onOpenDictionary = {},
                    onOpenKeepAwake = {},
                    onBubbleToggle = {},
                    onGrantOverlay = {},
                    onTurnOnAccessibility = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("drawer_key_icon_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("drawer_avatar_status_dot", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("API key").assertIsDisplayed()
        composeRule.onNodeWithText("AIza...CdEf").assertIsDisplayed()
        composeRule.onNodeWithText("secret@example.com").assertDoesNotExist()
    }

    @Test
    fun `key screen renders Automatic Beta, Manual sheet, and Remove API key dialog`() {
        var cleared = false
        val key = "AIzaSyD4k9mNpQrStUvWxYz0123456789AbCdEf"
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, dynamicColor = false) {
                AccountScreen(
                    apiKey = key,
                    apiKeyConfigured = true,
                    isApiKeyVerified = true,
                    totals = DictationStats.Totals(words = 1234L, seconds = 528L),
                    onBack = {},
                    onSaveApiKey = {},
                    onDisconnectAccount = { cleared = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("account_key_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("api_key_auto_beta_button").assertIsDisplayed()
        composeRule.onNodeWithTag("api_key_beta_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("api_key_manual_button").assertIsDisplayed()
        composeRule.onNodeWithTag("account_stat_words").assertDoesNotExist()
        composeRule.onNodeWithTag("account_stat_wpm").assertDoesNotExist()

        composeRule.onNodeWithTag("account_sign_out_row").performScrollTo().performClick()
        composeRule.mainClock.advanceTimeBy(700L)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Remove your API key?").assertIsDisplayed()
        composeRule.onNodeWithTag("account_sign_out_confirm_button").performClick()
        composeRule.mainClock.advanceTimeBy(2200L)
        composeRule.waitForIdle()
        assertTrue(cleared)
    }

    @Test
    fun `KeyWorkState goTo never goes back to a smaller number`() {
        val state = com.princeniithompson.rapcha.ui.expressive.KeyWorkState()
        assertEquals(0, state.step)
        state.goTo(2)
        assertEquals(2, state.step)
        state.goTo(1)
        assertEquals(2, state.step)
        state.goTo(0)
        assertEquals(2, state.step)
        state.goTo(5)
        assertEquals(4, state.step)
        state.goTo(3)
        assertEquals(4, state.step)
    }

    @Test
    fun `settings screen shows optional Voice practice and Highlight practice rows`() {
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, dynamicColor = false) {
                AppSettingsScreen(
                    hasOverlayPermission = true,
                    isAccessibilityConnected = true,
                    keepAwakeNeedsFix = false,
                    onBack = {},
                    onGrantOverlay = {},
                    onTurnOnAccessibility = {},
                    onOpenKeepAwake = {},
                    onOpenWelcomeTour = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_voice_practice_row").assertExists()
        composeRule.onNodeWithTag("settings_telescope_practice_row").assertExists()
        composeRule.onNodeWithTag("settings_usage_row").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_simulate_setup_row").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_diagnostics_row").assertExists()
    }

    @Test
    fun `onboarding step 1 shows calm layout with four dots, close button, zero Skip, and zero Google Sign-In`() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = com.princeniithompson.rapcha.ui.VoiceTypingViewModel(app)
        var finished = false

        composeRule.setContent {
            MyApplicationTheme(darkTheme = true, dynamicColor = false) {
                com.princeniithompson.rapcha.ui.screens.onboarding.SetupChecklistScreen(
                    viewModel = vm,
                    onFinishSetup = { finished = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("onboarding_hero_welcome_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_progress_dots").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_close_button").assertIsDisplayed()
        composeRule.onNodeWithTag("btn_hero_get_started").assertIsDisplayed()
        composeRule.onNodeWithText("Speak. It types.").assertIsDisplayed()
        composeRule.onNodeWithText("Skip").assertDoesNotExist()
        composeRule.onNodeWithText("Sign in with Google").assertDoesNotExist()

        // Single exit: top-right Close goes straight to Home
        composeRule.onNodeWithTag("onboarding_close_button").performClick()
        composeRule.waitForIdle()
        assertTrue(finished)
    }

    @Test
    fun `full four-step onboarding simulation walks Welcome, Try it, Bubble+Typing, API key, and Finish cleanly`() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = com.princeniithompson.rapcha.ui.VoiceTypingViewModel(app)
        val realKeyBefore = vm.customApiKey.value
        var finished = false

        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, dynamicColor = false) {
                com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingScreen(
                    viewModel = vm,
                    isSimulationMode = true,
                    onFinishOnboarding = { finished = true }
                )
            }
        }
        composeRule.waitForIdle()

        // Step 1: Welcome — no Test mode banner, no Skip
        composeRule.onNodeWithTag("setup_simulation_banner").assertDoesNotExist()
        composeRule.onNodeWithText("Skip").assertDoesNotExist()
        composeRule.onNodeWithTag("btn_hero_get_started").performClick()
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()

        // Step 2: Try it — tap ring asks mic permission in context, no words shown
        composeRule.onNodeWithText("Tap to talk").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_mic_ring_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("setup_sim_perm_allow_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("onboarding_next_button").performClick()
        composeRule.mainClock.advanceTimeBy(450L)
        composeRule.waitForIdle()

        // Step 3: Bubble + Typing — two clean rows + concise 3-line Accessibility sheet
        composeRule.onNodeWithText("Type anywhere").assertIsDisplayed()
        composeRule.onNodeWithTag("setup_card_bubble").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("setup_sim_perm_allow_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("setup_card_typing").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Reads the box you type in").assertIsDisplayed()
        composeRule.onNodeWithText("Types your words").assertIsDisplayed()
        composeRule.onNodeWithText("Reads the screen only with Telescope").assertIsDisplayed()
        composeRule.onNodeWithText("Sends to Gemini only when you use it").assertIsDisplayed()
        composeRule.onNodeWithText("Never passwords or banking").assertDoesNotExist()
        composeRule.onNodeWithTag("btn_disclosure_agree").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("onboarding_next_button").performClick()
        composeRule.mainClock.advanceTimeBy(450L)
        composeRule.waitForIdle()

        // Step 4: API key — single "Get key" pill + small "Paste key", no 4-button clutter
        composeRule.onNodeWithText("Connect key").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_get_key_button").assertIsDisplayed()
        composeRule.onNodeWithTag("api_key_paste_button").assertIsDisplayed()
        composeRule.onNodeWithText("Enter key").assertDoesNotExist()

        composeRule.onNodeWithTag("api_key_paste_button").performClick()
        composeRule.mainClock.advanceTimeBy(1400L)
        composeRule.waitForIdle()

        assertTrue(finished)
        assertEquals(realKeyBefore, vm.customApiKey.value)
    }

    @Test
    fun `onboarding renders cleanly in dark theme and advances from Slide to start to Tap to talk`() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = com.princeniithompson.rapcha.ui.VoiceTypingViewModel(app)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MyApplicationTheme(darkTheme = true, dynamicColor = false) {
                com.princeniithompson.rapcha.ui.screens.onboarding.OnboardingScreen(
                    viewModel = vm,
                    onFinishOnboarding = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(300L)

        composeRule.onNodeWithTag("btn_hero_get_started").assertIsDisplayed().performClick()
        composeRule.mainClock.advanceTimeBy(700L)

        composeRule.onNodeWithTag("onboarding_step_try_it").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_mic_ring_button").assertIsDisplayed()
    }
}
