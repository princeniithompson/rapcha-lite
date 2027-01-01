package com.princeniithompson.rapcha.screens

import android.app.Application
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.MainActivity
import com.princeniithompson.rapcha.ui.expressive.KeyStatus
import com.princeniithompson.rapcha.ui.expressive.KeyWorkOverlay
import com.princeniithompson.rapcha.ui.expressive.KeyWorkState
import com.princeniithompson.rapcha.ui.screens.AccountScreen
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = ScreensCommon.QUALIFIERS)
class ScreensETest {

    @get:Rule
    val rule = createEmptyComposeRule()

    @Before
    fun setUp() {
        val ctx = ScreensCommon.app()
        Settings.Global.putFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        Settings.Global.putFloat(ctx.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f)
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
    }

    private fun launchMain(
        validKey: Boolean = true,
        animationsOff: Boolean = false,
        block: () -> Unit
    ) {
        val ctx = ScreensCommon.app()
        Settings.Global.putFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, if (animationsOff) 0f else 1f)
        Settings.Global.putFloat(ctx.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, if (animationsOff) 0f else 1f)
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = validKey)
        ScreensCommon.seedStats()
        ScreensCommon.seedUsage()
        ScreensCommon.seedTalks(3)
        rule.mainClock.autoAdvance = false
        val intent = Intent(ApplicationProvider.getApplicationContext<Application>(), MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).use {
            ScreensCommon.settle(rule, 1500L)
            block()
        }
    }

    private fun openMenu() {
        rule.onNodeWithTag("hamburger_menu_button").performClick()
        ScreensCommon.settle(rule, 1200L)
    }

    private fun openApiKeyScreenFromMenu() {
        openMenu()
        rule.onNodeWithTag("drawer_profile_card").performClick()
        ScreensCommon.settle(rule, 1200L)
    }

    private fun showDirect(settleMs: Long = 1500L, content: @androidx.compose.runtime.Composable () -> Unit) {
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        scenario.use {
            rule.mainClock.autoAdvance = false
            scenario.onActivity { act ->
                act.setContentView(
                    ComposeView(act).apply {
                        setContent {
                            ScreensCommon.ThemeBox { content() }
                        }
                    }
                )
            }
            ScreensCommon.settle(rule, settleMs)
            assertAndCaptureDirect()
        }
    }

    private var pendingDirectCheck: () -> Unit = {}

    private fun assertAndCaptureDirect() {
        pendingDirectCheck()
    }

    private fun runDirect(
        name: String,
        settleMs: Long = 1500L,
        check: () -> Unit,
        content: @androidx.compose.runtime.Composable () -> Unit
    ) {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        ScreensCommon.seedUsage()
        pendingDirectCheck = {
            check()
            ScreensCommon.captureScreen(name)
        }
        showDirect(settleMs, content)
    }

    private fun directAccount(
        name: String,
        apiKey: String = ScreensCommon.DEMO_API_KEY,
        configured: Boolean = true,
        verified: Boolean = true,
        checking: Boolean = false,
        errorReason: String = "",
        assertText: String
    ) {
        runDirect(
            name = name,
            check = { rule.onNodeWithText(assertText).assertIsDisplayed() }
        ) {
            AccountScreen(
                apiKey = apiKey,
                apiKeyConfigured = configured,
                apiKeyErrorReason = errorReason,
                isVerifyingKey = checking,
                isApiKeyVerified = verified,
                onBack = {},
                onSaveApiKey = {},
                onDisconnectAccount = {}
            )
        }
    }

    @Test
    fun p056_menu() = launchMain(validKey = true) {
        openMenu()
        rule.onNodeWithTag("drawer_profile_card").assertIsDisplayed()
        ScreensCommon.captureScreen("056_menu")
    }

    @Test
    fun p057_menu_no_key() = launchMain(validKey = false) {
        openMenu()
        rule.onNodeWithTag("drawer_profile_card").assertIsDisplayed()
        ScreensCommon.captureScreen("057_menu_no_key")
    }

    @Test
    fun p058_menu_animations_off() = launchMain(validKey = true, animationsOff = true) {
        openMenu()
        // Rapcha always moves, so there is no warning any more and the menu looks like always.
        rule.onNodeWithTag("drawer_animations_off_alert").assertDoesNotExist()
        rule.onNodeWithTag("drawer_profile_card").assertIsDisplayed()
        ScreensCommon.captureScreen("058_menu_animations_off")
    }

    @Test
    fun p059_key_works() = directAccount(
        name = "059_key_works",
        configured = true,
        verified = true,
        assertText = "Your API key works"
    )

    @Test
    fun p060_key_missing() = directAccount(
        name = "060_key_missing",
        apiKey = "",
        configured = false,
        verified = false,
        assertText = "No API key yet"
    )

    @Test
    fun p061_key_rejected() = directAccount(
        name = "061_key_rejected",
        configured = true,
        verified = false,
        errorReason = "API key rejected (HTTP 401)",
        assertText = "Your API key does not work"
    )

    @Test
    fun p062_key_checking() = directAccount(
        name = "062_key_checking",
        configured = true,
        verified = false,
        checking = true,
        assertText = "Checking your API key"
    )

    @Test
    fun p063_key_automatic() = launchMain {
        openApiKeyScreenFromMenu()
        rule.onNodeWithTag("api_key_auto_beta_button").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("api_key_auto_start_button").assertIsDisplayed()
        ScreensCommon.captureScreen("063_key_automatic")
    }

    @Test
    fun p064_key_manual() = launchMain {
        openApiKeyScreenFromMenu()
        rule.onNodeWithTag("api_key_manual_button").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("api_key_get_button").assertIsDisplayed()
        ScreensCommon.captureScreen("064_key_manual")
    }

    @Test
    fun p065_key_manual_type() = launchMain {
        openApiKeyScreenFromMenu()
        rule.onNodeWithTag("api_key_manual_button").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("api_key_type_toggle_button").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("settings_save_api_key_button").assertIsDisplayed()
        ScreensCommon.captureScreen("065_key_manual_type")
    }

    @Test
    fun p066_key_manual_wrong() = launchMain {
        openApiKeyScreenFromMenu()
        rule.onNodeWithTag("api_key_manual_button").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("api_key_type_toggle_button").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("settings_api_key_input").performTextInput("not-a-key")
        ScreensCommon.settle(rule, 400L)
        rule.onNodeWithTag("settings_save_api_key_button").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("api_key_status_cue").assertIsDisplayed()
        ScreensCommon.captureScreen("066_key_manual_wrong")
    }

    @Test
    fun p067_key_remove_ask() = launchMain {
        openApiKeyScreenFromMenu()
        rule.onNodeWithTag("account_sign_out_row").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("account_sign_out_dialog").assertIsDisplayed()
        ScreensCommon.captureScreen("067_key_remove_ask")
    }

    private fun directKeyWork(
        name: String,
        setup: KeyWorkState.() -> Unit,
        assertText: String,
        settleMs: Long = 1000L
    ) {
        runDirect(
            name = name,
            settleMs = settleMs,
            check = { rule.onNodeWithText(assertText, substring = true).assertIsDisplayed() }
        ) {
            Box(Modifier.fillMaxSize()) {
                val state = remember { KeyWorkState().apply(setup) }
                KeyWorkOverlay(state = state, onStop = {}, onWait = {}, onManual = {})
            }
        }
    }

    @Test
    fun p068_key_getting() = directKeyWork(
        name = "068_key_getting",
        setup = { cover = true; goTo(2) },
        assertText = "Stop"
    )

    @Test
    fun p069_key_getting_finished() = directKeyWork(
        name = "069_key_getting_finished",
        setup = { cover = true; goTo(4) },
        assertText = "Finished",
        settleMs = 3800L
    )

    @Test
    fun p070_key_getting_slow() = directKeyWork(
        name = "070_key_getting_slow",
        setup = { cover = true; goTo(1); slow = true },
        assertText = "Wait"
    )

    @Test
    fun p071_key_getting_sign_in() = directKeyWork(
        name = "071_key_getting_sign_in",
        setup = { cover = false; signIn = true; goTo(1) },
        assertText = "Sign in"
    )

    @Test
    fun p072_today() = launchMain {
        openMenu()
        rule.onNodeWithTag("drawer_usage_section").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("usage_details_screen").assertIsDisplayed()
        ScreensCommon.captureScreen("072_today")
    }

    @Test
    fun p073_today_backup() = launchMain {
        openMenu()
        rule.onNodeWithTag("drawer_usage_section").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithText("Backup", substring = true).performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("usage_explain_sheet_backup").assertIsDisplayed()
        ScreensCommon.captureScreen("073_today_backup")
    }

    @Test
    fun p074_today_modules() = launchMain {
        openMenu()
        rule.onNodeWithTag("drawer_usage_section").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithText("Modules", substring = true).performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("usage_explain_sheet_modules").assertIsDisplayed()
        ScreensCommon.captureScreen("074_today_modules")
    }
}
