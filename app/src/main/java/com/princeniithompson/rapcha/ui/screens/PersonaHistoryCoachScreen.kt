package com.princeniithompson.rapcha.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import com.princeniithompson.rapcha.ui.expressive.BarIcon
import com.princeniithompson.rapcha.ui.expressive.Cookie12Soft
import com.princeniithompson.rapcha.ui.expressive.Cookie9
import com.princeniithompson.rapcha.ui.expressive.CookieIcon
import com.princeniithompson.rapcha.ui.expressive.LocalRapchaSnack
import com.princeniithompson.rapcha.ui.expressive.LongCookie
import com.princeniithompson.rapcha.ui.expressive.MorphLoader
import com.princeniithompson.rapcha.ui.expressive.RapchaMotion
import com.princeniithompson.rapcha.ui.expressive.RapchaSheet
import com.princeniithompson.rapcha.ui.expressive.RapchaType
import com.princeniithompson.rapcha.ui.expressive.SnackKind
import com.princeniithompson.rapcha.ui.expressive.SquareCookie
import com.princeniithompson.rapcha.ui.expressive.connectedShape
import com.princeniithompson.rapcha.ui.expressive.popIn
import com.princeniithompson.rapcha.ui.expressive.rapchaTones
import com.princeniithompson.rapcha.ui.expressive.rememberLongAction
import com.princeniithompson.rapcha.ui.expressive.rememberShortTap
import com.princeniithompson.rapcha.ui.expressive.shortTap
import com.princeniithompson.rapcha.ui.expressive.tick
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full-screen History & Coach workspace for a WhatsApp-trained Reply Persona (M18-M21).
 */
@Composable
internal fun PersonaHistoryCoachScreen(
    personaId: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val snack = LocalRapchaSnack.current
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
    var composerFocused by remember { mutableStateOf(false) }
    var showRulesSheet by rememberSaveable { mutableStateOf(false) }

    val c = MaterialTheme.colorScheme
    val ruleCountText = if (persona.coachingRules.size == 1) "1 rule" else "${persona.coachingRules.size} rules"

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.background)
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
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BarIcon(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    onClick = onBack,
                    modifier = Modifier.testTag("persona_history_back_button")
                )
                CookieIcon(
                    icon = null,
                    size = 40.dp,
                    container = c.surface,
                    content = c.primary,
                    glyph = {
                        ItemBadgeGlyph(
                            iconEmoji = persona.iconEmoji,
                            iconKey = persona.iconKey,
                            iconColorKey = persona.iconColorKey,
                            defaultTint = c.primary,
                            iconSize = 20.dp,
                            emojiSize = 21.sp
                        )
                    }
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = persona.name,
                        style = RapchaType.Row,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "History & coach",
                        style = RapchaType.Small,
                        color = c.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                val rulesTap = rememberShortTap()
                val rulesScale by animateFloatAsState(if (rulesTap.down) 0.94f else 1f, RapchaMotion.bounce(350), label = "rules_s")
                Row(
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .graphicsLayer {
                            scaleX = rulesScale
                            scaleY = rulesScale
                        }
                        .heightIn(min = 36.dp)
                        .background(c.surfaceContainerHigh, RoundedCornerShape(12.dp))
                        .shortTap(rulesTap, after = 80L, onClick = { showRulesSheet = true })
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                        .testTag("persona_rules_badge_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.Checklist, contentDescription = null, tint = c.primary, modifier = Modifier.size(16.dp))
                    Text(ruleCountText, style = RapchaType.Small, fontSize = 14.sp, color = c.onPrimaryContainer)
                }
            }

            // Session chips
            val sessionsDescending = remember(persona.sessions) {
                persona.sessions.sortedByDescending { it.sessionNumber }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sessionsDescending.forEach { session ->
                    val isSelected = session.sessionId == currentSession.sessionId
                    val isActive = !session.isArchived && session.sessionId == persona.activeSessionId
                    Row(
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .background(
                                if (isSelected) c.primaryContainer else c.surfaceContainerHigh,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable {
                                view.tick()
                                selectedSessionId = session.sessionId
                                referencedTurnId = null
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                            .testTag("session_tab_${session.sessionNumber}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isSelected) {
                            Icon(Icons.Rounded.Check, contentDescription = null, tint = c.onPrimaryContainer, modifier = Modifier.size(16.dp))
                        }
                        Text(
                            text = if (isActive) "Chat ${session.sessionNumber} · Active" else "Chat ${session.sessionNumber}",
                            style = RapchaType.Small,
                            fontSize = 14.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) c.onPrimaryContainer else c.onSurfaceVariant
                        )
                    }
                }
            }

            // Memory bar
            PersonaMemoryStrip(
                title = if (currentSession.isArchived) "Chat ${currentSession.sessionNumber} is finished" else "Live memory",
                percentText = if (currentSession.isArchived) "${currentSession.turns.size} replies" else "${currentSession.usagePercent}%",
                fraction = if (currentSession.isArchived) 0.88f else currentSession.usageFraction,
                leftMeta = if (currentSession.isArchived) "Its style moved into Chat ${persona.activeSession.sessionNumber}" else "Refreshes at 88%",
                rightMeta = "",
                containerColor = c.surface,
                trackColor = c.surfaceContainerHigh,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )

            // Replies or empty state
            if (currentSession.turns.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(88.dp)
                                .background(c.surfaceContainerHigh, Cookie12Soft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Forum, contentDescription = null, tint = c.primary, modifier = Modifier.size(40.dp))
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "No replies yet",
                            style = RapchaType.Name,
                            color = c.onBackground,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Use ${persona.name} from your floating bar. Your replies show here.",
                            style = RapchaType.Soft,
                            color = c.onSurfaceVariant,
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
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(currentSession.turns, key = { it.turnId }) { turn ->
                        PersonaTurnExchangeCard(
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

            // Reference chip above composer
            AnimatedVisibility(visible = referencedTurn != null) {
                referencedTurn?.let { ref ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .popIn(ref.turnId)
                            .heightIn(min = 44.dp)
                            .background(c.primaryContainer, RoundedCornerShape(16.dp))
                            .padding(start = 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, tint = c.onPrimaryContainer, modifier = Modifier.size(18.dp))
                        Text(
                            text = ref.generatedReply,
                            style = RapchaType.Small,
                            fontSize = 14.sp,
                            color = c.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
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
                                    referencedTurnId = null
                                }
                                .semantics { contentDescription = "Stop coaching this reply" },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, tint = c.onPrimaryContainer, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            // Composer bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp, max = 120.dp)
                        .background(c.surface, RoundedCornerShape(28.dp))
                        .then(if (composerFocused) Modifier.border(2.dp, c.primary, RoundedCornerShape(28.dp)) else Modifier)
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (coachingInput.isEmpty()) {
                        Text(
                            text = "Coach Gemini, like \"tease more\"",
                            style = RapchaType.Soft,
                            color = c.onSurfaceVariant.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = coachingInput,
                        onValueChange = { coachingInput = it.take(400) },
                        textStyle = TextStyle(
                            color = c.onSurface,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            fontFamily = RapchaType.Body.fontFamily
                        ),
                        cursorBrush = SolidColor(c.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { composerFocused = it.isFocused }
                            .testTag("persona_coaching_input")
                    )
                }

                val canSend = coachingInput.trim().isNotEmpty() && !isUpgradingCoach
                val sendTap = rememberShortTap()
                val sendScale by animateFloatAsState(if (sendTap.down) 0.9f else 1f, RapchaMotion.bounce(350), label = "send_s")
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .graphicsLayer {
                            scaleX = sendScale
                            scaleY = sendScale
                            alpha = if (canSend || isUpgradingCoach) 1f else 0.55f
                        }
                        .background(c.primary, Cookie9)
                        .shortTap(
                            tap = sendTap,
                            after = 60L,
                            enabled = canSend,
                            onClick = {
                                val feedback = coachingInput.trim()
                                val ref = referencedTurn
                                isUpgradingCoach = true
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
                                        snack.show("Rule added")
                                    }.onFailure { err ->
                                        snack.show(
                                            text = err.message ?: "Could not save rule",
                                            icon = Icons.Rounded.Close,
                                            kind = SnackKind.Removed
                                        )
                                    }
                                }
                            }
                        )
                        .semantics { contentDescription = "Send" }
                        .testTag("persona_coaching_send_button"),
                    contentAlignment = Alignment.Center
                ) {
                    if (isUpgradingCoach) {
                        MorphLoader(size = 28.dp, color = c.onPrimary)
                    } else {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, tint = c.onPrimary, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }

    if (showRulesSheet) {
        CoachingRulesSheet(
            persona = persona,
            onDismiss = { showRulesSheet = false },
            onDeleteRule = { idx ->
                ReplyPersonaRepository.removeCoachingRule(persona.id, idx)
                snack.show("Deleted", icon = Icons.Rounded.DeleteOutline, kind = SnackKind.Removed)
            }
        )
    }
}

@Composable
private fun PersonaTurnExchangeCard(
    turn: PersonaTurn,
    onRate: (TurnRating) -> Unit,
    onCoachTurn: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val tones = rapchaTones()
    val view = LocalView.current
    val timeLabel = remember(turn.timestampMs) {
        if (turn.timestampMs <= 0L) "" else SimpleDateFormat("MMM d · h:mm a", Locale.getDefault()).format(Date(turn.timestampMs))
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (turn.isCarriedOver) {
            Text(
                text = "From previous chat",
                style = RapchaType.Small,
                color = c.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
            )
        }

        // Yes/No badge + time
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val isYes = turn.intent == ReplyIntent.YES
            Row(
                modifier = Modifier
                    .heightIn(min = 28.dp)
                    .background(if (isYes) tones.goodBox else c.errorContainer, RoundedCornerShape(14.dp))
                    .padding(start = 8.dp, end = 11.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    if (isYes) Icons.Rounded.Check else Icons.Rounded.Close,
                    contentDescription = null,
                    tint = if (isYes) tones.good else c.error,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    turn.intent.label,
                    style = RapchaType.Small,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isYes) tones.good else c.error
                )
            }
            if (timeLabel.isNotEmpty()) {
                Text(timeLabel, style = RapchaType.Small, color = c.onSurfaceVariant)
            }
        }

        // Incoming bubble
        Box(
            modifier = Modifier
                .align(Alignment.Start)
                .widthIn(max = 310.dp)
                .background(
                    c.surface,
                    RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 6.dp)
                )
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(turn.incomingMessage, style = RapchaType.Soft, color = c.onSurface)
        }

        // Generated reply bubble
        Column(
            modifier = Modifier
                .align(Alignment.End)
                .widthIn(max = 300.dp)
                .background(
                    c.primaryContainer,
                    RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(turn.generatedReply, style = RapchaType.Soft, color = c.onPrimaryContainer)
            if (turn.userNote.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, tint = c.onPrimaryContainer.copy(alpha = 0.8f), modifier = Modifier.size(14.dp))
                    Text(
                        turn.userNote,
                        style = RapchaType.Small,
                        fontSize = 12.sp,
                        color = c.onPrimaryContainer.copy(alpha = 0.85f)
                    )
                }
            }
        }

        // Thumbs up / down + Coach
        Row(
            modifier = Modifier.align(Alignment.End),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val upOn = turn.rating == TurnRating.UP
            val dnOn = turn.rating == TurnRating.DOWN
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button
                    ) {
                        view.tick()
                        onRate(TurnRating.UP)
                    }
                    .semantics { contentDescription = "Good reply" },
                contentAlignment = Alignment.Center
            ) {
                CookieIcon(
                    icon = Icons.Rounded.ThumbUp,
                    size = 40.dp,
                    iconSize = 19.dp,
                    container = if (upOn) tones.goodBox else c.surface,
                    content = if (upOn) tones.good else c.onSurfaceVariant
                )
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button
                    ) {
                        view.tick()
                        onRate(TurnRating.DOWN)
                    }
                    .semantics { contentDescription = "Improve reply" },
                contentAlignment = Alignment.Center
            ) {
                CookieIcon(
                    icon = Icons.Rounded.ThumbDown,
                    size = 40.dp,
                    iconSize = 19.dp,
                    container = if (dnOn) c.errorContainer else c.surface,
                    content = if (dnOn) c.error else c.onSurfaceVariant
                )
            }
            val coachTap = rememberShortTap()
            val coachScale by animateFloatAsState(if (coachTap.down) 0.94f else 1f, RapchaMotion.bounce(350), label = "c_s")
            Row(
                modifier = Modifier
                    .graphicsLayer {
                        scaleX = coachScale
                        scaleY = coachScale
                    }
                    .heightIn(min = 40.dp)
                    .background(c.surface, RoundedCornerShape(20.dp))
                    .shortTap(coachTap, after = 80L, onClick = onCoachTurn)
                    .padding(start = 4.dp, end = 14.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CookieIcon(
                    icon = Icons.Rounded.AutoFixHigh,
                    size = 32.dp,
                    iconSize = 17.dp,
                    container = c.primaryContainer,
                    content = c.onPrimaryContainer,
                    tilt = coachTap.down
                )
                Text("Coach", style = RapchaType.Button, fontSize = 14.sp, color = c.onPrimaryContainer)
            }
        }
    }
}

@Composable
private fun CoachingRulesSheet(
    persona: ReplyPersona,
    onDismiss: () -> Unit,
    onDeleteRule: (Int) -> Unit
) {
    val c = MaterialTheme.colorScheme
    RapchaSheet(onDismiss = onDismiss) { close ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Rules",
                style = RapchaType.PageTitle,
                fontSize = 24.sp,
                color = c.onSurface
            )
            val closeTap = rememberShortTap()
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .shortTap(closeTap, after = 60L, onClick = { close {} })
                    .semantics { contentDescription = "Close" },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier.size(40.dp).background(c.surfaceContainerLow, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, tint = c.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (persona.coachingRules.isEmpty()) {
            Text(
                text = "No rules yet. Coach Gemini below anytime.",
                style = RapchaType.Soft,
                color = c.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                persona.coachingRules.forEachIndexed { idx, rule ->
                    val deleteAction = rememberLongAction()
                    val shape = connectedShape(idx, persona.coachingRules.size, big = 20.dp, small = 8.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .background(c.surfaceContainerLow, shape)
                            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = rule,
                            style = RapchaType.Body,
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
                                    deleteAction.play(success = false) {
                                        onDeleteRule(idx)
                                    }
                                }
                                .semantics { contentDescription = "Delete rule" },
                            contentAlignment = Alignment.Center
                        ) {
                            LongCookie(
                                action = deleteAction,
                                icon = Icons.Rounded.DeleteOutline,
                                size = 40.dp,
                                iconSize = 20.dp,
                                shape = SquareCookie,
                                container = c.errorContainer,
                                content = c.error
                            )
                        }
                    }
                }
            }
        }
    }
}
