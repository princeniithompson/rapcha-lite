package com.princeniithompson.rapcha.ui.screens

import android.app.Application
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.princeniithompson.rapcha.data.DictationStats
import com.princeniithompson.rapcha.data.RecentDictations
import com.princeniithompson.rapcha.data.ThemeRepository
import com.princeniithompson.rapcha.screens.ScreensCheckTest
import com.princeniithompson.rapcha.screens.ScreensCommon
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.service.floating.BubbleChromeStyle
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import java.io.File
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = ScreensCommon.QUALIFIERS)
class RingRulesScreenshotTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun ctx(): Application = ApplicationProvider.getApplicationContext()

    private fun outFile(name: String): String {
        val dir = File(ScreensCheckTest.resolveProjectRoot(), "docs/ring_rules_screens")
        dir.mkdirs()
        return File(dir, "$name.png").absolutePath
    }

    @Before
    fun setUp() {
        rule.mainClock.autoAdvance = false
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        ScreensCommon.seedTalks(3)
        ScreensCommon.seedStats()
        FloatingBubbleManager.setInternetOff(false)
        FloatingBubbleManager.setHideInLandscape(ctx(), true)
        FloatingBubbleManager.setHideWhenOffline(ctx(), true)
    }

    @After
    fun tearDown() {
        FloatingBubbleManager.setInternetOff(false)
    }

    private fun show(
        dark: Boolean,
        fontScale: Float,
        settleMs: Long = 1000L,
        content: @Composable () -> Unit
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        val app = ctx()
        val res = app.resources
        val cfg = Configuration(res.configuration).apply { this.fontScale = fontScale }
        @Suppress("DEPRECATION")
        res.updateConfiguration(cfg, res.displayMetrics)
        ThemeRepository.setDarkTheme(app, dark)
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                MyApplicationTheme(darkTheme = dark, dynamicColor = false) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        content()
                    }
                }
            }
        }
        ScreensCommon.settle(rule, settleMs)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun snap(name: String, fullScreen: Boolean = false) {
        if (fullScreen) {
            captureScreenRoboImage(outFile(name))
        } else {
            rule.onRoot().captureRoboImage(outFile(name))
        }
    }

    @Composable
    private fun SettingsHost(
        hideInLandscape: Boolean = true,
        hideWhenOffline: Boolean = true
    ) {
        AppSettingsScreen(
            hasOverlayPermission = true,
            isAccessibilityConnected = true,
            keepAwakeNeedsFix = false,
            onBack = {},
            onGrantOverlay = {},
            onTurnOnAccessibility = {},
            onOpenKeepAwake = {},
            onOpenWelcomeTour = {},
            isSmartMode = true,
            isBubbleEnabled = true,
            isAlwaysOnScreen = true,
            isHideInLandscape = hideInLandscape,
            isHideWhenOffline = hideWhenOffline,
            isPixelGlowStartAboveKeyboard = true
        )
    }

    @Composable
    private fun HomeHost() {
        HomeScreen(
            activeChrome = BubbleChromeStyle.ORIGINAL,
            onChooseChrome = {},
            totals = DictationStats.totals.value,
            recentItems = RecentDictations.items.value,
            keepAwakeNeedsFix = false,
            onOpenMenu = {},
            onOpenKeepAwake = {},
            autoScroll = false
        )
    }

    // 1. Settings with the six switches (Controls 2x3 grid)
    @Test fun s01_settings_light_100() {
        show(dark = false, fontScale = 1.0f, settleMs = 800L) { SettingsHost() }
        snap("01_settings_light_100")
    }

    @Test fun s02_settings_dark_100() {
        show(dark = true, fontScale = 1.0f, settleMs = 800L) { SettingsHost() }
        snap("02_settings_dark_100")
    }

    @Test fun s03_settings_light_200() {
        show(dark = false, fontScale = 2.0f, settleMs = 800L) { SettingsHost() }
        snap("03_settings_light_200")
    }

    @Test fun s04_settings_dark_200() {
        show(dark = true, fontScale = 2.0f, settleMs = 800L) { SettingsHost() }
        snap("04_settings_dark_200")
    }

    // 2. Sheet "Hide in landscape" (ON animation: 700+420+1500+420+1500 = 4540ms; OFF: 700+420+800 = 1920ms)
    @Test fun s05_landscape_on_mid_light_100() {
        show(dark = false, fontScale = 1.0f, settleMs = 600L) { SettingsHost(hideInLandscape = true) }
        rule.onNodeWithTag("hide_in_landscape_row").performClick()
        ScreensCommon.settle(rule, 3600L)
        snap("05_landscape_on_mid_light_100", fullScreen = true)
    }

    @Test fun s06_landscape_on_end_light_100() {
        show(dark = false, fontScale = 1.0f, settleMs = 600L) { SettingsHost(hideInLandscape = true) }
        rule.onNodeWithTag("hide_in_landscape_row").performClick()
        ScreensCommon.settle(rule, 6000L)
        snap("06_landscape_on_end_light_100", fullScreen = true)
    }

    @Test fun s07_landscape_on_end_dark_100() {
        show(dark = true, fontScale = 1.0f, settleMs = 600L) { SettingsHost(hideInLandscape = true) }
        rule.onNodeWithTag("hide_in_landscape_row").performClick()
        ScreensCommon.settle(rule, 6000L)
        snap("07_landscape_on_end_dark_100", fullScreen = true)
    }

    @Test fun s08_landscape_on_end_light_200() {
        show(dark = false, fontScale = 2.0f, settleMs = 600L) { SettingsHost(hideInLandscape = true) }
        rule.onNodeWithTag("hide_in_landscape_row").performClick()
        ScreensCommon.settle(rule, 6000L)
        snap("08_landscape_on_end_light_200", fullScreen = true)
    }

    @Test fun s09_landscape_off_end_light_100() {
        show(dark = false, fontScale = 1.0f, settleMs = 600L) { SettingsHost(hideInLandscape = false) }
        rule.onNodeWithTag("hide_in_landscape_row").performClick()
        ScreensCommon.settle(rule, 4800L)
        snap("09_landscape_off_end_light_100", fullScreen = true)
    }

    @Test fun s10_landscape_off_end_dark_100() {
        show(dark = true, fontScale = 1.0f, settleMs = 600L) { SettingsHost(hideInLandscape = false) }
        rule.onNodeWithTag("hide_in_landscape_row").performClick()
        ScreensCommon.settle(rule, 4800L)
        snap("10_landscape_off_end_dark_100", fullScreen = true)
    }

    @Test fun s11_landscape_off_end_dark_200() {
        show(dark = true, fontScale = 2.0f, settleMs = 600L) { SettingsHost(hideInLandscape = false) }
        rule.onNodeWithTag("hide_in_landscape_row").performClick()
        ScreensCommon.settle(rule, 4800L)
        snap("11_landscape_off_end_dark_200", fullScreen = true)
    }

    // 3. Sheet "Hide when internet is off" (ON: 600+500+1500+380 = 2980ms; OFF: 600+450+700 = 1750ms)
    @Test fun s12_offline_on_mid_light_100() {
        show(dark = false, fontScale = 1.0f, settleMs = 600L) { SettingsHost(hideWhenOffline = true) }
        rule.onNodeWithTag("hide_when_offline_row").performClick()
        ScreensCommon.settle(rule, 1800L)
        snap("12_offline_on_mid_light_100", fullScreen = true)
    }

    @Test fun s13_offline_on_end_light_100() {
        show(dark = false, fontScale = 1.0f, settleMs = 600L) { SettingsHost(hideWhenOffline = true) }
        rule.onNodeWithTag("hide_when_offline_row").performClick()
        ScreensCommon.settle(rule, 4500L)
        snap("13_offline_on_end_light_100", fullScreen = true)
    }

    @Test fun s14_offline_on_end_dark_100() {
        show(dark = true, fontScale = 1.0f, settleMs = 600L) { SettingsHost(hideWhenOffline = true) }
        rule.onNodeWithTag("hide_when_offline_row").performClick()
        ScreensCommon.settle(rule, 4500L)
        snap("14_offline_on_end_dark_100", fullScreen = true)
    }

    @Test fun s15_offline_on_end_light_200() {
        show(dark = false, fontScale = 2.0f, settleMs = 600L) { SettingsHost(hideWhenOffline = true) }
        rule.onNodeWithTag("hide_when_offline_row").performClick()
        ScreensCommon.settle(rule, 4500L)
        snap("15_offline_on_end_light_200", fullScreen = true)
    }

    @Test fun s16_offline_off_end_light_100() {
        show(dark = false, fontScale = 1.0f, settleMs = 600L) { SettingsHost(hideWhenOffline = false) }
        rule.onNodeWithTag("hide_when_offline_row").performClick()
        ScreensCommon.settle(rule, 4200L)
        snap("16_offline_off_end_light_100", fullScreen = true)
    }

    @Test fun s17_offline_off_end_dark_100() {
        show(dark = true, fontScale = 1.0f, settleMs = 600L) { SettingsHost(hideWhenOffline = false) }
        rule.onNodeWithTag("hide_when_offline_row").performClick()
        ScreensCommon.settle(rule, 4200L)
        snap("17_offline_off_end_dark_100", fullScreen = true)
    }

    @Test fun s18_offline_off_end_dark_200() {
        show(dark = true, fontScale = 2.0f, settleMs = 600L) { SettingsHost(hideWhenOffline = false) }
        rule.onNodeWithTag("hide_when_offline_row").performClick()
        ScreensCommon.settle(rule, 4200L)
        snap("18_offline_off_end_dark_200", fullScreen = true)
    }

    // 4. Home with "Internet is off" row
    @Test fun s19_home_internet_off_light_100() {
        FloatingBubbleManager.setHideWhenOffline(ctx(), true)
        FloatingBubbleManager.setInternetOff(true)
        show(dark = false, fontScale = 1.0f, settleMs = 600L) { HomeHost() }
        snap("19_home_internet_off_light_100")
    }

    @Test fun s20_home_internet_off_dark_100() {
        FloatingBubbleManager.setHideWhenOffline(ctx(), true)
        FloatingBubbleManager.setInternetOff(true)
        show(dark = true, fontScale = 1.0f, settleMs = 600L) { HomeHost() }
        snap("20_home_internet_off_dark_100")
    }

    @Test fun s21_home_internet_off_light_200() {
        FloatingBubbleManager.setHideWhenOffline(ctx(), true)
        FloatingBubbleManager.setInternetOff(true)
        show(dark = false, fontScale = 2.0f, settleMs = 600L) { HomeHost() }
        snap("21_home_internet_off_light_200")
    }

    @Test fun s22_home_internet_off_dark_200() {
        FloatingBubbleManager.setHideWhenOffline(ctx(), true)
        FloatingBubbleManager.setInternetOff(true)
        show(dark = true, fontScale = 2.0f, settleMs = 600L) { HomeHost() }
        snap("22_home_internet_off_dark_200")
    }
}
