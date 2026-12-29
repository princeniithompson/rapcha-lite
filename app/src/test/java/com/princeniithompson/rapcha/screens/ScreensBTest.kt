package com.princeniithompson.rapcha.screens

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.MainActivity
import com.princeniithompson.rapcha.data.CustomVocabularyRepository
import com.princeniithompson.rapcha.service.floating.FloatingNotificationManager
import org.json.JSONArray
import org.json.JSONObject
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
class ScreensBTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    @Before
    fun setUp() {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
    }

    private fun launchDictionary(
        seedSampleWords: Boolean = true,
        seedOldUnused: Boolean = false,
        extraSetup: () -> Unit = {},
        block: () -> Unit
    ) {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        ScreensCommon.seedStats()
        ScreensCommon.seedUsage()
        if (seedSampleWords) ScreensCommon.seedWords()
        if (seedOldUnused) seedOldUnusedWords()
        extraSetup()
        rule.mainClock.autoAdvance = false
        val intent = Intent(ApplicationProvider.getApplicationContext<Application>(), MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).use {
            ScreensCommon.settle(rule, 1500L)
            rule.onNodeWithTag("nav_tab_dictionary").performClick()
            ScreensCommon.settle(rule, 1200L)
            block()
        }
    }

    private fun seedOldUnusedWords() {
        val ctx = ScreensCommon.app()
        val oldTs = System.currentTimeMillis() - 75L * 24 * 60 * 60 * 1000L
        val oldWords = listOf("Accra", "Silver Potato")
        val terms = ScreensCommon.SAMPLE_WORDS
        val termsArr = JSONArray().apply { terms.forEach { put(it) } }
        val metaObj = JSONObject()
        terms.forEach { term ->
            val ts = if (term in oldWords) oldTs else System.currentTimeMillis()
            metaObj.put(
                term.lowercase(),
                JSONObject()
                    .put("term", term)
                    .put("addedTimestamp", ts)
                    .put("lastUsedTimestamp", ts)
                    .put("isKeepDismissed", false)
            )
        }
        ctx.getSharedPreferences("custom_vocabulary_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("vocabulary_terms", termsArr.toString())
            .putString("vocabulary_metadata_v2", metaObj.toString())
            .commit()
        CustomVocabularyRepository.clearForTest()
        CustomVocabularyRepository.init(ctx)
    }

    @Test
    fun p016_dictionary() = launchDictionary {
        rule.onNodeWithTag("dictionary_search_input").assertIsDisplayed()
        rule.onNodeWithText("Ama").assertIsDisplayed()
        ScreensCommon.captureScreen("016_dictionary")
    }

    @Test
    fun p017_dictionary_search() = launchDictionary {
        rule.onNodeWithTag("dictionary_search_input").performClick()
        rule.onNodeWithTag("dictionary_search_input").performTextInput("Am")
        ScreensCommon.settle(rule, 800L)
        rule.onNodeWithText("Ama").assertIsDisplayed()
        ScreensCommon.captureScreen("017_dictionary_search")
    }

    @Test
    fun p018_dictionary_search_nothing() = launchDictionary {
        rule.onNodeWithTag("dictionary_search_input").performClick()
        rule.onNodeWithTag("dictionary_search_input").performTextInput("zzzz")
        ScreensCommon.settle(rule, 800L)
        rule.onNodeWithText("No match").assertIsDisplayed()
        ScreensCommon.captureScreen("018_dictionary_search_nothing")
    }

    @Test
    fun p019_dictionary_empty() = launchDictionary(seedSampleWords = false) {
        rule.onNodeWithText("Your words").assertIsDisplayed()
        ScreensCommon.captureScreen("019_dictionary_empty")
    }

    @Test
    fun p020_dictionary_add() = launchDictionary {
        rule.onNodeWithTag("add_word_fab").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithTag("add_word_confirm_button").assertIsDisplayed()
        ScreensCommon.captureScreen("020_dictionary_add")
    }

    @Test
    fun p021_dictionary_add_error() = launchDictionary {
        rule.onNodeWithTag("add_word_fab").performClick()
        ScreensCommon.settle(rule, 1200L)
        rule.onNodeWithTag("add_word_confirm_button").performClick()
        ScreensCommon.settle(rule, 800L)
        rule.onNodeWithText("Type a word first").assertIsDisplayed()
        ScreensCommon.captureScreen("021_dictionary_add_error")
    }

    @Test
    fun p022_dictionary_edit() = launchDictionary {
        rule.onNodeWithText("Ama").performClick()
        ScreensCommon.settle(rule, 1500L)
        rule.onNodeWithText("Save").assertIsDisplayed()
        ScreensCommon.captureScreen("022_dictionary_edit")
    }

    @Test
    fun p023_dictionary_delete_ask() = launchDictionary {
        rule.onNodeWithText("Ama").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithText("Delete").performClick()
        ScreensCommon.settle(rule, 1000L)
        rule.onNodeWithText("Delete word?").assertIsDisplayed()
        ScreensCommon.captureScreen("023_dictionary_delete_ask")
    }

    @Test
    fun p024_dictionary_swipe_right() = launchDictionary {
        rule.onNodeWithText("Ama").performTouchInput {
            val start = Offset(centerX, centerY)
            down(start)
            moveBy(Offset(280f, 0f))
        }
        ScreensCommon.settle(rule, 400L)
        rule.onNodeWithText("Ama").assertIsDisplayed()
        ScreensCommon.captureScreen("024_dictionary_swipe_right")
    }

    @Test
    fun p025_dictionary_swipe_left() = launchDictionary {
        rule.onNodeWithText("Ama").performTouchInput {
            val start = Offset(centerX, centerY)
            down(start)
            moveBy(Offset(-280f, 0f))
        }
        ScreensCommon.settle(rule, 400L)
        rule.onNodeWithText("Ama").assertIsDisplayed()
        ScreensCommon.captureScreen("025_dictionary_swipe_left")
    }

    @Test
    fun p026_dictionary_not_used() = launchDictionary(seedOldUnused = true) {
        rule.onNodeWithTag("dictionary_cleanup_section").assertIsDisplayed()
        rule.onNodeWithText("Not used for 60 days").assertIsDisplayed()
        ScreensCommon.captureScreen("026_dictionary_not_used")
    }

    @Test
    fun p027_new_word_review() {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        ScreensCommon.seedStats()
        ScreensCommon.seedUsage()
        val candidate = ScreensCommon.sampleCandidate()
        CustomVocabularyRepository.enqueueCandidates(listOf(candidate))
        rule.mainClock.autoAdvance = false
        val intent = Intent(ApplicationProvider.getApplicationContext<Application>(), MainActivity::class.java).apply {
            putExtra(FloatingNotificationManager.EXTRA_OPEN_DESTINATION, FloatingNotificationManager.DEST_VOCAB_REVIEW)
            putExtra(FloatingNotificationManager.EXTRA_VOCAB_CANDIDATE_ID, candidate.id)
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            ScreensCommon.settle(rule, 1500L)
            rule.onNodeWithTag("vocabulary_review_screen").assertIsDisplayed()
            ScreensCommon.captureScreen("027_new_word_review")
        }
    }
}
