package com.princeniithompson.rapcha.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Search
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.princeniithompson.rapcha.data.CustomVocabularyRepository
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth
import com.princeniithompson.rapcha.ui.components.RapchaTabTopBar
import com.princeniithompson.rapcha.ui.expressive.AskFirstDialog
import com.princeniithompson.rapcha.ui.expressive.Cookie12
import com.princeniithompson.rapcha.ui.expressive.CookieFab
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.LocalRapchaSnack
import com.princeniithompson.rapcha.ui.expressive.LongCookie
import com.princeniithompson.rapcha.ui.expressive.LongPhase
import com.princeniithompson.rapcha.ui.expressive.PillStyle
import com.princeniithompson.rapcha.ui.expressive.RapchaMotion
import com.princeniithompson.rapcha.ui.expressive.RapchaPill
import com.princeniithompson.rapcha.ui.expressive.RapchaSheet
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SnackKind
import com.princeniithompson.rapcha.ui.expressive.SquareCookie
import com.princeniithompson.rapcha.ui.expressive.SwipeRow
import com.princeniithompson.rapcha.ui.expressive.Tick
import com.princeniithompson.rapcha.ui.expressive.connectedShape
import com.princeniithompson.rapcha.ui.expressive.rapchaTones
import com.princeniithompson.rapcha.ui.expressive.rememberLongAction
import com.princeniithompson.rapcha.ui.expressive.rememberShortTap
import com.princeniithompson.rapcha.ui.expressive.shakeOn
import com.princeniithompson.rapcha.ui.expressive.shortTap
import com.princeniithompson.rapcha.ui.expressive.tick
import kotlinx.coroutines.delay

/**
 * Dictionary screen redesigned in Material 3 Expressive look (pictures D1-D10, D12).
 * Supports search, swipe right to edit, swipe left to delete, 60-day cleanup, and first-word check.
 */
@Composable
fun DictionaryScreen(
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier,
    draftTerm: String? = null,
    onDraftConsumed: () -> Unit = {},
    onOpenVoiceReview: (String?) -> Unit = {},
    drawerAlertCount: Int = 0
) {
    val scheme = MaterialTheme.colorScheme
    val tones = rapchaTones()
    val snack = LocalRapchaSnack.current
    val view = androidx.compose.ui.platform.LocalView.current

    val vocabularyList by CustomVocabularyRepository.vocabulary.collectAsState()
    val pendingCandidates by CustomVocabularyRepository.pendingCandidates.collectAsState()
    val cleanupSuggestions by CustomVocabularyRepository.cleanupSuggestions.collectAsState()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchFocused by remember { mutableStateOf(false) }
    var searchTilt by remember { mutableStateOf(false) }

    var showAddSheet by rememberSaveable { mutableStateOf(false) }
    var wordToAdd by rememberSaveable { mutableStateOf("") }
    var addError by rememberSaveable { mutableStateOf<String?>(null) }

    var editingWord by rememberSaveable { mutableStateOf<String?>(null) }
    var editedWordValue by rememberSaveable { mutableStateOf("") }
    var editError by rememberSaveable { mutableStateOf<String?>(null) }

    var askDeleteWord by rememberSaveable { mutableStateOf<String?>(null) }
    val emptyBookAction = rememberLongAction()

    LaunchedEffect(searchFocused) {
        if (searchFocused) {
            searchTilt = true
            delay(180)
            searchTilt = false
        }
    }

    LaunchedEffect(draftTerm) {
        val draft = draftTerm?.trim().orEmpty()
        if (draft.isNotEmpty()) {
            wordToAdd = draft
            addError = null
            showAddSheet = true
            onDraftConsumed()
        }
    }

    val filteredList = remember(vocabularyList, searchQuery) {
        if (searchQuery.isBlank()) {
            vocabularyList
        } else {
            vocabularyList.filter { it.contains(searchQuery.trim(), ignoreCase = true) }
        }
    }

    val fabBottomPad by animateDpAsState(
        targetValue = if (snack.message != null) 84.dp else 20.dp,
        animationSpec = RapchaMotion.bounce(350),
        label = "dict_fab_bottom"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(scheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = AdaptiveContentMaxWidth)
                .fillMaxSize()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                RapchaTabTopBar(
                    alertCount = drawerAlertCount,
                    onOpenMenu = onOpenMenu
                )

                // Search Pill (D1, D2)
                val searchBorderColor = if (searchFocused) scheme.primary else scheme.outlineVariant.copy(alpha = 0f)
                val searchBorderWidth = if (searchFocused) 2.dp else 0.dp
                val magTurn by animateFloatAsState(
                    targetValue = if (searchTilt) -14f else 0f,
                    animationSpec = RapchaMotion.bounce(380),
                    label = "search_mag_turn"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                        .heightIn(min = 54.dp)
                        .background(scheme.surface, RoundedCornerShape(27.dp))
                        .border(searchBorderWidth, searchBorderColor, RoundedCornerShape(27.dp))
                        .padding(start = 16.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "Search",
                        tint = if (searchFocused) scheme.primary else scheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(22.dp)
                            .graphicsLayer { rotationZ = magTurn }
                    )
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search",
                                style = RapchaType.Body,
                                color = scheme.onSurfaceVariant.copy(alpha = 0.72f)
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = RapchaType.Body.copy(color = scheme.onSurface),
                            cursorBrush = SolidColor(scheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { searchFocused = it.isFocused }
                                .testTag("dictionary_search_input")
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        val clearTap = rememberShortTap()
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .shortTap(clearTap, after = 40L, label = "Clear search") { searchQuery = "" }
                                .semantics { contentDescription = "Clear search" },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = null,
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Content List
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 10.dp,
                        bottom = 160.dp
                    )
                ) {
                    // Pending Voice-First Learning Card (D8)
                    val firstPending = pendingCandidates.firstOrNull()
                    if (firstPending != null && searchQuery.isBlank()) {
                        item(key = "dict_pending_${firstPending.id}") {
                            PendingCandidateCard(
                                prompt = firstPending.spokenPrompt,
                                cardTag = "dictionary_pending_candidate_card",
                                yesTag = "pending_candidate_yes",
                                noTag = "pending_candidate_no",
                                editTag = "pending_candidate_edit",
                                onYes = {
                                    CustomVocabularyRepository.approveCandidate(firstPending.id)
                                    snack.show("Added")
                                },
                                onNo = { CustomVocabularyRepository.rejectCandidate(firstPending.id) },
                                onEdit = { onOpenVoiceReview(firstPending.id) },
                                modifier = Modifier
                                    .padding(bottom = 12.dp)
                                    .animateItem()
                            )
                        }
                    }

                    // Over 100 words soft warning (D8)
                    if (vocabularyList.size > 100 && searchQuery.isBlank()) {
                        item(key = "dict_over_100_warning") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Bolt,
                                    contentDescription = null,
                                    tint = tones.warn,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "${vocabularyList.size} words. Under 100 is faster.",
                                    style = RapchaType.Soft,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    }

                    // 60-day cleanup suggestions (D8)
                    if (cleanupSuggestions.isNotEmpty() && searchQuery.isBlank()) {
                        item(key = "dict_cleanup_header") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 16.dp)
                                    .testTag("dictionary_cleanup_section"),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = "Not used for 60 days",
                                    style = RapchaType.Small,
                                    color = scheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 6.dp, bottom = 6.dp)
                                )
                                cleanupSuggestions.forEachIndexed { idx, suggestion ->
                                    CleanupSuggestionRow(
                                        term = suggestion.term,
                                        index = idx,
                                        count = cleanupSuggestions.size,
                                        onKeep = {
                                            CustomVocabularyRepository.keepTerm(suggestion.term)
                                            snack.show("Kept")
                                        },
                                        onRemove = {
                                            CustomVocabularyRepository.deleteTerm(suggestion.term)
                                            snack.show("Removed", Icons.Rounded.DeleteOutline, SnackKind.Removed)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Empty States (D2 No Match, D9/D10 Empty) or Word List (D1)
                    if (filteredList.isEmpty()) {
                        item(key = "dict_empty_state") {
                            if (searchQuery.isNotBlank()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 32.dp, vertical = 64.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    CookieIcon(
                                        icon = Icons.Rounded.Search,
                                        size = 72.dp,
                                        iconSize = 30.dp,
                                        shape = Cookie12,
                                        container = scheme.surfaceContainerHigh,
                                        content = scheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.height(14.dp))
                                    Text(
                                        text = "No match",
                                        style = RapchaType.CardTitle,
                                        color = scheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            } else {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 32.dp, vertical = 72.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    LongCookie(
                                        action = emptyBookAction,
                                        icon = Icons.Rounded.MenuBook,
                                        size = 124.dp,
                                        iconSize = 52.dp,
                                        shape = Cookie12,
                                        container = scheme.surfaceContainerHigh,
                                        content = scheme.primary
                                    )
                                    Spacer(modifier = Modifier.height(20.dp))
                                    Text(
                                        text = "Your words",
                                        style = RapchaType.CardTitle,
                                        color = scheme.onBackground,
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "Add names and words. Gemini will spell them right.",
                                        style = RapchaType.Soft,
                                        color = scheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    } else {
                        itemsIndexed(
                            items = filteredList,
                            key = { _, item -> item }
                        ) { index, term ->
                            SwipeRow(
                                shape = connectedShape(index, filteredList.size, big = 22.dp, small = 6.dp),
                                editIcon = Icons.Rounded.Edit,
                                onEdit = {
                                    editingWord = term
                                    editedWordValue = term
                                    editError = null
                                },
                                onDelete = { askDeleteWord = term },
                                modifier = Modifier
                                    .padding(bottom = if (index < filteredList.lastIndex) 3.dp else 0.dp)
                                    .animateItem()
                            ) { tilt ->
                                WordLeadingCookie(term = term, tilt = tilt)
                                Text(
                                    text = term,
                                    style = RapchaType.Row,
                                    color = scheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            // Round + FAB (D1)
            CookieFab(
                contentDescription = "Add word",
                onClick = {
                    wordToAdd = ""
                    addError = null
                    showAddSheet = true
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 18.dp, bottom = fabBottomPad)
                    .testTag("add_word_fab")
            )
        }
    }

    // Add Word Sheet (D5)
    if (showAddSheet) {
        val saveAction = rememberLongAction()
        var wrongCount by remember { mutableIntStateOf(0) }
        val wasEmpty = vocabularyList.isEmpty()

        val closeRef = remember { arrayOfNulls<((() -> Unit) -> Unit)>(1) }
        val submitAdd: () -> Unit = {
            val trimmed = wordToAdd.trim()
            val closeFn = closeRef[0] ?: { after -> showAddSheet = false; after() }
            when {
                trimmed.isEmpty() -> {
                    addError = "Type a word first"
                    wrongCount++
                    view.tick(Tick.Stop)
                }
                vocabularyList.any { it.equals(trimmed, ignoreCase = true) } -> {
                    addError = "This word is already here"
                    wrongCount++
                    view.tick(Tick.Stop)
                }
                wasEmpty -> {
                    closeFn {
                        emptyBookAction.play(success = true) {
                            val added = CustomVocabularyRepository.addTerm(trimmed)
                            emptyBookAction.reset()
                            if (added) snack.show("Added")
                        }
                    }
                }
                else -> {
                    val added = CustomVocabularyRepository.addTerm(trimmed)
                    if (added) {
                        saveAction.play(success = true) {
                            closeFn { snack.show("Added") }
                        }
                    } else {
                        addError = "This word is already here"
                        wrongCount++
                        view.tick(Tick.Stop)
                    }
                }
            }
        }

        RapchaSheet(
            onDismiss = { showAddSheet = false },
            locked = saveAction.phase != LongPhase.Rest,
            actions = { close ->
                closeRef[0] = close
                RapchaPill(
                    text = "Cancel",
                    style = PillStyle.Soft,
                    enabled = saveAction.phase == LongPhase.Rest,
                    onClick = { close {} }
                )
                RapchaPill(
                    text = "Add",
                    icon = Icons.Rounded.Check,
                    style = PillStyle.Main,
                    after = 0L,
                    enabled = saveAction.phase == LongPhase.Rest,
                    onClick = submitAdd,
                    modifier = Modifier.testTag("add_word_confirm_button")
                )
            }
        ) { close ->
            closeRef[0] = close
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                LongCookie(
                    action = saveAction,
                    icon = Icons.Rounded.MenuBook,
                    size = 52.dp,
                    iconSize = 26.dp,
                    shape = SquareCookie,
                    modifier = Modifier.shakeOn(wrongCount)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Add a word",
                        style = RapchaType.SheetTitle,
                        color = scheme.onSurface
                    )
                    Text(
                        text = "Gemini will always spell it this way",
                        style = RapchaType.Soft,
                        color = scheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            WordInputField(
                value = wordToAdd,
                onValueChange = {
                    wordToAdd = it
                    addError = null
                },
                placeholder = "Like a name: Kwame Mensah",
                hasError = addError != null,
                onDone = submitAdd,
                modifier = Modifier.testTag("add_word_text_field")
            )

            AnimatedVisibility(visible = addError != null, enter = fadeIn(), exit = fadeOut()) {
                Row(
                    modifier = Modifier.padding(top = 8.dp, start = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = scheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = addError.orEmpty(),
                        style = RapchaType.Small,
                        color = scheme.error
                    )
                }
            }
        }
    }

    // Edit Word Sheet (D6)
    editingWord?.let { targetWord ->
        val saveAction = rememberLongAction()
        var wrongCount by remember { mutableIntStateOf(0) }

        val closeEditRef = remember { arrayOfNulls<((() -> Unit) -> Unit)>(1) }
        val submitEdit: () -> Unit = {
            val trimmed = editedWordValue.trim()
            val closeFn = closeEditRef[0] ?: { after -> editingWord = null; after() }
            when {
                trimmed.isEmpty() -> {
                    editError = "Type a word first"
                    wrongCount++
                    view.tick(Tick.Stop)
                }
                else -> {
                    val success = CustomVocabularyRepository.editTerm(targetWord, trimmed)
                    if (success) {
                        saveAction.play(success = true) {
                            closeFn { snack.show("Saved") }
                        }
                    } else {
                        editError = "This word is already here"
                        wrongCount++
                        view.tick(Tick.Stop)
                    }
                }
            }
        }

        RapchaSheet(
            onDismiss = { editingWord = null },
            locked = saveAction.phase != LongPhase.Rest,
            actions = { close ->
                closeEditRef[0] = close
                RapchaPill(
                    text = "Delete",
                    icon = Icons.Rounded.DeleteOutline,
                    style = PillStyle.SoftDanger,
                    enabled = saveAction.phase == LongPhase.Rest,
                    onClick = { close { askDeleteWord = targetWord } }
                )
                RapchaPill(
                    text = "Save",
                    icon = Icons.Rounded.Check,
                    style = PillStyle.Main,
                    after = 0L,
                    enabled = saveAction.phase == LongPhase.Rest,
                    onClick = submitEdit
                )
            }
        ) { close ->
            closeEditRef[0] = close
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                LongCookie(
                    action = saveAction,
                    icon = Icons.Rounded.Edit,
                    size = 52.dp,
                    iconSize = 26.dp,
                    shape = SquareCookie,
                    modifier = Modifier.shakeOn(wrongCount)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Edit word",
                        style = RapchaType.SheetTitle,
                        color = scheme.onSurface
                    )
                    Text(
                        text = "Gemini will always spell it this way",
                        style = RapchaType.Soft,
                        color = scheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            WordInputField(
                value = editedWordValue,
                onValueChange = {
                    editedWordValue = it
                    editError = null
                },
                placeholder = targetWord,
                hasError = editError != null,
                onDone = submitEdit,
                modifier = Modifier.testTag("edit_word_text_field")
            )

            AnimatedVisibility(visible = editError != null, enter = fadeIn(), exit = fadeOut()) {
                Row(
                    modifier = Modifier.padding(top = 8.dp, start = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = scheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = editError.orEmpty(),
                        style = RapchaType.Small,
                        color = scheme.error
                    )
                }
            }
        }
    }

    // Delete Confirmation Dialog (D7)
    askDeleteWord?.let { targetWord ->
        AskFirstDialog(
            title = "Delete word?",
            line = targetWord,
            yes = "Delete",
            onNo = { askDeleteWord = null },
            onYes = {
                askDeleteWord = null
                CustomVocabularyRepository.deleteTerm(targetWord)
                snack.show("Deleted", Icons.Rounded.DeleteOutline, SnackKind.Removed)
            }
        )
    }
}

@Composable
private fun WordLeadingCookie(term: String, tilt: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val isEmail = term.contains("@")
    val letter = term.firstOrNull()?.uppercase() ?: "?"
    if (isEmail) {
        CookieIcon(
            icon = Icons.Rounded.MailOutline,
            size = 38.dp,
            iconSize = 20.dp,
            container = scheme.surfaceContainerHigh,
            content = scheme.primary,
            tilt = tilt
        )
    } else {
        CookieIcon(
            icon = null,
            size = 38.dp,
            container = scheme.surfaceContainerHigh,
            content = scheme.primary,
            tilt = tilt,
            glyph = {
                Text(
                    text = letter,
                    style = RapchaType.Row,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.primary
                )
            }
        )
    }
}

@Composable
private fun CleanupSuggestionRow(
    term: String,
    index: Int,
    count: Int,
    onKeep: () -> Unit,
    onRemove: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val tones = rapchaTones()
    val keepTap = rememberShortTap()
    val removeAction = rememberLongAction()
    val removeTap = rememberShortTap()
    val shape = connectedShape(index, count, big = 22.dp, small = 6.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .background(scheme.surface, shape)
            .padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        WordLeadingCookie(term = term, tilt = false)
        Text(
            text = term,
            style = RapchaType.Row,
            color = scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .size(48.dp)
                .shortTap(keepTap, after = 120L, label = "Keep $term", onClick = onKeep)
                .semantics { contentDescription = "Keep $term" }
                .testTag("cleanup_keep_$term"),
            contentAlignment = Alignment.Center
        ) {
            CookieIcon(
                icon = Icons.Rounded.Check,
                size = 38.dp,
                iconSize = 19.dp,
                container = tones.goodBox,
                content = tones.good,
                tilt = keepTap.down
            )
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .shortTap(
                    tap = removeTap,
                    after = 0L,
                    enabled = removeAction.phase == LongPhase.Rest,
                    label = "Remove $term"
                ) {
                    removeAction.play(success = false) {
                        onRemove()
                    }
                }
                .semantics { contentDescription = "Remove $term" }
                .testTag("cleanup_remove_$term"),
            contentAlignment = Alignment.Center
        ) {
            LongCookie(
                action = removeAction,
                icon = Icons.Rounded.DeleteOutline,
                size = 38.dp,
                iconSize = 19.dp,
                shape = SquareCookie,
                container = scheme.errorContainer,
                content = scheme.error
            )
        }
    }
}

@Composable
private fun WordInputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    hasError: Boolean,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val tones = rapchaTones()
    var focused by remember { mutableStateOf(false) }
    val borderColor = when {
        hasError -> scheme.error
        focused -> scheme.primary
        else -> scheme.outlineVariant.copy(alpha = 0f)
    }
    val borderWidth = if (hasError || focused) 2.dp else 0.dp

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(tones.field, RoundedCornerShape(18.dp))
            .border(borderWidth, borderColor, RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                style = RapchaType.Body,
                color = scheme.onSurfaceVariant.copy(alpha = 0.7f)
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = RapchaType.Body.copy(color = scheme.onSurface),
            cursorBrush = SolidColor(scheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            modifier = modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused }
        )
    }
}
