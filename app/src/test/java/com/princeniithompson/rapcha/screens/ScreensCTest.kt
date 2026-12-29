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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.MainActivity
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.ui.screens.ConfirmDeleteItemDialog
import com.princeniithompson.rapcha.ui.screens.IconEmojiPickerDialog
import com.princeniithompson.rapcha.ui.screens.ItemEditorModalDialog
import com.princeniithompson.rapcha.ui.screens.ModulesScreen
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
class ScreensCTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    @Before
    fun setUp() {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
    }

    private fun launchModules(
        seedOwn: Boolean = true,
        turnOwnOff: Boolean = false,
        block: () -> Unit
    ) {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        ScreensCommon.seedStats()
        ScreensCommon.seedUsage()
        if (seedOwn) {
            ScreensCommon.seedOwnModule()
            if (turnOwnOff) {
                val own = ToneRepository.modules.value.firstOrNull { !it.isBuiltIn }
                if (own != null) ToneRepository.setModuleEnabled(own.id, false)
            }
        }
        rule.mainClock.autoAdvance = false
        val intent = Intent(ApplicationProvider.getApplicationContext<Application>(), MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).use {
            ScreensCommon.settle(rule, 1500L)
            rule.onNodeWithTag("nav_tab_modules").performClick()
            ScreensCommon.settle(rule, 1200L)
            block()
        }
    }

    @Test
    fun p028_modules() = launchModules {
        rule.onNodeWithTag("modules_screen").assertIsDisplayed()
        ScreensCommon.captureScreen("028_modules")
    }

    @Test
    fun p029_module_grammar() = launchModules {
        rule.onNodeWithText("Grammar").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("module_inspector_card").assertIsDisplayed()
        ScreensCommon.captureScreen("029_module_grammar")
    }

    @Test
    fun p030_module_translate() = launchModules {
        rule.onNodeWithText("Translate").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("module_inspector_card").assertIsDisplayed()
        ScreensCommon.captureScreen("030_module_translate")
    }

    @Test
    fun p031_module_reply() = launchModules {
        rule.onNodeWithText("Reply").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("module_inspector_card").assertIsDisplayed()
        ScreensCommon.captureScreen("031_module_reply")
    }

    @Test
    fun p032_module_tone() = launchModules {
        rule.onNodeWithText("Tone").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("module_inspector_card").assertIsDisplayed()
        ScreensCommon.captureScreen("032_module_tone")
    }

    @Test
    fun p033_module_own() = launchModules {
        rule.onNodeWithText(ScreensCommon.OWN_MODULE_NAME).performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("inspector_edit_button").assertIsDisplayed()
        ScreensCommon.captureScreen("033_module_own")
    }

    @Test
    fun p034_module_off() = launchModules(turnOwnOff = true) {
        rule.onNodeWithText(ScreensCommon.OWN_MODULE_NAME).performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("module_inspector_card").assertIsDisplayed()
        ScreensCommon.captureScreen("034_module_off")
    }

    @Test
    fun p035_module_new() = launchModules {
        rule.onNodeWithTag("create_new_module_button").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithTag("item_editor_dialog").assertIsDisplayed()
        ScreensCommon.captureScreen("035_module_new")
    }

    @Test
    fun p036_module_new_error() = launchModules {
        rule.onNodeWithTag("create_new_module_button").performClick()
        ScreensCommon.settle(rule, 900L)
        rule.onNodeWithTag("editor_save_button").performClick()
        ScreensCommon.settle(rule, 800L)
        rule.onNodeWithText("Type a name first").assertIsDisplayed()
        ScreensCommon.captureScreen("036_module_new_error")
    }

    private fun showModuleDialogDirect(
        name: String,
        assertCheck: () -> Unit,
        dialogContent: @androidx.compose.runtime.Composable () -> Unit
    ) {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        ToneRepository.init(ScreensCommon.app())
        ScreensCommon.seedOwnModule()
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
                                    dialogContent()
                                }
                            }
                        }
                    }
                )
            }
            ScreensCommon.settle(rule, 1500L)
            assertCheck()
            ScreensCommon.captureScreen(name)
        }
    }

    @Test
    fun p037_module_edit() = showModuleDialogDirect(
        name = "037_module_edit",
        assertCheck = { rule.onNodeWithText("Edit module").assertIsDisplayed() }
    ) {
        ItemEditorModalDialog(
            title = "Edit module",
            bodyLabel = "What should it do?",
            bodyPlaceholder = "Like: Add emojis to my text",
            bodyRequired = true,
            initialName = ScreensCommon.OWN_MODULE_NAME,
            initialBody = ScreensCommon.OWN_MODULE_BODY,
            showIconPicker = true,
            confirmLabel = "Save",
            isDuplicateName = { false },
            onDismiss = {},
            onConfirm = { _, _, _, _, _ -> }
        )
    }

    @Test
    fun p038_module_delete_ask() = showModuleDialogDirect(
        name = "038_module_delete_ask",
        assertCheck = { rule.onNodeWithTag("confirm_delete_button").assertIsDisplayed() }
    ) {
        ConfirmDeleteItemDialog(
            itemType = "module",
            itemName = ScreensCommon.OWN_MODULE_NAME,
            onDismiss = {},
            onConfirm = {}
        )
    }

    private fun showPickerDirect(
        name: String,
        initialIconKey: String,
        initialEmoji: String,
        assertTag: String
    ) {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        ToneRepository.init(ScreensCommon.app())
        ScreensCommon.seedOwnModule()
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
                                        initialEmoji = initialEmoji,
                                        initialIconKey = initialIconKey,
                                        initialColorKey = "blue",
                                        onDismiss = {},
                                        onClear = {},
                                        onSelectEmoji = {},
                                        onSelectIcon = { _, _ -> },
                                        showFlagsTab = false,
                                        showIconsTab = true
                                    )
                                }
                            }
                        }
                    }
                )
            }
            ScreensCommon.settle(rule, 1500L)
            rule.onNodeWithTag(assertTag).assertIsDisplayed()
            ScreensCommon.captureScreen(name)
        }
    }

    @Test
    fun p039_picker_icons() = showPickerDirect(
        name = "039_picker_icons",
        initialIconKey = "auto_awesome",
        initialEmoji = "",
        assertTag = "icon_picker_tab_icon"
    )

    @Test
    fun p040_picker_emoji() = showPickerDirect(
        name = "040_picker_emoji",
        initialIconKey = "",
        initialEmoji = "\u2728",
        assertTag = "icon_picker_tab_emoji"
    )
}
