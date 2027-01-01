package com.princeniithompson.rapcha.ui.screens

import android.app.Application
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.princeniithompson.rapcha.data.ReplyLength
import com.princeniithompson.rapcha.data.ReplyPersona
import com.princeniithompson.rapcha.data.ThemeRepository
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.screens.ScreensCheckTest
import com.princeniithompson.rapcha.screens.ScreensCommon
import com.princeniithompson.rapcha.service.floating.AnswerReader
import com.princeniithompson.rapcha.service.floating.BubbleChromeGeometry
import com.princeniithompson.rapcha.service.floating.SelectedMessageItem
import com.princeniithompson.rapcha.service.floating.TelescopeActionUiState
import com.princeniithompson.rapcha.service.floating.TelescopeMultiSelectUiState
import com.princeniithompson.rapcha.service.floating.TelescopeReplaceUndoManager.UndoKind
import com.princeniithompson.rapcha.service.floating.TelescopeWorkspaceContent
import com.princeniithompson.rapcha.service.floating.UndoPill
import com.princeniithompson.rapcha.ui.components.FloatingDictationPopup
import com.princeniithompson.rapcha.ui.components.overlay.CompactRecordingBar
import com.princeniithompson.rapcha.ui.components.overlay.PixelGlowOverlayPill
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Everything that floats over other apps, light and dark. The pictures go to docs/outside_screens.
 * The size test makes sure that the boxes stay exactly as big as they always were.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = ScreensCommon.QUALIFIERS)
class OutsideScreenshotTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private val talk = "Can we eat the pineapple before the watermelons today? I like it because it is very sweet."
    private val answer = "Yes, I can help you on Saturday. What time do we start? I will bring a strong bag."

    @Before
    fun setUp() {
        rule.mainClock.autoAdvance = false
        ScreensCommon.resetAll(dark = false, completeOnboarding = true, validKey = true)
        ToneRepository.init(app())
    }

    private fun show(name: String?, dark: Boolean, settleMs: Long = 1_600L, content: @Composable () -> Unit) {
        ThemeRepository.setDarkTheme(app(), dark)
        rule.setContent {
            // Pixel Glow is dark when the phone is dark, like the keyboard.
            val phone = Configuration(LocalConfiguration.current).apply {
                val night = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
            }
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, 1f),
                LocalConfiguration provides phone
            ) {
                MyApplicationTheme(darkTheme = dark, dynamicColor = true) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .background(if (dark) Color(0xFF101418) else Color(0xFFECEFF2))
                            .padding(vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) { content() }
                }
            }
        }
        ScreensCommon.settle(rule, settleMs)
        if (name != null) {
            val dir = File(ScreensCheckTest.resolveProjectRoot(), "docs/outside_screens").apply { mkdirs() }
            val light = if (dark) "dark" else "light"
            rule.onRoot().captureRoboImage(File(dir, "${name}_$light.png").absolutePath)
        }
    }

    // ───────────────────────────── the three talking boxes ─────────────────────────────

    @Composable
    private fun TalkingBoxes(voice: Float, finishing: Boolean = false, offline: Boolean = false) {
        Box(Modifier.testTag("size_mini")) {
            CompactRecordingBar(
                elapsedSeconds = 83,
                audioAmplitude = voice,
                onCancel = {},
                onComplete = {},
                processing = finishing,
                offline = offline
            )
        }
        Box(Modifier.testTag("size_words")) { Words(voice, finishing, sideways = false) }
        Box(Modifier.testTag("size_words_sideways")) { Words(voice, finishing, sideways = true) }
        Box(Modifier.padding(horizontal = 6.dp).testTag("size_glow")) {
            PixelGlowOverlayPill(
                audioAmplitude = voice,
                isDockedAboveKeyboard = true,
                isRecording = !finishing,
                isPendingFinalizing = finishing,
                offline = offline,
                staticPreview = true,
                onKeyboardClick = {},
                onKeyboardOrCancelClick = {},
                onCompleteClick = {}
            )
        }
    }

    @Composable
    private fun Words(voice: Float, finishing: Boolean, sideways: Boolean) {
        FloatingDictationPopup(
            transcriptText = talk,
            isRecording = !finishing,
            isPendingFinalizing = finishing,
            onCancelClick = {},
            onCompleteClick = {},
            onLifebuoyClick = {},
            audioAmplitude = voice,
            elapsedSeconds = 83,
            compactLandscape = sideways
        )
    }

    @Test fun talking_quiet_light() = show("01_talking_quiet", dark = false) { TalkingBoxes(0f) }
    @Test fun talking_quiet_dark() = show("01_talking_quiet", dark = true) { TalkingBoxes(0f) }
    @Test fun talking_loud_light() = show("02_talking_loud", dark = false) { TalkingBoxes(0.8f) }
    @Test fun talking_loud_dark() = show("02_talking_loud", dark = true) { TalkingBoxes(0.8f) }
    @Test fun talking_finishing_light() = show("03_talking_finishing", dark = false) { TalkingBoxes(0f, finishing = true) }
    @Test fun talking_finishing_dark() = show("03_talking_finishing", dark = true) { TalkingBoxes(0f, finishing = true) }
    @Test fun talking_offline_light() = show("04_talking_offline", dark = false) { TalkingBoxes(0.5f, offline = true) }
    @Test fun talking_offline_dark() = show("04_talking_offline", dark = true) { TalkingBoxes(0.5f, offline = true) }

    @Test
    fun the_boxes_are_exactly_as_big_as_before() {
        show(null, dark = false) { TalkingBoxes(0.5f) }
        fun size(tag: String) = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertEquals(220f, size("size_mini").width.value, 0.6f)
        assertEquals(72f, size("size_mini").height.value, 0.6f)
        assertEquals(128f, size("size_words").height.value, 0.6f)
        assertEquals(93f, size("size_words_sideways").height.value, 0.6f)
        assertEquals(46f, size("size_glow").height.value, 0.6f)

        // The windows on the screen: the ring, Mini and Pixel Glow.
        assertEquals(72, BubbleChromeGeometry.IDLE_WINDOW_SIZE_DP)
        assertEquals(220, BubbleChromeGeometry.RECORDING_WINDOW_WIDTH_DP)
        assertEquals(72, BubbleChromeGeometry.RECORDING_WINDOW_HEIGHT_DP)
        assertEquals(54, BubbleChromeGeometry.PIXEL_GLOW_WINDOW_HEIGHT_DP)
    }

    // ───────────────────────────── the one box ─────────────────────────────

    @Composable
    private fun OneBox(
        state: TelescopeActionUiState = TelescopeActionUiState(sourceText = "x"),
        many: TelescopeMultiSelectUiState? = null,
        kept: Set<String> = emptySet(),
        reading: AnswerReader.Reading? = null
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            TelescopeWorkspaceContent(
                state = state,
                enabledModules = ToneRepository.modules.value.filter { it.enabled },
                enabledLanguages = ToneRepository.languages.value.filter { it.enabled },
                enabledTones = ToneRepository.tones.value.filter { it.enabled },
                enabledPersonas = listOf(ReplyPersona(id = "mum", name = "Mum")),
                onSelectModule = {},
                onSelectLanguage = {},
                onSelectReplyLength = {},
                onSelectTone = {},
                onCloseCard = {},
                onCopyResult = {},
                onRetry = {},
                onInsertResult = {},
                many = many,
                keptChoices = kept,
                reading = reading,
                onListen = {}
            )
        }
    }

    private fun open(module: String) = TelescopeActionUiState(sourceText = "x", activeModuleId = module)

    @Composable
    private fun Choices() {
        OneBox()
        OneBox(open(ToneRepository.MODULE_REPLY))
        OneBox(open(ToneRepository.MODULE_TONE), kept = ToneRepository.tones.value.take(1).map { it.id }.toSet())
    }

    @Composable
    private fun Answers() {
        OneBox(open(ToneRepository.MODULE_TRANSLATE))
        OneBox(open(ToneRepository.MODULE_GRAMMAR).copy(isLoading = true))
        OneBox(
            open(ToneRepository.MODULE_REPLY).copy(selectedReplyLength = ReplyLength.MEDIUM, resultText = answer),
            kept = setOf(ReplyLength.SHORT.name, ReplyLength.MEDIUM.name)
        )
    }

    @Composable
    private fun Special() {
        OneBox(
            open(ToneRepository.MODULE_GRAMMAR).copy(resultText = answer),
            reading = AnswerReader.Reading(answer, 11, 15)
        )
        OneBox(open(ToneRepository.MODULE_GRAMMAR).copy(errorMessage = "No internet. Turn it on and try again."))
        OneBox(open(ToneRepository.MODULE_REPLY).copy(activePersonaId = "mum", enteredPersonaFromReplySubMenu = true))
    }

    private val picks = listOf(
        SelectedMessageItem("1", "Did you buy the watermelon?", "1"),
        SelectedMessageItem("2", "Can you help me carry it on Saturday? It is very big.", "2"),
        SelectedMessageItem("3", "We eat the pineapple after that.", "3")
    )

    @Composable
    private fun Many() {
        val state = TelescopeActionUiState(sourceText = "", isMultiSelectActive = true, selectedMessageCount = 0)
        val three = state.copy(sourceText = "x", selectedMessageCount = 3)
        OneBox(state, many = TelescopeMultiSelectUiState())
        OneBox(three, many = TelescopeMultiSelectUiState(selectedItems = picks))
        OneBox(three, many = TelescopeMultiSelectUiState(selectedItems = picks, isListExpanded = true))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UndoPill(UndoKind.FIELD_REPLACE, onTap = {})
            UndoPill(UndoKind.REDO, onTap = {})
            UndoPill(UndoKind.RESTORE_CARD, onTap = {})
        }
    }

    /** The smallest phones: no word may be broken or cut. */
    @Composable
    private fun Small() {
        Box(Modifier.width(320.dp)) { OneBox(open(ToneRepository.MODULE_TONE)) }
        Box(Modifier.width(320.dp)) {
            OneBox(open(ToneRepository.MODULE_REPLY).copy(selectedReplyLength = ReplyLength.LONG, resultText = answer))
        }
        Box(Modifier.width(320.dp)) {
            OneBox(
                TelescopeActionUiState(sourceText = "x", isMultiSelectActive = true, selectedMessageCount = 3),
                many = TelescopeMultiSelectUiState(selectedItems = picks)
            )
        }
    }

    @Test fun box_choices_light() = show("05_box_choices", dark = false) { Choices() }
    @Test fun box_choices_dark() = show("05_box_choices", dark = true) { Choices() }
    @Test fun box_answers_light() = show("06_box_answers", dark = false) { Answers() }
    @Test fun box_answers_dark() = show("06_box_answers", dark = true) { Answers() }
    @Test fun box_special_light() = show("07_box_special", dark = false) { Special() }
    @Test fun box_special_dark() = show("07_box_special", dark = true) { Special() }
    @Test fun box_many_light() = show("08_box_many", dark = false) { Many() }
    @Test fun box_many_dark() = show("08_box_many", dark = true) { Many() }
    @Test fun box_small_phone_light() = show("09_box_small_phone", dark = false) { Small() }
    @Test fun box_small_phone_dark() = show("09_box_small_phone", dark = true) { Small() }
}
