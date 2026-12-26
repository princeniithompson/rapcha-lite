package com.princeniithompson.rapcha.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.princeniithompson.rapcha.data.ApiUsageRepository
import com.princeniithompson.rapcha.data.ApiUsageSnapshot
import com.princeniithompson.rapcha.service.floating.HomeCarouselPolicy
import com.princeniithompson.rapcha.ui.components.DrawerStandaloneUsageSection
import com.princeniithompson.rapcha.ui.screens.AppSettingsScreen
import com.princeniithompson.rapcha.ui.screens.DiagnosticsScreen
import com.princeniithompson.rapcha.ui.screens.UsageDetailsScreen
import com.princeniithompson.rapcha.ui.screens.UsageExplainKind
import com.princeniithompson.rapcha.ui.screens.UsageExplainSheet
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w360dp-h800dp-xhdpi")
class RapchaVideoJobsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val shots = System.getProperty("rapcha.shots.dir") ?: "/workspace/rapcha-video-jobs-shots"

    private fun show(fontScale: Float = 1.0f, dark: Boolean = false, content: @Composable () -> Unit) {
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
    fun home_idle_timer_is_9_5_seconds() {
        assertEquals(9_500L, HomeCarouselPolicy.IDLE_PAGE_MS)
    }

    @Test
    fun settings_single_tap_opens_popup_without_toggling_and_hints_removed() {
        var toggled: Boolean? = null
        show(fontScale = 1.0f, dark = true) {
            var smart by remember { mutableStateOf(true) }
            AppSettingsScreen(
                hasOverlayPermission = true,
                isAccessibilityConnected = true,
                keepAwakeNeedsFix = false,
                onBack = {},
                onGrantOverlay = {},
                onTurnOnAccessibility = {},
                onOpenKeepAwake = {},
                onOpenWelcomeTour = {},
                isSmartMode = smart,
                onSmartModeToggle = { smart = it; toggled = it }
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Tap to switch").assertDoesNotExist()
        rule.onNodeWithText("Hold to see how").assertDoesNotExist()

        rule.onNodeWithTag("smart_mode_switch")
            .performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()
        rule.mainClock.advanceTimeBy(200L)
        rule.waitForIdle()

        assertNull(toggled)
        rule.onNodeWithTag("control_explain_sheet_smartmode").assertIsDisplayed()
        rule.onNodeWithTag("control_explain_switch").assertIsOn().performClick()
        rule.waitForIdle()
        assertEquals(false, toggled)
        rule.onNodeWithTag("control_explain_switch").assertIsOff()
        rule.onRoot().captureRoboImage("$shots/settings_smart_popup_dark.png")
    }

    @Test
    fun settings_practice_dark_2_0_renders_cleanly() {
        show(fontScale = 2.0f, dark = true) {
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
        rule.waitForIdle()
        rule.onNodeWithTag("settings_voice_practice_row").performScrollTo().assertIsDisplayed()
        rule.onRoot().captureRoboImage("$shots/settings_practice_dark_2.0.png")
    }

    @Test
    fun today_page_shows_backup_and_opens_both_popups_with_no_switch() {
        show(fontScale = 1.0f, dark = true) {
            UsageDetailsScreen(onBack = {})
        }
        rule.waitForIdle()
        rule.onNodeWithText("Backup").assertIsDisplayed()
        rule.onNodeWithText("Offline").assertDoesNotExist()
        rule.onRoot().captureRoboImage("$shots/today_dark.png")

        rule.onNodeWithTag("usage_detail_bar_offline").performClick()
        rule.mainClock.advanceTimeBy(200L)
        rule.waitForIdle()
        rule.onNodeWithTag("usage_explain_sheet_backup").assertIsDisplayed()
        rule.onNodeWithText("10 seconds or more", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("control_explain_switch").assertDoesNotExist()
        rule.onRoot().captureRoboImage("$shots/usage_popup_backup_dark.png")
    }

    @Test
    fun today_modules_popup_font_2_0_light() {
        show(fontScale = 2.0f, dark = false) {
            UsageDetailsScreen(onBack = {})
        }
        rule.waitForIdle()
        rule.onNodeWithTag("usage_detail_bar_modules").performScrollTo().performClick()
        rule.mainClock.advanceTimeBy(200L)
        rule.waitForIdle()
        rule.onNodeWithTag("usage_explain_sheet_modules").assertIsDisplayed()
        rule.onNodeWithText("Translate, Reply or another module", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("control_explain_switch").assertDoesNotExist()
        rule.onRoot().captureRoboImage("$shots/usage_popup_modules_light_2.0.png")
    }

    @Test
    fun usage_explain_sheet_handles_unlimited() {
        val unlimited = ApiUsageSnapshot(
            pacificDayKey = "2026-12-25",
            modulesUsed = 12,
            modulesLimit = ApiUsageRepository.UNLIMITED_LIMIT,
            offlineUsed = 3,
            offlineLimit = ApiUsageRepository.UNLIMITED_LIMIT
        )
        show {
            UsageExplainSheet(
                kind = UsageExplainKind.Backup,
                usage = unlimited,
                localResetTime = "8:00 AM",
                onDismiss = {}
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Unlimited times a day.", substring = true).assertIsDisplayed()
    }

    @Test
    fun usage_explain_sheet_handles_used_up() {
        val usedUp = ApiUsageSnapshot(
            pacificDayKey = "2026-12-25",
            modulesUsed = 500,
            modulesLimit = 500,
            modulesRateLimited = true,
            offlineUsed = 25,
            offlineLimit = 25,
            offlineRateLimited = true
        )
        show {
            UsageExplainSheet(
                kind = UsageExplainKind.Modules,
                usage = usedUp,
                localResetTime = "8:00 AM",
                onDismiss = {}
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Comes back at 8:00 AM.", substring = true).assertIsDisplayed()
    }

    @Test
    fun drawer_shows_backup_not_offline() {
        show {
            DrawerStandaloneUsageSection(
                snapshot = ApiUsageSnapshot(
                    pacificDayKey = "2026-12-25",
                    modulesUsed = 5,
                    modulesLimit = 500,
                    offlineUsed = 1,
                    offlineLimit = 25
                ),
                onClick = {}
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Backup").assertIsDisplayed()
        rule.onNodeWithText("Offline").assertDoesNotExist()
    }

    @Test
    fun diagnostics_shows_backup_not_offline() {
        show {
            DiagnosticsScreen(onBack = {})
        }
        rule.waitForIdle()
        rule.onNodeWithText("Backup").assertIsDisplayed()
        rule.onNodeWithText("Offline").assertDoesNotExist()
    }

    @Test
    fun settings_tile_content_description_reflects_state() {
        show {
            AppSettingsScreen(
                hasOverlayPermission = true,
                isAccessibilityConnected = true,
                keepAwakeNeedsFix = false,
                onBack = {},
                onGrantOverlay = {},
                onTurnOnAccessibility = {},
                onOpenKeepAwake = {},
                onOpenWelcomeTour = {},
                isSmartMode = false,
                isBubbleEnabled = true
            )
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Smart mode, Off").assertIsDisplayed()
        rule.onNodeWithContentDescription("Voice ring, On").assertIsDisplayed()
    }
}
