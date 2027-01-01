package com.princeniithompson.rapcha.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.service.floating.BubbleChromeStyle
import com.princeniithompson.rapcha.service.floating.FloatingOverlayContent
import com.princeniithompson.rapcha.service.floating.SelectedMessageItem
import com.princeniithompson.rapcha.service.floating.TelescopeActionUiState
import com.princeniithompson.rapcha.service.floating.TelescopeMultiSelectUiState
import com.princeniithompson.rapcha.service.floating.TelescopeWorkspaceContent
import com.princeniithompson.rapcha.ui.components.overlay.PixelGlowOverlayPill
import com.princeniithompson.rapcha.ui.expressive.RetryPhase
import com.princeniithompson.rapcha.ui.expressive.RetryPill
import com.princeniithompson.rapcha.ui.expressive.RetryTalkList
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
class ScreensGTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    @Before
    fun setUp() {
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
    }

    private fun showOutside(
        name: String,
        settleMs: Long = 1500L,
        check: () -> Unit,
        content: @androidx.compose.runtime.Composable () -> Unit
    ) {
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        scenario.use {
            rule.mainClock.autoAdvance = false
            scenario.onActivity { act ->
                act.setContentView(
                    ComposeView(act).apply {
                        setContent {
                            ScreensCommon.ThemeBox(dark = false, bgColor = ScreensCommon.OUTSIDE_BG) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(
                                                    Color(0xFFE3EAF3),
                                                    Color(0xFFCCD9E8),
                                                    Color(0xFF9EB4CC)
                                                )
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    content()
                                }
                            }
                        }
                    }
                )
            }
            ScreensCommon.settle(rule, settleMs)
            check()
            ScreensCommon.captureScreen(name)
        }
    }

    private fun showBubble(
        name: String,
        expanded: Boolean,
        chrome: BubbleChromeStyle,
        check: () -> Unit
    ) = showOutside(name = name, check = check) {
        FloatingOverlayContent(
            recording = expanded,
            pendingFinalizing = false,
            isExpanded = expanded,
            isShrunk = false,
            isSnappedToRight = true,
            elapsedSeconds = 12,
            transcript = ScreensCommon.TALK_1,
            audioAmplitude = if (expanded) 0.55f else 0f,
            bubbleVisible = true,
            chrome = chrome,
            onRingClick = {},
            onCancelClick = {},
            onCompleteClick = {},
            onLongPressBubble = {},
            onDragStart = {},
            onDrag = { _, _ -> },
            onDragEnd = {}
        )
    }

    @Test
    fun p098_bubble_ring() = showBubble(
        name = "098_bubble_ring",
        expanded = false,
        chrome = BubbleChromeStyle.ORIGINAL,
        check = { rule.onNodeWithTag("collapsed_bubble").assertIsDisplayed() }
    )

    @Test
    fun p099_bubble_original() = showBubble(
        name = "099_bubble_original",
        expanded = true,
        chrome = BubbleChromeStyle.ORIGINAL,
        check = { rule.onNodeWithTag("words_complete_button").assertIsDisplayed() }
    )

    @Test
    fun p100_bubble_mini() = showBubble(
        name = "100_bubble_mini",
        expanded = true,
        chrome = BubbleChromeStyle.COMPACT,
        check = { rule.onNodeWithTag("compact_bar_complete_button").assertIsDisplayed() }
    )

    @Test
    fun p101_bubble_pixel_glow() = showOutside(
        name = "101_bubble_pixel_glow",
        settleMs = 800L,
        check = { rule.onNodeWithTag("pixel_glow_pill").assertIsDisplayed() }
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            PixelGlowOverlayPill(
                audioAmplitude = 0.55f,
                isDockedAboveKeyboard = false,
                isRecording = true,
                staticPreview = true,
                onKeyboardOrCancelClick = {},
                onCompleteClick = {}
            )
        }
    }

    private fun showRetryPill(
        name: String,
        phase: RetryPhase,
        count: Int = 3,
        problem: String = "No internet",
        assertText: String
    ) = showOutside(
        name = name,
        check = { rule.onNodeWithText(assertText, substring = true).assertIsDisplayed() }
    ) {
        RetryPill(
            phase = phase,
            count = count,
            problem = problem,
            onRetry = {},
            onSeeAll = {},
            onPaste = {}
        )
    }

    @Test
    fun p102_retry() = showRetryPill("102_retry", RetryPhase.Failed, count = 3, assertText = "Retry")

    @Test
    fun p103_retry_typing() = showRetryPill("103_retry_typing", RetryPhase.Typing, count = 3, assertText = "Typing")

    @Test
    fun p104_retry_problem() = showRetryPill("104_retry_problem", RetryPhase.Problem, count = 1, problem = "No internet", assertText = "No internet")

    @Test
    fun p105_retry_paste() = showRetryPill("105_retry_paste", RetryPhase.Ready, count = 1, assertText = "Paste")

    @Test
    fun p106_retry_list() {
        ScreensCommon.seedFailedTalks(3)
        showOutside(
            name = "106_retry_list",
            check = { rule.onNodeWithText("3 failed talks").assertIsDisplayed() }
        ) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                RetryTalkList(
                    maxRowsHeight = 420.dp,
                    onClose = {},
                    onPaste = { _, _ -> },
                    onAllGone = {}
                )
            }
        }
    }

    private fun showTelescope(name: String, state: TelescopeActionUiState, check: () -> Unit) {
        ToneRepository.init(ScreensCommon.app())
        showOutside(name = name, check = check) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                TelescopeWorkspaceContent(
                    state = state,
                    enabledModules = ToneRepository.modules.value.filter { it.enabled },
                    enabledLanguages = ToneRepository.languages.value.filter { it.enabled },
                    enabledTones = ToneRepository.tones.value.filter { it.enabled },
                    onSelectModule = {},
                    onSelectLanguage = {},
                    onSelectReplyLength = {},
                    onSelectTone = {},
                    onCloseCard = {},
                    onCopyResult = {},
                    onRetry = {},
                    onInsertResult = {}
                )
            }
        }
    }

    @Test
    fun p107_highlight_bar() = showTelescope(
        name = "107_highlight_bar",
        state = TelescopeActionUiState(sourceText = ScreensCommon.TALK_1),
        check = { rule.onNodeWithTag("telescope_action_workspace").assertIsDisplayed() }
    )

    @Test
    fun p108_highlight_loading() = showTelescope(
        name = "108_highlight_loading",
        state = TelescopeActionUiState(
            sourceText = ScreensCommon.TALK_1,
            activeModuleId = ToneRepository.MODULE_GRAMMAR,
            cardTitle = "Grammar",
            isLoading = true
        ),
        check = { rule.onNodeWithTag("telescope_action_workspace").assertIsDisplayed() }
    )

    @Test
    fun p109_highlight_result() = showTelescope(
        name = "109_highlight_result",
        state = TelescopeActionUiState(
            sourceText = ScreensCommon.TALK_1,
            activeModuleId = ToneRepository.MODULE_GRAMMAR,
            cardTitle = "Grammar",
            isLoading = false,
            resultText = "Running ten minutes late. Please start without me."
        ),
        check = { rule.onNodeWithText("Running ten minutes late. Please start without me.").assertIsDisplayed() }
    )

    @Test
    fun p110_highlight_select_many() = showOutside(
        name = "110_highlight_select_many",
        check = { rule.onNodeWithTag("multiselect_selected_list_card").assertIsDisplayed() }
    ) {
        ToneRepository.init(ScreensCommon.app())
        val items = listOf(
            SelectedMessageItem("1", ScreensCommon.TALK_1, "talk1", 0),
            SelectedMessageItem("2", ScreensCommon.TALK_2, "talk2", 0),
            SelectedMessageItem("3", ScreensCommon.TALK_3, "talk3", 0)
        )
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            TelescopeWorkspaceContent(
                state = TelescopeActionUiState(
                    sourceText = ScreensCommon.TALK_1,
                    isMultiSelectActive = true,
                    selectedMessageCount = 3
                ),
                enabledModules = ToneRepository.modules.value.filter { it.enabled },
                enabledLanguages = ToneRepository.languages.value.filter { it.enabled },
                enabledTones = ToneRepository.tones.value.filter { it.enabled },
                onSelectModule = {},
                onSelectLanguage = {},
                onSelectReplyLength = {},
                onSelectTone = {},
                onCloseCard = {},
                onCopyResult = {},
                onRetry = {},
                onInsertResult = {},
                many = TelescopeMultiSelectUiState(
                    selectedItems = items,
                    isScrollMode = false,
                    isListExpanded = true,
                    visibleCount = 3
                )
            )
        }
    }
}
