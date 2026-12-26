package com.princeniithompson.rapcha.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.AddReaction
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.data.ImportedChatFile
import com.princeniithompson.rapcha.data.PersonaAnalysisDraft
import com.princeniithompson.rapcha.data.PersonaTrait
import com.princeniithompson.rapcha.data.ReplyPersona
import com.princeniithompson.rapcha.data.ReplyPersonaGeminiClient
import com.princeniithompson.rapcha.data.ReplyPersonaRepository
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.data.UserProfileRepository
import com.princeniithompson.rapcha.data.WhatsAppChatParser
import com.princeniithompson.rapcha.ui.expressive.Cookie12Soft
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.LongCookie
import com.princeniithompson.rapcha.ui.expressive.LongPhase
import com.princeniithompson.rapcha.ui.expressive.MorphLoader
import com.princeniithompson.rapcha.ui.expressive.PillStyle
import com.princeniithompson.rapcha.ui.expressive.RapchaChoice
import com.princeniithompson.rapcha.ui.expressive.RapchaMotion
import com.princeniithompson.rapcha.ui.expressive.RapchaPill
import com.princeniithompson.rapcha.ui.expressive.RapchaSheet
import com.princeniithompson.rapcha.ui.expressive.RapchaSwitch
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SquareCookie
import com.princeniithompson.rapcha.ui.expressive.Tick
import com.princeniithompson.rapcha.ui.expressive.popIn
import com.princeniithompson.rapcha.ui.expressive.rapchaTones
import com.princeniithompson.rapcha.ui.expressive.rememberLongAction
import com.princeniithompson.rapcha.ui.expressive.rememberShortTap
import com.princeniithompson.rapcha.ui.expressive.shakeOn
import com.princeniithompson.rapcha.ui.expressive.shortTap
import com.princeniithompson.rapcha.ui.expressive.tick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

private enum class PersonaSetupStep {
    IMPORT_OR_EDIT,
    ANALYZING,
    FAILED,
    REVIEW
}

/**
 * Expressive multi-step bottom sheet for building a new WhatsApp-trained Reply Persona
 * (from 1–2 `.txt` or `.zip` WhatsApp exports) or editing/upgrading an existing persona.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReplyPersonaSetupDialog(
    existingPersona: ReplyPersona?,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val userProfile by UserProfileRepository.profile.collectAsState()
    val numberFormatter = remember { NumberFormat.getIntegerInstance() }
    val saveAction = rememberLongAction()

    val isEditMode = existingPersona != null
    var stepName by rememberSaveable { mutableStateOf(PersonaSetupStep.IMPORT_OR_EDIT.name) }
    val step = runCatching { PersonaSetupStep.valueOf(stepName) }
        .getOrDefault(PersonaSetupStep.IMPORT_OR_EDIT)
    var importedFiles by remember { mutableStateOf<List<ImportedChatFile>>(emptyList()) }
    var selectedUserSpeaker by rememberSaveable { mutableStateOf(existingPersona?.userSpeakerName.orEmpty()) }
    var parseError by rememberSaveable { mutableStateOf<String?>(null) }
    var analysisError by rememberSaveable { mutableStateOf<String?>(null) }
    var isParsingFiles by remember { mutableStateOf(false) }
    var showHowSteps by rememberSaveable { mutableStateOf(false) }

    var name by rememberSaveable { mutableStateOf(existingPersona?.name.orEmpty().take(ToneRepository.MAX_NAME_LENGTH)) }
    var iconEmoji by rememberSaveable { mutableStateOf(existingPersona?.iconEmoji.orEmpty()) }
    var iconKey by rememberSaveable { mutableStateOf(existingPersona?.iconKey.orEmpty()) }
    var iconColorKey by rememberSaveable { mutableStateOf(existingPersona?.iconColorKey.orEmpty()) }
    var pinnedToMainBar by rememberSaveable { mutableStateOf(existingPersona?.pinnedToMainBar ?: false) }
    var draftResult by remember { mutableStateOf<PersonaAnalysisDraft?>(null) }
    var showIconPicker by rememberSaveable { mutableStateOf(false) }
    var showFullSummarySheet by rememberSaveable { mutableStateOf(false) }
    var importShake by remember { mutableIntStateOf(0) }
    var whoShake by remember { mutableIntStateOf(0) }
    var nameShake by remember { mutableIntStateOf(0) }
    var nameInlineError by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (step == PersonaSetupStep.ANALYZING || (step == PersonaSetupStep.REVIEW && draftResult == null)) {
            stepName = PersonaSetupStep.IMPORT_OR_EDIT.name
        }
    }

    val parsedBundle = remember(importedFiles, userProfile.displayName, userProfile.email) {
        if (importedFiles.isEmpty()) null
        else WhatsAppChatParser.combineImportedFiles(
            files = importedFiles,
            profileDisplayName = userProfile.displayName,
            profileEmail = userProfile.email
        )
    }

    LaunchedEffect(parsedBundle) {
        if (parsedBundle != null) {
            val speakers = parsedBundle.speakersRanked.map { it.first }
            if (selectedUserSpeaker.isBlank() || speakers.none { it.equals(selectedUserSpeaker, ignoreCase = true) }) {
                selectedUserSpeaker = parsedBundle.suggestedUserSpeaker
            }
        }
    }

    val partnerSpeaker = remember(parsedBundle, selectedUserSpeaker, existingPersona) {
        parsedBundle?.speakersRanked
            ?.map { it.first }
            ?.firstOrNull { !it.equals(selectedUserSpeaker, ignoreCase = true) }
            ?: existingPersona?.partnerSpeakerName.orEmpty()
    }

    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        parseError = null
        isParsingFiles = true
        scope.launch {
            val remainingSlots = (WhatsAppChatParser.MAX_IMPORT_FILES - importedFiles.size).coerceAtLeast(0)
            val urisToRead = if (remainingSlots > 0) uris.take(remainingSlots) else uris.take(WhatsAppChatParser.MAX_IMPORT_FILES)
            val newlyParsed = ArrayList<ImportedChatFile>()
            var firstFailure: String? = null

            withContext(Dispatchers.IO) {
                urisToRead.forEach { uri ->
                    val res = WhatsAppChatParser.parseUri(context, uri)
                    res.onSuccess { file ->
                        newlyParsed.add(file)
                    }.onFailure { err ->
                        if (firstFailure == null) {
                            firstFailure = err.message ?: "Could not read selected file."
                        }
                    }
                }
            }

            isParsingFiles = false
            if (newlyParsed.isNotEmpty()) {
                val base = if (remainingSlots > 0) importedFiles else emptyList()
                importedFiles = (base + newlyParsed).take(WhatsAppChatParser.MAX_IMPORT_FILES)
                view.tick(Tick.Good)
            }
            if (firstFailure != null) {
                parseError = firstFailure
                importShake++
                view.tick(Tick.Stop)
            }
        }
    }

    fun startGeminiAnalysis() {
        val bundle = parsedBundle ?: return
        val me = selectedUserSpeaker.ifBlank { bundle.suggestedUserSpeaker }
        val partner = partnerSpeaker.ifBlank { bundle.suggestedPartnerSpeaker }
        analysisError = null
        stepName = PersonaSetupStep.ANALYZING.name

        scope.launch {
            val (sample, emojiSignal) = withContext(Dispatchers.Default) {
                val builtSample = WhatsAppChatParser.buildAnalysisSample(
                    messages = bundle.allMessages,
                    userSpeaker = me,
                    partnerSpeaker = partner
                )
                val builtEmojiSignal = WhatsAppChatParser.computeEmojiUsageSummary(
                    messages = bundle.allMessages,
                    userSpeaker = me
                )
                builtSample to builtEmojiSignal
            }
            val result = ReplyPersonaGeminiClient.analyzeWhatsAppChat(
                context = context,
                transcriptSample = sample,
                userSpeaker = me,
                partnerSpeaker = partner,
                existingPersona = existingPersona,
                mediaStyleSignal = bundle.mediaStyleSignal,
                emojiUsageSummary = emojiSignal
            )
            result.onSuccess { draft ->
                draftResult = draft
                if (existingPersona == null) {
                    name = draft.suggestedName.take(ToneRepository.MAX_NAME_LENGTH)
                    iconEmoji = draft.suggestedEmoji
                    iconKey = draft.suggestedIconKey
                    iconColorKey = draft.suggestedIconColorKey
                }
                view.tick(Tick.Good)
                stepName = PersonaSetupStep.REVIEW.name
            }.onFailure { err ->
                analysisError = err.message ?: "Your chat is still here. Try again in a moment."
                view.tick(Tick.Stop)
                stepName = PersonaSetupStep.FAILED.name
            }
        }
    }

    val trimmedName = ToneRepository.sanitizeName(name)
    val duplicateNameError = trimmedName.isNotEmpty() &&
        ReplyPersonaRepository.isPersonaNameDuplicate(trimmedName, excludeId = existingPersona?.id)
    val c = MaterialTheme.colorScheme
    val isLocked = step == PersonaSetupStep.ANALYZING || saveAction.phase != LongPhase.Rest

    RapchaSheet(
        onDismiss = { if (!isLocked) onDismiss() },
        locked = isLocked,
        modifier = Modifier.testTag("reply_persona_setup_dialog"),
        actions = when (step) {
            PersonaSetupStep.ANALYZING -> null
            PersonaSetupStep.FAILED -> { close ->
                RapchaPill(
                    text = "Cancel",
                    style = PillStyle.Soft,
                    onClick = { close {} }
                )
                RapchaPill(
                    text = "Try again",
                    icon = Icons.Rounded.Refresh,
                    style = PillStyle.Main,
                    onClick = { startGeminiAnalysis() }
                )
            }
            PersonaSetupStep.IMPORT_OR_EDIT -> { close ->
                RapchaPill(
                    text = "Cancel",
                    style = PillStyle.Soft,
                    onClick = { close {} },
                    after = 80L,
                    modifier = Modifier.testTag("persona_cancel_button")
                )
                if (importedFiles.isNotEmpty()) {
                    RapchaPill(
                        text = if (isEditMode) "Upgrade" else "Build",
                        icon = Icons.Rounded.AutoAwesome,
                        style = PillStyle.Main,
                        after = 100L,
                        onClick = {
                            when {
                                parsedBundle != null && parsedBundle.speakersRanked.size >= 2 && selectedUserSpeaker.isBlank() -> {
                                    parseError = "Pick which one is you"
                                    whoShake++
                                    view.tick(Tick.Stop)
                                }
                                else -> startGeminiAnalysis()
                            }
                        },
                        modifier = Modifier.testTag("persona_build_with_gemini_button")
                    )
                } else if (isEditMode) {
                    RapchaPill(
                        text = "Save",
                        icon = Icons.Rounded.Check,
                        style = PillStyle.Main,
                        after = 0L,
                        onClick = {
                            when {
                                trimmedName.isEmpty() -> {
                                    nameInlineError = "Give it a name"
                                    nameShake++
                                    view.tick(Tick.Stop)
                                }
                                duplicateNameError -> {
                                    nameShake++
                                    view.tick(Tick.Stop)
                                }
                                else -> {
                                    saveAction.play(success = true) {
                                        close {
                                            val ok = ReplyPersonaRepository.updatePersonaMetadata(
                                                personaId = existingPersona!!.id,
                                                name = trimmedName,
                                                iconEmoji = iconEmoji,
                                                iconKey = iconKey,
                                                iconColorKey = iconColorKey,
                                                pinnedToMainBar = pinnedToMainBar
                                            )
                                            if (ok) onSaved(existingPersona.id)
                                        }
                                    }
                                }
                            }
                        },
                        modifier = Modifier.testTag("persona_update_meta_button")
                    )
                } else {
                    RapchaPill(
                        text = "Build",
                        icon = Icons.Rounded.AutoAwesome,
                        style = PillStyle.Main,
                        after = 0L,
                        onClick = {
                            parseError = "Import a chat first"
                            importShake++
                            view.tick(Tick.Stop)
                        },
                        modifier = Modifier.testTag("persona_build_with_gemini_button")
                    )
                }
            }
            PersonaSetupStep.REVIEW -> { close ->
                val draft = draftResult
                RapchaPill(
                    text = "Back",
                    style = PillStyle.Soft,
                    onClick = { stepName = PersonaSetupStep.IMPORT_OR_EDIT.name },
                    after = 80L,
                    modifier = Modifier.testTag("persona_back_button")
                )
                RapchaPill(
                    text = "Save",
                    icon = Icons.Rounded.Check,
                    style = PillStyle.Main,
                    after = 0L,
                    onClick = {
                        val resolvedDraft = draft ?: return@RapchaPill
                        when {
                            trimmedName.isEmpty() -> {
                                nameInlineError = "Give it a name"
                                nameShake++
                                view.tick(Tick.Stop)
                            }
                            duplicateNameError -> {
                                nameShake++
                                view.tick(Tick.Stop)
                            }
                            else -> {
                                val bundle = parsedBundle
                                saveAction.play(success = true) {
                                    close {
                                        if (isEditMode && existingPersona != null) {
                                            ReplyPersonaRepository.updatePersonaMetadata(
                                                personaId = existingPersona.id,
                                                name = trimmedName,
                                                iconEmoji = iconEmoji,
                                                iconKey = iconKey,
                                                iconColorKey = iconColorKey,
                                                pinnedToMainBar = pinnedToMainBar
                                            )
                                            ReplyPersonaRepository.upgradePersonaStyle(
                                                personaId = existingPersona.id,
                                                relationshipType = resolvedDraft.relationshipType,
                                                styleProfile = resolvedDraft.styleProfile,
                                                traits = resolvedDraft.traits,
                                                userSpeakerName = selectedUserSpeaker,
                                                partnerSpeakerName = partnerSpeaker,
                                                importedFileCount = importedFiles.size,
                                                importedMessageCount = bundle?.allMessages?.size ?: existingPersona.importedMessageCount
                                            )
                                            onSaved(existingPersona.id)
                                        } else {
                                            val created = ReplyPersonaRepository.createPersona(
                                                name = trimmedName,
                                                iconEmoji = iconEmoji,
                                                iconKey = iconKey,
                                                iconColorKey = iconColorKey,
                                                pinnedToMainBar = pinnedToMainBar,
                                                userSpeakerName = selectedUserSpeaker,
                                                partnerSpeakerName = partnerSpeaker,
                                                relationshipType = resolvedDraft.relationshipType,
                                                styleProfile = resolvedDraft.styleProfile,
                                                traits = resolvedDraft.traits,
                                                importedFileCount = importedFiles.size,
                                                importedMessageCount = bundle?.allMessages?.size ?: 0
                                            )
                                            if (created != null) {
                                                onSaved(created.id)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier.testTag("persona_final_save_button")
                )
            }
        }
    ) { _ ->
        when (step) {
            PersonaSetupStep.ANALYZING -> {
                PersonaAnalyzingView(
                    partnerName = partnerSpeaker.ifBlank { existingPersona?.name ?: "this chat" },
                    isUpgrade = isEditMode,
                    messageCount = parsedBundle?.allMessages?.size ?: 0
                )
            }

            PersonaSetupStep.FAILED -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(88.dp)
                            .shakeOn(1)
                            .background(c.errorContainer, Cookie12Soft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.CloudOff,
                            contentDescription = null,
                            tint = c.error,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Gemini is busy",
                        style = RapchaType.PageTitle,
                        fontSize = 24.sp,
                        color = c.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = analysisError ?: "Your chat is still here. Try again in a moment.",
                        style = RapchaType.Soft,
                        color = c.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }

            PersonaSetupStep.IMPORT_OR_EDIT -> {
                if (!isEditMode) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(88.dp)
                                .background(c.surfaceContainerHigh, Cookie12Soft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.ChatBubbleOutline,
                                contentDescription = null,
                                tint = c.primary,
                                modifier = Modifier.size(40.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "New persona",
                            style = RapchaType.PageTitle,
                            fontSize = 24.sp,
                            color = c.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Learns how you chat from a WhatsApp chat",
                            style = RapchaType.Soft,
                            color = c.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(14.dp))
                        val chvTurn by animateFloatAsState(
                            targetValue = if (showHowSteps) 180f else 0f,
                            animationSpec = RapchaMotion.bounce(400),
                            label = "how_chv"
                        )
                        Row(
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .background(c.surfaceContainerLow, RoundedCornerShape(20.dp))
                                .clickable {
                                    view.tick()
                                    showHowSteps = !showHowSteps
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.HelpOutline, contentDescription = null, tint = c.primary, modifier = Modifier.size(18.dp))
                            Text("How do I get the chat?", style = RapchaType.Button, fontSize = 15.sp, color = c.primary)
                            Icon(
                                Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = c.primary,
                                modifier = Modifier
                                    .size(18.dp)
                                    .graphicsLayer { rotationZ = chvTurn }
                            )
                        }
                        AnimatedVisibility(
                            visible = showHowSteps,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ExportStepRow(1, "In the chat, tap More > Export chat")
                                ExportStepRow(2, "Pick \"Without media\"")
                                ExportStepRow(3, "Save it, then tap Import")
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        val hasCustomBadge = iconEmoji.isNotBlank() || iconKey.isNotBlank()
                        LongCookie(
                            action = saveAction,
                            icon = if (hasCustomBadge) null else Icons.Rounded.AddReaction,
                            size = 88.dp,
                            iconSize = 38.dp,
                            shape = Cookie12Soft,
                            container = c.surfaceContainerHigh,
                            content = c.primary,
                            modifier = Modifier
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    enabled = saveAction.phase == LongPhase.Rest,
                                    role = Role.Button
                                ) {
                                    view.tick()
                                    showIconPicker = true
                                }
                                .semantics { contentDescription = "Pick a badge" }
                                .testTag("persona_icon_badge_button"),
                            glyph = if (hasCustomBadge) {
                                {
                                    ItemBadgeGlyph(
                                        iconEmoji = iconEmoji,
                                        iconKey = iconKey,
                                        iconColorKey = iconColorKey,
                                        defaultTint = c.primary,
                                        iconSize = 38.dp,
                                        emojiSize = 42.sp
                                    )
                                }
                            } else null
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Edit persona",
                            style = RapchaType.PageTitle,
                            fontSize = 24.sp,
                            color = c.onSurface,
                            textAlign = TextAlign.Center
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    PersonaIdentityEditorBlock(
                        name = name,
                        onNameChange = {
                            name = it
                            nameInlineError = null
                        },
                        pinnedToMainBar = pinnedToMainBar,
                        onPinnedChange = { pinnedToMainBar = it },
                        duplicateError = duplicateNameError,
                        nameShake = nameShake
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                }

                // Imported file chips
                if (importedFiles.isNotEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        importedFiles.forEachIndexed { idx, file ->
                            val formattedCount = numberFormatter.format(file.messageCount)
                            val countLabel = if (file.messageCount == 1) "$formattedCount message" else "$formattedCount messages"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .popIn(file.fileName)
                                    .heightIn(min = 52.dp)
                                    .background(c.surfaceContainerLow, RoundedCornerShape(18.dp))
                                    .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                                    .testTag("persona_imported_file_card_$idx"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CookieIcon(
                                    icon = Icons.Rounded.Description,
                                    size = 36.dp,
                                    iconSize = 20.dp,
                                    container = c.primaryContainer,
                                    content = c.onPrimaryContainer
                                )
                                Text(
                                    text = countLabel,
                                    style = RapchaType.Soft,
                                    fontWeight = FontWeight.SemiBold,
                                    color = c.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            role = Role.Button
                                        ) {
                                            view.tick()
                                            importedFiles = importedFiles.toMutableList().apply { removeAt(idx) }
                                            if (importedFiles.isEmpty()) selectedUserSpeaker = ""
                                        }
                                        .semantics { contentDescription = "Remove this chat" }
                                        .testTag("persona_remove_file_$idx"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = null, tint = c.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                // Import chat pill
                val canAddMore = importedFiles.size < WhatsAppChatParser.MAX_IMPORT_FILES
                if (canAddMore) {
                    val importLabel = when {
                        isEditMode && importedFiles.isEmpty() -> "Add more chat"
                        importedFiles.isEmpty() -> "Import chat"
                        else -> "Add a 2nd chat"
                    }
                    RapchaPill(
                        text = importLabel,
                        icon = Icons.Rounded.UploadFile,
                        busyText = if (isParsingFiles) "Reading file…" else null,
                        style = PillStyle.Soft,
                        onClick = {
                            documentPicker.launch(
                                arrayOf("text/plain", "application/zip", "application/x-zip-compressed", "*/*")
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .shakeOn(importShake)
                            .testTag("persona_import_whatsapp_button")
                    )
                }

                // Speaker selector
                if (parsedBundle != null && parsedBundle.speakersRanked.size >= 2) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Which one is you?",
                        style = RapchaType.Section,
                        color = c.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val speakers = parsedBundle.speakersRanked.take(4)
                    if (speakers.size <= 3) {
                        val speakerNames = speakers.map { it.first }
                        RapchaChoice(
                            options = speakerNames,
                            selected = selectedUserSpeaker,
                            onSelect = { selectedUserSpeaker = it },
                            container = c.surfaceContainerHigh,
                            optionModifier = { speaker -> Modifier.testTag("speaker_chip_$speaker") },
                            modifier = Modifier.shakeOn(whoShake)
                        ) { speaker, ink ->
                            val count = speakers.firstOrNull { it.first == speaker }?.second ?: 0
                            Text(
                                text = speaker,
                                style = RapchaType.Button,
                                fontSize = 15.sp,
                                color = ink,
                                maxLines = 1
                            )
                            Text(
                                text = numberFormatter.format(count),
                                style = RapchaType.Small,
                                color = ink.copy(alpha = 0.78f),
                                maxLines = 1
                            )
                        }
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.shakeOn(whoShake)
                        ) {
                            speakers.forEach { (speaker, count) ->
                                val isSelected = speaker.equals(selectedUserSpeaker, ignoreCase = true)
                                RapchaPill(
                                    text = "$speaker ${numberFormatter.format(count)}",
                                    icon = if (isSelected) Icons.Rounded.Check else null,
                                    style = if (isSelected) PillStyle.Main else PillStyle.Soft,
                                    onClick = { selectedUserSpeaker = speaker },
                                    after = 0L,
                                    modifier = Modifier.testTag("speaker_chip_$speaker")
                                )
                            }
                        }
                    }
                }

                // Inline error
                val activeErr = if (duplicateNameError) DUPLICATE_NAME_ERROR else (nameInlineError ?: parseError ?: analysisError)
                Spacer(modifier = Modifier.height(8.dp))
                Box(modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp)) {
                    if (activeErr != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = c.error, modifier = Modifier.size(18.dp))
                            Text(activeErr, style = RapchaType.Small, fontSize = 14.sp, color = c.error)
                        }
                    }
                }

            }

            PersonaSetupStep.REVIEW -> {
                val draft = draftResult
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    val hasCustomBadge = iconEmoji.isNotBlank() || iconKey.isNotBlank()
                    LongCookie(
                        action = saveAction,
                        icon = if (hasCustomBadge) null else Icons.Rounded.AddReaction,
                        size = 88.dp,
                        iconSize = 38.dp,
                        shape = Cookie12Soft,
                        container = c.surfaceContainerHigh,
                        content = c.primary,
                        modifier = Modifier
                            .popIn(draft?.suggestedName)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                enabled = saveAction.phase == LongPhase.Rest,
                                role = Role.Button
                            ) {
                                view.tick()
                                showIconPicker = true
                            }
                            .semantics { contentDescription = "Pick a badge" }
                            .testTag("persona_icon_badge_button"),
                        glyph = if (hasCustomBadge) {
                            {
                                ItemBadgeGlyph(
                                    iconEmoji = iconEmoji,
                                    iconKey = iconKey,
                                    iconColorKey = iconColorKey,
                                    defaultTint = c.primary,
                                    iconSize = 38.dp,
                                    emojiSize = 42.sp
                                )
                            }
                        } else null
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = if (isEditMode) "Upgrade ready" else "Persona ready",
                        style = RapchaType.PageTitle,
                        fontSize = 24.sp,
                        color = c.onSurface,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                PersonaIdentityEditorBlock(
                    name = name,
                    onNameChange = {
                        name = it
                        nameInlineError = null
                    },
                    pinnedToMainBar = pinnedToMainBar,
                    onPinnedChange = { pinnedToMainBar = it },
                    duplicateError = duplicateNameError,
                    nameShake = nameShake
                )

                if (draft != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    PersonaSummaryTraitsCard(
                        relationshipType = draft.relationshipType,
                        traits = draft.traits,
                        onExpandClick = { showFullSummarySheet = true }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                val activeErr = if (duplicateNameError) DUPLICATE_NAME_ERROR else nameInlineError
                Box(modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp)) {
                    if (activeErr != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = c.error, modifier = Modifier.size(18.dp))
                            Text(activeErr, style = RapchaType.Small, fontSize = 14.sp, color = c.error)
                        }
                    }
                }

            }
        }
    }

    if (showIconPicker) {
        IconEmojiPickerDialog(
            initialEmoji = iconEmoji,
            initialIconKey = iconKey,
            initialColorKey = iconColorKey,
            onDismiss = { showIconPicker = false },
            onClear = {
                iconEmoji = ""
                iconKey = ""
                iconColorKey = ""
                showIconPicker = false
            },
            onSelectEmoji = { chosen ->
                iconEmoji = chosen
                iconKey = ""
                iconColorKey = ""
                showIconPicker = false
            },
            onSelectIcon = { key, colorKey ->
                iconEmoji = ""
                iconKey = key
                iconColorKey = colorKey
                showIconPicker = false
            }
        )
    }

    val activeDraft = draftResult
    if (showFullSummarySheet && activeDraft != null) {
        RapchaSheet(
            onDismiss = { showFullSummarySheet = false },
            modifier = Modifier.testTag("persona_full_summary_sheet")
        ) { close ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Style summary",
                    style = RapchaType.PageTitle,
                    fontSize = 24.sp,
                    color = c.onSurface
                )
                val closeTap = rememberShortTap()
                val closeScale by animateFloatAsState(if (closeTap.down) 0.9f else 1f, RapchaMotion.bounce(350), label = "sum_x")
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .graphicsLayer {
                            scaleX = closeScale
                            scaleY = closeScale
                        }
                        .shortTap(closeTap, after = 60L, onClick = { close {} })
                        .semantics { contentDescription = "Close" }
                        .testTag("persona_summary_sheet_close"),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(c.surfaceContainerLow, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = null, tint = c.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = activeDraft.relationshipType,
                style = RapchaType.Body,
                fontWeight = FontWeight.SemiBold,
                color = c.onSurface
            )
            if (activeDraft.traits.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                PersonaTraitChipsRow(traits = activeDraft.traits, chipContainer = c.surfaceContainerLow)
            }
            Spacer(modifier = Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surfaceContainerLow, RoundedCornerShape(22.dp))
                    .padding(16.dp)
            ) {
                Text(
                    text = activeDraft.styleProfile,
                    style = RapchaType.Body,
                    lineHeight = 25.sp,
                    color = c.onSurface
                )
            }
        }
    }
}

@Composable
private fun ExportStepRow(number: Int, text: String) {
    val c = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .background(c.primaryContainer, SquareCookie),
            contentAlignment = Alignment.Center
        ) {
            Text("$number", style = RapchaType.Small, fontWeight = FontWeight.Bold, color = c.onPrimaryContainer)
        }
        Text(text, style = RapchaType.Soft, color = c.onSurface)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonaSummaryTraitsCard(
    relationshipType: String,
    traits: List<PersonaTrait>,
    onExpandClick: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val tap = rememberShortTap()
    val scale by animateFloatAsState(if (tap.down) 0.9f else 1f, RapchaMotion.bounce(350), label = "exp_s")
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.surfaceContainerLow, RoundedCornerShape(22.dp))
            .clickable(onClick = onExpandClick)
            .padding(start = 16.dp, end = 10.dp, top = 14.dp, bottom = 14.dp)
            .testTag("persona_summary_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(end = 48.dp)) {
            Text(
                text = relationshipType,
                style = RapchaType.Body,
                fontWeight = FontWeight.Medium,
                lineHeight = 22.sp,
                color = c.onSurface
            )
            if (traits.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                PersonaTraitChipsRow(traits = traits, chipContainer = c.surface)
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(48.dp)
                .shortTap(tap, after = 60L, onClick = onExpandClick)
                .semantics { contentDescription = "Open style summary" }
                .testTag("persona_summary_expand_button"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .background(c.surface, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.OpenInFull, contentDescription = null, tint = c.primary, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonaTraitChipsRow(
    traits: List<PersonaTrait>,
    chipContainer: androidx.compose.ui.graphics.Color
) {
    val c = MaterialTheme.colorScheme
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        traits.take(4).forEach { trait ->
            val vector = CuratedIconCatalog.resolveVector(trait.iconKey) ?: Icons.Rounded.AutoAwesome
            Row(
                modifier = Modifier
                    .heightIn(min = 32.dp)
                    .background(chipContainer, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(vector, contentDescription = null, tint = c.primary, modifier = Modifier.size(16.dp))
                Text(trait.label, style = RapchaType.Small, fontSize = 14.sp, color = c.onPrimaryContainer, maxLines = 1)
            }
        }
    }
}

@Composable
private fun PersonaIdentityEditorBlock(
    name: String,
    onNameChange: (String) -> Unit,
    pinnedToMainBar: Boolean,
    onPinnedChange: (Boolean) -> Unit,
    duplicateError: Boolean,
    nameShake: Int
) {
    val c = MaterialTheme.colorScheme
    val tones = rapchaTones()
    var focused by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .shakeOn(nameShake)
            .heightIn(min = 56.dp)
            .background(tones.field, RoundedCornerShape(18.dp))
            .then(
                when {
                    duplicateError -> Modifier.border(2.dp, c.error, RoundedCornerShape(18.dp))
                    focused -> Modifier.border(2.dp, c.primary, RoundedCornerShape(18.dp))
                    else -> Modifier
                }
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.weight(1f)) {
            if (name.isEmpty()) {
                Text("Name", style = RapchaType.Body, color = c.onSurfaceVariant.copy(alpha = 0.7f))
            }
            BasicTextField(
                value = name,
                onValueChange = { raw ->
                    onNameChange(raw.replace("\n", " ").replace("\r", " ").take(ToneRepository.MAX_NAME_LENGTH))
                },
                singleLine = true,
                textStyle = TextStyle(
                    color = c.onSurface,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = RapchaType.Body.fontFamily
                ),
                cursorBrush = SolidColor(c.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .semantics { contentDescription = "Persona name" }
                    .testTag("persona_name_input")
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "${name.length}/${ToneRepository.MAX_NAME_LENGTH}",
            style = RapchaType.Small,
            color = if (duplicateError) c.error else c.onSurfaceVariant
        )
    }

    Spacer(modifier = Modifier.height(12.dp))

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .background(c.surfaceContainerLow, RoundedCornerShape(18.dp))
            .padding(start = 10.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CookieIcon(
            icon = if (pinnedToMainBar) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
            size = 36.dp,
            iconSize = 20.dp,
            container = c.surface,
            content = c.primary
        )
        Text(
            text = "Pin to floating bar",
            style = RapchaType.Row,
            color = c.onSurface,
            modifier = Modifier.weight(1f)
        )
        RapchaSwitch(
            checked = pinnedToMainBar,
            onCheckedChange = onPinnedChange,
            modifier = Modifier.testTag("persona_pin_switch")
        )
    }
}

@Composable
private fun PersonaAnalyzingView(
    partnerName: String,
    isUpgrade: Boolean,
    messageCount: Int
) {
    val c = MaterialTheme.colorScheme
    val numberFormatter = remember { NumberFormat.getIntegerInstance() }
    val stages = remember(isUpgrade, messageCount, partnerName) {
        if (isUpgrade) {
            listOf(
                "Reading newer messages…",
                "Updating tone and style…",
                "Keeping your chat memory…"
            )
        } else {
            listOf(
                "Reading ${numberFormatter.format(messageCount)} messages…",
                "Learning how you text $partnerName…",
                "Building your persona…"
            )
        }
    }
    var stageIdx by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(1_800L)
            stageIdx = (stageIdx + 1) % stages.size
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 22.dp)
            .testTag("persona_analyzing_view"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .background(c.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            MorphLoader(size = 64.dp, color = c.primary)
        }
        Spacer(modifier = Modifier.height(18.dp))
        Text(
            text = if (isUpgrade) "Upgrading persona" else "Building persona",
            style = RapchaType.PageTitle,
            fontSize = 24.sp,
            color = c.onSurface
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stages[stageIdx],
            style = RapchaType.Soft,
            color = c.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}
