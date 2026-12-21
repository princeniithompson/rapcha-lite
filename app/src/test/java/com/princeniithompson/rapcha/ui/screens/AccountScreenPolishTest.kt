package com.princeniithompson.rapcha.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.data.DictationStats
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

        // Key icon badge + masked preview + zero email anywhere on screen
        composeRule.onNodeWithTag("account_key_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("account_key_status_dot", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("AIza...MNOP").assertIsDisplayed()
        composeRule.onNodeWithText("very.long.email.address@example.com").assertDoesNotExist()

        // Divided stats row displays comma-formatted numbers + labels
        composeRule.onNodeWithTag("account_stats_row").assertIsDisplayed()
        composeRule.onNodeWithText("33,790").assertIsDisplayed()
        composeRule.onNodeWithText("Words").assertIsDisplayed()
        composeRule.onNodeWithText("145").assertIsDisplayed()
        composeRule.onNodeWithText("WPM").assertIsDisplayed()

        // Connection controls: Manual, Automatic (Beta), Paste
        composeRule.onNodeWithTag("api_key_manual_button").assertIsDisplayed()
        composeRule.onNodeWithTag("api_key_auto_beta_button").assertIsDisplayed()
        composeRule.onNodeWithTag("api_key_paste_button").assertIsDisplayed()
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

        composeRule.onNodeWithText("Clear key").performScrollTo().assertIsDisplayed()

        // Tapping Clear key opens confirmation dialog without clearing immediately
        composeRule.onNodeWithTag("account_sign_out_row").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(0, clearCount)
        composeRule.onNodeWithTag("account_sign_out_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Clear key?").assertIsDisplayed()
        composeRule.onNodeWithText("Your key will be removed.").assertIsDisplayed()

        // Warning icon is 40dp
        val iconBounds = composeRule.onNodeWithTag("account_sign_out_warning_icon", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals(40f, (iconBounds.right - iconBounds.left).value, 1.5f)
        assertEquals(40f, (iconBounds.bottom - iconBounds.top).value, 1.5f)

        // Cancel and Clear buttons are side by side, 48dp tall, 12dp gap
        val cancelBounds = composeRule.onNodeWithTag("account_sign_out_cancel_button").getUnclippedBoundsInRoot()
        val confirmBounds = composeRule.onNodeWithTag("account_sign_out_confirm_button").getUnclippedBoundsInRoot()
        assertEquals(48f, (cancelBounds.bottom - cancelBounds.top).value, 1.5f)
        assertEquals(48f, (confirmBounds.bottom - confirmBounds.top).value, 1.5f)
        assertEquals(12f, (confirmBounds.left - cancelBounds.right).value, 1.5f)

        // Cancel closes dialog without calling onDisconnectAccount
        composeRule.onNodeWithTag("account_sign_out_cancel_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("account_sign_out_dialog").assertDoesNotExist()
        assertEquals(0, clearCount)

        // Re-open and confirm Clear
        composeRule.onNodeWithTag("account_sign_out_row").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("account_sign_out_confirm_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("account_sign_out_dialog").assertDoesNotExist()
        assertEquals(1, clearCount)
        assertFalse(clearCount > 1)
    }
}
