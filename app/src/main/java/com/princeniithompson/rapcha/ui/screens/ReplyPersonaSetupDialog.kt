package com.princeniithompson.rapcha.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.princeniithompson.rapcha.data.ImportedChatFile
import com.princeniithompson.rapcha.data.PersonaAnalysisDraft
import com.princeniithompson.rapcha.data.PersonaTrait
import com.princeniithompson.rapcha.data.ReplyPersona
import com.princeniithompson.rapcha.data.ReplyPersonaGeminiClient
import com.princeniithompson.rapcha.data.ReplyPersonaRepository
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.data.UserProfileRepository
import com.princeniithompson.rapcha.data.WhatsAppChatParser
import com.princeniithompson.rapcha.ui.components.AdaptiveDialogMaxWidth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

private enum class PersonaSetupStep {
    IMPORT_OR_EDIT,
    ANALYZING,
    REVIEW
}

/**
 * Multi-step dialog for automatically building a new WhatsApp-trained Reply Persona (from 1–2
 * `.txt` or `.zip` WhatsApp exports) or editing/upgrading an existing persona later.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun ReplyPersonaSetupDialog(
    existingPersona: ReplyPersona?,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val userProfile by UserProfileRepository.profile.collectAsState()
    val numberFormatter = remember { NumberFormat.getIntegerInstance() }

    val isEditMode = existingPersona != null
    var stepName by rememberSaveable { mutableStateOf(PersonaSetupStep.IMPORT_OR_EDIT.name) }
    val step = runCatching { PersonaSetupStep.valueOf(stepName) }
        .getOrDefault(PersonaSetupStep.IMPORT_OR_EDIT)
    var importedFiles by remember { mutableStateOf<List<ImportedChatFile>>(emptyList()) }
    var selectedUserSpeaker by rememberSaveable { mutableStateOf(existingPersona?.userSpeakerName.orEmpty()) }
    var parseError by rememberSaveable { mutableStateOf<String?>(null) }
    var analysisError by rememberSaveable { mutableStateOf<String?>(null) }
    var isParsingFiles by remember { mutableStateOf(false) }

    // Editable fields (populated from existingPersona in Edit mode or from Gemini draft after analysis)
    var name by rememberSaveable { mutableStateOf(existingPersona?.name.orEmpty().take(ToneRepository.MAX_NAME_LENGTH)) }
    var iconEmoji by rememberSaveable { mutableStateOf(existingPersona?.iconEmoji.orEmpty()) }
    var iconKey by rememberSaveable { mutableStateOf(existingPersona?.iconKey.orEmpty()) }
    var iconColorKey by rememberSaveable { mutableStateOf(existingPersona?.iconColorKey.orEmpty()) }
    var pinnedToMainBar by rememberSaveable { mutableStateOf(existingPersona?.pinnedToMainBar ?: false) }
    var draftResult by remember { mutableStateOf<PersonaAnalysisDraft?>(null) }
    var showIconPicker by rememberSaveable { mutableStateOf(false) }
    var showFullSummarySheet by rememberSaveable { mutableStateOf(false) }

    // If recreated while an in-flight analysis coroutine was killed, return cleanly to IMPORT_OR_EDIT.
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
            }
            if (firstFailure != null) {
                parseError = firstFailure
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
                stepName = PersonaSetupStep.REVIEW.name
            }.onFailure { err ->
                analysisError = err.message ?: "Gemini could not analyze the chat. Please retry."
                stepName = PersonaSetupStep.IMPORT_OR_EDIT.name
            }
        }
    }

    val trimmedName = ToneRepository.sanitizeName(name)
    val duplicateNameError = trimmedName.isNotEmpty() &&
        ReplyPersonaRepository.isPersonaNameDuplicate(trimmedName, excludeId = existingPersona?.id)

    Dialog(
        onDismissRequest = { if (step != PersonaSetupStep.ANALYZING) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = step != PersonaSetupStep.ANALYZING,
            dismissOnBackPress = step != PersonaSetupStep.ANALYZING
        )
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)),
            modifier = Modifier
                .widthIn(max = AdaptiveDialogMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 20.dp)
                .heightIn(max = 640.dp)
                .testTag("reply_persona_setup_dialog")
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Scrollable body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 20.dp)
                ) {
                    when (step) {
                        PersonaSetupStep.ANALYZING -> {
                            PersonaAnalyzingView(
                                partnerName = partnerSpeaker.ifBlank { existingPersona?.name ?: "this chat" },
                                isUpgrade = isEditMode,
                                messageCount = parsedBundle?.allMessages?.size ?: 0
                            )
                        }

                        PersonaSetupStep.IMPORT_OR_EDIT -> {
                            Text(
                                text = if (isEditMode) "Edit persona" else "New persona",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            )

                            if (isEditMode) {
                                Spacer(modifier = Modifier.height(16.dp))
                                PersonaIdentityEditorBlock(
                                    name = name,
                                    onNameChange = { name = it },
                                    iconEmoji = iconEmoji,
                                    iconKey = iconKey,
                                    iconColorKey = iconColorKey,
                                    pinnedToMainBar = pinnedToMainBar,
                                    onPinnedChange = { pinnedToMainBar = it },
                                    duplicateError = duplicateNameError,
                                    onOpenIconPicker = { showIconPicker = true }
                                )
                                Spacer(modifier = Modifier.height(18.dp))
                                Text(
                                    text = "Upgrade chat",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                            } else {
                                Spacer(modifier = Modifier.height(16.dp))
                            }

                            // Clean File Card: vector file icon + message count only
                            val canAddMore = importedFiles.size < WhatsAppChatParser.MAX_IMPORT_FILES
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.24f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    importedFiles.forEachIndexed { idx, file ->
                                        val formattedCount = numberFormatter.format(file.messageCount)
                                        val countLabel = if (file.messageCount == 1) {
                                            "$formattedCount message"
                                        } else {
                                            "$formattedCount messages"
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = MaterialTheme.colorScheme.surface,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("persona_imported_file_card_$idx")
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(40.dp)
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Outlined.Description,
                                                        contentDescription = "Chat file",
                                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                                Text(
                                                    text = countLabel,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    fontSize = 16.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                IconButton(
                                                    onClick = {
                                                        importedFiles = importedFiles.toMutableList().apply { removeAt(idx) }
                                                    },
                                                    modifier = Modifier
                                                        .size(48.dp)
                                                        .testTag("persona_remove_file_$idx")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Filled.Close,
                                                        contentDescription = "Remove file",
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (canAddMore) {
                                        OutlinedButton(
                                            onClick = {
                                                documentPicker.launch(
                                                    arrayOf("text/plain", "application/zip", "application/x-zip-compressed", "*/*")
                                                )
                                            },
                                            enabled = !isParsingFiles,
                                            shape = RoundedCornerShape(14.dp),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("persona_import_whatsapp_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.UploadFile,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = when {
                                                    isParsingFiles -> "Reading file..."
                                                    importedFiles.isEmpty() -> "Import chat"
                                                    else -> "Add 2nd chat"
                                                },
                                                color = MaterialTheme.colorScheme.primary,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }

                            // Speaker pills
                            if (parsedBundle != null && parsedBundle.speakersRanked.size >= 2) {
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    text = "Who are you?",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    parsedBundle.speakersRanked.take(4).forEach { (speaker, count) ->
                                        val isSelected = speaker.equals(selectedUserSpeaker, ignoreCase = true)
                                        Surface(
                                            shape = RoundedCornerShape(16.dp),
                                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                            border = BorderStroke(
                                                width = if (isSelected) 2.dp else 1.dp,
                                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                                            ),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .clip(RoundedCornerShape(16.dp))
                                                .clickable { selectedUserSpeaker = speaker }
                                                .testTag("speaker_chip_$speaker")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                if (isSelected) {
                                                    Icon(
                                                        imageVector = Icons.Filled.Check,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onPrimary,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                }
                                                Text(
                                                    text = if (isSelected) "$speaker (You)" else "$speaker (${numberFormatter.format(count)})",
                                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                                    fontSize = 14.sp,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            val activeErr = analysisError ?: parseError
                            if (activeErr != null) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Outlined.ErrorOutline,
                                        contentDescription = "Error",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = activeErr,
                                        color = MaterialTheme.colorScheme.error,
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp
                                    )
                                }
                            }
                        }

                        PersonaSetupStep.REVIEW -> {
                            val draft = draftResult
                            Text(
                                text = if (isEditMode) "Upgrade Ready" else "Persona Ready",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(modifier = Modifier.height(16.dp))

                            // Live Container Pill Preview (shows either Emoji or Colored Vector Icon)
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                                    modifier = Modifier.heightIn(min = 44.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (iconEmoji.isNotBlank() || iconKey.isNotBlank()) {
                                            ItemBadgeGlyph(
                                                iconEmoji = iconEmoji,
                                                iconKey = iconKey,
                                                iconColorKey = iconColorKey,
                                                defaultTint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                iconSize = 18.dp,
                                                emojiSize = 17.sp
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                        }
                                        Text(
                                            text = trimmedName.ifBlank { "Persona" },
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            PersonaIdentityEditorBlock(
                                name = name,
                                onNameChange = { name = it },
                                iconEmoji = iconEmoji,
                                iconKey = iconKey,
                                iconColorKey = iconColorKey,
                                pinnedToMainBar = pinnedToMainBar,
                                onPinnedChange = { pinnedToMainBar = it },
                                duplicateError = duplicateNameError,
                                onOpenIconPicker = { showIconPicker = true }
                            )

                            if (draft != null) {
                                Spacer(modifier = Modifier.height(14.dp))
                                PersonaSummaryTraitsCard(
                                    relationshipType = draft.relationshipType,
                                    traits = draft.traits,
                                    onExpandClick = { showFullSummarySheet = true }
                                )
                            }
                        }
                    }
                }

                // Pinned bottom action buttons (always visible while body scrolls)
                if (step != PersonaSetupStep.ANALYZING) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        thickness = 1.dp
                    )
                    when (step) {
                        PersonaSetupStep.IMPORT_OR_EDIT -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onDismiss,
                                    shape = RoundedCornerShape(24.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("persona_cancel_button")
                                ) {
                                    Text(
                                        text = "Cancel",
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.sp
                                    )
                                }
                                if (importedFiles.isNotEmpty()) {
                                    Button(
                                        onClick = { startGeminiAnalysis() },
                                        shape = RoundedCornerShape(24.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("persona_build_with_gemini_button")
                                    ) {
                                        Text(
                                            text = if (isEditMode) "Upgrade" else "Build",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp
                                        )
                                    }
                                } else if (isEditMode) {
                                    val canUpdateMeta = trimmedName.isNotEmpty() && !duplicateNameError
                                    Button(
                                        onClick = {
                                            val ok = ReplyPersonaRepository.updatePersonaMetadata(
                                                personaId = existingPersona!!.id,
                                                name = trimmedName,
                                                iconEmoji = iconEmoji,
                                                iconKey = iconKey,
                                                iconColorKey = iconColorKey,
                                                pinnedToMainBar = pinnedToMainBar
                                            )
                                            if (ok) onSaved(existingPersona.id)
                                        },
                                        enabled = canUpdateMeta,
                                        shape = RoundedCornerShape(24.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("persona_update_meta_button")
                                    ) {
                                        Text(
                                            text = "Save",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp
                                        )
                                    }
                                } else {
                                    Button(
                                        onClick = {},
                                        enabled = false,
                                        shape = RoundedCornerShape(24.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                    ) {
                                        Text("Build", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                    }
                                }
                            }
                        }

                        PersonaSetupStep.REVIEW -> {
                            val draft = draftResult
                            val canSave = trimmedName.isNotEmpty() && !duplicateNameError && draft != null
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { stepName = PersonaSetupStep.IMPORT_OR_EDIT.name },
                                    shape = RoundedCornerShape(24.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("persona_back_button")
                                ) {
                                    Text(
                                        text = "Back",
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.sp
                                    )
                                }
                                Button(
                                    onClick = {
                                        val resolvedDraft = draft ?: return@Button
                                        val bundle = parsedBundle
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
                                    },
                                    enabled = canSave,
                                    shape = RoundedCornerShape(24.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("persona_final_save_button")
                                ) {
                                    Text(
                                        text = "Save",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp
                                    )
                                }
                            }
                        }

                        PersonaSetupStep.ANALYZING -> Unit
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
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showFullSummarySheet = false },
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
                    .testTag("persona_full_summary_sheet")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Style summary",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { showFullSummarySheet = false },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("persona_summary_sheet_close")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close summary",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = activeDraft.relationshipType,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 23.sp
                    )
                    if (activeDraft.traits.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        PersonaTraitChipsRow(traits = activeDraft.traits)
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = activeDraft.styleProfile,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 16.sp,
                        lineHeight = 25.sp
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonaSummaryTraitsCard(
    relationshipType: String,
    traits: List<PersonaTrait>,
    onExpandClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onExpandClick)
            .testTag("persona_summary_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = relationshipType,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 21.sp,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                IconButton(
                    onClick = onExpandClick,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("persona_summary_expand_button")
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInFull,
                            contentDescription = "Open full summary",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (traits.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                PersonaTraitChipsRow(traits = traits)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonaTraitChipsRow(traits: List<PersonaTrait>) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        traits.take(4).forEach { trait ->
            val vector = CuratedIconCatalog.resolveVector(trait.iconKey) ?: Icons.Rounded.AutoAwesome
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = vector,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = trait.label,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun PersonaIdentityEditorBlock(
    name: String,
    onNameChange: (String) -> Unit,
    iconEmoji: String,
    iconKey: String,
    iconColorKey: String,
    pinnedToMainBar: Boolean,
    onPinnedChange: (Boolean) -> Unit,
    duplicateError: Boolean,
    onOpenIconPicker: () -> Unit
) {
    Text(
        text = "Name & badge",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium
    )
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val hasCustomBadge = iconEmoji.isNotBlank() || iconKey.isNotBlank()
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (hasCustomBadge) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    else MaterialTheme.colorScheme.surfaceVariant
                )
                .border(
                    width = 1.dp,
                    color = if (hasCustomBadge) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(14.dp)
                )
                .clickable(onClick = onOpenIconPicker)
                .testTag("persona_icon_badge_button"),
            contentAlignment = Alignment.Center
        ) {
            if (hasCustomBadge) {
                ItemBadgeGlyph(
                    iconEmoji = iconEmoji,
                    iconKey = iconKey,
                    iconColorKey = iconColorKey,
                    defaultTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    iconSize = 22.dp,
                    emojiSize = 22.sp
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.AddReaction,
                    contentDescription = "Choose emoji or vector icon",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 52.dp)
                .background(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(14.dp)
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (name.isEmpty()) {
                    Text(
                        text = "Ex: Charity",
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        fontSize = 16.sp
                    )
                }
                BasicTextField(
                    value = name,
                    onValueChange = { raw ->
                        onNameChange(
                            raw.replace("\n", " ").replace("\r", " ")
                                .take(ToneRepository.MAX_NAME_LENGTH)
                        )
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("persona_name_input")
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "${name.length}/${ToneRepository.MAX_NAME_LENGTH}",
                color = if (duplicateError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp
            )
        }
    }

    if (duplicateError) {
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = DUPLICATE_NAME_ERROR,
            color = MaterialTheme.colorScheme.error,
            fontSize = 13.sp
        )
    }

    Spacer(modifier = Modifier.height(12.dp))

    // Pin row: vector pin icon + label + switch (no helper line)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (pinnedToMainBar) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surface
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (pinnedToMainBar) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                    contentDescription = "Pin to main bar",
                    tint = if (pinnedToMainBar) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "Pin to main bar",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = pinnedToMainBar,
                onCheckedChange = onPinnedChange,
                modifier = Modifier.testTag("persona_pin_switch")
            )
        }
    }
}

@Composable
private fun PersonaAnalyzingView(
    partnerName: String,
    isUpgrade: Boolean,
    messageCount: Int
) {
    val numberFormatter = remember { NumberFormat.getIntegerInstance() }
    val infiniteTransition = rememberInfiniteTransition(label = "persona_build_anim")
    val scale by infiniteTransition.animateFloat(
        initialValue = 0.86f,
        targetValue = 1.16f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 820, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "sparkle_scale"
    )
    val rotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2_800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sparkle_rotation"
    )

    val stages = remember(isUpgrade, messageCount, partnerName) {
        if (isUpgrade) {
            listOf(
                "Reading newer messages...",
                "Updating tone and style...",
                "Keeping your chat memory..."
            )
        } else {
            listOf(
                "Reading ${numberFormatter.format(messageCount)} messages...",
                "Learning how you text $partnerName...",
                "Building your persona..."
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
            .padding(vertical = 26.dp)
            .testTag("persona_analyzing_view"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(74.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Filled.AutoAwesome,
                contentDescription = "Analyzing chats",
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .size(34.dp)
                    .graphicsLayer { rotationZ = rotation }
            )
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = if (isUpgrade) "Upgrading persona..." else "Building persona...",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stages[stageIdx],
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 15.sp,
            textAlign = TextAlign.Center
        )
    }
}
