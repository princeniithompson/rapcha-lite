package com.princeniithompson.rapcha.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.service.floating.TelescopeExecutionPolicy
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReplyPersonaTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("rapcha_reply_personas_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("voxstream_settings", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "reply_personas").deleteRecursively()
        ReplyPersonaRepository.resetForTests()
        ReplyPersonaGeminiClient.httpExecutor = null
    }

    @After
    fun tearDown() {
        ReplyPersonaGeminiClient.httpExecutor = null
        ReplyPersonaRepository.resetForTests()
        File(context.filesDir, "reply_personas").deleteRecursively()
    }

    @Test
    fun whatsAppParser_parsesAndroidIosZip_detectsUserSpeaker_andSamplesWithinBudget() {
        val androidRaw = """
            12/05/2026, 21:10 - Messages and calls are end-to-end encrypted.
            12/05/2026, 21:11 - Charity: Today would you like us to go to Melcom? Don't say no
            12/05/2026, 21:12 - Prince: And what if I say no?
            What am I getting when we come back 😂
            12/05/2026, 21:13 - Charity: <Media omitted>
            12/05/2026, 21:14 - Charity: If you go with me I'm giving you milk
            12/05/2026, 21:15 - Prince: Which milk 👀 let me guess
        """.trimIndent()

        val iosRaw = """
            [13/05/2026, 08:30:11] Charity: Morning babe
            [13/05/2026, 08:31:02] Prince: Morning troublemaker 😂
        """.trimIndent()

        val androidMsgs = WhatsAppChatParser.parseRawChatText(androidRaw)
        assertEquals(4, androidMsgs.size)
        assertTrue(androidMsgs[1].text.contains("What am I getting when we come back"))

        val iosMsgs = WhatsAppChatParser.parseRawChatText(iosRaw)
        assertEquals(2, iosMsgs.size)
        assertEquals("Charity", iosMsgs[0].sender)

        // Zip extraction verification
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("_chat.txt"))
            zos.write(androidRaw.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        val extracted = WhatsAppChatParser.extractChatTextFromZipBytes(baos.toByteArray())
        assertEquals(4, WhatsAppChatParser.parseRawChatText(extracted).size)

        // Combine 2 files + auto-detect user speaker from Rapcha profile name
        val bundle = WhatsAppChatParser.combineImportedFiles(
            files = listOf(
                ImportedChatFile("chat1.txt", androidMsgs.size, androidMsgs),
                ImportedChatFile("chat2.zip", iosMsgs.size, iosMsgs)
            ),
            profileDisplayName = "Prince Thompson",
            profileEmail = "princeniithompson@gmail.com"
        )
        assertEquals(6, bundle.allMessages.size)
        assertEquals("Prince", bundle.suggestedUserSpeaker)
        assertEquals("Charity", bundle.suggestedPartnerSpeaker)

        val sample = WhatsAppChatParser.buildAnalysisSample(
            messages = bundle.allMessages,
            userSpeaker = "Prince",
            partnerSpeaker = "Charity",
            maxChars = 2_000
        )
        assertTrue(sample.contains("Prince (ME)"))
        assertTrue(sample.contains("Charity (THEM)"))
    }

    @Test
    fun repository_persistsPersonas_commitsTurns_andAutoRollsOverAt88PercentKeepingLast5Percent() {
        ReplyPersonaRepository.init(context)

        // Small budget (2,000 tokens) to deterministically exercise 88% rollover
        val created = ReplyPersonaRepository.createPersona(
            name = "Charity",
            iconEmoji = "\uD83D\uDC95",
            iconKey = "",
            iconColorKey = "",
            pinnedToMainBar = true,
            userSpeakerName = "Prince",
            partnerSpeakerName = "Charity",
            relationshipType = "Playful romantic couple",
            styleProfile = "Warm, teasing, short Ghanaian/English banter with playful comebacks.",
            importedFileCount = 2,
            importedMessageCount = 420,
            sessionTokenBudget = 2_000
        )
        assertNotNull(created)
        val personaId = created!!.id
        assertFalse(TelescopeExecutionPolicy.executesImmediatelyOnTap(TelescopeExecutionPolicy.pinnedBarIdFor(personaId)))

        // Record 20 turns below threshold first
        for (i in 1..19) {
            val res = ReplyPersonaRepository.commitTurn(
                personaId = personaId,
                incomingMessage = "Message $i from Charity",
                intent = if (i % 2 == 0) ReplyIntent.YES else ReplyIntent.NO,
                generatedReply = "Playful reply $i from Prince",
                reportedPromptTokens = 1_200
            )
            assertNotNull(res)
            assertNull(res?.rolledOverFromSessionNumber)
            assertEquals(1, res?.activeSessionNumber)
        }

        // Turn 20 pushes prompt tokens past 88% of 2,000 (>= 1,760) -> archives Chat 1 and starts Chat 2!
        val rolloverRes = ReplyPersonaRepository.commitTurn(
            personaId = personaId,
            incomingMessage = "Are we still going to Melcom today? Don't say no",
            intent = ReplyIntent.NO,
            generatedReply = "And what if I say no? What am I getting when we come back?",
            reportedPromptTokens = 1_820
        )
        assertNotNull(rolloverRes)
        assertEquals(1, rolloverRes?.rolledOverFromSessionNumber)
        assertEquals(2, rolloverRes?.activeSessionNumber)

        // Reload from disk to verify full multi-session persistence
        ReplyPersonaRepository.resetForTests()
        ReplyPersonaRepository.init(context)

        val reloaded = ReplyPersonaRepository.getPersonaById(personaId)
        assertNotNull(reloaded)
        assertEquals(2, reloaded!!.sessions.size)

        val chat1 = reloaded.sessions.first { it.sessionNumber == 1 }
        val chat2 = reloaded.sessions.first { it.sessionNumber == 2 }
        assertTrue(chat1.isArchived)
        assertEquals(20, chat1.turns.size)

        assertFalse(chat2.isArchived)
        assertEquals(reloaded.activeSessionId, chat2.sessionId)
        // Last 5% of 20 = 1, clamped up to MIN_CARRYOVER_TURNS (4) so immediate thread is preserved!
        assertEquals(ReplyPersonaRepository.MIN_CARRYOVER_TURNS, chat2.turns.size)
        assertTrue(chat2.turns.all { it.isCarriedOver })
        assertEquals(
            "And what if I say no? What am I getting when we come back?",
            chat2.turns.last().generatedReply
        )

        // Rating & Coaching upgrade persist cleanly
        val lastTurnId = chat1.turns.last().turnId
        assertTrue(ReplyPersonaRepository.rateTurn(personaId, chat1.sessionId, lastTurnId, TurnRating.UP))
        assertTrue(
            ReplyPersonaRepository.applyCoachingUpgrade(
                personaId = personaId,
                newDirective = "Tease playfully on No instead of making formal excuses.",
                updatedStyleProfile = "Upgraded playful couple profile.",
                referencedSessionId = chat1.sessionId,
                referencedTurnId = lastTurnId,
                rawFeedbackNote = "Love this teasing tone"
            )
        )
        val afterCoach = ReplyPersonaRepository.getPersonaById(personaId)!!
        assertEquals(1, afterCoach.coachingRules.size)
        assertEquals("Upgraded playful couple profile.", afterCoach.styleProfile)
        assertEquals(TurnRating.UP, afterCoach.sessions.first().turns.last().rating)
    }

    @Test
    fun geminiClient_buildsMultiTurnContinuationBody_andParsesAnalysisAndCoaching() = runBlocking {
        ReplyPersonaRepository.init(context)
        context.getSharedPreferences("voxstream_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("custom_api_key", "AIzaSyTestKeyForPersona12345")
            .commit()

        val persona = ReplyPersonaRepository.createPersona(
            name = "Charity",
            iconEmoji = "\uD83D\uDC95",
            iconKey = "",
            iconColorKey = "",
            pinnedToMainBar = false,
            userSpeakerName = "Prince",
            partnerSpeakerName = "Charity",
            relationshipType = "Romantic couple",
            styleProfile = "Flirty playful banter.",
            importedFileCount = 1,
            importedMessageCount = 80
        )!!

        ReplyPersonaRepository.commitTurn(
            personaId = persona.id,
            incomingMessage = "Today would you like us to go to Melcom? Don't say no",
            intent = ReplyIntent.NO,
            generatedReply = "What if I say no? What am I getting when we come back?"
        )
        val updatedPersona = ReplyPersonaRepository.getPersonaById(persona.id)!!

        val requestBody = ReplyPersonaGeminiClient.buildContinuationReplyBodyJson(
            persona = updatedPersona,
            incomingMessage = "If you go with me, when we come back I'm going to give you milk",
            intent = ReplyIntent.YES
        )
        val root = JSONObject(requestBody)
        val sysText = root.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text")
        assertTrue(sysText.contains("Flirty playful banter."))
        assertTrue(sysText.contains("HOW ADAPTIVE YES / NO DIRECTIONS WORK"))

        // 1 prior turn (user + model) + 1 new user turn = 3 contents entries
        val contents = root.getJSONArray("contents")
        assertEquals(3, contents.length())
        assertEquals("user", contents.getJSONObject(0).getString("role"))
        assertEquals("model", contents.getJSONObject(1).getString("role"))
        assertEquals("user", contents.getJSONObject(2).getString("role"))

        // Mock streaming reply with usageMetadata
        ReplyPersonaGeminiClient.httpExecutor = { _, _, _ ->
            200 to """{"candidates":[{"content":{"parts":[{"text":"Which milk tho 👀 let me guess"}]}}],"usageMetadata":{"promptTokenCount":945}}"""
        }
        var streamed = ""
        val streamRes = ReplyPersonaGeminiClient.streamPersonaReply(
            context = context,
            persona = updatedPersona,
            incomingMessage = "If you go with me, when we come back I'm going to give you milk",
            intent = ReplyIntent.YES,
            onPartialText = { streamed = it }
        )
        assertTrue(streamRes is PersonaStreamResult.Success)
        val success = streamRes as PersonaStreamResult.Success
        assertEquals("Which milk tho 👀 let me guess", success.text)
        assertEquals(success.text, streamed)
        assertEquals(945, success.promptTokenCount)

        // Mock WhatsApp analysis JSON response (smart EMOJI badge + traits)
        ReplyPersonaGeminiClient.httpExecutor = { _, _, _ ->
            200 to """{"candidates":[{"content":{"parts":[{"text":"{\"shortName\":\"P & Charity\",\"badgeType\":\"EMOJI\",\"badgeValue\":\"💕\",\"relationshipType\":\"Playful romantic couple\",\"traits\":[{\"label\":\"Tender\",\"iconKey\":\"favorite\"},{\"label\":\"Playful\",\"iconKey\":\"sentiment\"},{\"label\":\"Home life\",\"iconKey\":\"home\"}],\"styleProfile\":\"Warm teasing banter.\"}"}]}}]}"""
        }
        val analysis = ReplyPersonaGeminiClient.analyzeWhatsAppChat(
            context = context,
            transcriptSample = "Prince (ME): Hey\nCharity (THEM): Yo",
            userSpeaker = "Prince",
            partnerSpeaker = "Charity",
            mediaStyleSignal = "Often sends stickers and voice notes.",
            emojiUsageSummary = "High emoji usage (~42% of messages contain emojis)."
        )
        assertTrue(analysis.isSuccess)
        val draft = analysis.getOrThrow()
        assertEquals("P & Charity", draft.suggestedName)
        assertEquals(ReplyPersonaGeminiClient.BADGE_TYPE_EMOJI, draft.badgeType)
        assertEquals("\uD83D\uDC95", draft.suggestedEmoji)
        assertEquals("", draft.suggestedIconKey)
        assertEquals(3, draft.traits.size)
        assertEquals("Tender", draft.traits[0].label)
        assertEquals("favorite", draft.traits[0].iconKey)
    }

    @Test
    fun whatsAppParser_excludesMediaPlaceholders_joinsMultiLine_handlesU202F_andBuildsZipMediaSignal() {
        val rawWithMedia = """
            10/3/25, 10:43\u202FPM - Messages and calls are end-to-end encrypted.
            10/3/25, 10:44\u202FPM - 30frst: Hey babe
            are you home yet?
            10/3/25, 10:45\u202FPM - Charity: STK-20251003-WA0001.webp (file attached)
            10/3/25, 10:46\u202FPM - Charity: PTT-20251003-WA0002.opus (file attached)
            10/3/25, 10:47\u202FPM - 30frst: IMG-20251003-WA0003.jpg (file attached)
            Look what I cooked for us
            10/3/25, 10:48\u202FPM - Charity: VID-20251003-WA0004.mp4 (file attached)
            10/3/25, 10:49\u202FPM - Charity: Richard.vcf (file attached)
            10/3/25, 10:50\u202FPM - Charity: <Media omitted>
            10/18/25, 9:12\u202FAM - Charity: Coming right now 😂
            10/18/25, 9:13\u202FAM - 30frst: Hurry up ❤️
        """.trimIndent().replace("\\u202F", "\u202F")

        val parsed = WhatsAppChatParser.parseRawChatWithStats(rawWithMedia)
        // Only 4 real text messages:
        // 1. "Hey babe\nare you home yet?" (multi-line joined into 1)
        // 2. "Look what I cooked for us" (caption kept, IMG file attached line stripped)
        // 3. "Coming right now 😂"
        // 4. "Hurry up ❤️"
        assertEquals(4, parsed.messages.size)
        assertEquals("Hey babe\nare you home yet?", parsed.messages[0].text)
        assertEquals("Look what I cooked for us", parsed.messages[1].text)
        assertEquals(WhatsAppDateOrder.MONTH_FIRST, parsed.dateOrder)
        assertEquals(1, parsed.mediaCounts.stickers)
        assertEquals(1, parsed.mediaCounts.voiceNotes)
        assertEquals(1, parsed.mediaCounts.photos)
        assertEquals(1, parsed.mediaCounts.videos)
        assertEquals(1, parsed.mediaCounts.contacts)
        assertEquals(1, parsed.mediaCounts.genericOmitted)

        // Day-first detection
        val dayFirstRaw = "24/05/2026, 14:20 - Alex: Hello\n25/05/2026, 14:21 - Sam: Hi"
        assertEquals(WhatsAppDateOrder.DAY_FIRST, WhatsAppChatParser.parseRawChatWithStats(dayFirstRaw).dateOrder)

        // Zip with media files + 1 .txt -> reads only .txt, tallies zip media names
        val zipWithMedia = ByteArrayOutputStream()
        ZipOutputStream(zipWithMedia).use { zos ->
            zos.putNextEntry(ZipEntry("WhatsApp Chat with Charity.txt"))
            zos.write(rawWithMedia.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
            for (i in 1..12) {
                zos.putNextEntry(ZipEntry("STK-20251003-WA00$i.webp"))
                zos.write(byteArrayOf(1, 2, 3))
                zos.closeEntry()
            }
            for (i in 1..6) {
                zos.putNextEntry(ZipEntry("PTT-20251003-WA00$i.opus"))
                zos.write(byteArrayOf(4, 5, 6))
                zos.closeEntry()
            }
        }
        val zipResult = WhatsAppChatParser.inspectZipBytes(zipWithMedia.toByteArray())
        assertTrue(zipResult.chatText.contains("Hey babe"))
        assertEquals(12, zipResult.zipMediaCounts.stickers)
        assertEquals(6, zipResult.zipMediaCounts.voiceNotes)
        val signal = zipResult.zipMediaCounts.toStyleSignalLine()
        assertTrue(signal.contains("stickers"))
        assertTrue(signal.contains("voice notes"))

        // Zip with NO .txt file -> empty chatText
        val zipNoTxt = ByteArrayOutputStream()
        ZipOutputStream(zipNoTxt).use { zos ->
            zos.putNextEntry(ZipEntry("IMG-001.jpg"))
            zos.write(byteArrayOf(9, 9))
            zos.closeEntry()
        }
        assertTrue(WhatsAppChatParser.inspectZipBytes(zipNoTxt.toByteArray()).chatText.isBlank())
    }

    @Test
    fun smartBadgeParsing_supportsEmoji_coloredVectorIcon_andSafeFallbackWithoutFailing() {
        // 1. Formal chat -> ICON with natural palette color
        val iconJson = """
            {
              "shortName": "Boss",
              "badgeType": "ICON",
              "badgeValue": "work:emerald",
              "relationshipType": "Formal work colleague",
              "traits": [
                {"label": "Direct", "iconKey": "bolt"},
                {"label": "Work tone", "iconKey": "work"},
                {"label": "Respectful", "iconKey": "shield"}
              ],
              "styleProfile": "Concise, polite, zero emojis."
            }
        """.trimIndent()
        val iconDraft = ReplyPersonaGeminiClient.parseAnalysisDraftJson(iconJson, "Boss")
        assertNotNull(iconDraft)
        assertEquals(ReplyPersonaGeminiClient.BADGE_TYPE_ICON, iconDraft!!.badgeType)
        assertEquals("", iconDraft.suggestedEmoji)
        assertEquals("work", iconDraft.suggestedIconKey)
        assertEquals("emerald", iconDraft.suggestedIconColorKey)
        assertEquals(3, iconDraft.traits.size)

        // 2. Invalid/missing badge + missing traits -> never fails, falls back to chat:sky + derived traits
        val badBadgeJson = """
            {
              "shortName": "Sam",
              "badgeType": "ICON",
              "badgeValue": "not_a_real_icon:violet",
              "relationshipType": "Warm playful home partners",
              "styleProfile": "Very affectionate, teasing banter about home chores."
            }
        """.trimIndent()
        val fallbackDraft = ReplyPersonaGeminiClient.parseAnalysisDraftJson(badBadgeJson, "Sam")
        assertNotNull(fallbackDraft)
        assertEquals(ReplyPersonaGeminiClient.BADGE_TYPE_ICON, fallbackDraft!!.badgeType)
        assertEquals("", fallbackDraft.suggestedEmoji)
        assertEquals(ReplyPersonaGeminiClient.DEFAULT_BADGE_ICON_KEY, fallbackDraft.suggestedIconKey)
        assertEquals(ReplyPersonaGeminiClient.DEFAULT_BADGE_COLOR_KEY, fallbackDraft.suggestedIconColorKey)
        assertTrue(fallbackDraft.traits.size in 3..4)

        // 3. Invalid EMOJI value (plain ASCII word) -> safe fallback to default vector icon
        val badEmojiJson = """
            {
              "shortName": "Alex",
              "badgeType": "EMOJI",
              "badgeValue": "heart",
              "relationshipType": "Close friend",
              "styleProfile": "Casual friendly chat."
            }
        """.trimIndent()
        val badEmojiDraft = ReplyPersonaGeminiClient.parseAnalysisDraftJson(badEmojiJson, "Alex")
        assertNotNull(badEmojiDraft)
        assertEquals(ReplyPersonaGeminiClient.BADGE_TYPE_ICON, badEmojiDraft!!.badgeType)
        assertEquals("chat", badEmojiDraft.suggestedIconKey)
        assertEquals("sky", badEmojiDraft.suggestedIconColorKey)

        // 4. Traits persist cleanly through ReplyPersonaRepository reload
        ReplyPersonaRepository.init(context)
        val saved = ReplyPersonaRepository.createPersona(
            name = "Boss",
            iconEmoji = "",
            iconKey = "work",
            iconColorKey = "emerald",
            pinnedToMainBar = false,
            userSpeakerName = "Prince",
            partnerSpeakerName = "Boss",
            relationshipType = iconDraft.relationshipType,
            styleProfile = iconDraft.styleProfile,
            traits = iconDraft.traits,
            importedFileCount = 1,
            importedMessageCount = 40
        )
        assertNotNull(saved)
        ReplyPersonaRepository.resetForTests()
        ReplyPersonaRepository.init(context)
        val reloaded = ReplyPersonaRepository.getPersonaById(saved!!.id)
        assertNotNull(reloaded)
        assertEquals(3, reloaded!!.traits.size)
        assertEquals("Direct", reloaded.traits[0].label)
        assertEquals("bolt", reloaded.traits[0].iconKey)
    }
}
