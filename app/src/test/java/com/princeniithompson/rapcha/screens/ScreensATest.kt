package com.princeniithompson.rapcha.screens

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.MainActivity
import com.princeniithompson.rapcha.data.CustomVocabularyRepository
import com.princeniithompson.rapcha.data.RecentDictations
import com.princeniithompson.rapcha.service.floating.BubbleChromeStyle
import com.princeniithompson.rapcha.ui.expressive.ResumeButton
import com.princeniithompson.rapcha.ui.screens.HomeScreen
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
class ScreensATest {

    @get:Rule
    val rule = createEmptyComposeRule()

    @Before
    fun setUp() {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
    }

    private fun launchHome(
        talksCount: Int = 3,
        validKey: Boolean = true,
        seedFailed: Boolean = false,
        seedCandidate: Boolean = false,
        block: () -> Unit
    ) {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = validKey)
        ScreensCommon.seedStats()
        ScreensCommon.seedUsage()
        if (talksCount > 0) ScreensCommon.seedTalks(talksCount)
        if (seedFailed) ScreensCommon.seedFailedTalks(3)
        if (seedCandidate) {
            CustomVocabularyRepository.enqueueCandidates(listOf(ScreensCommon.sampleCandidate()))
        }
        rule.mainClock.autoAdvance = false
        val intent = Intent(ApplicationProvider.getApplicationContext<Application>(), MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).use {
            ScreensCommon.settle(rule, 1500L)
            block()
        }
    }

    private fun stepCarousel(right: Boolean, steps: Int = 1, finalSettleMs: Long = 1500L) {
        repeat(steps) { idx ->
            rule.onNodeWithTag("home_carousel").performTouchInput {
                val x = if (right) width * 0.94f else width * 0.06f
                click(androidx.compose.ui.geometry.Offset(x, height * 0.45f))
            }
            ScreensCommon.settle(rule, if (idx == steps - 1) finalSettleMs else 900L)
        }
    }

    @Test
    fun p001_home() {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        scenario.use {
            rule.mainClock.autoAdvance = false
            scenario.onActivity { act ->
                act.setContentView(
                    androidx.compose.ui.platform.ComposeView(act).apply {
                        setContent {
                            ScreensCommon.ThemeBox {
                                HomeScreen(
                                    activeChrome = BubbleChromeStyle.ORIGINAL,
                                    onChooseChrome = {},
                                    totals = ScreensCommon.SAMPLE_TOTALS,
                                    recentItems = ScreensCommon.sampleItems(),
                                    keepAwakeNeedsFix = false,
                                    onOpenMenu = {},
                                    onOpenKeepAwake = {},
                                    autoScroll = false,
                                    initialPage = 0
                                )
                            }
                        }
                    }
                )
            }
            ScreensCommon.settle(rule, 1500L)
            rule.onNodeWithTag("home_screen").assertIsDisplayed()
            rule.onNodeWithText(ScreensCommon.TALK_1).assertIsDisplayed()
            ScreensCommon.captureScreen("001_home")
        }
    }

    @Test
    fun p002_home_card_mini() = launchHome {
        stepCarousel(right = true, steps = 1)
        rule.onNodeWithTag("bubble_page_mini", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Mini", useUnmergedTree = true).assertIsDisplayed()
        ScreensCommon.captureScreen("002_home_card_mini")
    }

    @Test
    fun p003_home_card_pixel_glow() = launchHome {
        stepCarousel(right = true, steps = 2)
        rule.onNodeWithTag("bubble_page_pixel_glow", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Pixel Glow", useUnmergedTree = true).assertIsDisplayed()
        ScreensCommon.captureScreen("003_home_card_pixel_glow")
    }

    @Test
    fun p004_home_card_words() = launchHome {
        stepCarousel(right = false, steps = 2, finalSettleMs = 2000L)
        rule.onNodeWithText("words you said", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("6,387", useUnmergedTree = true).assertIsDisplayed()
        ScreensCommon.captureScreen("004_home_card_words")
    }

    @Test
    fun p005_home_card_speed() = launchHome {
        stepCarousel(right = false, steps = 1, finalSettleMs = 2000L)
        rule.onNodeWithText("words in 1 minute", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("95", useUnmergedTree = true).assertIsDisplayed()
        ScreensCommon.captureScreen("005_home_card_speed")
    }

    @Test
    fun p006_home_history() = launchHome(talksCount = 12) {
        rule.onNodeWithTag("home_list").performScrollToIndex(6)
        ScreensCommon.settle(rule, 800L)
        rule.onNodeWithTag("home_screen").assertIsDisplayed()
        rule.onAllNodesWithText(ScreensCommon.TALK_2, useUnmergedTree = true).onFirst().assertIsDisplayed()
        ScreensCommon.captureScreen("006_home_history")
    }

    @Test
    fun p007_home_more_menu() = launchHome {
        rule.onAllNodesWithContentDescription("More options").onFirst().performClick()
        ScreensCommon.settle(rule, 800L)
        rule.onNodeWithText("Delete").assertIsDisplayed()
        ScreensCommon.captureScreen("007_home_more_menu")
    }

    @Test
    fun p008_home_delete_ask() = launchHome {
        rule.onAllNodesWithContentDescription("More options").onFirst().performClick()
        ScreensCommon.settle(rule, 800L)
        rule.onNodeWithText("Delete").performClick()
        ScreensCommon.settle(rule, 800L)
        rule.onNodeWithText("Delete this?").assertIsDisplayed()
        ScreensCommon.captureScreen("008_home_delete_ask")
    }

    @Test
    fun p009_home_deleted_message() = launchHome {
        rule.onAllNodesWithContentDescription("More options").onFirst().performClick()
        ScreensCommon.settle(rule, 600L)
        rule.onNodeWithText("Delete").performClick()
        ScreensCommon.settle(rule, 600L)
        rule.onNodeWithText("Delete").performClick()
        // Wait for AskFirstDialog's LongCookie animation to finish and RapchaSnackHost to pop in
        var shown = false
        for (i in 0 until 20) {
            ScreensCommon.settle(rule, 250L)
            shown = runCatching { rule.onNodeWithText("Deleted").assertIsDisplayed() }.isSuccess
            if (shown) break
        }
        rule.onNodeWithText("Deleted").assertIsDisplayed()
        ScreensCommon.settle(rule, 600L)
        ScreensCommon.captureScreen("009_home_deleted_message")
    }

    @Test
    fun p010_home_empty() = launchHome(talksCount = 0) {
        rule.onNodeWithTag("home_list").performScrollToIndex(2)
        ScreensCommon.settle(rule, 600L)
        rule.onNodeWithText("No dictations yet").assertIsDisplayed()
        ScreensCommon.captureScreen("010_home_empty")
    }

    @Test
    fun p011_home_failed_talks() = launchHome(seedFailed = true) {
        rule.onNodeWithTag("home_retry_dictation_card").assertIsDisplayed()
        rule.onNodeWithText("Failed talks").assertIsDisplayed()
        ScreensCommon.captureScreen("011_home_failed_talks")
    }

    @Test
    fun p012_home_resume() {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        scenario.use {
            rule.mainClock.autoAdvance = false
            scenario.onActivity { act ->
                act.setContentView(
                    androidx.compose.ui.platform.ComposeView(act).apply {
                        setContent {
                            ScreensCommon.ThemeBox {
                                Box(Modifier.fillMaxSize()) {
                                    HomeScreen(
                                        activeChrome = BubbleChromeStyle.ORIGINAL,
                                        onChooseChrome = {},
                                        totals = ScreensCommon.SAMPLE_TOTALS,
                                        recentItems = ScreensCommon.sampleItems(),
                                        keepAwakeNeedsFix = false,
                                        onOpenMenu = {},
                                        onOpenKeepAwake = {},
                                        autoScroll = false,
                                        initialPage = 0
                                    )
                                    ResumeButton(
                                        visible = true,
                                        onClick = {},
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(end = 16.dp, bottom = 16.dp)
                                    )
                                }
                            }
                        }
                    }
                )
            }
            ScreensCommon.settle(rule, 1500L)
            rule.onNodeWithTag("home_resume_button").assertIsDisplayed()
            ScreensCommon.captureScreen("012_home_resume")
        }
    }

    @Test
    fun p013_home_key_needed() = launchHome(validKey = false) {
        rule.onNodeWithTag("home_api_key_banner").assertIsDisplayed()
        ScreensCommon.captureScreen("013_home_key_needed")
    }

    @Test
    fun p014_home_needs_fix() = launchHome(validKey = true) {
        rule.onNodeWithTag("home_keep_awake_banner").assertIsDisplayed()
        ScreensCommon.captureScreen("014_home_needs_fix")
    }

    @Test
    fun p015_home_new_word() = launchHome(seedCandidate = true) {
        rule.onNodeWithTag("home_list").performScrollToIndex(2)
        ScreensCommon.settle(rule, 600L)
        rule.onNodeWithText("Yes").assertIsDisplayed()
        rule.onNodeWithText("Edit").assertIsDisplayed()
        rule.onNodeWithText("No").assertIsDisplayed()
        ScreensCommon.captureScreen("015_home_new_word")
    }
}
