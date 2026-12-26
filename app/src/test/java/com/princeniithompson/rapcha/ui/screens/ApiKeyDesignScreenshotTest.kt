package com.princeniithompson.rapcha.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.princeniithompson.rapcha.ui.expressive.AutomaticSheet
import com.princeniithompson.rapcha.ui.expressive.KeyTry
import com.princeniithompson.rapcha.ui.expressive.KeyWorkCard
import com.princeniithompson.rapcha.ui.expressive.KeyWorkOverlay
import com.princeniithompson.rapcha.ui.expressive.KeyWorkState
import com.princeniithompson.rapcha.ui.expressive.ManualSheet
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w320dp-h740dp-xhdpi")
class ApiKeyDesignScreenshotTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val shots = "/workspace/rapcha-apikey-shots"

    private fun show(dark: Boolean, fontScale: Float, content: @Composable () -> Unit) {
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                MyApplicationTheme(darkTheme = dark, dynamicColor = false) {
                    Surface(modifier = Modifier.fillMaxSize()) { content() }
                }
            }
        }
    }

    @Test
    fun key_work_state_never_goes_backwards() {
        val state = KeyWorkState()
        assertEquals(0, state.step)
        state.goTo(2)
        assertEquals(2, state.step)
        state.goTo(1)
        assertEquals(2, state.step)
        state.goTo(4)
        assertEquals(4, state.step)
        state.goTo(0)
        assertEquals(4, state.step)
    }

    @Test
    fun page_light_320_font_2_0() {
        show(dark = false, fontScale = 2.0f) {
            AccountScreen(
                apiKey = "AIzaSyTestKey1234567890ABCDEFGHIJKLMNOP",
                apiKeyConfigured = true,
                isApiKeyVerified = true,
                onBack = {},
                onSaveApiKey = {},
                onDisconnectAccount = {}
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Your API key works").assertIsDisplayed()
        rule.onNodeWithTag("api_key_auto_beta_button").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("api_key_manual_button").performScrollTo().assertIsDisplayed()
        rule.onRoot().captureRoboImage("$shots/page_light_320_2.0.png")
    }

    @Test
    fun page_dark_320_font_2_0() {
        show(dark = true, fontScale = 2.0f) {
            AccountScreen(
                apiKey = "",
                apiKeyConfigured = false,
                onBack = {},
                onSaveApiKey = {},
                onDisconnectAccount = {}
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("No API key yet").assertIsDisplayed()
        rule.onNodeWithTag("api_key_auto_beta_button").performScrollTo().assertIsDisplayed()
        rule.onRoot().captureRoboImage("$shots/page_dark_320_2.0.png")
    }

    @Test
    fun automatic_sheet_light_320_font_2_0() {
        show(dark = false, fontScale = 2.0f) {
            AutomaticSheet(onStart = {}, onDismiss = {})
        }
        rule.mainClock.advanceTimeBy(4000L)
        rule.waitForIdle()
        rule.onNodeWithTag("api_key_auto_not_now_button").assertIsDisplayed()
        rule.onNodeWithTag("api_key_auto_start_button").assertIsDisplayed()
        rule.onRoot().captureRoboImage("$shots/auto_sheet_light_320_2.0.png")
    }

    @Test
    fun automatic_sheet_dark_320_font_2_0() {
        show(dark = true, fontScale = 2.0f) {
            AutomaticSheet(onStart = {}, onDismiss = {})
        }
        rule.mainClock.advanceTimeBy(4000L)
        rule.waitForIdle()
        rule.onNodeWithTag("api_key_auto_start_button").assertIsDisplayed()
        rule.onRoot().captureRoboImage("$shots/auto_sheet_dark_320_2.0.png")
    }

    @Test
    fun manual_sheet_dark_320_font_2_0_wrong_key() {
        show(dark = true, fontScale = 2.0f) {
            ManualSheet(
                maskedKey = "",
                problem = "This is not an API key. Copy it again.",
                onGetKey = {},
                onPaste = { KeyTry.NotAKey },
                onType = { KeyTry.NotAKey },
                onDismiss = {}
            )
        }
        rule.mainClock.advanceTimeBy(400L)
        rule.waitForIdle()
        rule.onNodeWithTag("api_key_get_button").assertIsDisplayed()
        rule.onNodeWithTag("api_key_paste_button").assertIsDisplayed()
        rule.onRoot().captureRoboImage("$shots/manual_sheet_dark_320_2.0.png")
    }

    @Test
    fun work_card_working_dark_320_font_2_0() {
        val state = KeyWorkState().apply {
            goTo(1)
            cover = true
        }
        rule.mainClock.autoAdvance = false
        show(dark = true, fontScale = 2.0f) {
            KeyWorkOverlay(
                state = state,
                onStop = {},
                onWait = {},
                onManual = {}
            )
        }
        rule.mainClock.advanceTimeBy(700L)
        rule.onNodeWithTag("api_key_work_stop_button").assertIsDisplayed()
        rule.onRoot().captureRoboImage("$shots/work_card_dark_320_2.0.png")
    }

    @Test
    fun work_card_slow_light_320_font_2_0() {
        val state = KeyWorkState().apply {
            goTo(2)
            slow = true
        }
        show(dark = false, fontScale = 2.0f) {
            Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.BottomCenter) {
                KeyWorkCard(
                    state = state,
                    onStop = {},
                    onWait = {},
                    onManual = {}
                )
            }
        }
        rule.mainClock.advanceTimeBy(400L)
        rule.waitForIdle()
        rule.onNodeWithTag("api_key_work_wait_button").assertIsDisplayed()
        rule.onNodeWithTag("api_key_work_manual_button").assertIsDisplayed()
        rule.onRoot().captureRoboImage("$shots/work_slow_light_320_2.0.png")
    }

    @Test
    fun work_card_signin_dark_320_font_1_0() {
        val state = KeyWorkState().apply {
            goTo(1)
            signIn = true
        }
        show(dark = true, fontScale = 1.0f) {
            KeyWorkOverlay(
                state = state,
                onStop = {},
                onWait = {},
                onManual = {}
            )
        }
        rule.mainClock.advanceTimeBy(400L)
        rule.waitForIdle()
        rule.onNodeWithTag("api_key_work_stop_button").assertIsDisplayed()
        rule.onRoot().captureRoboImage("$shots/work_signin_dark_320_1.0.png")
    }
}
