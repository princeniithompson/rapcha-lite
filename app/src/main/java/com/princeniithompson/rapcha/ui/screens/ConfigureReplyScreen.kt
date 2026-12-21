package com.princeniithompson.rapcha.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.data.ReplyPersona
import com.princeniithompson.rapcha.data.ReplyPersonaRepository
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth

@Composable
internal fun ConfigureReplyScreen(
    onClose: () -> Unit,
    onOpenPersonaHistory: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    LaunchedEffect(Unit) {
        ReplyPersonaRepository.init(context)
    }

    val personas by ReplyPersonaRepository.personas.collectAsState()
    val repoOrderIds by ReplyPersonaRepository.replyOrderIds.collectAsState()
    val disabledBuiltIns by ReplyPersonaRepository.disabledBuiltInReplyIds.collectAsState()

    var orderedIds by remember { mutableStateOf(repoOrderIds) }
    val reorderHistory = remember { ReorderHistoryStack() }
    var orderBeforeDrag by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var showCreatePersonaDialog by rememberSaveable { mutableStateOf(false) }
    var editingPersonaId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingPersonaId by rememberSaveable { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            ReplyPersonaRepository.reorderReplyOptions(orderedIds)
            reorderHistory.clear()
        }
    }

    LaunchedEffect(repoOrderIds, personas) {
        val validIds = (ReplyPersonaRepository.BUILTIN_REPLY_IDS + personas.map { it.id }).toSet()
        val kept = orderedIds.filter { it in validIds }
        val added = repoOrderIds.filter { it in validIds && it !in kept }
        val extras = personas.map { it.id }.filter { it !in kept && it !in added }
        val merged = kept + added + extras
        if (merged != orderedIds) {
            orderedIds = merged
        }
    }

    val personasById = remember(personas) { personas.associateBy { it.id } }

    val chipItems = remember(orderedIds, personasById, disabledBuiltIns) {
        orderedIds.mapNotNull { id ->
            val builtIn = ReplyPersonaRepository.replyLengthForBuiltInId(id)
            if (builtIn != null) {
                CloudChipItem(
                    id = id,
                    label = builtIn.displayName,
                    enabled = id !in disabledBuiltIns
                )
            } else {
                val persona = personasById[id] ?: return@mapNotNull null
                CloudChipItem(
                    id = persona.id,
                    label = persona.name,
                    enabled = persona.enabled,
                    iconEmoji = persona.iconEmoji,
                    iconKey = persona.iconKey,
                    iconColorKey = persona.iconColorKey
                )
            }
        }
    }

    val selectedBuiltInLength = remember(selectedId) {
        selectedId?.let { ReplyPersonaRepository.replyLengthForBuiltInId(it) }
    }
    val selectedPersona = remember(selectedId, personasById) {
        selectedId?.let { personasById[it] }
    }
    val editingPersona = remember(editingPersonaId, personasById) {
        editingPersonaId?.let { personasById[it] }
    }
    val deletingPersona = remember(deletingPersonaId, personasById) {
        deletingPersonaId?.let { personasById[it] }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) { selectedId = null }
            .testTag("config_reply_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
    Column(
        modifier = Modifier
            .widthIn(max = AdaptiveContentMaxWidth)
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Top bar: Close (X) + Reply + Undo / Redo
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    ReplyPersonaRepository.reorderReplyOptions(orderedIds)
                    reorderHistory.clear()
                    onClose()
                },
                modifier = Modifier.testTag("config_reply_close_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Close",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Reply",
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            UndoRedoActionRow(
                canUndo = reorderHistory.canUndo,
                canRedo = reorderHistory.canRedo,
                onUndo = {
                    val restored = reorderHistory.undo(orderedIds) ?: return@UndoRedoActionRow
                    HapticFeedbackHelper.triggerSwapTick(context, view)
                    orderedIds = restored
                    ReplyPersonaRepository.reorderReplyOptions(restored)
                },
                onRedo = {
                    val restored = reorderHistory.redo(orderedIds) ?: return@UndoRedoActionRow
                    HapticFeedbackHelper.triggerSwapTick(context, view)
                    orderedIds = restored
                    ReplyPersonaRepository.reorderReplyOptions(restored)
                },
                testTagPrefix = "config_reply"
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            // Expandable Top Inspector Card
            AnimatedVisibility(
                visible = selectedBuiltInLength != null || selectedPersona != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                when {
                    selectedPersona != null -> {
                        ReplyPersonaInspectorCard(
                            persona = selectedPersona,
                            onOpenHistory = { onOpenPersonaHistory(selectedPersona.id) },
                            onEdit = { editingPersonaId = selectedPersona.id },
                            onDelete = { deletingPersonaId = selectedPersona.id },
                            onTogglePin = {
                                ReplyPersonaRepository.setPersonaPinned(
                                    selectedPersona.id,
                                    !selectedPersona.pinnedToMainBar
                                )
                            },
                            onToggleEnabled = {
                                ReplyPersonaRepository.setPersonaEnabled(
                                    selectedPersona.id,
                                    !selectedPersona.enabled
                                )
                            },
                            modifier = Modifier.padding(bottom = 18.dp)
                        )
                    }
                    selectedBuiltInLength != null && selectedId != null -> {
                        val builtInId = selectedId!!
                        val isEnabled = builtInId !in disabledBuiltIns
                        BuiltInReplyInspectorCard(
                            name = selectedBuiltInLength.displayName,
                            description = selectedBuiltInLength.guidance,
                            enabled = isEnabled,
                            onToggleEnabled = {
                                ReplyPersonaRepository.setBuiltInReplyEnabled(builtInId, !isEnabled)
                            },
                            modifier = Modifier.padding(bottom = 18.dp)
                        )
                    }
                }
            }

            if (selectedBuiltInLength == null && selectedPersona == null) {
                Spacer(modifier = Modifier.height(14.dp))
            }

            DraggableChipCloud(
                items = chipItems,
                selectedId = selectedId,
                onChipClick = { id -> selectedId = if (selectedId == id) null else id },
                onDragStarted = { startIds -> orderBeforeDrag = startIds },
                onReorder = { newOrder -> orderedIds = newOrder },
                onDragFinished = { finalIds ->
                    orderedIds = finalIds
                    if (orderBeforeDrag.isNotEmpty() && orderBeforeDrag != finalIds) {
                        reorderHistory.recordTransition(orderBeforeDrag, finalIds)
                    }
                    ReplyPersonaRepository.reorderReplyOptions(finalIds)
                },
                testTagPrefix = "config_reply_chip"
            )

            Spacer(modifier = Modifier.height(24.dp))
        }

        Text(
            text = "Tap + to import 1 or 2 WhatsApp chats and build a smart Yes / No reply persona with ongoing memory. Tap any chip to inspect, pin, or view history.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() }
                ) { selectedId = null }
                .padding(horizontal = 10.dp, vertical = 6.dp)
        )

        Spacer(modifier = Modifier.height(8.dp))

        CenteredAddCircleButton(
            contentDescription = "Create WhatsApp reply persona",
            onClick = { showCreatePersonaDialog = true },
            testTag = "config_reply_add_button"
        )

        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = {
                ReplyPersonaRepository.reorderReplyOptions(orderedIds)
                reorderHistory.clear()
                onClose()
            },
            shape = RoundedCornerShape(26.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp)
                .height(52.dp)
                .testTag("config_reply_save_button")
        ) {
            Text(
                text = "Save",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
    }

    if (showCreatePersonaDialog) {
        ReplyPersonaSetupDialog(
            existingPersona = null,
            onDismiss = { showCreatePersonaDialog = false },
            onSaved = { createdId ->
                showCreatePersonaDialog = false
                selectedId = createdId
            }
        )
    }

    editingPersona?.let { target ->
        ReplyPersonaSetupDialog(
            existingPersona = target,
            onDismiss = { editingPersonaId = null },
            onSaved = {
                editingPersonaId = null
            }
        )
    }

    deletingPersona?.let { target ->
        ConfirmDeleteItemDialog(
            itemType = "reply persona",
            itemName = target.name,
            onDismiss = { deletingPersonaId = null },
            onConfirm = {
                ReplyPersonaRepository.deletePersona(target.id)
                if (selectedId == target.id) selectedId = null
                deletingPersonaId = null
            }
        )
    }
}

@Composable
private fun BuiltInReplyInspectorCard(
    name: String,
    description: String,
    enabled: Boolean,
    onToggleEnabled: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) {}
            .testTag("config_reply_builtin_inspector")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Text(
                text = name,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = description.replaceFirstChar { it.uppercase() },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(12.dp))
            InspectorOutlineButton(
                icon = if (enabled) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                label = if (enabled) "Disable" else "Enable",
                enabled = true,
                onClick = onToggleEnabled,
                testTag = "config_reply_builtin_toggle_button",
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ReplyPersonaInspectorCard(
    persona: ReplyPersona,
    onOpenHistory: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleEnabled: () -> Unit,
    modifier: Modifier = Modifier
) {
    val active = persona.activeSession
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) {}
            .testTag("config_reply_persona_inspector")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (persona.iconEmoji.isNotBlank() || persona.iconKey.isNotBlank()) {
                    ItemBadgeGlyph(
                        iconEmoji = persona.iconEmoji,
                        iconKey = persona.iconKey,
                        iconColorKey = persona.iconColorKey,
                        defaultTint = MaterialTheme.colorScheme.primary,
                        iconSize = 20.dp,
                        emojiSize = 19.sp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = persona.name,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (persona.relationshipType.isNotBlank()) {
                        Text(
                            text = persona.relationshipType,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (persona.pinnedToMainBar) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PushPin,
                                contentDescription = "Pinned",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Pinned",
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Memory progress strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Chat ${active.sessionNumber} Memory • ${active.usagePercent}%",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${persona.totalRecordedTurns} replies • ${persona.coachingRules.size} rules",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { active.usageFraction.coerceIn(0.02f, 1f) },
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Primary action: History & Coach
            Button(
                onClick = onOpenHistory,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("persona_open_history_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.History,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "History & Coach",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Delete | Edit / Upgrade
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                InspectorOutlineButton(
                    icon = Icons.Outlined.Delete,
                    label = "Delete",
                    enabled = true,
                    onClick = onDelete,
                    testTag = "persona_delete_button",
                    modifier = Modifier.weight(1f)
                )
                InspectorOutlineButton(
                    icon = Icons.Outlined.Edit,
                    label = "Edit / Upgrade",
                    enabled = true,
                    onClick = onEdit,
                    testTag = "persona_edit_button",
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Pin to main bar | Disable
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                InspectorOutlineButton(
                    icon = if (persona.pinnedToMainBar) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                    label = if (persona.pinnedToMainBar) "Unpin" else "Pin to Bar",
                    enabled = true,
                    onClick = onTogglePin,
                    testTag = "persona_pin_button",
                    modifier = Modifier.weight(1f)
                )
                InspectorOutlineButton(
                    icon = if (persona.enabled) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    label = if (persona.enabled) "Disable" else "Enable",
                    enabled = true,
                    onClick = onToggleEnabled,
                    testTag = "persona_toggle_button",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
