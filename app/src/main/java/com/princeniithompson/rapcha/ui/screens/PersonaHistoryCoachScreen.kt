package com.princeniithompson.rapcha.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.princeniithompson.rapcha.data.PersonaChatSession
import com.princeniithompson.rapcha.data.PersonaTurn
import com.princeniithompson.rapcha.data.ReplyIntent
import com.princeniithompson.rapcha.data.ReplyPersona
import com.princeniithompson.rapcha.data.ReplyPersonaGeminiClient
import com.princeniithompson.rapcha.data.ReplyPersonaRepository
import com.princeniithompson.rapcha.data.TurnRating
import com.princeniithompson.rapcha.ui.components.AdaptiveContentMaxWidth
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full-screen History & Direct Coaching workspace for a WhatsApp-trained Reply Persona.
 * Displays all archived & active sessions (`Chat 1`, `Chat 2`, `Chat 3`...), live memory meter,
 * per-reply thumbs ratings, and a direct "Coach Gemini" bar that upgrades future replies immediately.
 */
@Composable
internal fun PersonaHistoryCoachScreen(
    personaId: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val allPersonas by ReplyPersonaRepository.personas.collectAsState()
    val persona = remember(allPersonas, personaId) { allPersonas.firstOrNull { it.id == personaId } }

    if (persona == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    var selectedSessionId by rememberSaveable(persona.id) { mutableStateOf(persona.activeSessionId) }
    LaunchedEffect(persona.sessions) {
        if (persona.sessions.none { it.sessionId == selectedSessionId }) {
            selectedSessionId = persona.activeSessionId
        }
    }

    val currentSession = remember(persona, selectedSessionId) {
        persona.sessions.firstOrNull { it.sessionId == selectedSessionId } ?: persona.activeSession
    }

    var coachingInput by rememberSaveable(persona.id) { mutableStateOf("") }
    var referencedTurnId by rememberSaveable(persona.id, selectedSessionId) { mutableStateOf<String?>(null) }
    val referencedTurn = remember(currentSession.turns, referencedTurnId) {
        referencedTurnId?.let { id -> currentSession.turns.firstOrNull { it.turnId == id } }
    }
    var isUpgradingCoach by remember { mutableStateOf(false) }
    var coachingBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) } // isError to message
    var showRulesDialog by rememberSaveable { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .navigationBarsPadding()
            .testTag("persona_history_coach_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
    Column(
        modifier = Modifier
            .widthIn(max = AdaptiveContentMaxWidth)
            .fillMaxSize()
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("persona_history_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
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
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "History & Coach",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { showRulesDialog = true }
                    .testTag("persona_rules_badge_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "${persona.coachingRules.size} Rules",
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Session Switcher & Memory Progress Card
        SessionSwitcherMemoryCard(
            persona = persona,
            currentSession = currentSession,
            onSelectSession = { sessionId -> selectedSessionId = sessionId },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
        )

        // Transcript List
        if (currentSession.turns.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "No replies yet in Chat ${currentSession.sessionNumber}",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Use ${persona.name} from the floating Telescope bar and tap Insert or Copy. Every exchange will appear here, and you can coach Gemini below anytime.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("persona_history_list"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(currentSession.turns, key = { it.turnId }) { turn ->
                    PersonaTurnExchangeCard(
                        partnerName = persona.partnerSpeakerName.ifBlank { persona.name },
                        turn = turn,
                        onRate = { rating ->
                            val next = if (turn.rating == rating) TurnRating.NONE else rating
                            ReplyPersonaRepository.rateTurn(
                                personaId = persona.id,
                                sessionId = currentSession.sessionId,
                                turnId = turn.turnId,
                                rating = next
                            )
                            if (next == TurnRating.DOWN) {
                                referencedTurnId = turn.turnId
                            }
                        },
                        onCoachTurn = {
                            referencedTurnId = turn.turnId
                        }
                    )
                }
            }
        }

        // Coaching confirmation / error banner
        AnimatedVisibility(visible = coachingBanner != null) {
            coachingBanner?.let { (isError, message) ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = message,
                            color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { coachingBanner = null },
                            modifier = Modifier.size(26.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Dismiss",
                                tint = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
        }

        // Persistent "Coach Gemini" Bottom Input Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                if (referencedTurn != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Coaching reply: \"${referencedTurn!!.generatedReply}\"",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { referencedTurnId = null },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Clear reference",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp, max = 110.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (coachingInput.isEmpty()) {
                            Text(
                                text = "Coach Gemini (e.g., tease more on No...)",
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = coachingInput,
                            onValueChange = { coachingInput = it.take(400) },
                            textStyle = TextStyle(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 14.sp,
                                lineHeight = 20.sp
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("persona_coaching_input")
                        )
                    }

                    val canSend = coachingInput.trim().isNotEmpty() && !isUpgradingCoach
                    Surface(
                        shape = CircleShape,
                        color = if (canSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(enabled = canSend) {
                                val feedback = coachingInput.trim()
                                val ref = referencedTurn
                                isUpgradingCoach = true
                                coachingBanner = null
                                scope.launch {
                                    val result = ReplyPersonaGeminiClient.applyCoachingFeedback(
                                        context = context,
                                        persona = persona,
                                        feedbackText = feedback,
                                        referencedTurn = ref
                                    )
                                    isUpgradingCoach = false
                                    result.onSuccess { draft ->
                                        ReplyPersonaRepository.applyCoachingUpgrade(
                                            personaId = persona.id,
                                            newDirective = draft.newDirective,
                                            updatedStyleProfile = draft.updatedStyleProfile,
                                            referencedSessionId = if (ref != null) currentSession.sessionId else null,
                                            referencedTurnId = ref?.turnId,
                                            rawFeedbackNote = feedback
                                        )
                                        coachingInput = ""
                                        referencedTurnId = null
                                        coachingBanner = false to draft.confirmationSummary
                                    }.onFailure { err ->
                                        coachingBanner = true to (err.message ?: "Could not save coaching feedback.")
                                    }
                                }
                            }
                            .testTag("persona_coaching_send_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isUpgradingCoach) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Apply coaching",
                                    tint = if (canSend) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    }

    if (showRulesDialog) {
        CoachingRulesDialog(
            persona = persona,
            onDismiss = { showRulesDialog = false },
            onDeleteRule = { idx ->
                ReplyPersonaRepository.removeCoachingRule(persona.id, idx)
            }
        )
    }
}

@Composable
private fun SessionSwitcherMemoryCard(
    persona: ReplyPersona,
    currentSession: PersonaChatSession,
    onSelectSession: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val sessionsDescending = remember(persona.sessions) {
        persona.sessions.sortedByDescending { it.sessionNumber }
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sessionsDescending.forEach { session ->
                    val isSelected = session.sessionId == currentSession.sessionId
                    val isActive = !session.isArchived && session.sessionId == persona.activeSessionId
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelectSession(session.sessionId) }
                            .testTag("session_tab_${session.sessionNumber}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isActive) "Chat ${session.sessionNumber} • Active" else "Chat ${session.sessionNumber}",
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                fontSize = 13.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (currentSession.isArchived) {
                        "Chat ${currentSession.sessionNumber} (Archived • ${currentSession.turns.size} turns)"
                    } else {
                        "Live Memory: ${currentSession.usagePercent}% full (auto-refreshes at 88%)"
                    },
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { currentSession.usageFraction.coerceIn(0.02f, 1f) },
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
        }
    }
}

@Composable
private fun PersonaTurnExchangeCard(
    partnerName: String,
    turn: PersonaTurn,
    onRate: (TurnRating) -> Unit,
    onCoachTurn: () -> Unit
) {
    val timeLabel = remember(turn.timestampMs) {
        if (turn.timestampMs <= 0L) "" else SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(turn.timestampMs))
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (turn.isCarriedOver) {
            Text(
                text = "Carried over from previous chat (last 5% bridge)",
                color = MaterialTheme.colorScheme.primary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp)
            )
        }

        // Left bubble: incoming captured message
        Surface(
            shape = RoundedCornerShape(topStart = 6.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(0.88f)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = partnerName,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (turn.intent == ReplyIntent.YES) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                    ) {
                        Text(
                            text = "Tapped ${turn.intent.label}",
                            color = if (turn.intent == ReplyIntent.YES) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (timeLabel.isNotEmpty()) {
                        Text(
                            text = timeLabel,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                            fontSize = 10.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = turn.incomingMessage,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            }
        }

        // Right bubble: Gemini reply + quick ratings
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.End
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 6.dp, bottomEnd = 16.dp, bottomStart = 16.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.fillMaxWidth(0.88f)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                    Text(
                        text = turn.generatedReply,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onCoachTurn,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(
                                text = "Coach",
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        IconButton(
                            onClick = { onRate(TurnRating.UP) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = if (turn.rating == TurnRating.UP) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                                contentDescription = "Good reply",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = { onRate(TurnRating.DOWN) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = if (turn.rating == TurnRating.DOWN) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
                                contentDescription = "Improve reply",
                                tint = if (turn.rating == TurnRating.DOWN) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    if (turn.userNote.isNotBlank()) {
                        Text(
                            text = "Note: ${turn.userNote}",
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CoachingRulesDialog(
    persona: ReplyPersona,
    onDismiss: () -> Unit,
    onDeleteRule: (Int) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = "Learned Style & Rules",
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (persona.relationshipType.isNotBlank()) {
                    Text(
                        text = persona.relationshipType,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (persona.coachingRules.isEmpty()) {
                    Text(
                        text = "No custom coaching rules yet. Use the Coach bar at the bottom to tell Gemini what to do more or less of.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                } else {
                    persona.coachingRules.forEachIndexed { idx, rule ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${idx + 1}. $rule",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onDeleteRule(idx) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Delete rule",
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", fontWeight = FontWeight.Bold)
            }
        }
    )
}
