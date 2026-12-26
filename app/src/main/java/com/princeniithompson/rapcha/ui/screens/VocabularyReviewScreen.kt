package com.princeniithompson.rapcha.ui.screens

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.data.CustomVocabularyRepository
import com.princeniithompson.rapcha.data.LearningCandidate
import com.princeniithompson.rapcha.service.VocabularySpeechHelper
import com.princeniithompson.rapcha.service.floating.FloatingNotificationManager
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth
import com.princeniithompson.rapcha.ui.expressive.BarIcon
import com.princeniithompson.rapcha.ui.expressive.Cookie12Soft
import com.princeniithompson.rapcha.ui.expressive.Cookie9
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.FitButtons
import com.princeniithompson.rapcha.ui.expressive.LocalRapchaSnack
import com.princeniithompson.rapcha.ui.expressive.LongCookie
import com.princeniithompson.rapcha.ui.expressive.LongPhase
import com.princeniithompson.rapcha.ui.expressive.PillStyle
import com.princeniithompson.rapcha.ui.expressive.RapchaPill
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SnackKind
import com.princeniithompson.rapcha.ui.expressive.rememberLongAction
import com.princeniithompson.rapcha.ui.expressive.rememberShortTap
import com.princeniithompson.rapcha.ui.expressive.shortTap
import java.util.Locale

/**
 * Voice-first New word review page redesigned in Material 3 Expressive look (picture D11).
 * Auto-speaks prompt on open, supports voice spelling and direct typing, preserves all testTags.
 */
@Composable
fun VocabularyReviewScreen(
    initialCandidateId: String?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val snack = LocalRapchaSnack.current
    val pendingList by CustomVocabularyRepository.pendingCandidates.collectAsState()

    val activeCandidate: LearningCandidate? = remember(pendingList, initialCandidateId) {
        CustomVocabularyRepository.getCandidateById(initialCandidateId)
    }

    var editedText by rememberSaveable(activeCandidate?.id) {
        mutableStateOf(activeCandidate?.editableText.orEmpty())
    }
    var fieldFocused by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val bookAction = rememberLongAction()
    val micTap = rememberShortTap()

    BackHandler {
        VocabularySpeechHelper.stop()
        onClose()
    }

    DisposableEffect(Unit) {
        FloatingNotificationManager.cancelVocabularyNotification(context)
        onDispose {
            VocabularySpeechHelper.stop()
        }
    }

    LaunchedEffect(activeCandidate?.id) {
        val candidate = activeCandidate
        if (candidate == null) {
            VocabularySpeechHelper.stop()
            onClose()
        } else {
            FloatingNotificationManager.cancelVocabularyNotification(context)
            VocabularySpeechHelper.speak(context, candidate.spokenPrompt, force = true)
        }
    }

    val voiceEditLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                val tokens = spoken.split(Regex("""\s+"""))
                val normalized = if (tokens.size >= 3 && tokens.all { it.length == 1 }) {
                    tokens.joinToString("").uppercase(Locale.ROOT)
                } else {
                    spoken
                }
                editedText = normalized
                VocabularySpeechHelper.speak(
                    context = context,
                    text = "Updated to $normalized. Tap Yes to save.",
                    force = true
                )
            }
        }
    }

    val candidate = activeCandidate ?: return

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(scheme.background)
            .safeDrawingPadding()
            .testTag("vocabulary_review_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = AdaptiveContentMaxWidth)
                .fillMaxSize()
        ) {
            // Top Bar (Back + "New word")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                BarIcon(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    onClick = {
                        VocabularySpeechHelper.stop()
                        onClose()
                    }
                )
                Text(
                    text = "New word",
                    style = RapchaType.BarTitle,
                    color = scheme.onBackground
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(12.dp))

                LongCookie(
                    action = bookAction,
                    icon = Icons.Rounded.MenuBook,
                    size = 88.dp,
                    iconSize = 38.dp,
                    shape = Cookie12Soft,
                    container = scheme.surfaceContainerHigh,
                    content = scheme.primary
                )

                Spacer(modifier = Modifier.height(22.dp))

                Text(
                    text = candidate.spokenPrompt,
                    style = RapchaType.SheetTitle,
                    color = scheme.onBackground,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("vocab_review_prompt_text")
                )

                if (candidate.displaySubtitle.isNotBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = candidate.displaySubtitle,
                        style = RapchaType.Soft,
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))

                RapchaPill(
                    text = "Hear it",
                    icon = Icons.AutoMirrored.Rounded.VolumeUp,
                    style = PillStyle.Soft,
                    onClick = {
                        val current = editedText.trim().ifBlank { candidate.editableText }
                        val promptToRead = if (current != candidate.editableText && current.isNotBlank()) {
                            "Current value is $current. Tap Yes to save, or No to ignore."
                        } else {
                            candidate.spokenPrompt
                        }
                        VocabularySpeechHelper.speak(context, promptToRead, force = true)
                    },
                    modifier = Modifier.testTag("vocab_review_speak_button")
                )

                Spacer(modifier = Modifier.height(28.dp))

                // Editable word field + Cookie9 voice mic beside it (D11)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 56.dp)
                            .background(scheme.surface, RoundedCornerShape(20.dp))
                            .border(
                                width = if (fieldFocused) 2.dp else 0.dp,
                                color = if (fieldFocused) scheme.primary else scheme.surface,
                                shape = RoundedCornerShape(20.dp)
                            )
                            .padding(start = 4.dp, end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    focusRequester.requestFocus()
                                    VocabularySpeechHelper.speak(
                                        context = context,
                                        text = "Tap the microphone button to speak or spell it, then tap Yes to save.",
                                        force = true
                                    )
                                }
                                .semantics { contentDescription = "Edit word" }
                                .testTag("vocab_review_edit_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = null,
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        BasicTextField(
                            value = editedText,
                            onValueChange = { editedText = it },
                            singleLine = true,
                            textStyle = RapchaType.Body.copy(color = scheme.onSurface),
                            cursorBrush = SolidColor(scheme.primary),
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(focusRequester)
                                .onFocusChanged { fieldFocused = it.isFocused }
                                .testTag("vocab_review_text_field")
                                .semantics {
                                    contentDescription = editedText.ifBlank { candidate.editableText }
                                }
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .shortTap(micTap, after = 120L, label = "Speak or spell by voice") {
                                VocabularySpeechHelper.stop()
                                try {
                                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                        putExtra(
                                            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                                        )
                                        putExtra(
                                            RecognizerIntent.EXTRA_PROMPT,
                                            "Say or spell the word or number"
                                        )
                                    }
                                    voiceEditLauncher.launch(intent)
                                } catch (_: Throwable) {
                                    snack.show("Voice input unavailable", Icons.Rounded.Mic, SnackKind.Removed)
                                }
                            }
                            .semantics { contentDescription = "Speak or spell by voice" }
                            .testTag("vocab_review_voice_edit_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        CookieIcon(
                            icon = Icons.Rounded.Mic,
                            size = 56.dp,
                            iconSize = 24.dp,
                            shape = Cookie9,
                            container = scheme.primaryContainer,
                            content = scheme.onPrimaryContainer,
                            tilt = micTap.down
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                // No / Yes pills (D11)
                val locked = bookAction.phase != LongPhase.Rest
                FitButtons(gap = 12.dp) {
                    RapchaPill(
                        text = "No",
                        icon = Icons.Rounded.Close,
                        style = PillStyle.SoftDanger,
                        enabled = !locked,
                        onClick = {
                            CustomVocabularyRepository.rejectCandidate(candidate.id)
                            FloatingNotificationManager.cancelVocabularyNotification(context)
                            if (CustomVocabularyRepository.pendingCandidates.value.isEmpty()) {
                                VocabularySpeechHelper.stop()
                                onClose()
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 56.dp)
                            .testTag("vocab_review_no_button")
                    )
                    RapchaPill(
                        text = "Yes",
                        icon = Icons.Rounded.Check,
                        style = PillStyle.Main,
                        after = 0L,
                        enabled = !locked,
                        onClick = {
                            val valueToSave = editedText.trim().ifBlank { candidate.editableText }
                            bookAction.play(success = true) {
                                CustomVocabularyRepository.approveCandidate(candidate.id, valueToSave)
                                FloatingNotificationManager.cancelVocabularyNotification(context)
                                snack.show("Added")
                                bookAction.reset()
                                if (CustomVocabularyRepository.pendingCandidates.value.isEmpty()) {
                                    VocabularySpeechHelper.stop()
                                    onClose()
                                }
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 56.dp)
                            .testTag("vocab_review_yes_button")
                    )
                }

                Spacer(modifier = Modifier.height(64.dp))
            }
        }
    }
}
