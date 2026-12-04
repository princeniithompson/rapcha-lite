package com.princeniithompson.rapcha.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.ceil

enum class ReplyIntent(val label: String) {
    YES("Yes"),
    NO("No");

    companion object {
        fun fromString(raw: String?): ReplyIntent {
            return if (raw.equals("NO", ignoreCase = true)) NO else YES
        }
    }
}

enum class TurnRating {
    NONE,
    UP,
    DOWN;

    companion object {
        fun fromString(raw: String?): TurnRating = when (raw?.uppercase()) {
            "UP" -> UP
            "DOWN" -> DOWN
            else -> NONE
        }
    }
}

data class PersonaTurn(
    val turnId: String,
    val timestampMs: Long,
    val incomingMessage: String,
    val intent: ReplyIntent,
    val generatedReply: String,
    val rating: TurnRating = TurnRating.NONE,
    val userNote: String = "",
    val isCarriedOver: Boolean = false
)

data class PersonaChatSession(
    val sessionId: String,
    val sessionNumber: Int,
    val isArchived: Boolean,
    val createdAtMs: Long,
    val archivedAtMs: Long = 0L,
    val estimatedPromptTokens: Int = 0,
    val maxTokenBudget: Int = ReplyPersonaRepository.DEFAULT_SESSION_TOKEN_BUDGET,
    val carriedOverTurnCount: Int = 0,
    val turns: List<PersonaTurn> = emptyList()
) {
    val usageFraction: Float
        get() = if (maxTokenBudget <= 0) 0f else (estimatedPromptTokens.toFloat() / maxTokenBudget.toFloat()).coerceIn(0f, 1f)

    val usagePercent: Int
        get() = (usageFraction * 100f).toInt().coerceIn(0, 100)
}

data class PersonaTrait(
    val label: String,
    val iconKey: String = "auto_awesome"
)

data class ReplyPersona(
    val id: String,
    val name: String,
    val iconEmoji: String = "",
    val iconKey: String = "",
    val iconColorKey: String = "",
    val enabled: Boolean = true,
    val pinnedToMainBar: Boolean = false,
    val userSpeakerName: String = "",
    val partnerSpeakerName: String = "",
    val relationshipType: String = "",
    val styleProfile: String = "",
    val traits: List<PersonaTrait> = emptyList(),
    val coachingRules: List<String> = emptyList(),
    val importedFileCount: Int = 1,
    val importedMessageCount: Int = 0,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val lastUpgradedAtMs: Long = System.currentTimeMillis(),
    val activeSessionId: String = "",
    val sessions: List<PersonaChatSession> = emptyList()
) {
    val activeSession: PersonaChatSession
        get() = sessions.firstOrNull { it.sessionId == activeSessionId }
            ?: sessions.lastOrNull()
            ?: PersonaChatSession(
                sessionId = "session_1",
                sessionNumber = 1,
                isArchived = false,
                createdAtMs = createdAtMs
            )

    val totalRecordedTurns: Int
        get() = sessions.sumOf { s -> s.turns.count { !it.isCarriedOver } }
}

data class CommitTurnResult(
    val activeSessionNumber: Int,
    val rolledOverFromSessionNumber: Int? = null,
    val usagePercent: Int = 0
)

/**
 * Local privacy-first repository for WhatsApp-trained Custom Reply Personas, built-in Reply length
 * ordering/toggles, multi-session continuation history (`Chat 1`, `Chat 2`, ...), and automatic
 * 88% rollover carrying over the trailing 5% of turns so conversations continue seamlessly across
 * months without hitting Gemini Flash-Lite Free Tier TPM ceilings.
 */
object ReplyPersonaRepository {
    private const val PREFS_NAME = "rapcha_reply_personas_prefs"
    private const val KEY_PERSONA_IDS_JSON = "persona_ids_json"
    private const val KEY_REPLY_ORDER_JSON = "reply_order_ids_json"
    private const val KEY_DISABLED_BUILTIN_REPLIES = "disabled_builtin_reply_ids"
    private const val PERSONAS_DIR_NAME = "reply_personas"

    const val BUILTIN_REPLY_SHORT = "reply_builtin_short"
    const val BUILTIN_REPLY_MEDIUM = "reply_builtin_medium"
    const val BUILTIN_REPLY_LONG = "reply_builtin_long"
    const val BUILTIN_REPLY_NO_REPLY = "reply_builtin_no_reply"

    val BUILTIN_REPLY_IDS: List<String> = listOf(
        BUILTIN_REPLY_SHORT,
        BUILTIN_REPLY_MEDIUM,
        BUILTIN_REPLY_LONG,
        BUILTIN_REPLY_NO_REPLY
    )

    const val DEFAULT_SESSION_TOKEN_BUDGET = 48_000
    const val ROLLOVER_THRESHOLD_FRACTION = 0.88f
    const val CARRYOVER_FRACTION = 0.05f
    const val MIN_CARRYOVER_TURNS = 4
    const val MAX_CARRYOVER_TURNS = 24
    const val MAX_COACHING_RULES = 25

    private val lock = Any()
    private var prefs: SharedPreferences? = null
    private var personasDir: File? = null

    private val _personas = MutableStateFlow<List<ReplyPersona>>(emptyList())
    val personas: StateFlow<List<ReplyPersona>> = _personas.asStateFlow()

    private val _replyOrderIds = MutableStateFlow<List<String>>(BUILTIN_REPLY_IDS)
    val replyOrderIds: StateFlow<List<String>> = _replyOrderIds.asStateFlow()

    private val _disabledBuiltInReplyIds = MutableStateFlow<Set<String>>(emptySet())
    val disabledBuiltInReplyIds: StateFlow<Set<String>> = _disabledBuiltInReplyIds.asStateFlow()

    fun builtInIdFor(length: ReplyLength): String = when (length) {
        ReplyLength.SHORT -> BUILTIN_REPLY_SHORT
        ReplyLength.MEDIUM -> BUILTIN_REPLY_MEDIUM
        ReplyLength.LONG -> BUILTIN_REPLY_LONG
        ReplyLength.NO_REPLY -> BUILTIN_REPLY_NO_REPLY
    }

    fun replyLengthForBuiltInId(id: String): ReplyLength? = when (id) {
        BUILTIN_REPLY_SHORT -> ReplyLength.SHORT
        BUILTIN_REPLY_MEDIUM -> ReplyLength.MEDIUM
        BUILTIN_REPLY_LONG -> ReplyLength.LONG
        BUILTIN_REPLY_NO_REPLY -> ReplyLength.NO_REPLY
        else -> null
    }

    fun isBuiltInReplyId(id: String): Boolean = replyLengthForBuiltInId(id) != null

    fun init(context: Context) {
        synchronized(lock) {
            if (prefs != null && personasDir != null) return
            val appCtx = context.applicationContext
            val sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val dir = File(appCtx.filesDir, PERSONAS_DIR_NAME).apply { mkdirs() }
            prefs = sp
            personasDir = dir
            reloadLocked(sp, dir)
        }
    }

    internal fun resetForTests() {
        synchronized(lock) {
            prefs = null
            personasDir = null
            _personas.value = emptyList()
            _replyOrderIds.value = BUILTIN_REPLY_IDS
            _disabledBuiltInReplyIds.value = emptySet()
        }
    }

    fun getPersonaById(id: String): ReplyPersona? = _personas.value.firstOrNull { it.id == id }

    fun getEnabledPersonas(): List<ReplyPersona> = _personas.value.filter { it.enabled }

    fun getPinnedEnabledPersonas(): List<ReplyPersona> =
        _personas.value.filter { it.enabled && it.pinnedToMainBar }

    fun isPersonaNameDuplicate(name: String, excludeId: String? = null): Boolean {
        val clean = ToneRepository.sanitizeName(name)
        if (clean.isEmpty()) return false
        if (ReplyLength.entries.any { it.displayName.equals(clean, ignoreCase = true) }) return true
        return _personas.value.any { it.id != excludeId && it.name.equals(clean, ignoreCase = true) }
    }

    fun isBuiltInReplyEnabled(id: String): Boolean = !_disabledBuiltInReplyIds.value.contains(id)

    fun setBuiltInReplyEnabled(id: String, enabled: Boolean) {
        if (!isBuiltInReplyId(id)) return
        synchronized(lock) {
            val updated = _disabledBuiltInReplyIds.value.toMutableSet()
            if (enabled) updated.remove(id) else updated.add(id)
            _disabledBuiltInReplyIds.value = updated
            prefs?.edit()?.putStringSet(KEY_DISABLED_BUILTIN_REPLIES, updated)?.apply()
        }
    }

    fun reorderReplyOptions(orderedIds: List<String>) {
        synchronized(lock) {
            val allKnownIds = BUILTIN_REPLY_IDS + _personas.value.map { it.id }
            val merged = reconcileOrder(allKnownIds, orderedIds)
            _replyOrderIds.value = merged
            prefs?.edit()?.putString(KEY_REPLY_ORDER_JSON, encodeIdList(merged))?.apply()
        }
    }

    fun createPersona(
        name: String,
        iconEmoji: String,
        iconKey: String,
        iconColorKey: String,
        pinnedToMainBar: Boolean,
        userSpeakerName: String,
        partnerSpeakerName: String,
        relationshipType: String,
        styleProfile: String,
        traits: List<PersonaTrait> = emptyList(),
        importedFileCount: Int,
        importedMessageCount: Int,
        sessionTokenBudget: Int = DEFAULT_SESSION_TOKEN_BUDGET
    ): ReplyPersona? {
        val cleanName = ToneRepository.sanitizeName(name)
        if (cleanName.isBlank()) return null
        synchronized(lock) {
            if (isPersonaNameDuplicate(cleanName)) return null
            val now = System.currentTimeMillis()
            val id = "persona_${UUID.randomUUID().toString().take(8)}"
            val initialSessionId = "chat_${UUID.randomUUID().toString().take(8)}"
            val baseTokens = estimateBaselineTokens(styleProfile, emptyList())
            val firstSession = PersonaChatSession(
                sessionId = initialSessionId,
                sessionNumber = 1,
                isArchived = false,
                createdAtMs = now,
                estimatedPromptTokens = baseTokens,
                maxTokenBudget = sessionTokenBudget.coerceAtLeast(2_000),
                turns = emptyList()
            )
            val persona = ReplyPersona(
                id = id,
                name = cleanName,
                iconEmoji = iconEmoji.trim().take(12),
                iconKey = iconKey.trim().take(32),
                iconColorKey = iconColorKey.trim().take(24),
                enabled = true,
                pinnedToMainBar = pinnedToMainBar,
                userSpeakerName = userSpeakerName.trim().take(64),
                partnerSpeakerName = partnerSpeakerName.trim().take(64),
                relationshipType = relationshipType.trim().take(180),
                styleProfile = styleProfile.trim(),
                traits = traits.take(4),
                coachingRules = emptyList(),
                importedFileCount = importedFileCount.coerceIn(1, WhatsAppChatParser.MAX_IMPORT_FILES),
                importedMessageCount = importedMessageCount.coerceAtLeast(0),
                createdAtMs = now,
                updatedAtMs = now,
                lastUpgradedAtMs = now,
                activeSessionId = initialSessionId,
                sessions = listOf(firstSession)
            )
            val updatedList = _personas.value + persona
            _personas.value = updatedList
            val newOrder = reconcileOrder(BUILTIN_REPLY_IDS + updatedList.map { it.id }, _replyOrderIds.value + id)
            _replyOrderIds.value = newOrder
            writePersonaFileLocked(persona)
            persistIndexLocked(updatedList, newOrder)
            return persona
        }
    }

    fun updatePersonaMetadata(
        personaId: String,
        name: String,
        iconEmoji: String,
        iconKey: String,
        iconColorKey: String,
        pinnedToMainBar: Boolean
    ): Boolean {
        val cleanName = ToneRepository.sanitizeName(name)
        if (cleanName.isBlank()) return false
        synchronized(lock) {
            if (isPersonaNameDuplicate(cleanName, excludeId = personaId)) return false
            val existing = _personas.value.firstOrNull { it.id == personaId } ?: return false
            val updated = existing.copy(
                name = cleanName,
                iconEmoji = iconEmoji.trim().take(12),
                iconKey = iconKey.trim().take(32),
                iconColorKey = iconColorKey.trim().take(24),
                pinnedToMainBar = pinnedToMainBar,
                updatedAtMs = System.currentTimeMillis()
            )
            replacePersonaLocked(updated)
            return true
        }
    }

    fun upgradePersonaStyle(
        personaId: String,
        relationshipType: String,
        styleProfile: String,
        traits: List<PersonaTrait> = emptyList(),
        userSpeakerName: String,
        partnerSpeakerName: String,
        importedFileCount: Int,
        importedMessageCount: Int
    ): Boolean {
        synchronized(lock) {
            val existing = _personas.value.firstOrNull { it.id == personaId } ?: return false
            val now = System.currentTimeMillis()
            val updated = existing.copy(
                relationshipType = relationshipType.trim().take(180).ifBlank { existing.relationshipType },
                styleProfile = styleProfile.trim().ifBlank { existing.styleProfile },
                traits = traits.take(4).ifEmpty { existing.traits },
                userSpeakerName = userSpeakerName.trim().take(64).ifBlank { existing.userSpeakerName },
                partnerSpeakerName = partnerSpeakerName.trim().take(64).ifBlank { existing.partnerSpeakerName },
                importedFileCount = importedFileCount.coerceIn(1, WhatsAppChatParser.MAX_IMPORT_FILES),
                importedMessageCount = importedMessageCount.coerceAtLeast(0),
                updatedAtMs = now,
                lastUpgradedAtMs = now
            )
            replacePersonaLocked(updated)
            return true
        }
    }

    fun setPersonaEnabled(personaId: String, enabled: Boolean) {
        synchronized(lock) {
            val existing = _personas.value.firstOrNull { it.id == personaId } ?: return
            replacePersonaLocked(existing.copy(enabled = enabled, updatedAtMs = System.currentTimeMillis()))
        }
    }

    fun setPersonaPinned(personaId: String, pinned: Boolean) {
        synchronized(lock) {
            val existing = _personas.value.firstOrNull { it.id == personaId } ?: return
            replacePersonaLocked(existing.copy(pinnedToMainBar = pinned, updatedAtMs = System.currentTimeMillis()))
        }
    }

    fun deletePersona(personaId: String): Boolean {
        synchronized(lock) {
            val before = _personas.value
            val updated = before.filterNot { it.id == personaId }
            if (updated.size == before.size) return false
            _personas.value = updated
            val newOrder = _replyOrderIds.value.filterNot { it == personaId }
            _replyOrderIds.value = newOrder
            deletePersonaFileLocked(personaId)
            persistIndexLocked(updated, newOrder)
            return true
        }
    }

    /**
     * Commits a used reply (triggered on Insert or Copy in Telescope) to the persona's active
     * continuation session. Automatically archives the session and opens the next numbered chat
     * carrying over the last 5% of turns (min 4 turns) whenever memory reaches 88% full.
     */
    fun commitTurn(
        personaId: String,
        incomingMessage: String,
        intent: ReplyIntent,
        generatedReply: String,
        reportedPromptTokens: Int? = null
    ): CommitTurnResult? {
        val cleanIncoming = incomingMessage.trim()
        val cleanReply = generatedReply.trim()
        if (cleanIncoming.isEmpty() || cleanReply.isEmpty()) return null

        synchronized(lock) {
            val persona = _personas.value.firstOrNull { it.id == personaId } ?: return null
            val now = System.currentTimeMillis()
            val active = persona.activeSession
            val newTurn = PersonaTurn(
                turnId = "turn_${UUID.randomUUID().toString().take(8)}",
                timestampMs = now,
                incomingMessage = cleanIncoming,
                intent = intent,
                generatedReply = cleanReply
            )
            val updatedTurns = active.turns + newTurn
            val localEstimate = estimateSessionTokens(persona.styleProfile, persona.coachingRules, updatedTurns)
            val effectiveTokens = if (reportedPromptTokens != null && reportedPromptTokens > 0) {
                // Include the newly generated reply tokens on top of the prompt tokens just sent
                maxOf(reportedPromptTokens + estimateTokens(cleanReply) + 24, localEstimate)
            } else {
                localEstimate
            }

            val updatedActive = active.copy(
                turns = updatedTurns,
                estimatedPromptTokens = effectiveTokens
            )

            val needsRollover = updatedActive.usageFraction >= ROLLOVER_THRESHOLD_FRACTION
            val updatedPersona = if (needsRollover) {
                val archivedSession = updatedActive.copy(
                    isArchived = true,
                    archivedAtMs = now
                )
                val carryCount = computeCarryoverTurnCount(updatedTurns.size)
                val carriedTurns = updatedTurns.takeLast(carryCount).map { t ->
                    t.copy(
                        turnId = "carry_${UUID.randomUUID().toString().take(8)}",
                        isCarriedOver = true
                    )
                }
                val nextSessionId = "chat_${UUID.randomUUID().toString().take(8)}"
                val nextSessionNumber = (persona.sessions.maxOfOrNull { it.sessionNumber } ?: active.sessionNumber) + 1
                val nextTokens = estimateSessionTokens(persona.styleProfile, persona.coachingRules, carriedTurns)
                val freshSession = PersonaChatSession(
                    sessionId = nextSessionId,
                    sessionNumber = nextSessionNumber,
                    isArchived = false,
                    createdAtMs = now,
                    estimatedPromptTokens = nextTokens,
                    maxTokenBudget = active.maxTokenBudget,
                    carriedOverTurnCount = carriedTurns.size,
                    turns = carriedTurns
                )
                val sessionsReplaced = persona.sessions.map { s ->
                    if (s.sessionId == active.sessionId) archivedSession else s
                } + freshSession

                persona.copy(
                    activeSessionId = nextSessionId,
                    sessions = sessionsReplaced,
                    updatedAtMs = now
                )
            } else {
                val sessionsReplaced = persona.sessions.map { s ->
                    if (s.sessionId == active.sessionId) updatedActive else s
                }
                persona.copy(
                    sessions = sessionsReplaced,
                    updatedAtMs = now
                )
            }

            replacePersonaLocked(updatedPersona)
            val newActive = updatedPersona.activeSession
            return CommitTurnResult(
                activeSessionNumber = newActive.sessionNumber,
                rolledOverFromSessionNumber = if (needsRollover) active.sessionNumber else null,
                usagePercent = newActive.usagePercent
            )
        }
    }

    fun rateTurn(personaId: String, sessionId: String, turnId: String, rating: TurnRating): Boolean {
        synchronized(lock) {
            val persona = _personas.value.firstOrNull { it.id == personaId } ?: return false
            var found = false
            val updatedSessions = persona.sessions.map { session ->
                if (session.sessionId != sessionId) {
                    session
                } else {
                    session.copy(
                        turns = session.turns.map { turn ->
                            if (turn.turnId == turnId) {
                                found = true
                                turn.copy(rating = rating)
                            } else turn
                        }
                    )
                }
            }
            if (!found) return false
            replacePersonaLocked(persona.copy(sessions = updatedSessions, updatedAtMs = System.currentTimeMillis()))
            return true
        }
    }

    fun applyCoachingUpgrade(
        personaId: String,
        newDirective: String,
        updatedStyleProfile: String,
        referencedSessionId: String? = null,
        referencedTurnId: String? = null,
        rawFeedbackNote: String = ""
    ): Boolean {
        val cleanDirective = newDirective.trim().take(280)
        if (cleanDirective.isBlank()) return false
        synchronized(lock) {
            val persona = _personas.value.firstOrNull { it.id == personaId } ?: return false
            val dedupedRules = (persona.coachingRules.filterNot {
                it.equals(cleanDirective, ignoreCase = true)
            } + cleanDirective).takeLast(MAX_COACHING_RULES)

            val updatedSessions = if (referencedSessionId != null && referencedTurnId != null && rawFeedbackNote.isNotBlank()) {
                persona.sessions.map { s ->
                    if (s.sessionId != referencedSessionId) s else s.copy(
                        turns = s.turns.map { t ->
                            if (t.turnId == referencedTurnId) t.copy(userNote = rawFeedbackNote.trim().take(280)) else t
                        }
                    )
                }
            } else {
                persona.sessions
            }

            val now = System.currentTimeMillis()
            val updated = persona.copy(
                styleProfile = updatedStyleProfile.trim().ifBlank { persona.styleProfile },
                coachingRules = dedupedRules,
                sessions = updatedSessions,
                updatedAtMs = now,
                lastUpgradedAtMs = now
            )
            replacePersonaLocked(updated)
            return true
        }
    }

    fun removeCoachingRule(personaId: String, ruleIndex: Int): Boolean {
        synchronized(lock) {
            val persona = _personas.value.firstOrNull { it.id == personaId } ?: return false
            if (ruleIndex !in persona.coachingRules.indices) return false
            val remaining = persona.coachingRules.toMutableList().apply { removeAt(ruleIndex) }
            replacePersonaLocked(persona.copy(coachingRules = remaining, updatedAtMs = System.currentTimeMillis()))
            return true
        }
    }

    internal fun computeCarryoverTurnCount(totalTurns: Int): Int {
        if (totalTurns <= 0) return 0
        val fivePercent = ceil(totalTurns * CARRYOVER_FRACTION.toDouble()).toInt()
        return fivePercent.coerceIn(MIN_CARRYOVER_TURNS, MAX_CARRYOVER_TURNS).coerceAtMost(totalTurns)
    }

    internal fun estimateTokens(text: String): Int {
        if (text.isBlank()) return 0
        return ((text.length + 3) / 4).coerceAtLeast(1)
    }

    internal fun estimateBaselineTokens(styleProfile: String, coachingRules: List<String>): Int {
        val rulesChars = coachingRules.sumOf { it.length + 6 }
        return 320 + ((styleProfile.length + rulesChars) / 4)
    }

    internal fun estimateSessionTokens(
        styleProfile: String,
        coachingRules: List<String>,
        turns: List<PersonaTurn>
    ): Int {
        val base = estimateBaselineTokens(styleProfile, coachingRules)
        val turnsTokens = turns.sumOf { t ->
            estimateTokens(t.incomingMessage) + estimateTokens(t.generatedReply) + 28
        }
        return base + turnsTokens
    }

    // -------------------------------------------------------------------------
    // Internal persistence helpers
    // -------------------------------------------------------------------------

    private fun replacePersonaLocked(updated: ReplyPersona) {
        val list = _personas.value.map { if (it.id == updated.id) updated else it }
        _personas.value = list
        writePersonaFileLocked(updated)
        persistIndexLocked(list, _replyOrderIds.value)
    }

    private fun reloadLocked(sp: SharedPreferences, dir: File) {
        val disabledBuiltIns = sp.getStringSet(KEY_DISABLED_BUILTIN_REPLIES, emptySet()).orEmpty()
        _disabledBuiltInReplyIds.value = disabledBuiltIns

        val ids = parseIdList(sp.getString(KEY_PERSONA_IDS_JSON, null))
        val loaded = ArrayList<ReplyPersona>(ids.size)
        ids.forEach { id ->
            val file = File(dir, "$id.json")
            if (file.exists()) {
                parsePersonaJson(file.readText())?.let { loaded.add(it) }
            }
        }
        _personas.value = loaded

        val savedOrder = parseIdList(sp.getString(KEY_REPLY_ORDER_JSON, null))
        _replyOrderIds.value = reconcileOrder(BUILTIN_REPLY_IDS + loaded.map { it.id }, savedOrder)
    }

    private fun persistIndexLocked(personas: List<ReplyPersona>, orderIds: List<String>) {
        val sp = prefs ?: return
        sp.edit()
            .putString(KEY_PERSONA_IDS_JSON, encodeIdList(personas.map { it.id }))
            .putString(KEY_REPLY_ORDER_JSON, encodeIdList(orderIds))
            .apply()
    }

    private fun writePersonaFileLocked(persona: ReplyPersona) {
        val dir = personasDir ?: return
        try {
            if (!dir.exists()) dir.mkdirs()
            val dest = File(dir, "${persona.id}.json")
            val tmp = File(dir, "${persona.id}.json.tmp")
            val serialized = encodePersonaJson(persona)
            tmp.writeText(serialized)
            if (!tmp.renameTo(dest)) {
                dest.writeText(serialized)
                tmp.delete()
            }
        } catch (_: Throwable) {
        }
    }

    private fun deletePersonaFileLocked(personaId: String) {
        val dir = personasDir ?: return
        try {
            File(dir, "$personaId.json").delete()
            File(dir, "$personaId.json.tmp").delete()
        } catch (_: Throwable) {
        }
    }

    internal fun encodePersonaJson(p: ReplyPersona): String {
        val obj = JSONObject().apply {
            put("id", p.id)
            put("name", p.name)
            put("iconEmoji", p.iconEmoji)
            put("iconKey", p.iconKey)
            put("iconColorKey", p.iconColorKey)
            put("enabled", p.enabled)
            put("pinnedToMainBar", p.pinnedToMainBar)
            put("userSpeakerName", p.userSpeakerName)
            put("partnerSpeakerName", p.partnerSpeakerName)
            put("relationshipType", p.relationshipType)
            put("styleProfile", p.styleProfile)
            put(
                "traits",
                JSONArray().apply {
                    p.traits.forEach { t ->
                        put(JSONObject().put("label", t.label).put("iconKey", t.iconKey))
                    }
                }
            )
            put("coachingRules", JSONArray().apply { p.coachingRules.forEach { put(it) } })
            put("importedFileCount", p.importedFileCount)
            put("importedMessageCount", p.importedMessageCount)
            put("createdAtMs", p.createdAtMs)
            put("updatedAtMs", p.updatedAtMs)
            put("lastUpgradedAtMs", p.lastUpgradedAtMs)
            put("activeSessionId", p.activeSessionId)
            put(
                "sessions",
                JSONArray().apply {
                    p.sessions.forEach { s ->
                        put(
                            JSONObject().apply {
                                put("sessionId", s.sessionId)
                                put("sessionNumber", s.sessionNumber)
                                put("isArchived", s.isArchived)
                                put("createdAtMs", s.createdAtMs)
                                put("archivedAtMs", s.archivedAtMs)
                                put("estimatedPromptTokens", s.estimatedPromptTokens)
                                put("maxTokenBudget", s.maxTokenBudget)
                                put("carriedOverTurnCount", s.carriedOverTurnCount)
                                put(
                                    "turns",
                                    JSONArray().apply {
                                        s.turns.forEach { t ->
                                            put(
                                                JSONObject().apply {
                                                    put("turnId", t.turnId)
                                                    put("timestampMs", t.timestampMs)
                                                    put("incomingMessage", t.incomingMessage)
                                                    put("intent", t.intent.name)
                                                    put("generatedReply", t.generatedReply)
                                                    put("rating", t.rating.name)
                                                    if (t.userNote.isNotEmpty()) put("userNote", t.userNote)
                                                    if (t.isCarriedOver) put("isCarriedOver", true)
                                                }
                                            )
                                        }
                                    }
                                )
                            }
                        )
                    }
                }
            )
        }
        return obj.toString()
    }

    internal fun parsePersonaJson(raw: String): ReplyPersona? {
        if (raw.isBlank()) return null
        return try {
            val obj = JSONObject(raw)
            val id = obj.optString("id").trim()
            val name = ToneRepository.sanitizeName(obj.optString("name"))
            if (id.isEmpty() || name.isEmpty()) return null

            val rulesArr = obj.optJSONArray("coachingRules")
            val rules = ArrayList<String>()
            if (rulesArr != null) {
                for (i in 0 until rulesArr.length()) {
                    val r = rulesArr.optString(i).trim()
                    if (r.isNotEmpty()) rules.add(r)
                }
            }

            val sessionsArr = obj.optJSONArray("sessions")
            val sessions = ArrayList<PersonaChatSession>()
            if (sessionsArr != null) {
                for (i in 0 until sessionsArr.length()) {
                    val sObj = sessionsArr.optJSONObject(i) ?: continue
                    val turnsArr = sObj.optJSONArray("turns")
                    val turns = ArrayList<PersonaTurn>()
                    if (turnsArr != null) {
                        for (j in 0 until turnsArr.length()) {
                            val tObj = turnsArr.optJSONObject(j) ?: continue
                            val turnId = tObj.optString("turnId").trim().ifEmpty { "turn_$j" }
                            val incoming = tObj.optString("incomingMessage").trim()
                            val reply = tObj.optString("generatedReply").trim()
                            if (incoming.isNotEmpty() && reply.isNotEmpty()) {
                                turns.add(
                                    PersonaTurn(
                                        turnId = turnId,
                                        timestampMs = tObj.optLong("timestampMs", 0L),
                                        incomingMessage = incoming,
                                        intent = ReplyIntent.fromString(tObj.optString("intent")),
                                        generatedReply = reply,
                                        rating = TurnRating.fromString(tObj.optString("rating")),
                                        userNote = tObj.optString("userNote").trim(),
                                        isCarriedOver = tObj.optBoolean("isCarriedOver", false)
                                    )
                                )
                            }
                        }
                    }
                    sessions.add(
                        PersonaChatSession(
                            sessionId = sObj.optString("sessionId").trim().ifEmpty { "chat_${i + 1}" },
                            sessionNumber = sObj.optInt("sessionNumber", i + 1),
                            isArchived = sObj.optBoolean("isArchived", false),
                            createdAtMs = sObj.optLong("createdAtMs", 0L),
                            archivedAtMs = sObj.optLong("archivedAtMs", 0L),
                            estimatedPromptTokens = sObj.optInt("estimatedPromptTokens", 0),
                            maxTokenBudget = sObj.optInt("maxTokenBudget", DEFAULT_SESSION_TOKEN_BUDGET)
                                .coerceAtLeast(2_000),
                            carriedOverTurnCount = sObj.optInt("carriedOverTurnCount", 0),
                            turns = turns
                        )
                    )
                }
            }

            val ensuredSessions = if (sessions.isEmpty()) {
                listOf(
                    PersonaChatSession(
                        sessionId = "chat_1",
                        sessionNumber = 1,
                        isArchived = false,
                        createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis())
                    )
                )
            } else sessions

            val activeId = obj.optString("activeSessionId").trim()
                .takeIf { candidate -> ensuredSessions.any { it.sessionId == candidate } }
                ?: ensuredSessions.last().sessionId

            val traitsArr = obj.optJSONArray("traits")
            val traits = ArrayList<PersonaTrait>()
            if (traitsArr != null) {
                for (i in 0 until traitsArr.length()) {
                    val tObj = traitsArr.optJSONObject(i) ?: continue
                    val lbl = tObj.optString("label").trim().take(24)
                    val ik = tObj.optString("iconKey").trim().take(32).ifEmpty { "auto_awesome" }
                    if (lbl.isNotEmpty()) traits.add(PersonaTrait(lbl, ik))
                }
            }

            ReplyPersona(
                id = id,
                name = name,
                iconEmoji = obj.optString("iconEmoji").trim().take(12),
                iconKey = obj.optString("iconKey").trim().take(32),
                iconColorKey = obj.optString("iconColorKey").trim().take(24),
                enabled = obj.optBoolean("enabled", true),
                pinnedToMainBar = obj.optBoolean("pinnedToMainBar", false),
                userSpeakerName = obj.optString("userSpeakerName").trim(),
                partnerSpeakerName = obj.optString("partnerSpeakerName").trim(),
                relationshipType = obj.optString("relationshipType").trim(),
                styleProfile = obj.optString("styleProfile").trim(),
                traits = traits,
                coachingRules = rules,
                importedFileCount = obj.optInt("importedFileCount", 1),
                importedMessageCount = obj.optInt("importedMessageCount", 0),
                createdAtMs = obj.optLong("createdAtMs", 0L),
                updatedAtMs = obj.optLong("updatedAtMs", 0L),
                lastUpgradedAtMs = obj.optLong("lastUpgradedAtMs", 0L),
                activeSessionId = activeId,
                sessions = ensuredSessions
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun encodeIdList(ids: List<String>): String {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        return arr.toString()
    }

    private fun parseIdList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val result = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val id = arr.optString(i).trim()
                if (id.isNotEmpty()) result.add(id)
            }
            result
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun reconcileOrder(allIds: List<String>, savedOrder: List<String>): List<String> {
        val validSet = allIds.toSet()
        val ordered = ArrayList<String>(allIds.size)
        val seen = HashSet<String>(allIds.size)
        savedOrder.forEach { id ->
            if (id in validSet && seen.add(id)) ordered.add(id)
        }
        allIds.forEach { id ->
            if (seen.add(id)) ordered.add(id)
        }
        return ordered
    }
}
