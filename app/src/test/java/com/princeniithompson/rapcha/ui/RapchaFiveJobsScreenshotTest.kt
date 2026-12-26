package com.princeniithompson.rapcha.ui

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.princeniithompson.rapcha.core.DictationLanguageHint
import com.princeniithompson.rapcha.core.LanguageHintSetting
import com.princeniithompson.rapcha.data.DictationStats
import com.princeniithompson.rapcha.data.RecentDictations
import com.princeniithompson.rapcha.service.floating.BubbleChromeStyle
import com.princeniithompson.rapcha.service.floating.HomeCarouselPolicy
import com.princeniithompson.rapcha.ui.screens.AppSettingsScreen
import com.princeniithompson.rapcha.ui.screens.DiagnosticsScreen
import com.princeniithompson.rapcha.ui.screens.HomeScreen
import com.princeniithompson.rapcha.ui.screens.ItemEditorModalDialog
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshot + layout verification for the 5 jobs:
 * 1. Home cards (all 5: Original, Mini, Pixel Glow, WordsCard, SpeedCard)
 * 2. Diagnostics Share/Save/Clear buttons + wrapping "on this phone" line
 * 3. Settings (no Language section, equal heights for Controls, Look, Practice)
 * 4. Long pop-up (ItemEditorModalDialog) with sticky actions above scrolling content
 * 5. Saved UK/US language preference migrates cleanly to Auto
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w360dp-h800dp-xhdpi")
class RapchaFiveJobsScreenshotTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val shots = System.getProperty("rapcha.shots.dir") ?: "/workspace/rapcha-five-jobs-shots"

    private val sampleItems = listOf(
        RecentDictations.Item(1, "Running ten minutes late, start without me.", System.currentTimeMillis()),
        RecentDictations.Item(2, "Remember to send the invoice before Friday.", System.currentTimeMillis() - 60_000)
    )

    private fun show(fontScale: Float, dark: Boolean = false, content: @Composable () -> Unit) {
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                MyApplicationTheme(darkTheme = dark, dynamicColor = false) {
                    Surface(modifier = Modifier.fillMaxSize()) { content() }
                }
            }
        }
    }

    // ---- Job 1: Home cards (all 5) at 200% font + side-card tap rule ----

    @Test
    fun home_all_5_cards_font_2_0_light_360() {
        val pages = listOf(
            HomeCarouselPolicy.PAGE_WORDS_BUBBLE to "original",
            HomeCarouselPolicy.PAGE_MINI_BUBBLE to "mini",
            HomeCarouselPolicy.PAGE_PIXEL_GLOW_BUBBLE to "pixel_glow",
            HomeCarouselPolicy.PAGE_WORDS_SPOKEN to "words",
            HomeCarouselPolicy.PAGE_WPM to "speed"
        )
        val activePage = androidx.compose.runtime.mutableIntStateOf(pages.first().first)
        show(fontScale = 2.0f, dark = false) {
            androidx.compose.runtime.key(activePage.intValue) {
                HomeScreen(
                    activeChrome = BubbleChromeStyle.PIXEL_GLOW,
                    onChooseChrome = {},
                    totals = DictationStats.Totals(words = 6387, seconds = 4077),
                    recentItems = sampleItems,
                    keepAwakeNeedsFix = false,
                    onOpenMenu = {},
                    onOpenKeepAwake = {},
                    autoScroll = false,
                    initialPage = activePage.intValue
                )
            }
        }
        pages.forEach { (page, label) ->
            rule.runOnIdle { activePage.intValue = page }
            rule.waitForIdle()
            if (label == "words") {
                rule.onNodeWithContentDescription("words you said", substring = true).assertIsDisplayed()
            } else if (label == "speed") {
                rule.onNodeWithContentDescription("words in 1 minute", substring = true).assertIsDisplayed()
            }
            rule.onRoot().captureRoboImage("$shots/home_${label}_360_light_2.0.png")
        }
    }

    @Test
    @Config(sdk = [33], qualifiers = "w412dp-h915dp-xhdpi")
    fun home_all_5_cards_font_2_0_dark_412() {
        show(fontScale = 2.0f, dark = true) {
            HomeScreen(
                activeChrome = BubbleChromeStyle.PIXEL_GLOW,
                onChooseChrome = {},
                totals = DictationStats.Totals(words = 6387, seconds = 4077),
                recentItems = sampleItems,
                keepAwakeNeedsFix = false,
                onOpenMenu = {},
                onOpenKeepAwake = {},
                autoScroll = false,
                initialPage = HomeCarouselPolicy.PAGE_WPM
            )
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("words in 1 minute", substring = true).assertIsDisplayed()
        rule.onRoot().captureRoboImage("$shots/home_speed_412_dark_2.0.png")
    }

    @Test
    fun home_tapping_side_card_only_moves_it_to_middle() {
        var chosen: BubbleChromeStyle? = null
        show(fontScale = 1.0f, dark = false) {
            HomeScreen(
                activeChrome = BubbleChromeStyle.ORIGINAL,
                onChooseChrome = { chosen = it },
                totals = DictationStats.Totals(words = 1240, seconds = 600),
                recentItems = sampleItems,
                keepAwakeNeedsFix = false,
                onOpenMenu = {},
                onOpenKeepAwake = {},
                autoScroll = false,
                initialPage = HomeCarouselPolicy.PAGE_WORDS_BUBBLE
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("bubble_page_mini").performClick()
        rule.waitForIdle()
        // First tap brings Mini to the middle without choosing it.
        assertNull(chosen)
    }

    // ---- Job 2: Diagnostics at 200% font ----

    @Test
    fun diagnostics_font_2_0_light_360() {
        show(fontScale = 2.0f, dark = false) {
            DiagnosticsScreen(onBack = {})
        }
        rule.waitForIdle()
        rule.onNodeWithText("Share").assertIsDisplayed()
        rule.onNodeWithText("Save").assertIsDisplayed()
        rule.onNodeWithText("Clear").assertIsDisplayed()
        rule.onRoot().captureRoboImage("$shots/diagnostics_360_light_2.0.png")
    }

    @Test
    @Config(sdk = [33], qualifiers = "w412dp-h915dp-xhdpi")
    fun diagnostics_font_2_0_dark_412() {
        show(fontScale = 2.0f, dark = true) {
            DiagnosticsScreen(onBack = {})
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$shots/diagnostics_412_dark_2.0.png")
    }

    // ---- Job 4 + Job 5: Settings equal-height cards & Language removed ----

    @Test
    fun settings_font_2_0_light_360_no_language_and_equal_heights() {
        show(fontScale = 2.0f, dark = false) {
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
        rule.onNodeWithTag("language_hint_row").assertDoesNotExist()
        rule.onNodeWithTag("language_sample_row").assertDoesNotExist()

        val smartH = rule.onNodeWithTag("smart_mode_row").performScrollTo().fetchSemanticsNode().size.height
        val ringH = rule.onNodeWithTag("floating_bubble_row").fetchSemanticsNode().size.height
        val alwaysH = rule.onNodeWithTag("always_on_screen_row").fetchSemanticsNode().size.height
        val glowH = rule.onNodeWithTag("pixel_glow_start_above_keyboard_row").fetchSemanticsNode().size.height
        assertEquals(smartH, ringH)
        assertEquals(smartH, alwaysH)
        assertEquals(smartH, glowH)

        val lightH = rule.onNodeWithTag("color_mode_light_tile").performScrollTo().fetchSemanticsNode().size.height
        val darkH = rule.onNodeWithTag("color_mode_dark_tile").fetchSemanticsNode().size.height
        assertEquals(lightH, darkH)

        val voiceH = rule.onNodeWithTag("settings_voice_practice_row").performScrollTo().fetchSemanticsNode().size.height
        val highlightH = rule.onNodeWithTag("settings_telescope_practice_row").fetchSemanticsNode().size.height
        assertEquals(voiceH, highlightH)

        rule.onRoot().captureRoboImage("$shots/settings_360_light_2.0.png")
    }

    @Test
    @Config(sdk = [33], qualifiers = "w412dp-h915dp-xhdpi")
    fun settings_font_2_0_dark_412() {
        show(fontScale = 2.0f, dark = true) {
            AppSettingsScreen(
                hasOverlayPermission = true,
                isAccessibilityConnected = false,
                keepAwakeNeedsFix = true,
                onBack = {},
                onGrantOverlay = {},
                onTurnOnAccessibility = {},
                onOpenKeepAwake = {},
                onOpenWelcomeTour = {}
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("language_hint_row").assertDoesNotExist()
        rule.onRoot().captureRoboImage("$shots/settings_412_dark_2.0.png")
    }

    // ---- Job 3: Long pop-up with sticky actions at 200% font ----

    @Test
    fun long_popup_editor_font_2_0_360() {
        show(fontScale = 2.0f, dark = false) {
            ItemEditorModalDialog(
                title = "Edit module",
                bodyLabel = "What should it do?",
                bodyPlaceholder = "Explain what Rapcha should write",
                bodyRequired = true,
                initialName = "Work email",
                initialBody = "Rewrite spoken notes into a clear, short, polite work email with proper greeting and closing. Keep every name, date, and number exact.",
                confirmLabel = "Save",
                isDuplicateName = { false },
                onDismiss = {},
                onConfirm = { _, _, _, _, _ -> }
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Save").assertIsDisplayed()
        rule.onNodeWithText("Cancel").assertIsDisplayed()
        rule.onRoot().captureRoboImage("$shots/popup_editor_360_light_2.0.png")
    }

    // ---- Job 5: Migrates old UK/US preference to Auto ----

    @Test
    fun saved_uk_and_us_language_hints_migrate_to_auto() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val prefs = context.getSharedPreferences(LanguageHintSetting.PREFS, Context.MODE_PRIVATE)

        prefs.edit().putString(LanguageHintSetting.KEY, "en-GB").commit()
        assertEquals(DictationLanguageHint.AUTO, LanguageHintSetting.getSelected(context))
        assertEquals("auto", prefs.getString(LanguageHintSetting.KEY, null))

        prefs.edit().putString(LanguageHintSetting.KEY, "en-US").commit()
        assertEquals(DictationLanguageHint.AUTO, LanguageHintSetting.getSelected(context))
        assertEquals("auto", prefs.getString(LanguageHintSetting.KEY, null))
    }
}
