package com.princeniithompson.rapcha.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.SentimentSatisfiedAlt
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.data.ModuleItem
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth
import com.princeniithompson.rapcha.ui.components.RapchaTabTopBar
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
import com.princeniithompson.rapcha.ui.expressive.SquareCookie
import com.princeniithompson.rapcha.ui.expressive.pageIn
import com.princeniithompson.rapcha.ui.expressive.rememberShortTap
import com.princeniithompson.rapcha.ui.expressive.shortTap

private enum class ModulesSubScreen {
    MAIN,
    CONFIGURE_TONE,
    CONFIGURE_LANGUAGE,
    CONFIGURE_REPLY,
    PERSONA_HISTORY
}

@Composable
fun ModulesScreen(
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier,
    drawerAlertCount: Int = 0
) {
    var subScreenName by rememberSaveable { mutableStateOf(ModulesSubScreen.MAIN.name) }
    val subScreen = runCatching { ModulesSubScreen.valueOf(subScreenName) }
        .getOrDefault(ModulesSubScreen.MAIN)
    var activeHistoryPersonaId by rememberSaveable { mutableStateOf<String?>(null) }

    when (subScreen) {
        ModulesSubScreen.MAIN -> {
            ModulesMainContent(
                onOpenMenu = onOpenMenu,
                drawerAlertCount = drawerAlertCount,
                onConfigureModule = { moduleId ->
                    subScreenName = when (moduleId) {
                        ToneRepository.MODULE_TONE -> ModulesSubScreen.CONFIGURE_TONE
                        ToneRepository.MODULE_TRANSLATE -> ModulesSubScreen.CONFIGURE_LANGUAGE
                        ToneRepository.MODULE_REPLY -> ModulesSubScreen.CONFIGURE_REPLY
                        else -> ModulesSubScreen.MAIN
                    }.name
                },
                modifier = modifier
            )
        }
        ModulesSubScreen.CONFIGURE_TONE -> {
            BackHandler { subScreenName = ModulesSubScreen.MAIN.name }
            ConfigureToneScreen(
                onClose = { subScreenName = ModulesSubScreen.MAIN.name },
                modifier = modifier.pageIn()
            )
        }
        ModulesSubScreen.CONFIGURE_LANGUAGE -> {
            BackHandler { subScreenName = ModulesSubScreen.MAIN.name }
            ConfigureTargetLanguageScreen(
                onClose = { subScreenName = ModulesSubScreen.MAIN.name },
                modifier = modifier.pageIn()
            )
        }
        ModulesSubScreen.CONFIGURE_REPLY -> {
            BackHandler { subScreenName = ModulesSubScreen.MAIN.name }
            ConfigureReplyScreen(
                onClose = { subScreenName = ModulesSubScreen.MAIN.name },
                onOpenPersonaHistory = { personaId ->
                    activeHistoryPersonaId = personaId
                    subScreenName = ModulesSubScreen.PERSONA_HISTORY.name
                },
                modifier = modifier.pageIn()
            )
        }
        ModulesSubScreen.PERSONA_HISTORY -> {
            BackHandler { subScreenName = ModulesSubScreen.CONFIGURE_REPLY.name }
            val personaId = activeHistoryPersonaId
            if (personaId != null) {
                PersonaHistoryCoachScreen(
                    personaId = personaId,
                    onBack = { subScreenName = ModulesSubScreen.CONFIGURE_REPLY.name },
                    modifier = modifier.pageIn()
                )
            } else {
                subScreenName = ModulesSubScreen.CONFIGURE_REPLY.name
            }
        }
    }
}

private fun moduleDescription(module: ModuleItem): String = when (module.id) {
    ToneRepository.MODULE_GRAMMAR -> "Fixes spelling and grammar"
    ToneRepository.MODULE_TRANSLATE -> "Turns your words into another language"
    ToneRepository.MODULE_REPLY -> "Writes a reply to a message for you"
    ToneRepository.MODULE_TONE -> "Rewrites your words in a new tone"
    else -> module.query
}

private fun moduleSubLabel(moduleId: String): String = when (moduleId) {
    ToneRepository.MODULE_TRANSLATE -> "Languages"
    ToneRepository.MODULE_TONE -> "Tones"
    ToneRepository.MODULE_REPLY -> "Replies"
    else -> "Configure"
}

@Composable
private fun ModulesMainContent(
    onOpenMenu: () -> Unit,
    onConfigureModule: (String) -> Unit,
    modifier: Modifier = Modifier,
    drawerAlertCount: Int = 0
) {
    val context = LocalContext.current
    val view = LocalView.current
    val snack = LocalRapchaSnack.current
    val allModules by ToneRepository.modules.collectAsState()
    var workingOrderIds by remember { mutableStateOf(allModules.map { it.id }) }
    val reorderHistory = remember { ReorderHistoryStack() }
    var orderBeforeDrag by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedModuleId by rememberSaveable { mutableStateOf<String?>(null) }
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var editingModuleId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingModuleId by rememberSaveable { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            ToneRepository.reorderModules(workingOrderIds)
            reorderHistory.clear()
        }
    }

    LaunchedEffect(allModules) {
        val currentIds = allModules.map { it.id }.toSet()
        val kept = workingOrderIds.filter { it in currentIds }
        val added = allModules.map { it.id }.filterNot { it in kept }
        val merged = kept + added
        if (merged != workingOrderIds) {
            workingOrderIds = merged
        }
    }

    val orderedModules = remember(allModules, workingOrderIds) {
        val byId = allModules.associateBy { it.id }
        workingOrderIds.mapNotNull { byId[it] }
    }
    val selectedModule = remember(orderedModules, selectedModuleId) {
        orderedModules.firstOrNull { it.id == selectedModuleId }
    }
    val editingModule = remember(orderedModules, editingModuleId) {
        editingModuleId?.let { id -> orderedModules.firstOrNull { it.id == id } }
    }
    val deletingModule = remember(orderedModules, deletingModuleId) {
        deletingModuleId?.let { id -> orderedModules.firstOrNull { it.id == id } }
    }
    val chipItems = remember(orderedModules) {
        orderedModules.map { mod ->
            val effectiveIconKey = when {
                mod.iconEmoji.isNotBlank() -> ""
                mod.iconKey.isNotBlank() -> mod.iconKey
                else -> CuratedIconCatalog.builtInModuleIconKey(mod.id)
            }
            CloudChipItem(
                id = mod.id,
                label = mod.name,
                enabled = mod.enabled,
                iconEmoji = mod.iconEmoji,
                iconKey = effectiveIconKey,
                iconColorKey = mod.iconColorKey
            )
        }
    }

    val fabBottom by animateDpAsState(
        targetValue = if (snack.message != null) 84.dp else 20.dp,
        animationSpec = RapchaMotion.bounce(450),
        label = "mod_fab_bottom"
    )
    val c = MaterialTheme.colorScheme

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.background)
            .testTag("modules_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = AdaptiveContentMaxWidth)
                .fillMaxSize()
        ) {
            RapchaTabTopBar(
                alertCount = drawerAlertCount,
                onOpenMenu = onOpenMenu,
                trailing = {
                    UndoRedoActionRow(
                        canUndo = reorderHistory.canUndo,
                        canRedo = reorderHistory.canRedo,
                        onUndo = {
                            val restored = reorderHistory.undo(workingOrderIds) ?: return@UndoRedoActionRow
                            HapticFeedbackHelper.triggerSwapTick(context, view)
                            workingOrderIds = restored
                            ToneRepository.reorderModules(restored)
                        },
                        onRedo = {
                            val restored = reorderHistory.redo(workingOrderIds) ?: return@UndoRedoActionRow
                            HapticFeedbackHelper.triggerSwapTick(context, view)
                            workingOrderIds = restored
                            ToneRepository.reorderModules(restored)
                        },
                        testTagPrefix = "modules"
                    )
                }
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 112.dp)
            ) {
                Text(
                    text = "Modules",
                    style = RapchaType.PageTitle,
                    color = c.onBackground,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp)
                )

                GridHintRow(
                    firstIcon = Icons.Rounded.OpenWith,
                    firstText = "Hold to move",
                    secondIcon = Icons.Rounded.TouchApp,
                    secondText = "Tap to open"
                )

                DraggableChipCloud(
                    items = chipItems,
                    selectedId = selectedModuleId,
                    onChipClick = { id -> selectedModuleId = id },
                    onDragStarted = { startIds -> orderBeforeDrag = startIds },
                    onReorder = { orderedIds -> workingOrderIds = orderedIds },
                    onDragFinished = { finalIds ->
                        workingOrderIds = finalIds
                        if (orderBeforeDrag.isNotEmpty() && orderBeforeDrag != finalIds) {
                            reorderHistory.recordTransition(orderBeforeDrag, finalIds)
                        }
                        ToneRepository.reorderModules(finalIds)
                    },
                    testTagPrefix = "module_chip",
                    modifier = Modifier.padding(horizontal = 10.dp)
                )
            }
        }

        CookieFab(
            contentDescription = "Create new module",
            onClick = { showCreateDialog = true },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = fabBottom)
                .testTag("create_new_module_button")
        )
    }

    selectedModule?.let { module ->
        ModuleInspectorSheet(
            module = module,
            onDismiss = { selectedModuleId = null },
            onDelete = { deletingModuleId = module.id },
            onEdit = { editingModuleId = module.id },
            onConfigure = {
                selectedModuleId = null
                onConfigureModule(module.id)
            },
            onToggleEnabled = {
                ToneRepository.setModuleEnabled(module.id, !module.enabled)
            }
        )
    }

    if (showCreateDialog) {
        ItemEditorModalDialog(
            title = "New module",
            namePlaceholder = "Name",
            bodyLabel = "What should it do?",
            bodyPlaceholder = "Like: Add emojis to my text",
            bodyRequired = true,
            showIconPicker = true,
            confirmLabel = "Save",
            emptyNameError = "Type a name first",
            emptyBodyError = "Tell it what to do",
            isDuplicateName = { candidate -> ToneRepository.isModuleNameDuplicate(candidate) },
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, query, emoji, iconKey, colorKey ->
                if (ToneRepository.addCustomModule(name, query, emoji, iconKey, colorKey)) {
                    showCreateDialog = false
                    snack.show("Added")
                }
            }
        )
    }

    editingModule?.let { target ->
        ItemEditorModalDialog(
            title = "Edit module",
            namePlaceholder = "Name",
            bodyLabel = "What should it do?",
            bodyPlaceholder = "Like: Add emojis to my text",
            bodyRequired = true,
            initialName = target.name,
            initialBody = target.query,
            showIconPicker = true,
            initialEmoji = target.iconEmoji,
            initialIconKey = target.iconKey,
            initialColorKey = target.iconColorKey,
            confirmLabel = "Save",
            emptyNameError = "Type a name first",
            emptyBodyError = "Tell it what to do",
            isDuplicateName = { candidate ->
                ToneRepository.isModuleNameDuplicate(candidate, excludeId = target.id)
            },
            onDismiss = { editingModuleId = null },
            onConfirm = { name, query, emoji, iconKey, colorKey ->
                if (ToneRepository.editCustomModule(target.id, name, query, emoji, iconKey, colorKey)) {
                    editingModuleId = null
                    selectedModuleId = null
                    snack.show("Saved")
                }
            }
        )
    }

    deletingModule?.let { target ->
        ConfirmDeleteItemDialog(
            itemType = "module",
            itemName = target.name,
            onDismiss = { deletingModuleId = null },
            onConfirm = {
                ToneRepository.deleteCustomModule(target.id)
                if (selectedModuleId == target.id) selectedModuleId = null
                deletingModuleId = null
                snack.show("Deleted", icon = Icons.Rounded.DeleteOutline, kind = SnackKind.Removed)
            }
        )
    }
}

@Composable
internal fun GridHintRow(
    firstIcon: ImageVector,
    firstText: String,
    secondIcon: ImageVector,
    secondText: String,
    modifier: Modifier = Modifier
) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(firstIcon, contentDescription = null, tint = soft, modifier = Modifier.size(17.dp))
            Text(firstText, style = RapchaType.Small, color = soft)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(secondIcon, contentDescription = null, tint = soft, modifier = Modifier.size(17.dp))
            Text(secondText, style = RapchaType.Small, color = soft)
        }
    }
}

@Composable
private fun ModuleInspectorSheet(
    module: ModuleItem,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onEdit: () -> Unit,
    onConfigure: () -> Unit,
    onToggleEnabled: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val canMutate = !module.isBuiltIn
    val inspectorIconKey = when {
        module.iconEmoji.isNotBlank() -> ""
        module.iconKey.isNotBlank() -> module.iconKey
        else -> CuratedIconCatalog.builtInModuleIconKey(module.id)
    }

    RapchaSheet(
        onDismiss = onDismiss,
        modifier = Modifier.testTag("module_inspector_card"),
        actions = if (canMutate) {
            { _ ->
                RapchaPill(
                    text = "Edit",
                    icon = Icons.Rounded.Edit,
                    style = PillStyle.Soft,
                    onClick = { onEdit() },
                    modifier = Modifier.testTag("inspector_edit_button")
                )
                RapchaPill(
                    text = "Delete",
                    icon = Icons.Rounded.DeleteOutline,
                    style = PillStyle.SoftDanger,
                    onClick = { onDelete() },
                    modifier = Modifier.testTag("inspector_delete_button")
                )
            }
        } else null
    ) { close ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(Modifier.graphicsLayer { alpha = if (module.enabled) 1f else 0.5f }) {
                CookieIcon(
                    icon = null,
                    size = 56.dp,
                    container = c.surfaceContainerHigh,
                    content = c.primary,
                    glyph = {
                        ItemBadgeGlyph(
                            iconEmoji = module.iconEmoji,
                            iconKey = inspectorIconKey,
                            iconColorKey = module.iconColorKey,
                            defaultTint = c.primary,
                            iconSize = 28.dp,
                            emojiSize = 30.sp
                        )
                    }
                )
            }
            Column(modifier = Modifier.weight(1f).padding(top = 2.dp)) {
                Text(
                    text = module.name,
                    style = RapchaType.Name,
                    color = c.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = moduleDescription(module),
                    style = RapchaType.Soft,
                    color = c.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }
            RapchaSwitch(
                checked = module.enabled,
                onCheckedChange = { onToggleEnabled() },
                modifier = Modifier.testTag("inspector_toggle_button")
            )
        }

        if (module.isConfigurable) {
            Spacer(modifier = Modifier.height(18.dp))
            RapchaPill(
                text = moduleSubLabel(module.id),
                icon = Icons.Rounded.Tune,
                style = PillStyle.Main,
                onClick = { close { onConfigure() } },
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
                    .testTag("inspector_configure_button")
            )
        }

    }
}

// =============================================================================
// Sub-Configuration Screen: Tone
// =============================================================================

@Composable
private fun ConfigureToneScreen(
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val snack = LocalRapchaSnack.current
    val repoTones by ToneRepository.tones.collectAsState()
    var orderedIds by remember { mutableStateOf(repoTones.map { it.id }) }
    val reorderHistory = remember { ReorderHistoryStack() }
    var orderBeforeDrag by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var editingToneId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingToneId by rememberSaveable { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            ToneRepository.reorderTones(orderedIds)
            reorderHistory.clear()
        }
    }

    LaunchedEffect(repoTones) {
        val currentIds = repoTones.map { it.id }.toSet()
        val kept = orderedIds.filter { it in currentIds }
        val added = repoTones.map { it.id }.filterNot { it in kept }
        val merged = kept + added
        if (merged != orderedIds) {
            orderedIds = merged
        }
    }

    val displayTones = remember(repoTones, orderedIds) {
        val byId = repoTones.associateBy { it.id }
        orderedIds.mapNotNull { byId[it] }
    }
    val selectedTone = remember(displayTones, selectedId) {
        displayTones.firstOrNull { it.id == selectedId }
    }
    val editingTone = remember(displayTones, editingToneId) {
        editingToneId?.let { id -> displayTones.firstOrNull { it.id == id } }
    }
    val deletingTone = remember(displayTones, deletingToneId) {
        deletingToneId?.let { id -> displayTones.firstOrNull { it.id == id } }
    }

    SubConfigChipCloudScaffold(
        title = "Tone",
        titleIcon = Icons.Rounded.SentimentSatisfiedAlt,
        items = displayTones.map {
            CloudChipItem(
                id = it.id,
                label = it.name,
                enabled = it.enabled,
                iconEmoji = it.iconEmoji,
                iconKey = it.iconKey,
                iconColorKey = it.iconColorKey
            )
        },
        selectedId = selectedId,
        selectedName = selectedTone?.name,
        selectedEmoji = selectedTone?.iconEmoji.orEmpty(),
        selectedIconKey = selectedTone?.iconKey.orEmpty(),
        selectedColorKey = selectedTone?.iconColorKey.orEmpty(),
        selectedDetail = selectedTone?.instruction,
        selectedCanMutate = selectedTone?.let { !it.isDefault } ?: false,
        selectedEnabled = selectedTone?.enabled ?: true,
        canUndo = reorderHistory.canUndo,
        canRedo = reorderHistory.canRedo,
        onUndo = {
            val restored = reorderHistory.undo(orderedIds) ?: return@SubConfigChipCloudScaffold
            HapticFeedbackHelper.triggerSwapTick(context, view)
            orderedIds = restored
            ToneRepository.reorderTones(restored)
        },
        onRedo = {
            val restored = reorderHistory.redo(orderedIds) ?: return@SubConfigChipCloudScaffold
            HapticFeedbackHelper.triggerSwapTick(context, view)
            orderedIds = restored
            ToneRepository.reorderTones(restored)
        },
        onBack = {
            ToneRepository.reorderTones(orderedIds)
            reorderHistory.clear()
            onClose()
        },
        onAddClick = { showCreateDialog = true },
        onChipClick = { id -> selectedId = id },
        onClearSelection = { selectedId = null },
        onDragStarted = { startIds -> orderBeforeDrag = startIds },
        onReorderDraft = { newOrder -> orderedIds = newOrder },
        onDragFinished = { finalIds ->
            orderedIds = finalIds
            if (orderBeforeDrag.isNotEmpty() && orderBeforeDrag != finalIds) {
                reorderHistory.recordTransition(orderBeforeDrag, finalIds)
            }
            ToneRepository.reorderTones(finalIds)
        },
        onEditSelected = { editingToneId = selectedTone?.id },
        onDeleteSelected = { deletingToneId = selectedTone?.id },
        onToggleSelected = {
            selectedTone?.let { ToneRepository.setToneEnabled(it.id, !it.enabled) }
        },
        testTagPrefix = "config_tone",
        modifier = modifier
    )

    if (showCreateDialog) {
        ItemEditorModalDialog(
            title = "New tone",
            namePlaceholder = "Name",
            bodyLabel = "How should it sound?",
            bodyPlaceholder = "Like: Calm, kind and short",
            bodyRequired = true,
            showIconPicker = true,
            confirmLabel = "Save",
            emptyNameError = "Type a name first",
            emptyBodyError = "Tell it how to sound",
            isDuplicateName = { candidate -> ToneRepository.isToneNameDuplicate(candidate) },
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, instruction, emoji, iconKey, colorKey ->
                if (ToneRepository.addCustomTone(name, instruction, emoji, iconKey, colorKey)) {
                    showCreateDialog = false
                    snack.show("Added")
                }
            }
        )
    }

    editingTone?.let { target ->
        ItemEditorModalDialog(
            title = "Edit tone",
            namePlaceholder = "Name",
            bodyLabel = "How should it sound?",
            bodyPlaceholder = "Like: Calm, kind and short",
            bodyRequired = true,
            initialName = target.name,
            initialBody = target.instruction,
            showIconPicker = true,
            initialEmoji = target.iconEmoji,
            initialIconKey = target.iconKey,
            initialColorKey = target.iconColorKey,
            confirmLabel = "Save",
            emptyNameError = "Type a name first",
            emptyBodyError = "Tell it how to sound",
            isDuplicateName = { candidate ->
                ToneRepository.isToneNameDuplicate(candidate, excludeId = target.id)
            },
            onDismiss = { editingToneId = null },
            onConfirm = { name, instruction, emoji, iconKey, colorKey ->
                if (ToneRepository.editCustomTone(target.id, name, instruction, emoji, iconKey, colorKey)) {
                    editingToneId = null
                    selectedId = null
                    snack.show("Saved")
                }
            }
        )
    }

    deletingTone?.let { target ->
        ConfirmDeleteItemDialog(
            itemType = "tone",
            itemName = target.name,
            onDismiss = { deletingToneId = null },
            onConfirm = {
                ToneRepository.deleteCustomTone(target.id)
                if (selectedId == target.id) selectedId = null
                deletingToneId = null
                snack.show("Deleted", icon = Icons.Rounded.DeleteOutline, kind = SnackKind.Removed)
            }
        )
    }
}

// =============================================================================
// Sub-Configuration Screen: Target Language
// =============================================================================

private fun splitLeadingEmoji(raw: String): Pair<String, String> {
    val trimmed = raw.trim()
    val firstSpace = trimmed.indexOf(' ')
    if (firstSpace > 0) {
        val head = trimmed.substring(0, firstSpace)
        val hasLetterOrDigit = head.any { it.isLetterOrDigit() }
        if (!hasLetterOrDigit) {
            return head to trimmed.substring(firstSpace + 1).trim()
        }
    }
    return "" to trimmed
}

private fun combineFlagAndName(flagOrEmoji: String, name: String): String {
    val cleanName = splitLeadingEmoji(name).second
    val raw = if (flagOrEmoji.isNotBlank()) "$flagOrEmoji $cleanName" else cleanName
    return raw.trim().take(ToneRepository.MAX_NAME_LENGTH)
}

@Composable
private fun ConfigureTargetLanguageScreen(
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val snack = LocalRapchaSnack.current
    val repoLanguages by ToneRepository.languages.collectAsState()
    var orderedIds by remember { mutableStateOf(repoLanguages.map { it.id }) }
    val reorderHistory = remember { ReorderHistoryStack() }
    var orderBeforeDrag by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var editingLangId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingLangId by rememberSaveable { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            ToneRepository.reorderLanguages(orderedIds)
            reorderHistory.clear()
        }
    }

    LaunchedEffect(repoLanguages) {
        val currentIds = repoLanguages.map { it.id }.toSet()
        val kept = orderedIds.filter { it in currentIds }
        val added = repoLanguages.map { it.id }.filterNot { it in kept }
        val merged = kept + added
        if (merged != orderedIds) {
            orderedIds = merged
        }
    }

    val displayLanguages = remember(repoLanguages, orderedIds) {
        val byId = repoLanguages.associateBy { it.id }
        orderedIds.mapNotNull { byId[it] }
    }
    val selectedLang = remember(displayLanguages, selectedId) {
        displayLanguages.firstOrNull { it.id == selectedId }
    }
    val editingLang = remember(displayLanguages, editingLangId) {
        editingLangId?.let { id -> displayLanguages.firstOrNull { it.id == id } }
    }
    val deletingLang = remember(displayLanguages, deletingLangId) {
        deletingLangId?.let { id -> displayLanguages.firstOrNull { it.id == id } }
    }

    val selectedSplit = selectedLang?.let { splitLeadingEmoji(it.name) }

    SubConfigChipCloudScaffold(
        title = "Languages",
        titleIcon = Icons.Rounded.Translate,
        items = displayLanguages.map { lang ->
            val (flag, plainName) = splitLeadingEmoji(lang.name)
            CloudChipItem(
                id = lang.id,
                label = plainName,
                enabled = lang.enabled,
                iconEmoji = flag,
                iconKey = if (flag.isEmpty()) "translate" else ""
            )
        },
        selectedId = selectedId,
        selectedName = selectedSplit?.second,
        selectedEmoji = selectedSplit?.first.orEmpty(),
        selectedIconKey = if (selectedSplit?.first.isNullOrEmpty()) "translate" else "",
        selectedColorKey = "",
        selectedDetail = selectedLang?.let { lang ->
            lang.instruction.takeIf { it.isNotBlank() }
                ?: "Translate into ${splitLeadingEmoji(lang.name).second}."
        },
        selectedCanMutate = selectedLang?.let { !it.isDefault } ?: false,
        selectedEnabled = selectedLang?.enabled ?: true,
        canUndo = reorderHistory.canUndo,
        canRedo = reorderHistory.canRedo,
        onUndo = {
            val restored = reorderHistory.undo(orderedIds) ?: return@SubConfigChipCloudScaffold
            HapticFeedbackHelper.triggerSwapTick(context, view)
            orderedIds = restored
            ToneRepository.reorderLanguages(restored)
        },
        onRedo = {
            val restored = reorderHistory.redo(orderedIds) ?: return@SubConfigChipCloudScaffold
            HapticFeedbackHelper.triggerSwapTick(context, view)
            orderedIds = restored
            ToneRepository.reorderLanguages(restored)
        },
        onBack = {
            ToneRepository.reorderLanguages(orderedIds)
            reorderHistory.clear()
            onClose()
        },
        onAddClick = { showCreateDialog = true },
        onChipClick = { id -> selectedId = id },
        onClearSelection = { selectedId = null },
        onDragStarted = { startIds -> orderBeforeDrag = startIds },
        onReorderDraft = { newOrder -> orderedIds = newOrder },
        onDragFinished = { finalIds ->
            orderedIds = finalIds
            if (orderBeforeDrag.isNotEmpty() && orderBeforeDrag != finalIds) {
                reorderHistory.recordTransition(orderBeforeDrag, finalIds)
            }
            ToneRepository.reorderLanguages(finalIds)
        },
        onEditSelected = { editingLangId = selectedLang?.id },
        onDeleteSelected = { deletingLangId = selectedLang?.id },
        onToggleSelected = {
            selectedLang?.let { ToneRepository.setLanguageEnabled(it.id, !it.enabled) }
        },
        testTagPrefix = "config_language",
        modifier = modifier
    )

    if (showCreateDialog) {
        ItemEditorModalDialog(
            title = "New language",
            namePlaceholder = "Like Pidgin or Twi",
            bodyLabel = "How should it sound?",
            bodyPlaceholder = "Like: Everyday Nigerian Pidgin, not perfect English",
            bodyRequired = false,
            showIconPicker = true,
            pickerShowFlagsTab = true,
            pickerShowIconsTab = false,
            defaultPickerIcon = Icons.Rounded.Flag,
            confirmLabel = "Save",
            emptyNameError = "Type a language first",
            isDuplicateName = { candidate -> ToneRepository.isLanguageNameDuplicate(candidate) },
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, instruction, emoji, _, _ ->
                val fullName = combineFlagAndName(emoji, name)
                if (ToneRepository.addCustomLanguage(fullName, instruction)) {
                    showCreateDialog = false
                    snack.show("Added")
                }
            }
        )
    }

    editingLang?.let { target ->
        val (initialFlag, initialPlain) = splitLeadingEmoji(target.name)
        ItemEditorModalDialog(
            title = "Edit language",
            namePlaceholder = "Like Pidgin or Twi",
            bodyLabel = "How should it sound?",
            bodyPlaceholder = "Like: Everyday Nigerian Pidgin, not perfect English",
            bodyRequired = false,
            initialName = initialPlain,
            initialBody = target.instruction,
            showIconPicker = true,
            initialEmoji = initialFlag,
            pickerShowFlagsTab = true,
            pickerShowIconsTab = false,
            defaultPickerIcon = Icons.Rounded.Flag,
            confirmLabel = "Save",
            emptyNameError = "Type a language first",
            isDuplicateName = { candidate ->
                ToneRepository.isLanguageNameDuplicate(candidate, excludeId = target.id)
            },
            onDismiss = { editingLangId = null },
            onConfirm = { name, instruction, emoji, _, _ ->
                val fullName = combineFlagAndName(emoji, name)
                if (ToneRepository.editCustomLanguage(target.id, fullName, instruction)) {
                    editingLangId = null
                    selectedId = null
                    snack.show("Saved")
                }
            }
        )
    }

    deletingLang?.let { target ->
        val (_, plainName) = splitLeadingEmoji(target.name)
        ConfirmDeleteItemDialog(
            itemType = "language",
            itemName = plainName,
            onDismiss = { deletingLangId = null },
            onConfirm = {
                ToneRepository.deleteCustomLanguage(target.id)
                if (selectedId == target.id) selectedId = null
                deletingLangId = null
                snack.show("Deleted", icon = Icons.Rounded.DeleteOutline, kind = SnackKind.Removed)
            }
        )
    }
}

@Composable
private fun SubConfigChipCloudScaffold(
    title: String,
    titleIcon: ImageVector,
    items: List<CloudChipItem>,
    selectedId: String?,
    selectedName: String?,
    selectedEmoji: String,
    selectedIconKey: String,
    selectedColorKey: String,
    selectedDetail: String?,
    selectedCanMutate: Boolean,
    selectedEnabled: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onBack: () -> Unit,
    onAddClick: () -> Unit,
    onChipClick: (String) -> Unit,
    onClearSelection: () -> Unit,
    onDragStarted: (List<String>) -> Unit,
    onReorderDraft: (List<String>) -> Unit,
    onDragFinished: (List<String>) -> Unit,
    onEditSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onToggleSelected: () -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier
) {
    val c = MaterialTheme.colorScheme
    val snack = LocalRapchaSnack.current
    val fabBottom by animateDpAsState(
        targetValue = if (snack.message != null) 84.dp else 20.dp,
        animationSpec = RapchaMotion.bounce(450),
        label = "sub_fab_bottom"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.background)
            .testTag("${testTagPrefix}_screen"),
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
                    onClick = onBack,
                    modifier = Modifier.testTag("${testTagPrefix}_close_button")
                )
                Spacer(modifier = Modifier.weight(1f))
                UndoRedoActionRow(
                    canUndo = canUndo,
                    canRedo = canRedo,
                    onUndo = onUndo,
                    onRedo = onRedo,
                    testTagPrefix = testTagPrefix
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
                        icon = titleIcon,
                        size = 44.dp,
                        iconSize = 24.dp,
                        container = c.primaryContainer,
                        content = c.onPrimaryContainer
                    )
                    Text(
                        text = title,
                        style = RapchaType.PageTitle,
                        color = c.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                GridHintRow(
                    firstIcon = Icons.Rounded.OpenWith,
                    firstText = "Hold to move",
                    secondIcon = Icons.Rounded.TouchApp,
                    secondText = "Tap to open"
                )

                DraggableChipCloud(
                    items = items,
                    selectedId = selectedId,
                    onChipClick = onChipClick,
                    onDragStarted = onDragStarted,
                    onReorder = onReorderDraft,
                    onDragFinished = onDragFinished,
                    testTagPrefix = "${testTagPrefix}_chip",
                    modifier = Modifier.padding(horizontal = 10.dp)
                )
            }
        }

        CookieFab(
            contentDescription = "Add $title",
            onClick = onAddClick,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = fabBottom)
                .testTag("${testTagPrefix}_add_button")
        )
    }

    if (selectedName != null) {
        RapchaSheet(
            onDismiss = onClearSelection,
            modifier = Modifier.testTag("${testTagPrefix}_inspector_card"),
            actions = if (selectedCanMutate) {
                { _ ->
                    RapchaPill(
                        text = "Edit",
                        icon = Icons.Rounded.Edit,
                        style = PillStyle.Soft,
                        onClick = onEditSelected,
                        modifier = Modifier.testTag("${testTagPrefix}_edit_button")
                    )
                    RapchaPill(
                        text = "Delete",
                        icon = Icons.Rounded.DeleteOutline,
                        style = PillStyle.SoftDanger,
                        onClick = onDeleteSelected,
                        modifier = Modifier.testTag("${testTagPrefix}_delete_button")
                    )
                }
            } else null
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(Modifier.graphicsLayer { alpha = if (selectedEnabled) 1f else 0.5f }) {
                    CookieIcon(
                        icon = null,
                        size = 56.dp,
                        container = c.surfaceContainerHigh,
                        content = c.primary,
                        glyph = {
                            ItemBadgeGlyph(
                                iconEmoji = selectedEmoji,
                                iconKey = selectedIconKey,
                                iconColorKey = selectedColorKey,
                                defaultTint = c.primary,
                                iconSize = 28.dp,
                                emojiSize = 30.sp
                            )
                        }
                    )
                }
                Column(modifier = Modifier.weight(1f).padding(top = 2.dp)) {
                    Text(
                        text = selectedName,
                        style = RapchaType.Name,
                        color = c.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!selectedDetail.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = selectedDetail,
                            style = RapchaType.Soft,
                            color = c.onSurfaceVariant,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                RapchaSwitch(
                    checked = selectedEnabled,
                    onCheckedChange = { onToggleSelected() },
                    modifier = Modifier.testTag("${testTagPrefix}_toggle_button")
                )
            }

        }
    }
}

@Composable
internal fun UndoRedoActionRow(
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier
) {
    val visible = canUndo || canRedo
    val scale by animateFloatAsState(if (visible) 1f else 0.6f, RapchaMotion.bounce(450), label = "ur_scale")
    val alpha by animateFloatAsState(if (visible) 1f else 0f, RapchaMotion.smooth(250), label = "ur_alpha")
    if (!visible && alpha <= 0.01f) return

    val c = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .padding(end = 8.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        UndoRedoPill(
            icon = Icons.AutoMirrored.Rounded.Undo,
            contentDescription = "Undo",
            enabled = canUndo,
            shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp, topEnd = 8.dp, bottomEnd = 8.dp),
            onClick = onUndo,
            modifier = Modifier.testTag("${testTagPrefix}_undo_button")
        )
        UndoRedoPill(
            icon = Icons.AutoMirrored.Rounded.Redo,
            contentDescription = "Redo",
            enabled = canRedo,
            shape = RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp, topEnd = 20.dp, bottomEnd = 20.dp),
            onClick = onRedo,
            modifier = Modifier.testTag("${testTagPrefix}_redo_button")
        )
    }
}

@Composable
private fun UndoRedoPill(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    shape: RoundedCornerShape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = MaterialTheme.colorScheme
    val tap = rememberShortTap()
    val scale by animateFloatAsState(if (tap.down) 0.94f else 1f, RapchaMotion.bounce(350), label = "ur_btn_s")
    Box(
        modifier = modifier
            .size(width = 46.dp, height = 40.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.38f
            }
            .background(c.surfaceContainerHigh, shape)
            .shortTap(tap, after = 60L, enabled = enabled, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = c.onPrimaryContainer,
            modifier = Modifier.size(20.dp)
        )
    }
}
