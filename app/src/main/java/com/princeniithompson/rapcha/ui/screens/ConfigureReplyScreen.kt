package com.princeniithompson.rapcha.ui.screens

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.SpeakerNotesOff
import androidx.compose.material.icons.outlined.PushPin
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.data.ReplyLength
import com.princeniithompson.rapcha.data.ReplyPersona
import com.princeniithompson.rapcha.data.ReplyPersonaRepository
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth
import com.princeniithompson.rapcha.ui.expressive.BarIcon
import com.princeniithompson.rapcha.ui.expressive.CookieFab
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.LocalRapchaSnack
import com.princeniithompson.rapcha.ui.expressive.PillStyle
import com.princeniithompson.rapcha.ui.expressive.RapchaMotion
import com.princeniithompson.rapcha.ui.expressive.RapchaPill
import com.princeniithompson.rapcha.ui.expressive.RapchaSheet
import com.princeniithompson.rapcha.ui.expressive.RapchaSwitch
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SnackKind
import com.princeniithompson.rapcha.ui.expressive.WavyLines
import com.princeniithompson.rapcha.ui.expressive.popIn

private fun builtInReplyExample(length: ReplyLength): Pair<String, String> = when (length) {
    ReplyLength.SHORT -> "Hello, how are you?" to "I'm fine."
    ReplyLength.MEDIUM -> "Hello, how are you?" to "I'm fine, thank you. And you? Hope you're doing well."
    ReplyLength.LONG -> "Hello, how are you?" to "I'm fine, thank you! And you? I hope you're doing well and everyone at home is good. It's been a while, we should catch up soon."
    ReplyLength.NO_REPLY -> "Can you come out tonight?" to "I'd love to, but I'm really tired today. Let's plan another day."
}

private fun builtInWaveCount(length: ReplyLength): Int? = when (length) {
    ReplyLength.SHORT -> 2
    ReplyLength.MEDIUM -> 3
    ReplyLength.LONG -> 4
    ReplyLength.NO_REPLY -> null
}

@Composable
internal fun ConfigureReplyScreen(
    onClose: () -> Unit,
    onOpenPersonaHistory: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val snack = LocalRapchaSnack.current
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

    val c = MaterialTheme.colorScheme
    val fabBottom by animateDpAsState(
        targetValue = if (snack.message != null) 84.dp else 20.dp,
        animationSpec = RapchaMotion.bounce(450),
        label = "reply_fab_bottom"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.background)
            .testTag("config_reply_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = AdaptiveContentMaxWidth)
                .fillMaxSize()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BarIcon(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    onClick = {
                        ReplyPersonaRepository.reorderReplyOptions(orderedIds)
                        reorderHistory.clear()
                        onClose()
                    },
                    modifier = Modifier.testTag("config_reply_close_button")
                )
                Spacer(modifier = Modifier.weight(1f))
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
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 112.dp)
            ) {
                Row(
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CookieIcon(
                        icon = Icons.AutoMirrored.Rounded.Reply,
                        size = 44.dp,
                        iconSize = 24.dp,
                        container = c.primaryContainer,
                        content = c.onPrimaryContainer
                    )
                    Text(
                        text = "Reply",
                        style = RapchaType.PageTitle,
                        color = c.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                GridHintRow(
                    firstIcon = Icons.Rounded.OpenWith,
                    firstText = "Hold to move",
                    secondIcon = Icons.Rounded.Add,
                    secondText = "New persona"
                )

                DraggableChipCloud(
                    items = chipItems,
                    selectedId = selectedId,
                    onChipClick = { id -> selectedId = id },
                    onDragStarted = { startIds -> orderBeforeDrag = startIds },
                    onReorder = { newOrder -> orderedIds = newOrder },
                    onDragFinished = { finalIds ->
                        orderedIds = finalIds
                        if (orderBeforeDrag.isNotEmpty() && orderBeforeDrag != finalIds) {
                            reorderHistory.recordTransition(orderBeforeDrag, finalIds)
                        }
                        ReplyPersonaRepository.reorderReplyOptions(finalIds)
                    },
                    testTagPrefix = "config_reply_chip",
                    customGlyph = { item, ink ->
                        val builtIn = ReplyPersonaRepository.replyLengthForBuiltInId(item.id)
                        if (builtIn != null) {
                            val waves = builtInWaveCount(builtIn)
                            if (waves != null) {
                                WavyLines(count = waves, size = 38.dp, color = ink, draw = false)
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.SpeakerNotesOff,
                                    contentDescription = null,
                                    tint = ink,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        } else {
                            ItemBadgeGlyph(
                                iconEmoji = item.iconEmoji,
                                iconKey = item.iconKey,
                                iconColorKey = item.iconColorKey,
                                defaultTint = ink,
                                iconSize = 28.dp,
                                emojiSize = 30.sp
                            )
                        }
                    },
                    modifier = Modifier.padding(horizontal = 10.dp)
                )
            }
        }

        CookieFab(
            contentDescription = "New persona",
            onClick = { showCreatePersonaDialog = true },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = fabBottom)
                .testTag("config_reply_add_button")
        )
    }

    if (selectedBuiltInLength != null && selectedId != null) {
        val builtInId = selectedId!!
        val isEnabled = builtInId !in disabledBuiltIns
        BuiltInReplyInspectorSheet(
            length = selectedBuiltInLength,
            enabled = isEnabled,
            onDismiss = { selectedId = null },
            onToggleEnabled = {
                ReplyPersonaRepository.setBuiltInReplyEnabled(builtInId, !isEnabled)
            }
        )
    } else if (selectedPersona != null) {
        ReplyPersonaInspectorSheet(
            persona = selectedPersona,
            onDismiss = { selectedId = null },
            onOpenHistory = {
                selectedId = null
                onOpenPersonaHistory(selectedPersona.id)
            },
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
            }
        )
    }

    if (showCreatePersonaDialog) {
        ReplyPersonaSetupDialog(
            existingPersona = null,
            onDismiss = { showCreatePersonaDialog = false },
            onSaved = { createdId ->
                showCreatePersonaDialog = false
                selectedId = createdId
                snack.show("Persona saved")
            }
        )
    }

    editingPersona?.let { target ->
        ReplyPersonaSetupDialog(
            existingPersona = target,
            onDismiss = { editingPersonaId = null },
            onSaved = {
                editingPersonaId = null
                selectedId = null
                snack.show("Saved")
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
                snack.show("Deleted", icon = Icons.Rounded.DeleteOutline, kind = SnackKind.Removed)
            }
        )
    }
}

@Composable
private fun BuiltInReplyInspectorSheet(
    length: ReplyLength,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onToggleEnabled: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val waves = builtInWaveCount(length)
    val (sampleIn, sampleOut) = builtInReplyExample(length)

    RapchaSheet(
        onDismiss = onDismiss,
        modifier = Modifier.testTag("config_reply_builtin_inspector")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.5f }) {
                CookieIcon(
                    icon = null,
                    size = 56.dp,
                    container = c.surfaceContainerHigh,
                    content = c.primary,
                    glyph = {
                        if (waves != null) {
                            WavyLines(count = waves, size = 34.dp, color = c.primary, draw = true)
                        } else {
                            Icon(
                                Icons.Rounded.SpeakerNotesOff,
                                contentDescription = null,
                                tint = c.primary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                )
            }
            Column(modifier = Modifier.weight(1f).padding(top = 2.dp)) {
                Text(length.displayName, style = RapchaType.Name, color = c.onSurface)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    length.guidance.replaceFirstChar { it.uppercase() },
                    style = RapchaType.Soft,
                    color = c.onSurfaceVariant
                )
            }
            RapchaSwitch(
                checked = enabled,
                onCheckedChange = { onToggleEnabled() },
                modifier = Modifier.testTag("config_reply_builtin_toggle_button")
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.surfaceContainerLow, RoundedCornerShape(22.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.Start)
                    .widthIn(max = 260.dp)
                    .background(
                        c.surface,
                        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 6.dp)
                    )
                    .padding(horizontal = 13.dp, vertical = 9.dp)
            ) {
                Text(sampleIn, style = RapchaType.Soft, color = c.onSurface)
            }
            Box(
                modifier = Modifier
                    .align(Alignment.End)
                    .popIn(length)
                    .widthIn(max = 270.dp)
                    .background(
                        c.primaryContainer,
                        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp)
                    )
                    .padding(horizontal = 13.dp, vertical = 9.dp)
            ) {
                Text(sampleOut, style = RapchaType.Soft, color = c.onPrimaryContainer)
            }
        }
    }
}

@Composable
private fun ReplyPersonaInspectorSheet(
    persona: ReplyPersona,
    onDismiss: () -> Unit,
    onOpenHistory: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleEnabled: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val active = persona.activeSession
    val summary = persona.styleProfile.ifBlank { persona.relationshipType }
    val replyCountText = if (persona.totalRecordedTurns == 1) "1 reply" else "${persona.totalRecordedTurns} replies"
    val ruleCountText = if (persona.coachingRules.size == 1) "1 rule" else "${persona.coachingRules.size} rules"

    RapchaSheet(
        onDismiss = onDismiss,
        modifier = Modifier.testTag("config_reply_persona_inspector"),
        actions = { _ ->
            RapchaPill(
                text = if (persona.pinnedToMainBar) "Pinned" else "Pin",
                icon = if (persona.pinnedToMainBar) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                style = if (persona.pinnedToMainBar) PillStyle.On else PillStyle.Soft,
                onClick = onTogglePin,
                after = 0L,
                modifier = Modifier.testTag("persona_pin_button")
            )
            RapchaPill(
                text = "Edit",
                icon = Icons.Rounded.Edit,
                style = PillStyle.Soft,
                onClick = onEdit,
                modifier = Modifier.testTag("persona_edit_button")
            )
            RapchaPill(
                text = "Delete",
                icon = Icons.Rounded.DeleteOutline,
                style = PillStyle.SoftDanger,
                onClick = onDelete,
                modifier = Modifier.testTag("persona_delete_button")
            )
        }
    ) { close ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(Modifier.graphicsLayer { alpha = if (persona.enabled) 1f else 0.5f }) {
                CookieIcon(
                    icon = null,
                    size = 56.dp,
                    container = c.surfaceContainerHigh,
                    content = c.primary,
                    glyph = {
                        ItemBadgeGlyph(
                            iconEmoji = persona.iconEmoji,
                            iconKey = persona.iconKey,
                            iconColorKey = persona.iconColorKey,
                            defaultTint = c.primary,
                            iconSize = 28.dp,
                            emojiSize = 30.sp
                        )
                    }
                )
            }
            Column(modifier = Modifier.weight(1f).padding(top = 2.dp)) {
                Text(
                    text = persona.name,
                    style = RapchaType.Name,
                    color = c.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (summary.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = summary,
                        style = RapchaType.Soft,
                        color = c.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            RapchaSwitch(
                checked = persona.enabled,
                onCheckedChange = { onToggleEnabled() },
                modifier = Modifier.testTag("persona_toggle_button")
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        PersonaMemoryStrip(
            title = "Chat ${active.sessionNumber} memory",
            percentText = "${active.usagePercent}%",
            fraction = active.usageFraction,
            leftMeta = replyCountText,
            rightMeta = ruleCountText,
            containerColor = c.surfaceContainerLow,
            trackColor = c.primaryContainer.copy(alpha = 0.6f)
        )

        Spacer(modifier = Modifier.height(16.dp))

        RapchaPill(
            text = "History & coach",
            icon = Icons.Rounded.History,
            style = PillStyle.Main,
            onClick = { close { onOpenHistory() } },
            trailing = {
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = c.onPrimary,
                    modifier = Modifier.size(20.dp)
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("persona_open_history_button")
        )

    }
}

@Composable
internal fun PersonaMemoryStrip(
    title: String,
    percentText: String,
    fraction: Float,
    leftMeta: String,
    rightMeta: String,
    containerColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier
) {
    val c = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(containerColor, RoundedCornerShape(22.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = RapchaType.Soft, fontWeight = FontWeight.Medium, color = c.onSurface)
            Text(percentText, style = RapchaType.Soft, fontWeight = FontWeight.Bold, color = c.primary)
        }
        Spacer(modifier = Modifier.height(10.dp))
        val clamped = fraction.coerceIn(0.02f, 1f)
        Row(
            modifier = Modifier.fillMaxWidth().height(8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(clamped)
                    .height(8.dp)
                    .background(c.primary, RoundedCornerShape(4.dp))
            )
            if (clamped < 0.99f) {
                Box(
                    modifier = Modifier
                        .weight((1f - clamped).coerceAtLeast(0.01f))
                        .height(8.dp)
                        .background(trackColor, RoundedCornerShape(4.dp))
                )
            }
        }
        if (leftMeta.isNotBlank() || rightMeta.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(leftMeta, style = RapchaType.Small, color = c.onSurfaceVariant)
                Text(rightMeta, style = RapchaType.Small, color = c.onSurfaceVariant)
            }
        }
    }
}
