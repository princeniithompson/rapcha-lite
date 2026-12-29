package com.princeniithompson.rapcha.screens

import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.MainActivity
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
class ScreensHTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    @Before
    fun setUp() {
        ScreensCommon.resetAll(dark = true, completeOnboarding = true, validKey = true)
    }

    private fun launchDark(
        seedWords: Boolean = false,
        seedOwnModule: Boolean = false,
        block: () -> Unit
    ) {
        ScreensCommon.resetAll(dark = true, completeOnboarding = true, validKey = true)
        ScreensCommon.seedStats()
        ScreensCommon.seedUsage()
        ScreensCommon.seedTalks(3)
        if (seedWords) ScreensCommon.seedWords()
        if (seedOwnModule) ScreensCommon.seedOwnModule()
        rule.mainClock.autoAdvance = false
        val intent = Intent(ApplicationProvider.getApplicationContext<Application>(), MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).use {
            ScreensCommon.settle(rule, 1500L)
            block()
        }
    }

    @Test
    fun p111_dark_home() = launchDark {
        rule.onNodeWithTag("home_screen").assertIsDisplayed()
        ScreensCommon.captureScreen("111_dark_home")
    }

    @Test
    fun p112_dark_home_delete_ask() = launchDark {
        rule.onAllNodesWithContentDescription("More options").onFirst().performClick()
        ScreensCommon.settle(rule, 800L)
        rule.onNodeWithText("Delete").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithText("Delete this?").assertIsDisplayed()
        ScreensCommon.captureScreen("112_dark_home_delete_ask")
    }

    @Test
    fun p113_dark_dictionary() = launchDark(seedWords = true) {
        rule.onNodeWithTag("nav_tab_dictionary").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithText("Ama").assertIsDisplayed()
        ScreensCommon.captureScreen("113_dark_dictionary")
    }

    @Test
    fun p114_dark_modules() = launchDark(seedOwnModule = true) {
        rule.onNodeWithTag("nav_tab_modules").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("modules_screen").assertIsDisplayed()
        ScreensCommon.captureScreen("114_dark_modules")
    }

    @Test
    fun p115_dark_module_own() = launchDark(seedOwnModule = true) {
        rule.onNodeWithTag("nav_tab_modules").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithText(ScreensCommon.OWN_MODULE_NAME).performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("inspector_edit_button").assertIsDisplayed()
        ScreensCommon.captureScreen("115_dark_module_own")
    }

    @Test
    fun p116_dark_menu() = launchDark {
        rule.onNodeWithTag("hamburger_menu_button").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("drawer_profile_card").assertIsDisplayed()
        ScreensCommon.captureScreen("116_dark_menu")
    }

    @Test
    fun p117_dark_key_works() {
        ScreensCommon.resetAll(dark = true, completeOnboarding = true, validKey = true)
        ScreensCommon.seedUsage()
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        scenario.use {
            rule.mainClock.autoAdvance = false
            scenario.onActivity { act ->
                act.setContentView(
                    ComposeView(act).apply {
                        setContent {
                            ScreensCommon.ThemeBox(dark = true) {
                                AccountScreen(
                                    apiKey = ScreensCommon.DEMO_API_KEY,
                                    apiKeyConfigured = true,
                                    isApiKeyVerified = true,
                                    onBack = {},
                                    onSaveApiKey = {},
                                    onDisconnectAccount = {}
                                )
                            }
                        }
                    }
                )
            }
            ScreensCommon.settle(rule, 1500L)
            rule.onNodeWithText("Your API key works").assertIsDisplayed()
            ScreensCommon.captureScreen("117_dark_key_works")
        }
    }

    @Test
    fun p118_dark_today() = launchDark {
        rule.onNodeWithTag("hamburger_menu_button").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("drawer_usage_section").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("usage_details_screen").assertIsDisplayed()
        ScreensCommon.captureScreen("118_dark_today")
    }

    @Test
    fun p119_dark_settings_top() = launchDark {
        rule.onNodeWithTag("hamburger_menu_button").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("drawer_settings_row").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("app_settings_screen").assertIsDisplayed()
        ScreensCommon.captureScreen("119_dark_settings_top")
    }

    @Test
    fun p120_dark_smart_mode_on() = launchDark {
        rule.onNodeWithTag("hamburger_menu_button").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("drawer_settings_row").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("smart_mode_row").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("control_explain_sheet_smartmode").assertIsDisplayed()
        ScreensCommon.captureScreen("120_dark_smart_mode_on")
    }
}
