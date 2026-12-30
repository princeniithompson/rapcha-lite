package com.princeniithompson.rapcha.ui

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.princeniithompson.rapcha.MainActivity
import com.princeniithompson.rapcha.data.OnboardingRepository
import com.princeniithompson.rapcha.data.ThemeRepository
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class MainActivityLaunchTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun mainActivity_launchesInLightTheme_andTogglesDarkThemeCleanly() {
        // Verify MainActivity starts cleanly (including onboarding if fresh) and transitions to Home + Drawer.
        rule.runOnIdle {
            OnboardingRepository.completeOnboarding()
            com.princeniithompson.rapcha.kitchen.KitchenLink.choose(rule.activity, false)
        }
        rule.waitForIdle()
        assertFalse(ThemeRepository.isDarkTheme.value)

        // Open the Hamburger menu drawer and navigate to Settings where Color mode tiles live.
        rule.onNodeWithTag("hamburger_menu_button").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("drawer_settings_row").performClick()
        rule.waitForIdle()

        rule.onNodeWithTag("color_mode_dark_tile", useUnmergedTree = true)
            .performScrollTo()
            .performClick()
        rule.waitForIdle()

        assertTrue(ThemeRepository.isDarkTheme.value)
        rule.onNodeWithTag("color_mode_dark_tile_check", useUnmergedTree = true).assertExists()

        // Switch back to Light theme via Light preview tile to verify reverse MaterialKolor transition.
        rule.onNodeWithTag("color_mode_light_tile", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertFalse(ThemeRepository.isDarkTheme.value)
        rule.onNodeWithTag("color_mode_light_tile_check", useUnmergedTree = true).assertExists()
    }

    @Test
    fun dynamicColorScheme_preservesRichTintedBackgroundAndContrastingCardsInLightAndDark() {
        val context = rule.activity
        val light = com.princeniithompson.rapcha.ui.theme.getAppDynamicColorScheme(context, darkTheme = false)
        val dark = com.princeniithompson.rapcha.ui.theme.getAppDynamicColorScheme(context, darkTheme = true)

        // Light mode: crisp pure-white cards floating over a noticeably tinted background.
        org.junit.Assert.assertEquals(androidx.compose.ui.graphics.Color.White, light.surface)
        org.junit.Assert.assertEquals(androidx.compose.ui.graphics.Color.White, light.surfaceContainerLowest)
        org.junit.Assert.assertNotEquals(androidx.compose.ui.graphics.Color.White, light.background)

        // Dark mode: ultra-deep tinted background with visibly lighter lifted cards.
        assertTrue(dark.background != dark.surfaceContainer)
        assertTrue(dark.surfaceContainer.luminance() > dark.background.luminance())
    }

    @Test
    fun hamburgerDrawer_showsStandaloneUsageLines_andOpensUsageAccountAndSettingsScreens() {
        rule.runOnIdle {
            OnboardingRepository.completeOnboarding()
            com.princeniithompson.rapcha.kitchen.KitchenLink.choose(rule.activity, false)
        }
        rule.waitForIdle()

        // Open Hamburger drawer
        rule.onNodeWithTag("hamburger_menu_button").performClick()
        rule.waitForIdle()

        // Verify Profile card (with avatar status dot) & standalone usage lines render cleanly
        rule.onNodeWithTag("drawer_profile_card").performScrollTo()
        rule.onNodeWithTag("drawer_avatar_status_dot", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("drawer_usage_section").performScrollTo()
        rule.onNodeWithTag("usage_bar_modules", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("usage_bar_offline", useUnmergedTree = true).assertExists()

        // Tap standalone usage section -> opens UsageDetailsScreen with full counts & no Paid badge on Free tier
        rule.onNodeWithTag("drawer_usage_section").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("usage_details_screen").assertExists()
        rule.onNodeWithTag("usage_details_card").assertExists()
        rule.onNodeWithTag("usage_reset_time").assertExists()
        rule.onNodeWithTag("usage_paid_badge").assertDoesNotExist()
        rule.onNodeWithTag("usage_details_back_button").performClick()
        rule.waitForIdle()

        // Re-open Hamburger drawer and tap Profile Card -> opens AccountScreen
        rule.onNodeWithTag("hamburger_menu_button").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("drawer_profile_card").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("account_screen").assertExists()
        rule.onNodeWithTag("account_paid_badge").assertDoesNotExist()
        rule.onNodeWithTag("account_back_button").performClick()
        rule.waitForIdle()

        // Re-open Hamburger drawer and tap pinned bottom Settings row -> opens AppSettingsScreen
        rule.onNodeWithTag("hamburger_menu_button").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("drawer_settings_row").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("app_settings_screen").assertExists()
        rule.onNodeWithTag("smart_mode_row").performScrollTo()
        rule.onNodeWithTag("floating_bubble_row").performScrollTo()
        rule.onNodeWithTag("always_on_screen_row").performScrollTo()
        rule.onNodeWithTag("color_mode_row").performScrollTo()
        rule.onNodeWithTag("settings_usage_row").assertDoesNotExist()
        rule.onNodeWithTag("settings_diagnostics_row").performScrollTo().assertExists()
        rule.onNodeWithTag("settings_welcome_tour_row").performScrollTo()
        rule.onNodeWithTag("app_settings_back_button").performClick()
        rule.waitForIdle()
    }
}
