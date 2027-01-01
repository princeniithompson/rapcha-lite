package com.princeniithompson.rapcha.screens

import android.Manifest
import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.MainActivity
import com.princeniithompson.rapcha.core.SmartModeSetting
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.service.autokey.AutoKeySessionUiState
import com.princeniithompson.rapcha.ui.screens.onboarding.ApiKeyStepStage
import com.princeniithompson.rapcha.ui.screens.onboarding.ChecklistStatus
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = ScreensCommon.QUALIFIERS)
class ScreensFTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    @Before
    fun setUp() {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
    }

    private fun launchSettings(
        seedTelemetry: Boolean = false,
        smartMode: Boolean = true,
        block: () -> Unit
    ) {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        setSmartMode(smartMode)
        ScreensCommon.seedStats()
        ScreensCommon.seedUsage()
        if (seedTelemetry) ScreensCommon.seedTelemetry5Talks()
        rule.mainClock.autoAdvance = false
        val intent = Intent(ApplicationProvider.getApplicationContext<Application>(), MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).use {
            ScreensCommon.settle(rule, 1500L)
            rule.onNodeWithTag("hamburger_menu_button").performClick()
            ScreensCommon.settle(rule, 1000L)
            rule.onNodeWithTag("drawer_settings_row").performClick()
            ScreensCommon.settle(rule, 1200L)
            block()
        }
    }

    private fun captureControlPopup(
        name: String,
        rowTag: String,
        setState: (Boolean) -> Unit = {},
        on: Boolean,
        expectedText: String
    ) = launchSettings {
        val ctx = ScreensCommon.app()
        setState(on)
        ScreensCommon.settle(rule, 400L)
        rule.onNodeWithTag(rowTag).performScrollTo().performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithText(expectedText).assertIsDisplayed()
        ScreensCommon.captureScreen(name)
    }

    @Test
    fun p075_settings_top() = launchSettings {
        rule.onNodeWithTag("app_settings_screen").assertIsDisplayed()
        ScreensCommon.captureScreen("075_settings_top")
    }

    private fun scrollDown(tag: String, times: Int = 2) {
        repeat(times) {
            rule.onNodeWithTag(tag).performTouchInput { swipeUp() }
            ScreensCommon.settle(rule, 350L)
        }
    }

    @Test
    fun p076_settings_bottom() = launchSettings {
        scrollDown("app_settings_screen", times = 3)
        rule.onNodeWithTag("settings_app_version").assertIsDisplayed()
        ScreensCommon.captureScreen("076_settings_bottom")
    }

    private fun setSmartMode(on: Boolean) {
        val ctx = ScreensCommon.app()
        ctx.getSharedPreferences(SmartModeSetting.PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putBoolean(SmartModeSetting.KEY, on).commit()
    }

    @Test
    fun p077_smart_mode_on() = launchSettings(smartMode = true) {
        rule.onNodeWithTag("smart_mode_row").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("control_explain_sheet_smartmode").assertIsDisplayed()
        ScreensCommon.captureScreen("077_smart_mode_on")
    }

    @Test
    fun p078_smart_mode_off() = launchSettings(smartMode = false) {
        rule.onNodeWithTag("smart_mode_row").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("control_explain_sheet_smartmode").assertIsDisplayed()
        ScreensCommon.captureScreen("078_smart_mode_off")
    }

    @Test
    fun p079_voice_ring_on() = launchSettings {
        FloatingBubbleManager.setBubbleEnabled(ScreensCommon.app(), true)
        ScreensCommon.settle(rule, 400L)
        rule.onNodeWithTag("floating_bubble_row").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("control_explain_sheet_voicering").assertIsDisplayed()
        ScreensCommon.captureScreen("079_voice_ring_on")
    }

    @Test
    fun p080_voice_ring_off() = launchSettings {
        FloatingBubbleManager.setBubbleEnabled(ScreensCommon.app(), false)
        ScreensCommon.settle(rule, 400L)
        rule.onNodeWithTag("floating_bubble_row").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("control_explain_sheet_voicering").assertIsDisplayed()
        ScreensCommon.captureScreen("080_voice_ring_off")
    }

    @Test
    fun p081_always_on_on() = launchSettings {
        FloatingBubbleManager.setAlwaysOnScreen(ScreensCommon.app(), true)
        ScreensCommon.settle(rule, 400L)
        rule.onNodeWithTag("always_on_screen_row").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("control_explain_sheet_alwayson").assertIsDisplayed()
        ScreensCommon.captureScreen("081_always_on_on")
    }

    @Test
    fun p082_always_on_off() = launchSettings {
        FloatingBubbleManager.setAlwaysOnScreen(ScreensCommon.app(), false)
        ScreensCommon.settle(rule, 400L)
        rule.onNodeWithTag("always_on_screen_row").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("control_explain_sheet_alwayson").assertIsDisplayed()
        ScreensCommon.captureScreen("082_always_on_off")
    }

    @Test
    fun p082a_hide_in_landscape_on() = launchSettings {
        FloatingBubbleManager.setHideInLandscape(ScreensCommon.app(), true)
        ScreensCommon.settle(rule, 400L)
        rule.onNodeWithTag("hide_in_landscape_row").performClick()
        ScreensCommon.settle(rule, 3200L)
        rule.onNodeWithTag("control_explain_sheet_hideinlandscape").assertIsDisplayed()
        ScreensCommon.captureScreen("082a_hide_in_landscape_on")
    }

    @Test
    fun p082a_hide_in_landscape_off() = launchSettings {
        FloatingBubbleManager.setHideInLandscape(ScreensCommon.app(), false)
        ScreensCommon.settle(rule, 400L)
        rule.onNodeWithTag("hide_in_landscape_row").performClick()
        ScreensCommon.settle(rule, 3200L)
        rule.onNodeWithTag("control_explain_sheet_hideinlandscape").assertIsDisplayed()
        ScreensCommon.captureScreen("082a_hide_in_landscape_off")
    }

    @Test
    fun p082b_hide_when_offline_on() = launchSettings {
        FloatingBubbleManager.setHideWhenOffline(ScreensCommon.app(), true)
        ScreensCommon.settle(rule, 400L)
        rule.onNodeWithTag("hide_when_offline_row").performClick()
        ScreensCommon.settle(rule, 3200L)
        rule.onNodeWithTag("control_explain_sheet_hidewhenoffline").assertIsDisplayed()
        ScreensCommon.captureScreen("082b_hide_when_offline_on")
    }

    @Test
    fun p082b_hide_when_offline_off() = launchSettings {
        FloatingBubbleManager.setHideWhenOffline(ScreensCommon.app(), false)
        ScreensCommon.settle(rule, 400L)
        rule.onNodeWithTag("hide_when_offline_row").performClick()
        ScreensCommon.settle(rule, 3200L)
        rule.onNodeWithTag("control_explain_sheet_hidewhenoffline").assertIsDisplayed()
        ScreensCommon.captureScreen("082b_hide_when_offline_off")
    }

    @Test
    fun p083_pixel_glow_on() = launchSettings {
        FloatingBubbleManager.setPixelGlowStartAboveKeyboard(ScreensCommon.app(), true)
        ScreensCommon.settle(rule, 400L)
        rule.onNodeWithTag("pixel_glow_start_above_keyboard_row").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("control_explain_sheet_pixelglow").assertIsDisplayed()
        ScreensCommon.captureScreen("083_pixel_glow_on")
    }

    @Test
    fun p084_pixel_glow_off() = launchSettings {
        FloatingBubbleManager.setPixelGlowStartAboveKeyboard(ScreensCommon.app(), false)
        ScreensCommon.settle(rule, 400L)
        rule.onNodeWithTag("pixel_glow_start_above_keyboard_row").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("control_explain_sheet_pixelglow").assertIsDisplayed()
        ScreensCommon.captureScreen("084_pixel_glow_off")
    }

    @Test
    fun p085_keep_working() = launchSettings {
        rule.onNodeWithTag("settings_keep_awake_row").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("screen_keep_awake").assertIsDisplayed()
        ScreensCommon.captureScreen("085_keep_working")
    }

    @Test
    fun p086_keep_working_events() = launchSettings {
        rule.onNodeWithTag("settings_keep_awake_row").performClick()
        ScreensCommon.settle(rule, 1000L)
        scrollDown("screen_keep_awake", times = 2)
        rule.onNodeWithText("No restarts so far", substring = true).performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithText("Recent bubble events").assertIsDisplayed()
        ScreensCommon.captureScreen("086_keep_working_events")
    }

    private fun openDiagnostics() {
        scrollDown("app_settings_screen", times = 2)
        rule.onNodeWithTag("settings_diagnostics_row").performClick()
        ScreensCommon.settle(rule, 1200L)
    }

    @Test
    fun p087_diagnostics() = launchSettings(seedTelemetry = true) {
        openDiagnostics()
        rule.onNodeWithTag("diagnostics_screen").assertIsDisplayed()
        ScreensCommon.captureScreen("087_diagnostics")
    }

    @Test
    fun p088_diagnostics_save() = launchSettings(seedTelemetry = true) {
        openDiagnostics()
        scrollDown("diagnostics_screen", times = 2)
        rule.onNodeWithTag("diagnostics_save_sheet_button").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("diagnostics_download_button").assertIsDisplayed()
        ScreensCommon.captureScreen("088_diagnostics_save")
    }

    @Test
    fun p089_diagnostics_talk() = launchSettings(seedTelemetry = true) {
        openDiagnostics()
        scrollDown("diagnostics_screen", times = 3)
        rule.onAllNodesWithText("Live \u00B7", substring = true).onFirst().performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithText("Text ready in").assertIsDisplayed()
        ScreensCommon.captureScreen("089_diagnostics_talk")
    }

    @Test
    fun p090_diagnostics_clear_ask() = launchSettings(seedTelemetry = true) {
        openDiagnostics()
        scrollDown("diagnostics_screen", times = 2)
        rule.onNodeWithTag("diagnostics_clear_button").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("diagnostics_clear_dialog").assertIsDisplayed()
        ScreensCommon.captureScreen("090_diagnostics_clear_ask")
    }

    @Test
    fun p091_voice_practice() = launchSettings {
        rule.onNodeWithTag("settings_voice_practice_row").performScrollTo().performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("onboarding_sandbox_screen").assertIsDisplayed()
        ScreensCommon.captureScreen("091_voice_practice")
    }

    @Test
    fun p092_voice_practice_talking() = launchSettings {
        Shadows.shadowOf(ScreensCommon.app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        rule.onNodeWithTag("settings_voice_practice_row").performScrollTo().performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("sandbox_native_input").performClick()
        ScreensCommon.settle(rule, 800L)
        rule.onNodeWithTag("onboarding_docked_bubble").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("onboarding_floating_container").assertIsDisplayed()
        ScreensCommon.captureScreen("092_voice_practice_talking")
    }

    @Test
    fun p093_practice_skip_ask() = launchSettings {
        rule.onNodeWithTag("settings_voice_practice_row").performScrollTo().performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("btn_sandbox_skip").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithText("Skip practice?").assertIsDisplayed()
        ScreensCommon.captureScreen("093_practice_skip_ask")
    }

    @Test
    fun p094_highlight_practice() = launchSettings {
        rule.onNodeWithTag("settings_telescope_practice_row").performScrollTo().performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("onboarding_telescope_practice_screen").assertIsDisplayed()
        ScreensCommon.captureScreen("094_highlight_practice")
    }

    @Test
    fun p095_highlight_practice_done() = launchSettings {
        rule.onNodeWithTag("settings_telescope_practice_row").performScrollTo().performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("btn_telescope_tap_try").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithText("Highlighted").assertIsDisplayed()
        ScreensCommon.captureScreen("095_highlight_practice_done")
    }

    @Test
    fun p096_typing_permission() = launchSettings {
        rule.onNodeWithTag("settings_keep_awake_row").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("keep_awake_row_accessibility").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("accessibility_disclosure_sheet").assertIsDisplayed()
        ScreensCommon.captureScreen("096_typing_permission")
    }

    @Test
    fun p097_welcome_key_step() {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        scenario.use {
            rule.mainClock.autoAdvance = false
            scenario.onActivity { act ->
                act.setContentView(
                    ComposeView(act).apply {
                        setContent {
                            ScreensCommon.ThemeBox {
                                ApiKeyStepStage(
                                    status = ChecklistStatus.NEEDS_ACTION,
                                    isVerifying = false,
                                    apiKeyErrorReason = "",
                                    autoKeyState = AutoKeySessionUiState(),
                                    pasteFeedback = "",
                                    completedSteps = setOf(0, 1, 2),
                                    onGetKey = {},
                                    onStopAutoKey = {},
                                    onPasteKey = {},
                                    onClose = {}
                                )
                            }
                        }
                    }
                )
            }
            ScreensCommon.settle(rule, 1500L)
            rule.onNodeWithText("Paste key", substring = true).assertIsDisplayed()
            ScreensCommon.captureScreen("097_welcome_key_step")
        }
    }
}
