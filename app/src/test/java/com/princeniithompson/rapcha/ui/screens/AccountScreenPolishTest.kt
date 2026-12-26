package com.princeniithompson.rapcha.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.data.DictationStats
import com.princeniithompson.rapcha.ui.expressive.KeyTry
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class AccountScreenPolishTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `key hero card polish holds in light mode without email`() {
        verifyKeyHeroCardPolish(darkTheme = false)
    }

    @Test
    fun `key hero card polish holds in dark mode without email`() {
        verifyKeyHeroCardPolish(darkTheme = true)
    }

    private fun verifyKeyHeroCardPolish(darkTheme: Boolean) {
        composeRule.setContent {
            MyApplicationTheme(darkTheme = darkTheme, dynamicColor = false) {
                Box(modifier = Modifier.requiredSize(width = 360.dp, height = 800.dp)) {
                    AccountScreen(
                        apiKey = "AIzaSyTestKey1234567890ABCDEFGHIJKLMNOP",
                        apiKeyConfigured = true,
                        signedInEmail = "very.long.email.address@example.com",
                        isProvisioning = false,
                        isApiKeyVerified = true,
                        apiKeyErrorReason = "",
                        totals = DictationStats.Totals(words = 33790L, seconds = 13982L),
                        onBack = {},
                        onSaveApiKey = {},
                        onDisconnectAccount = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("account_key_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("account_key_status_dot", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Your API key works").assertIsDisplayed()
        composeRule.onNodeWithText("AIza...MNOP").assertIsDisplayed()
        composeRule.onNodeWithText("very.long.email.address@example.com").assertDoesNotExist()
        composeRule.onNodeWithTag("account_stats_row").assertDoesNotExist()

        composeRule.onNodeWithTag("api_key_auto_beta_button").assertIsDisplayed()
        composeRule.onNodeWithTag("api_key_beta_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("api_key_manual_button").assertIsDisplayed()
    }

    @Test
    fun `saved unverified key shows saved not works`() {
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, dynamicColor = false) {
                Box(modifier = Modifier.requiredSize(width = 360.dp, height = 800.dp)) {
                    AccountScreen(
                        apiKey = "AIzaSyTestKey1234567890ABCDEFGHIJKLMNOP",
                        apiKeyConfigured = true,
                        isApiKeyVerified = false,
                        apiKeyErrorReason = "",
                        onBack = {},
                        onSaveApiKey = {},
                        onDisconnectAccount = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Your API key is saved").assertIsDisplayed()
        composeRule.onNodeWithText("Your API key works").assertDoesNotExist()
        composeRule.onNodeWithTag("account_key_status_dot", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `tapping Automatic opens sheet without starting and Start starts once`() {
        var starts = 0
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, dynamicColor = false) {
                Box(modifier = Modifier.requiredSize(width = 360.dp, height = 800.dp)) {
                    AccountScreen(
                        apiKey = "",
                        apiKeyConfigured = false,
                        onBack = {},
                        onSaveApiKey = {},
                        onDisconnectAccount = {},
                        onStartAutomaticBeta = { starts++ }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("api_key_auto_beta_button").performClick()
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()

        assertEquals(0, starts)
        composeRule.onNodeWithTag("api_key_automatic_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("api_key_auto_not_now_button").assertIsDisplayed()

        composeRule.onNodeWithTag("api_key_auto_start_button").performClick()
        composeRule.mainClock.advanceTimeBy(700L)
        composeRule.waitForIdle()

        assertEquals(1, starts)
        composeRule.onNodeWithTag("api_key_automatic_sheet").assertDoesNotExist()
    }

    @Test
    fun `tapping Manual shows both steps and wrong paste shows red line`() {
        composeRule.setContent {
            MyApplicationTheme(darkTheme = false, dynamicColor = false) {
                Box(modifier = Modifier.requiredSize(width = 360.dp, height = 800.dp)) {
                    AccountScreen(
                        apiKey = "",
                        apiKeyConfigured = false,
                        onBack = {},
                        onSaveApiKey = {},
                        onDisconnectAccount = {},
                        onPasteKeyResult = { KeyTry.NotAKey }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("api_key_manual_button").performClick()
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("api_key_manual_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("api_key_get_button").assertIsDisplayed()
        composeRule.onNodeWithTag("api_key_paste_button").assertIsDisplayed().performClick()
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("This is not an API key. Copy it again.").assertIsDisplayed()
    }

    @Test
    fun `clear key row and non-dismissible dialog work in light mode`() {
        verifyClearKeyRowAndDialog(darkTheme = false)
    }

    @Test
    fun `clear key row and non-dismissible dialog work in dark mode`() {
        verifyClearKeyRowAndDialog(darkTheme = true)
    }

    private fun verifyClearKeyRowAndDialog(darkTheme: Boolean) {
        var clearCount = 0
        composeRule.setContent {
            MyApplicationTheme(darkTheme = darkTheme, dynamicColor = false) {
                Box(modifier = Modifier.requiredSize(width = 360.dp, height = 800.dp)) {
                    AccountScreen(
                        apiKey = "AIzaSyTestKey1234567890ABCDEFGHIJKLMNOP",
                        apiKeyConfigured = true,
                        isProvisioning = false,
                        isApiKeyVerified = true,
                        apiKeyErrorReason = "",
                        totals = DictationStats.Totals(words = 33790L, seconds = 13982L),
                        onBack = {},
                        onSaveApiKey = {},
                        onDisconnectAccount = { clearCount++ }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Remove API key").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("account_sign_out_row").performScrollTo().performClick()
        composeRule.mainClock.advanceTimeBy(700L)
        composeRule.waitForIdle()
        assertEquals(0, clearCount)
        composeRule.onNodeWithTag("account_sign_out_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Remove your API key?").assertIsDisplayed()
        composeRule.onNodeWithText("Rapcha stops working until you add a new API key.").assertIsDisplayed()

        composeRule.onNodeWithTag("account_sign_out_cancel_button").performClick()
        composeRule.mainClock.advanceTimeBy(700L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("account_sign_out_dialog").assertDoesNotExist()
        assertEquals(0, clearCount)

        composeRule.onNodeWithTag("account_sign_out_row").performScrollTo().performClick()
        composeRule.mainClock.advanceTimeBy(700L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("account_sign_out_confirm_button").performClick()
        composeRule.mainClock.advanceTimeBy(2200L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("account_sign_out_dialog").assertDoesNotExist()
        assertEquals(1, clearCount)
        assertFalse(clearCount > 1)
    }
}
