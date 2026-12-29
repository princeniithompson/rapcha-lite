package com.princeniithompson.rapcha.screens

import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.MainActivity
import com.princeniithompson.rapcha.data.ReplyPersonaRepository
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.ui.screens.ConfigureReplyScreen
import com.princeniithompson.rapcha.ui.screens.IconEmojiPickerDialog
import com.princeniithompson.rapcha.ui.screens.ModulesScreen
import com.princeniithompson.rapcha.ui.screens.ReplyPersonaSetupDialog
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
class ScreensDTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    @Before
    fun setUp() {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
    }

    private fun launchModulesSub(
        moduleLabel: String,
        configureButton: Boolean = true,
        seedAma: Boolean = false,
        amaWithReplies: Boolean = true,
        block: () -> Unit
    ) {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        ScreensCommon.seedStats()
        ScreensCommon.seedUsage()
        if (seedAma) ScreensCommon.seedAmaPersona(withReplies = amaWithReplies)
        rule.mainClock.autoAdvance = false
        val intent = Intent(ApplicationProvider.getApplicationContext<Application>(), MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).use {
            ScreensCommon.settle(rule, 1500L)
            rule.onNodeWithTag("nav_tab_modules").performClick()
            ScreensCommon.settle(rule, 1000L)
            rule.onNodeWithText(moduleLabel).performClick()
            ScreensCommon.settle(rule, 1000L)
            if (configureButton) {
                rule.onNodeWithTag("inspector_configure_button").performClick()
                ScreensCommon.settle(rule, 1200L)
            }
            block()
        }
    }

    @Test
    fun p041_tones() = launchModulesSub("Tone") {
        rule.onNodeWithTag("config_tone_screen").assertIsDisplayed()
        ScreensCommon.captureScreen("041_tones")
    }

    @Test
    fun p042_tone_sheet() = launchModulesSub("Tone") {
        rule.onNodeWithText("Friendly", substring = true).performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("config_tone_inspector_card").assertIsDisplayed()
        ScreensCommon.captureScreen("042_tone_sheet")
    }

    @Test
    fun p043_tone_new() = launchModulesSub("Tone") {
        rule.onNodeWithTag("config_tone_add_button").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("item_editor_dialog").assertIsDisplayed()
        ScreensCommon.captureScreen("043_tone_new")
    }

    @Test
    fun p044_languages() = launchModulesSub("Translate") {
        rule.onNodeWithTag("config_language_screen").assertIsDisplayed()
        ScreensCommon.captureScreen("044_languages")
    }

    @Test
    fun p045_language_sheet() = launchModulesSub("Translate") {
        rule.onNodeWithText("Spanish", substring = true).performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("config_language_inspector_card").assertIsDisplayed()
        ScreensCommon.captureScreen("045_language_sheet")
    }

    @Test
    fun p046_language_new() = launchModulesSub("Translate") {
        rule.onNodeWithTag("config_language_add_button").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("item_editor_dialog").assertIsDisplayed()
        ScreensCommon.captureScreen("046_language_new")
    }

    @Test
    fun p047_picker_flags() {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        ToneRepository.init(ScreensCommon.app())
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        scenario.use {
            rule.mainClock.autoAdvance = false
            scenario.onActivity { act ->
                act.setContentView(
                    ComposeView(act).apply {
                        setContent {
                            ScreensCommon.ThemeBox {
                                Box(Modifier.fillMaxSize()) {
                                    ModulesScreen(onOpenMenu = {})
                                    IconEmojiPickerDialog(
                                        initialEmoji = "",
                                        initialIconKey = "",
                                        initialColorKey = "",
                                        onDismiss = {},
                                        onClear = {},
                                        onSelectEmoji = {},
                                        onSelectIcon = { _, _ -> },
                                        showFlagsTab = true,
                                        showIconsTab = false
                                    )
                                }
                            }
                        }
                    }
                )
            }
            ScreensCommon.settle(rule, 1500L)
            rule.onNodeWithTag("icon_picker_tab_flags").assertIsDisplayed()
            ScreensCommon.captureScreen("047_picker_flags")
        }
    }

    @Test
    fun p048_replies() = launchModulesSub("Reply", seedAma = true) {
        rule.onNodeWithTag("config_reply_screen").assertIsDisplayed()
        ScreensCommon.captureScreen("048_replies")
    }

    @Test
    fun p049_reply_long_sheet() = launchModulesSub("Reply", seedAma = true) {
        rule.onNodeWithText("Long").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("config_reply_builtin_inspector").assertIsDisplayed()
        ScreensCommon.captureScreen("049_reply_long_sheet")
    }

    @Test
    fun p050_persona_new() = launchModulesSub("Reply", seedAma = false) {
        rule.onNodeWithTag("config_reply_add_button").performClick()
        ScreensCommon.settle(rule, 1000L)
        // Expand help if present
        runCatching {
            rule.onNodeWithText("How to export", substring = true, ignoreCase = true)
                .performScrollTo()
                .performClick()
            ScreensCommon.settle(rule, 700L)
        }
        rule.onNodeWithTag("reply_persona_setup_dialog").assertIsDisplayed()
        ScreensCommon.captureScreen("050_persona_new")
    }

    @Test
    fun p051_persona_sheet() = launchModulesSub("Reply", seedAma = true) {
        rule.onAllNodesWithText("Ama").onFirst().performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("config_reply_persona_inspector").assertIsDisplayed()
        ScreensCommon.captureScreen("051_persona_sheet")
    }

    @Test
    fun p052_persona_edit() {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        ScreensCommon.seedAmaPersona(withReplies = true)
        val ama = ReplyPersonaRepository.personas.value.first()
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        scenario.use {
            rule.mainClock.autoAdvance = false
            scenario.onActivity { act ->
                act.setContentView(
                    ComposeView(act).apply {
                        setContent {
                            ScreensCommon.ThemeBox {
                                Box(Modifier.fillMaxSize()) {
                                    ConfigureReplyScreen(
                                        onClose = {},
                                        onOpenPersonaHistory = {}
                                    )
                                    ReplyPersonaSetupDialog(
                                        existingPersona = ama,
                                        onDismiss = {},
                                        onSaved = {}
                                    )
                                }
                            }
                        }
                    }
                )
            }
            ScreensCommon.settle(rule, 1500L)
            rule.onNodeWithTag("reply_persona_setup_dialog").assertIsDisplayed()
            ScreensCommon.captureScreen("052_persona_edit")
        }
    }

    @Test
    fun p053_persona_history() = launchModulesSub("Reply", seedAma = true, amaWithReplies = true) {
        rule.onAllNodesWithText("Ama").onFirst().performClick()
        ScreensCommon.settle(rule, 900L)
        rule.onNodeWithTag("persona_open_history_button").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("persona_history_coach_screen").assertIsDisplayed()
        ScreensCommon.captureScreen("053_persona_history")
    }

    @Test
    fun p054_persona_history_empty() = launchModulesSub("Reply", seedAma = true, amaWithReplies = false) {
        rule.onAllNodesWithText("Ama").onFirst().performClick()
        ScreensCommon.settle(rule, 900L)
        rule.onNodeWithTag("persona_open_history_button").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithText("No replies yet").assertIsDisplayed()
        ScreensCommon.captureScreen("054_persona_history_empty")
    }

    @Test
    fun p055_persona_rules() = launchModulesSub("Reply", seedAma = true, amaWithReplies = true) {
        rule.onAllNodesWithText("Ama").onFirst().performClick()
        ScreensCommon.settle(rule, 900L)
        rule.onNodeWithTag("persona_open_history_button").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("persona_rules_badge_button").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithText("Rules").assertIsDisplayed()
        ScreensCommon.captureScreen("055_persona_rules")
    }
}
