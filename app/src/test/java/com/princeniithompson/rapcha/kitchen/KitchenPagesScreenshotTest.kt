package com.princeniithompson.rapcha.kitchen

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VolunteerActivism
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.princeniithompson.rapcha.data.DictationStats
import com.princeniithompson.rapcha.data.RecentDictations
import com.princeniithompson.rapcha.data.ThemeRepository
import com.princeniithompson.rapcha.screens.ScreensCheckTest
import com.princeniithompson.rapcha.screens.ScreensCommon
import com.princeniithompson.rapcha.service.floating.BubbleChromeStyle
import com.princeniithompson.rapcha.ui.expressive.LocalRapchaSnack
import com.princeniithompson.rapcha.ui.expressive.RapchaSnackHost
import com.princeniithompson.rapcha.ui.expressive.RapchaSnackState
import com.princeniithompson.rapcha.ui.screens.HomeScreen
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import java.io.File
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = ScreensCommon.QUALIFIERS)
class KitchenPagesScreenshotTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun ctx(): Application = ApplicationProvider.getApplicationContext()

    private fun outFile(name: String): String {
        val dir = File(ScreensCheckTest.resolveProjectRoot(), "docs/kitchen_screens")
        dir.mkdirs()
        return File(dir, "$name.png").absolutePath
    }

    @Before
    fun setUp() {
        rule.mainClock.autoAdvance = false
        val app = ctx()
        app.getSharedPreferences("rapcha_kitchen", Context.MODE_PRIVATE).edit().clear().commit()
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        ScreensCommon.seedTalks(3)
        ScreensCommon.seedStats()
    }

    private fun show(dark: Boolean, fontScale: Float, settleMs: Long = 3500L, content: @Composable () -> Unit) {
        org.robolectric.RuntimeEnvironment.setFontScale(fontScale)
        val app = ctx()
        val res = app.resources
        val cfg = android.content.res.Configuration(res.configuration).apply { this.fontScale = fontScale }
        @Suppress("DEPRECATION")
        res.updateConfiguration(cfg, res.displayMetrics)
        ThemeRepository.setDarkTheme(app, dark)
        rule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale)) {
                MyApplicationTheme(darkTheme = dark, dynamicColor = true) {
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

    @Suppress("UNCHECKED_CAST")
    private fun seedKitchenState(
        choice: KitchenChoice,
        lastSentAt: Long = 0L,
        problem: String = "",
        withNews: Boolean = false
    ) {
        val newsList = if (withNews) {
            listOf(
                KitchenNews(
                    id = "news_demo_1",
                    title = "Faster voice typing",
                    text = "Short pauses now stay together and finish cleanly.",
                    sentAt = "2026-12-30T14:00:00Z"
                )
            )
        } else {
            emptyList()
        }
        val field = KitchenLink::class.java.getDeclaredField("_state").apply { isAccessible = true }
        val flow = field.get(KitchenLink) as kotlinx.coroutines.flow.MutableStateFlow<KitchenState>
        flow.value = KitchenState(
            ready = true,
            choice = choice,
            lastSentAt = lastSentAt,
            problem = problem,
            news = newsList
        )
    }

    @Test fun q1_question_light_100() {
        show(dark = false, fontScale = 1.0f) { HelpImprovePage(onAnswer = {}, onLater = {}) }
        snap("01_question_light_100")
    }

    @Test fun q2_question_dark_100() {
        show(dark = true, fontScale = 1.0f) { HelpImprovePage(onAnswer = {}, onLater = {}) }
        snap("02_question_dark_100")
    }

    @Test fun q3_question_light_200() {
        show(dark = false, fontScale = 2.0f) { HelpImprovePage(onAnswer = {}, onLater = {}) }
        snap("03_question_light_200")
    }

    @Test fun q4_question_dark_200() {
        show(dark = true, fontScale = 2.0f) { HelpImprovePage(onAnswer = {}, onLater = {}) }
        snap("04_question_dark_200")
    }

    @Test fun w1_what_is_sent_light_100() {
        show(dark = false, fontScale = 1.0f, settleMs = 1500L) { WhatIsSentSheet(onDismiss = {}) }
        ScreensCommon.settle(rule, 1000L)
        snap("05_what_is_sent_light_100", fullScreen = true)
    }

    @Test fun w2_what_is_sent_dark_100() {
        show(dark = true, fontScale = 1.0f, settleMs = 1500L) { WhatIsSentSheet(onDismiss = {}) }
        ScreensCommon.settle(rule, 1000L)
        snap("06_what_is_sent_dark_100", fullScreen = true)
    }

    @Test fun w3_what_is_sent_light_200() {
        show(dark = false, fontScale = 2.0f, settleMs = 1500L) { WhatIsSentSheet(onDismiss = {}) }
        ScreensCommon.settle(rule, 1000L)
        snap("07_what_is_sent_light_200", fullScreen = true)
    }

    @Test fun h1_home_after_yes_light_100() {
        seedKitchenState(KitchenChoice.Yes, withNews = false)
        show(dark = false, fontScale = 1.0f, settleMs = 400L) {
            val snack = remember { RapchaSnackState() }
            LaunchedEffect(Unit) { snack.show("Thank you", Icons.Rounded.VolunteerActivism) }
            CompositionLocalProvider(LocalRapchaSnack provides snack) {
                Box(Modifier.fillMaxSize()) {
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
                    RapchaSnackHost(
                        state = snack,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)
                    )
                }
            }
        }
        snap("08_home_after_yes_light_100")
    }

    @Test fun h2_home_news_dark_100() {
        seedKitchenState(KitchenChoice.Yes, withNews = true)
        show(dark = true, fontScale = 1.0f, settleMs = 600L) {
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
        snap("09_home_news_dark_100")
    }

    @Test fun h3_home_news_light_200() {
        seedKitchenState(KitchenChoice.Yes, withNews = true)
        show(dark = false, fontScale = 2.0f, settleMs = 600L) {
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
        snap("10_home_news_light_200")
    }

    @Composable
    private fun SettingsRowBackdrop() {
        val c = MaterialTheme.colorScheme
        Box(
            Modifier.fillMaxSize().background(c.background).padding(16.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                HelpImproveRow(index = 0, count = 3)
            }
        }
    }

    @Test fun s1_settings_sheet_off_light_100() {
        seedKitchenState(KitchenChoice.No)
        show(dark = false, fontScale = 1.0f) { SettingsRowBackdrop() }
        rule.onNodeWithTag("settings_help_improve_row").performClick()
        ScreensCommon.settle(rule, 2000L)
        snap("11_settings_sheet_off_light_100", fullScreen = true)
    }

    @Test fun s2_settings_sheet_off_dark_100() {
        seedKitchenState(KitchenChoice.No)
        show(dark = true, fontScale = 1.0f) { SettingsRowBackdrop() }
        rule.onNodeWithTag("settings_help_improve_row").performClick()
        ScreensCommon.settle(rule, 2000L)
        snap("12_settings_sheet_off_dark_100", fullScreen = true)
    }

    @Test fun s3_settings_sheet_off_light_200() {
        seedKitchenState(KitchenChoice.No)
        show(dark = false, fontScale = 2.0f) { SettingsRowBackdrop() }
        rule.onNodeWithTag("settings_help_improve_row").performClick()
        ScreensCommon.settle(rule, 2000L)
        snap("13_settings_sheet_off_light_200", fullScreen = true)
    }

    @Test fun s4_settings_sheet_on_light_100() {
        seedKitchenState(KitchenChoice.Yes)
        show(dark = false, fontScale = 1.0f) { SettingsRowBackdrop() }
        rule.onNodeWithTag("settings_help_improve_row").performClick()
        ScreensCommon.settle(rule, 2400L)
        snap("14_settings_sheet_on_light_100", fullScreen = true)
    }

    @Test fun s5_settings_sheet_on_dark_100() {
        seedKitchenState(KitchenChoice.Yes)
        show(dark = true, fontScale = 1.0f) { SettingsRowBackdrop() }
        rule.onNodeWithTag("settings_help_improve_row").performClick()
        ScreensCommon.settle(rule, 2400L)
        snap("15_settings_sheet_on_dark_100", fullScreen = true)
    }

    @Test fun s6_settings_sheet_on_dark_200() {
        seedKitchenState(KitchenChoice.Yes)
        show(dark = true, fontScale = 2.0f) { SettingsRowBackdrop() }
        rule.onNodeWithTag("settings_help_improve_row").performClick()
        ScreensCommon.settle(rule, 2400L)
        snap("16_settings_sheet_on_dark_200", fullScreen = true)
    }
}
