package com.princeniithompson.rapcha.data

import android.content.Context
import android.util.Log
import com.princeniithompson.rapcha.core.ApiConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

import java.util.Locale

data class PersonaAnalysisDraft(
    val suggestedName: String,
    val badgeType: String = ReplyPersonaGeminiClient.BADGE_TYPE_ICON,
    val suggestedEmoji: String = "",
    val suggestedIconKey: String = ReplyPersonaGeminiClient.DEFAULT_BADGE_ICON_KEY,
    val suggestedIconColorKey: String = ReplyPersonaGeminiClient.DEFAULT_BADGE_COLOR_KEY,
    val relationshipType: String,
    val traits: List<PersonaTrait> = emptyList(),
    val styleProfile: String
)

data class CoachingUpgradeDraft(
    val newDirective: String,
    val updatedStyleProfile: String,
    val confirmationSummary: String
)

sealed class PersonaStreamResult {
    data class Success(
        val text: String,
        val promptTokenCount: Int? = null
    ) : PersonaStreamResult()

    data class Error(val message: String) : PersonaStreamResult()
}

/**
 * Gemini `gemini-3.5-flash-lite` client for WhatsApp-trained Custom Reply Personas:
 * 1. Automatic WhatsApp chat analysis & later style upgrades (structured JSON).
 * 2. Direct natural-language coaching feedback upgrades.
 * 3. Streaming multi-turn continuation replies with adaptive Yes / No intelligence
 *    and real prompt-token accounting from `usageMetadata`.
 */
object ReplyPersonaGeminiClient {
    private const val TAG = "ReplyPersonaGemini"
    const val MODEL = FloatingTextActionsClient.MODEL
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private const val ANALYSIS_TIMEOUT_SECONDS = 45L
    private const val STREAM_TIMEOUT_SECONDS = 30L

    const val BADGE_TYPE_EMOJI = "EMOJI"
    const val BADGE_TYPE_ICON = "ICON"
    const val DEFAULT_BADGE_ICON_KEY = "chat"
    const val DEFAULT_BADGE_COLOR_KEY = "sky"

    internal val VALID_ICON_KEYS: Set<String> = setOf(
        "record_voice_over", "auto_fix", "auto_awesome", "edit", "translate",
        "chat", "work", "favorite", "star", "bolt", "lightbulb", "book",
        "check", "sentiment", "rocket", "code", "summarize", "campaign",
        "home", "group", "coffee", "shield"
    )

    internal val VALID_NATURAL_COLOR_KEYS: Set<String> = setOf(
        "coral", "amber", "emerald", "sky"
    )

    internal var httpExecutor: ((url: String, apiKey: String, bodyJson: String) -> Pair<Int, String>)? = null

    /**
     * Analyzes a sampled WhatsApp export (1–2 chats) and builds a container-friendly short name,
     * smart badge (Unicode emoji OR colored vector icon), relationship dynamic, 3–4 trait chips,
     * and rich behavioral Style Profile with short chat examples.
     * When [existingPersona] is provided, merges new chat learnings into the existing profile.
     */
    suspend fun analyzeWhatsAppChat(
        context: Context,
        transcriptSample: String,
        userSpeaker: String,
        partnerSpeaker: String,
        existingPersona: ReplyPersona? = null,
        mediaStyleSignal: String = "",
        emojiUsageSummary: String = ""
    ): Result<PersonaAnalysisDraft> {
        val apiKey = ApiConfig.resolveApiKey(context)
        if (ApiConfig.isPlaceholder(apiKey)) {
            return Result.failure(IllegalStateException("Gemini API key is required. Set it in Rapcha Settings."))
        }

        val prompt = buildAnalysisPrompt(
            transcriptSample = transcriptSample,
            userSpeaker = userSpeaker,
            partnerSpeaker = partnerSpeaker,
            existingPersona = existingPersona,
            mediaStyleSignal = mediaStyleSignal,
            emojiUsageSummary = emojiUsageSummary
        )
        val bodyJson = buildStructuredJsonRequest(prompt = prompt, temperature = 0.35)
        val url = ApiConfig.geminiGenerateContentUrl(MODEL)

        return withContext(Dispatchers.IO) {
            try {
                val (code, responseBody) = executeHttp(url, apiKey, bodyJson, ANALYSIS_TIMEOUT_SECONDS)
                ApiUsageRepository.recordModulesCall(code)
                if (code !in 200..299) {
                    return@withContext Result.failure(IllegalStateException(httpErrorMessage(code)))
                }
                val parsedText = FloatingTextActionsClient.parseResponseText(responseBody)
                    ?: return@withContext Result.failure(IllegalStateException("Gemini returned an empty profile. Please try again."))
                val draft = parseAnalysisDraftJson(parsedText, partnerSpeaker)
                    ?: return@withContext Result.failure(IllegalStateException("Could not read persona summary. Please try again."))
                Result.success(draft)
            } catch (t: Throwable) {
                Log.w(TAG, "WhatsApp analysis failed: ${t.javaClass.simpleName}")
                Result.failure(IllegalStateException("Connection error while analyzing chats. Check internet and try again."))
            }
        }
    }

    /**
     * Incorporates natural user coaching feedback (optionally referencing a specific incoming message
     * and reply the user rated down) directly into the persona's active directives and Style Profile.
     */
    suspend fun applyCoachingFeedback(
        context: Context,
        persona: ReplyPersona,
        feedbackText: String,
        referencedTurn: PersonaTurn? = null
    ): Result<CoachingUpgradeDraft> {
        val apiKey = ApiConfig.resolveApiKey(context)
        if (ApiConfig.isPlaceholder(apiKey)) {
            return Result.failure(IllegalStateException("Gemini API key is required. Set it in Rapcha Settings."))
        }

        val prompt = buildCoachingPrompt(persona, feedbackText, referencedTurn)
        val bodyJson = buildStructuredJsonRequest(prompt = prompt, temperature = 0.25)
        val url = ApiConfig.geminiGenerateContentUrl(MODEL)

        return withContext(Dispatchers.IO) {
            try {
                val (code, responseBody) = executeHttp(url, apiKey, bodyJson, 30L)
                ApiUsageRepository.recordModulesCall(code)
                if (code !in 200..299) {
                    return@withContext Result.failure(IllegalStateException(httpErrorMessage(code)))
                }
                val parsedText = FloatingTextActionsClient.parseResponseText(responseBody)
                    ?: return@withContext Result.failure(IllegalStateException("Gemini returned an empty coaching update."))
                val draft = parseCoachingDraftJson(parsedText, persona.styleProfile, feedbackText)
                Result.success(draft)
            } catch (t: Throwable) {
                Log.w(TAG, "Coaching upgrade failed: ${t.javaClass.simpleName}")
                Result.failure(IllegalStateException("Connection error while saving coaching feedback. Please retry."))
            }
        }
    }

    /**
     * Streams a real-time adaptive `Yes` or `No` reply using the persona's Style Profile,
     * Coaching Rules, and full active Continuation Session history.
     */
    suspend fun streamPersonaReply(
        context: Context,
        persona: ReplyPersona,
        incomingMessage: String,
        intent: ReplyIntent,
        onPartialText: (String) -> Unit
    ): PersonaStreamResult {
        val startedMs = System.currentTimeMillis()
        val actionLabel = "PERSONA_${intent.name}"
        val srcLen = incomingMessage.length
        val apiKey = ApiConfig.resolveApiKey(context)
        if (ApiConfig.isPlaceholder(apiKey)) {
            recordPersonaTelemetry(context, actionLabel, "NO_KEY", srcLen, 0, -1L, 0L, 0, 0, "NONE", "missing_key")
            return PersonaStreamResult.Error("Gemini API key is required. Set it in Rapcha Settings.")
        }

        val bodyJson = buildContinuationReplyBodyJson(persona, incomingMessage, intent)

        // Test seam path
        if (httpExecutor != null) {
            val url = ApiConfig.geminiGenerateContentUrl(MODEL)
            return withContext(Dispatchers.IO) {
                try {
                    val (code, resp) = executeHttp(url, apiKey, bodyJson, STREAM_TIMEOUT_SECONDS)
                    val totalMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
                    ApiUsageRepository.recordModulesCall(code)
                    if (code !in 200..299) {
                        recordPersonaTelemetry(context, actionLabel, "HTTP_ERROR", srcLen, 0, -1L, totalMs, code, 0, "NONE", "http_$code")
                        return@withContext PersonaStreamResult.Error(httpErrorMessage(code))
                    }
                    val finish = FloatingTextActionsClient.parseStreamFinishReason(resp) ?: "NONE"
                    val text = FloatingTextActionsClient.parseResponseText(resp)
                        ?: run {
                            recordPersonaTelemetry(context, actionLabel, "EMPTY", srcLen, 0, -1L, totalMs, code, 1, finish, "empty_body")
                            return@withContext PersonaStreamResult.Error("No reply returned. Tap Retry.")
                        }
                    val tokens = parsePromptTokenCount(resp)
                    onPartialText(text)
                    recordPersonaTelemetry(context, actionLabel, "OK", srcLen, text.length, totalMs, totalMs, code, 1, finish, "sync")
                    PersonaStreamResult.Success(text = text, promptTokenCount = tokens)
                } catch (t: Throwable) {
                    val totalMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
                    recordPersonaTelemetry(context, actionLabel, "NET_ERROR", srcLen, 0, -1L, totalMs, 0, 0, "NONE", t.javaClass.simpleName)
                    PersonaStreamResult.Error("Connection error. Check internet and tap Retry.")
                }
            }
        }

        val url = ApiConfig.geminiStreamGenerateContentUrl(MODEL)
        return withContext(Dispatchers.IO) {
            val accumulated = StringBuilder()
            var latestPromptTokens: Int? = null
            var firstTokenMs = -1L
            var chunkCount = 0
            var latestFinishReason = "NONE"
            var lastHttpCode = 0
            try {
                val client = ApiConfig.createOkHttpClient()
                    .newBuilder()
                    .callTimeout(STREAM_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .readTimeout(25L, TimeUnit.SECONDS)
                    .build()
                val req = Request.Builder()
                    .url(url)
                    .header("x-goog-api-key", apiKey)
                    .header("Content-Type", "application/json")
                    .header("Accept", "text/event-stream")
                    .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                    .build()

                client.newCall(req).execute().use { resp ->
                    val code = resp.code
                    lastHttpCode = code
                    ApiUsageRepository.recordModulesCall(code)
                    if (code !in 200..299) {
                        val totalMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
                        recordPersonaTelemetry(context, actionLabel, "HTTP_ERROR", srcLen, 0, firstTokenMs, totalMs, code, chunkCount, latestFinishReason, "http_$code")
                        return@withContext PersonaStreamResult.Error(httpErrorMessage(code))
                    }
                    val source = resp.body?.source()
                        ?: run {
                            val totalMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
                            recordPersonaTelemetry(context, actionLabel, "EMPTY", srcLen, 0, firstTokenMs, totalMs, code, 0, "NONE", "null_body")
                            return@withContext PersonaStreamResult.Error("No reply returned. Tap Retry.")
                        }

                    source.use { okioSource ->
                        val eventData = StringBuilder()
                        while (true) {
                            val line = okioSource.readUtf8Line() ?: break
                            when {
                                line.startsWith("data:") -> {
                                    val payload = line.removePrefix("data:").trim()
                                    if (payload.isNotEmpty() && payload != "[DONE]") {
                                        if (eventData.isNotEmpty()) eventData.append('\n')
                                        eventData.append(payload)
                                    }
                                }
                                line.isEmpty() -> {
                                    if (eventData.isNotEmpty()) {
                                        val chunkStr = eventData.toString()
                                        eventData.setLength(0)
                                        parsePromptTokenCount(chunkStr)?.let { latestPromptTokens = it }
                                        FloatingTextActionsClient.parseStreamFinishReason(chunkStr)?.let { latestFinishReason = it }
                                        val delta = FloatingTextActionsClient.parseStreamChunkText(chunkStr)
                                        if (delta.isNotEmpty()) {
                                            chunkCount++
                                            if (firstTokenMs < 0L) {
                                                firstTokenMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
                                            }
                                            accumulated.append(delta)
                                            val preview = cleanPersonaReplyOutput(accumulated.toString(), persona.userSpeakerName)
                                            if (preview.isNotEmpty()) {
                                                onPartialText(preview)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (eventData.isNotEmpty()) {
                            val chunkStr = eventData.toString()
                            parsePromptTokenCount(chunkStr)?.let { latestPromptTokens = it }
                            FloatingTextActionsClient.parseStreamFinishReason(chunkStr)?.let { latestFinishReason = it }
                            val delta = FloatingTextActionsClient.parseStreamChunkText(chunkStr)
                            if (delta.isNotEmpty()) {
                                chunkCount++
                                accumulated.append(delta)
                            }
                        }
                    }
                }

                val totalMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
                val finalClean = cleanPersonaReplyOutput(accumulated.toString(), persona.userSpeakerName)
                if (finalClean.isBlank()) {
                    recordPersonaTelemetry(context, actionLabel, "EMPTY", srcLen, 0, firstTokenMs, totalMs, lastHttpCode, chunkCount, latestFinishReason, "empty_stream")
                    PersonaStreamResult.Error("No reply returned. Tap Retry.")
                } else {
                    recordPersonaTelemetry(context, actionLabel, "OK", srcLen, finalClean.length, firstTokenMs, totalMs, lastHttpCode, chunkCount, latestFinishReason)
                    PersonaStreamResult.Success(text = finalClean, promptTokenCount = latestPromptTokens)
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val errName = t.javaClass.simpleName
                val hadPartial = accumulated.isNotEmpty()
                Log.w(TAG, "Persona streaming interrupted ($errName, partialLen=${accumulated.length}); trying clean fallback")

                // Retry once via non-streaming generateContent so a brief drop never displays a cut-off reply.
                val fallback = runCatching {
                    val syncUrl = ApiConfig.geminiGenerateContentUrl(MODEL)
                    val (fbCode, fbBody) = executeHttp(syncUrl, apiKey, bodyJson, STREAM_TIMEOUT_SECONDS)
                    ApiUsageRepository.recordModulesCall(fbCode)
                    if (fbCode in 200..299) {
                        val fbFinish = FloatingTextActionsClient.parseStreamFinishReason(fbBody) ?: "STOP"
                        val rawText = FloatingTextActionsClient.parseResponseText(fbBody)
                        val cleaned = rawText?.let { cleanPersonaReplyOutput(it, persona.userSpeakerName) }
                        val tokens = parsePromptTokenCount(fbBody) ?: latestPromptTokens
                        if (!cleaned.isNullOrBlank()) Pair(Triple(fbCode, fbFinish, cleaned), tokens) else null
                    } else {
                        null
                    }
                }.getOrNull()

                val totalMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
                if (fallback != null) {
                    val (meta, tokens) = fallback
                    val (fbCode, fbFinish, fbText) = meta
                    onPartialText(fbText)
                    recordPersonaTelemetry(
                        context,
                        actionLabel,
                        "FALLBACK_OK",
                        srcLen,
                        fbText.length,
                        firstTokenMs,
                        totalMs,
                        fbCode,
                        chunkCount,
                        fbFinish,
                        "interrupted_${errName}_recovered"
                    )
                    PersonaStreamResult.Success(text = fbText, promptTokenCount = tokens)
                } else {
                    recordPersonaTelemetry(
                        context,
                        actionLabel,
                        if (hadPartial) "STREAM_INTERRUPTED" else "NET_ERROR",
                        srcLen,
                        accumulated.length,
                        firstTokenMs,
                        totalMs,
                        lastHttpCode,
                        chunkCount,
                        if (latestFinishReason == "NONE") "INTERRUPTED" else latestFinishReason,
                        errName
                    )
                    val msg = if (hadPartial) {
                        "Reply was interrupted mid-stream. Tap Retry."
                    } else {
                        "Connection error. Check internet and tap Retry."
                    }
                    PersonaStreamResult.Error(msg)
                }
            }
        }
    }

    private fun recordPersonaTelemetry(
        context: Context,
        actionType: String,
        outcome: String,
        sourceLen: Int,
        resultLen: Int,
        ttftMs: Long,
        totalMs: Long,
        httpCode: Int,
        chunkCount: Int,
        finishReason: String,
        detail: String = ""
    ) {
        runCatching {
            com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository.recordTelescopeEvent(
                context = context,
                event = com.princeniithompson.rapcha.diagnostics.TelescopeTelemetryEvent(
                    timestampMs = System.currentTimeMillis(),
                    actionType = actionType,
                    outcome = outcome,
                    sourceLen = sourceLen,
                    resultLen = resultLen,
                    ttftMs = ttftMs,
                    totalMs = totalMs,
                    httpCode = httpCode,
                    chunkCount = chunkCount,
                    finishReason = finishReason,
                    detail = detail
                )
            )
        }
    }

    internal fun buildSystemInstruction(persona: ReplyPersona): String {
        val partner = persona.partnerSpeakerName.ifBlank { persona.name }
        val me = persona.userSpeakerName.ifBlank { "Me" }
        val rulesBlock = if (persona.coachingRules.isNotEmpty()) {
            buildString {
                append("\n\nUSER COACHING DIRECTIVES (HIGHEST PRIORITY — ALWAYS OBEY):\n")
                persona.coachingRules.forEachIndexed { idx, rule ->
                    append("${idx + 1}. $rule\n")
                }
            }
        } else ""

        return """
            You are ghostwriting a real WhatsApp reply AS "$me" messaging "$partner".
            Relationship dynamic: ${persona.relationshipType.ifBlank { "Close personal chat" }}

            LEARNED VOICE & STYLE PROFILE FOR $me TALKING TO $partner:
            ${persona.styleProfile}
            $rulesBlock
            HOW ADAPTIVE YES / NO DIRECTIONS WORK (CRITICAL):
            Each turn includes the latest incoming message from $partner plus a direction chosen by $me: [YES] or [NO].
            Do NOT write robotic, stiff, literal "Yes, I will..." or "Sorry, I am busy..." replies unless this relationship is strictly formal.
            Instead, read the ongoing conversation memory, emotional subtext, humor, teasing, affection, comfort, or boundaries:
            - [YES] means LEAN IN / AGREE / RECIPROCATE / FLOW FORWARD / PLAY ALONG in $me's authentic voice. Reference shared memory, people, or playful callbacks from earlier turns when natural!
            - [NO] means PUSH BACK / DECLINE / TEASE / NEGOTIATE / SET A BOUNDARY in $me's authentic voice. For example, if a romantic partner asks playfully "Come to the mall with me, don't say no", a smart [NO] can tease playfully ("What if I say no? What am I getting when we get back?") rather than giving a dull excuse—while for a serious boundary or business partner, [NO] is appropriately firm or respectful.
            - Always match $me's real length, slang, dialect, capitalization, punctuation, nicknames, and emoji habits.
            - Keep continuity across turns: remember what was just discussed earlier in this chat session!
            - Return ONLY the exact message text $me would send. No quotes, no explanations, no speaker name prefix.
        """.trimIndent()
    }

    internal fun buildContinuationReplyBodyJson(
        persona: ReplyPersona,
        incomingMessage: String,
        intent: ReplyIntent
    ): String {
        val partner = persona.partnerSpeakerName.ifBlank { persona.name }
        val contents = JSONArray()

        // Replay active session continuation history cleanly
        persona.activeSession.turns.forEach { turn ->
            contents.put(
                JSONObject().apply {
                    put("role", "user")
                    put(
                        "parts",
                        JSONArray().put(
                            JSONObject().put(
                                "text",
                                formatTurnUserPrompt(partner, turn.incomingMessage, turn.intent)
                            )
                        )
                    )
                }
            )
            contents.put(
                JSONObject().apply {
                    put("role", "model")
                    put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", turn.generatedReply))
                    )
                }
            )
        }

        // Append the current live incoming message + chosen adaptive Yes/No direction
        contents.put(
            JSONObject().apply {
                put("role", "user")
                put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put(
                            "text",
                            formatTurnUserPrompt(partner, incomingMessage.trim(), intent)
                        )
                    )
                )
            }
        )

        return JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", buildSystemInstruction(persona))))
                }
            )
            put("contents", contents)
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", 0.72)
                }
            )
        }.toString()
    }

    internal fun formatTurnUserPrompt(partnerName: String, incomingMessage: String, intent: ReplyIntent): String {
        val directionHint = when (intent) {
            ReplyIntent.YES -> "YES (lean in / agree / go along / reciprocate / flow positively in my real voice)"
            ReplyIntent.NO -> "NO (decline / playfully resist / tease / negotiate / push back or set boundary in my real voice)"
        }
        return "$partnerName said:\n\"$incomingMessage\"\n\nDirection: $directionHint"
    }

    internal fun buildAnalysisPrompt(
        transcriptSample: String,
        userSpeaker: String,
        partnerSpeaker: String,
        existingPersona: ReplyPersona?,
        mediaStyleSignal: String = "",
        emojiUsageSummary: String = ""
    ): String {
        val upgradeSection = if (existingPersona != null) {
            """
            EXISTING PROFILE TO UPGRADE (merge & refine with the newer chat logs below, keeping what still fits and updating what evolved):
            - Current Name: ${existingPersona.name}
            - Current Relationship: ${existingPersona.relationshipType}
            - Current Style Profile: ${existingPersona.styleProfile}
            """.trimIndent()
        } else ""

        val signalsBlock = buildString {
            if (emojiUsageSummary.isNotBlank()) {
                append("EMOJI SIGNAL: ").append(emojiUsageSummary.trim()).append('\n')
            }
            if (mediaStyleSignal.isNotBlank()) {
                append("MEDIA HABIT SIGNAL (context only): ").append(mediaStyleSignal.trim()).append('\n')
            }
        }.trim()

        return """
            You are analyzing an exported WhatsApp conversation between "$userSpeaker" (ME — the user whose voice you must learn) and "$partnerSpeaker" (THEM).
            $upgradeSection
            $signalsBlock

            Study ONLY how "$userSpeaker" naturally talks to "$partnerSpeaker":
            1. What kind of relationship is this? (e.g., romantic couple, flirty/playful partner, close best friend, family, classmate, business partner).
            2. How does "$userSpeaker" text? Capture exact slang, local expressions/languages, pet names/nicknames, capitalization/punctuation habits, typical message length, emoji habits, humor/teasing/flirting level, and emotional comfort vs strict boundaries.
            3. Specifically capture how "$userSpeaker" says YES / leans in / agrees / flirts back, AND how "$userSpeaker" says NO / declines / teases playfully / pushes back / sets boundaries with "$partnerSpeaker".
            4. Note recurring people, places, or inside jokes if noticeable.
            5. Suggest a compact, container-friendly short name (MAXIMUM 14 characters — e.g. "$partnerSpeaker" shortened or a clean pair/nickname like "Charity" or "P & Charity").
            6. Choose the persona badge freely based on this chat:
               - If the people in the chat use emojis a lot, set "badgeType" to "EMOJI" and "badgeValue" to any single Unicode emoji that fits this relationship.
               - If the chat is formal or has few emojis, set "badgeType" to "ICON" and "badgeValue" to "<iconKey>:<colorKey>", choosing iconKey ONLY from [favorite, sentiment, home, group, coffee, chat, work, bolt, star, shield, book, lightbulb, rocket, code, auto_awesome] and colorKey ONLY from [coral, amber, emerald, sky].
            7. Summarize 3 to 4 standout traits of how "$userSpeaker" texts in this relationship. Each trait has a 1-2 word plain-English label (no emojis) and an iconKey from [favorite, sentiment, home, group, coffee, chat, work, bolt, star, shield, book, lightbulb, rocket, code, auto_awesome].
            8. In "styleProfile", write a clear, readable trait-by-trait summary (180-320 words) covering voice, YES replies, and NO replies, and include a few short real example lines from "$userSpeaker" in the chat for each trait.

            Return strict JSON with EXACTLY these fields:
            {
              "shortName": "max 14 chars short pill label",
              "badgeType": "EMOJI or ICON",
              "badgeValue": "single emoji if EMOJI, or iconKey:colorKey if ICON",
              "relationshipType": "concise 4-10 word relationship & vibe label",
              "traits": [
                {"label": "Tender", "iconKey": "favorite"},
                {"label": "Playful", "iconKey": "sentiment"},
                {"label": "Home life", "iconKey": "home"}
              ],
              "styleProfile": "clear trait-by-trait summary with a few short real example lines from the chat for each trait, plus how $userSpeaker says YES and NO"
            }

            WHATSAPP CHAT TRANSCRIPT SAMPLE:
            $transcriptSample
        """.trimIndent()
    }

    internal fun buildCoachingPrompt(
        persona: ReplyPersona,
        feedbackText: String,
        referencedTurn: PersonaTurn?
    ): String {
        val refBlock = if (referencedTurn != null) {
            """
            SPECIFIC EXCHANGE THE USER IS CRITIQUING:
            - Incoming message: "${referencedTurn.incomingMessage}"
            - User tapped: ${referencedTurn.intent.label}
            - Gemini replied: "${referencedTurn.generatedReply}"
            """.trimIndent()
        } else ""

        return """
            The user is coaching their custom Rapcha Reply Persona ("${persona.name}", relationship: "${persona.relationshipType}").

            CURRENT STYLE PROFILE:
            ${persona.styleProfile}

            EXISTING COACHING RULES:
            ${persona.coachingRules.joinToString("\n") { "- $it" }.ifBlank { "(none yet)" }}

            $refBlock

            USER'S NEW COACHING FEEDBACK:
            "${feedbackText.trim()}"

            Turn this feedback into:
            1. "newDirective": One crisp, actionable rule (under 180 characters) that Gemini must follow on every future reply.
            2. "updatedStyleProfile": An upgraded version of the Style Profile (180-320 words) that weaves this correction in seamlessly without losing the rest of the user's voice.
            3. "confirmationSummary": A short plain-English 1-sentence confirmation (under 90 chars) of what changed.

            Return strict JSON with keys: "newDirective", "updatedStyleProfile", "confirmationSummary".
        """.trimIndent()
    }

    internal fun parseAnalysisDraftJson(raw: String, fallbackPartnerName: String): PersonaAnalysisDraft? {
        return try {
            val jsonText = extractJsonObject(raw) ?: return null
            val obj = JSONObject(jsonText)
            val rawName = obj.optString("shortName").trim()
                .ifBlank { fallbackPartnerName.ifBlank { "Custom Reply" } }
            val cleanName = ToneRepository.sanitizeName(rawName)
            val rel = obj.optString("relationshipType").trim().take(180).ifBlank { "Personal chat" }
            val profile = obj.optString("styleProfile").trim()
            if (profile.isBlank()) return null

            val resolvedBadge = resolveSmartBadge(obj)
            val resolvedTraits = parseTraitsWithFallback(obj, rel, profile)

            PersonaAnalysisDraft(
                suggestedName = cleanName,
                badgeType = resolvedBadge.badgeType,
                suggestedEmoji = resolvedBadge.iconEmoji,
                suggestedIconKey = resolvedBadge.iconKey,
                suggestedIconColorKey = resolvedBadge.iconColorKey,
                relationshipType = rel,
                traits = resolvedTraits,
                styleProfile = profile
            )
        } catch (_: Throwable) {
            null
        }
    }

    private data class ResolvedBadge(
        val badgeType: String,
        val iconEmoji: String,
        val iconKey: String,
        val iconColorKey: String
    )

    private fun defaultFallbackBadge(): ResolvedBadge = ResolvedBadge(
        badgeType = BADGE_TYPE_ICON,
        iconEmoji = "",
        iconKey = DEFAULT_BADGE_ICON_KEY,
        iconColorKey = DEFAULT_BADGE_COLOR_KEY
    )

    private fun resolveSmartBadge(obj: JSONObject): ResolvedBadge {
        return try {
            val rawType = obj.optString("badgeType").trim().uppercase(Locale.US)
            val rawValue = obj.optString("badgeValue").trim()
            val legacyEmoji = obj.optString("emoji").trim()

            when {
                rawType == BADGE_TYPE_EMOJI -> {
                    val candidate = rawValue.ifBlank { legacyEmoji }.take(12)
                    if (isValidEmojiBadge(candidate)) {
                        ResolvedBadge(BADGE_TYPE_EMOJI, candidate, "", "")
                    } else {
                        defaultFallbackBadge()
                    }
                }
                rawType == BADGE_TYPE_ICON -> {
                    parseIconBadgeValue(rawValue) ?: defaultFallbackBadge()
                }
                rawType.isEmpty() && rawValue.isNotEmpty() -> {
                    if (isValidEmojiBadge(rawValue.take(12))) {
                        ResolvedBadge(BADGE_TYPE_EMOJI, rawValue.take(12), "", "")
                    } else {
                        parseIconBadgeValue(rawValue) ?: defaultFallbackBadge()
                    }
                }
                rawType.isEmpty() && legacyEmoji.isNotEmpty() && isValidEmojiBadge(legacyEmoji.take(12)) -> {
                    ResolvedBadge(BADGE_TYPE_EMOJI, legacyEmoji.take(12), "", "")
                }
                else -> defaultFallbackBadge()
            }
        } catch (_: Throwable) {
            defaultFallbackBadge()
        }
    }

    private fun parseIconBadgeValue(rawValue: String): ResolvedBadge? {
        if (rawValue.isBlank()) return null
        val tokens = rawValue
            .lowercase(Locale.US)
            .split(':', ',', '/', '|', ' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val iconKey = tokens[0]
        if (iconKey !in VALID_ICON_KEYS) return null
        val rawColor = tokens.getOrNull(1).orEmpty()
        val colorKey = if (rawColor in VALID_NATURAL_COLOR_KEYS) rawColor else DEFAULT_BADGE_COLOR_KEY
        return ResolvedBadge(
            badgeType = BADGE_TYPE_ICON,
            iconEmoji = "",
            iconKey = iconKey,
            iconColorKey = colorKey
        )
    }

    private fun isValidEmojiBadge(candidate: String): Boolean {
        if (candidate.isBlank() || candidate.length > 12) return false
        var hasEmojiCodepoint = false
        var hasAsciiWord = false
        var i = 0
        while (i < candidate.length) {
            val cp = candidate.codePointAt(i)
            if (cp in 'a'.code..'z'.code || cp in 'A'.code..'Z'.code || cp in '0'.code..'9'.code) {
                hasAsciiWord = true
            }
            if ((cp in 0x1F300..0x1FAFF) || (cp in 0x2600..0x27BF) || (cp in 0x1F1E6..0x1F1FF) || cp == 0x2764 || cp == 0x2B50) {
                hasEmojiCodepoint = true
            }
            i += Character.charCount(cp)
        }
        return hasEmojiCodepoint && !hasAsciiWord
    }

    private fun parseTraitsWithFallback(
        obj: JSONObject,
        relationshipType: String,
        styleProfile: String
    ): List<PersonaTrait> {
        val parsed = ArrayList<PersonaTrait>(4)
        try {
            val arr = obj.optJSONArray("traits")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    if (parsed.size >= 4) break
                    val rawItem = arr.opt(i)
                    val (rawLabel, rawIcon) = when (rawItem) {
                        is JSONObject -> rawItem.optString("label") to rawItem.optString("iconKey")
                        is String -> rawItem to ""
                        else -> "" to ""
                    }
                    val cleanLabel = stripEmojiChars(rawLabel).trim().take(22)
                    if (cleanLabel.isBlank()) continue
                    val normalizedIcon = rawIcon.trim().lowercase(Locale.US)
                    val safeIcon = if (normalizedIcon in VALID_ICON_KEYS) {
                        normalizedIcon
                    } else {
                        inferTraitIconKey(cleanLabel)
                    }
                    if (parsed.none { it.label.equals(cleanLabel, ignoreCase = true) }) {
                        parsed.add(PersonaTrait(label = cleanLabel, iconKey = safeIcon))
                    }
                }
            }
        } catch (_: Throwable) {
            // Never block persona creation on trait parsing
        }

        if (parsed.size >= 3) return parsed.take(4)

        val combined = "$relationshipType $styleProfile".lowercase(Locale.US)
        val candidates = listOf(
            Triple(listOf("tender", "affection", "romantic", "love", "warm", "sweet"), "Tender", "favorite"),
            Triple(listOf("playful", "teas", "flirt", "banter", "humor", "joke", "funny"), "Playful", "sentiment"),
            Triple(listOf("home", "domestic", "household", "family", "living together"), "Home life", "home"),
            Triple(listOf("work", "business", "office", "client", "professional", "formal"), "Work tone", "work"),
            Triple(listOf("direct", "short", "brief", "concise", "blunt", "fast"), "Direct", "bolt"),
            Triple(listOf("boundar", "firm", "respect", "polite", "careful"), "Respectful", "shield"),
            Triple(listOf("friend", "chill", "casual", "relaxed", "buddy"), "Casual", "coffee"),
            Triple(listOf("close", "bond", "support", "comfort", "check-in"), "Close bond", "group")
        )
        for ((keywords, label, icon) in candidates) {
            if (parsed.size >= 3) break
            if (keywords.any { combined.contains(it) } && parsed.none { it.label.equals(label, ignoreCase = true) }) {
                parsed.add(PersonaTrait(label = label, iconKey = icon))
            }
        }
        val defaults = listOf(
            PersonaTrait("Natural tone", "chat"),
            PersonaTrait("Adaptive", "auto_awesome"),
            PersonaTrait("Personal", "group")
        )
        for (fallback in defaults) {
            if (parsed.size >= 3) break
            if (parsed.none { it.label.equals(fallback.label, ignoreCase = true) }) {
                parsed.add(fallback)
            }
        }
        return parsed.take(4)
    }

    private fun inferTraitIconKey(label: String): String {
        val lower = label.lowercase(Locale.US)
        return when {
            lower.contains("tender") || lower.contains("love") || lower.contains("roman") || lower.contains("warm") || lower.contains("affection") -> "favorite"
            lower.contains("play") || lower.contains("flirt") || lower.contains("fun") || lower.contains("teas") || lower.contains("humor") -> "sentiment"
            lower.contains("home") || lower.contains("domestic") || lower.contains("family") -> "home"
            lower.contains("work") || lower.contains("formal") || lower.contains("business") || lower.contains("pro") -> "work"
            lower.contains("direct") || lower.contains("quick") || lower.contains("short") || lower.contains("bold") || lower.contains("lively") -> "bolt"
            lower.contains("respect") || lower.contains("firm") || lower.contains("boundar") || lower.contains("safe") -> "shield"
            lower.contains("casual") || lower.contains("chill") || lower.contains("relaxed") -> "coffee"
            lower.contains("bond") || lower.contains("close") || lower.contains("friend") -> "group"
            else -> "auto_awesome"
        }
    }

    private fun stripEmojiChars(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val isEmoji = (cp in 0x1F300..0x1FAFF) ||
                (cp in 0x2600..0x27BF) ||
                (cp in 0x1F1E6..0x1F1FF) ||
                cp == 0xFE0F || cp == 0x200D
            if (!isEmoji) {
                sb.appendCodePoint(cp)
            }
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    internal fun parseCoachingDraftJson(
        raw: String,
        existingProfile: String,
        fallbackFeedback: String
    ): CoachingUpgradeDraft {
        return try {
            val jsonText = extractJsonObject(raw)
            if (jsonText != null) {
                val obj = JSONObject(jsonText)
                val directive = obj.optString("newDirective").trim().ifBlank { fallbackFeedback.trim().take(180) }
                val updatedProfile = obj.optString("updatedStyleProfile").trim().ifBlank { existingProfile }
                val summary = obj.optString("confirmationSummary").trim().ifBlank { "Saved your new reply coaching rule." }
                CoachingUpgradeDraft(directive, updatedProfile, summary)
            } else {
                CoachingUpgradeDraft(
                    newDirective = fallbackFeedback.trim().take(180),
                    updatedStyleProfile = existingProfile,
                    confirmationSummary = "Saved your coaching rule for future replies."
                )
            }
        } catch (_: Throwable) {
            CoachingUpgradeDraft(
                newDirective = fallbackFeedback.trim().take(180),
                updatedStyleProfile = existingProfile,
                confirmationSummary = "Saved your coaching rule for future replies."
            )
        }
    }

    internal fun parsePromptTokenCount(responseOrChunkJson: String): Int? {
        return try {
            val root = JSONObject(responseOrChunkJson)
            val usage = root.optJSONObject("usageMetadata") ?: return null
            val count = usage.optInt("promptTokenCount", -1)
            if (count > 0) count else null
        } catch (_: Throwable) {
            null
        }
    }

    internal fun cleanPersonaReplyOutput(raw: String, userSpeakerName: String): String {
        var text = FloatingTextActionsClient.cleanModelOutput(raw)
        if (userSpeakerName.isNotBlank()) {
            val prefix = "$userSpeakerName:"
            if (text.startsWith(prefix, ignoreCase = true)) {
                text = text.substring(prefix.length).trim()
            }
        }
        return text
    }

    private fun extractJsonObject(raw: String): String? {
        val trimmed = raw.trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start == -1 || end <= start) return null
        return trimmed.substring(start, end + 1)
    }

    private fun buildStructuredJsonRequest(prompt: String, temperature: Double): String {
        return JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                    }
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", temperature)
                    put("responseMimeType", "application/json")
                }
            )
        }.toString()
    }

    private fun httpErrorMessage(code: Int): String = when (code) {
        401, 403 -> "Invalid Gemini API key. Check it in Rapcha Settings."
        429 -> "Gemini rate limit reached. Wait a few seconds and retry."
        else -> "Gemini request failed (HTTP $code). Tap Retry."
    }

    private fun executeHttp(
        url: String,
        apiKey: String,
        bodyJson: String,
        timeoutSeconds: Long
    ): Pair<Int, String> {
        httpExecutor?.let { return it(url, apiKey, bodyJson) }
        val client = ApiConfig.createOkHttpClient()
            .newBuilder()
            .callTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json")
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        client.newCall(req).execute().use { resp ->
            return resp.code to (resp.body?.string().orEmpty())
        }
    }
}
