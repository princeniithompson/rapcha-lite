package com.princeniithompson.rapcha.screens

import android.app.Application
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.princeniithompson.rapcha.audio.SessionAudioBackup
import com.princeniithompson.rapcha.core.ApiKeyVault
import com.princeniithompson.rapcha.data.ApiUsageRepository
import com.princeniithompson.rapcha.data.CustomVocabularyRepository
import com.princeniithompson.rapcha.data.DictationStats
import com.princeniithompson.rapcha.data.LearningCandidate
import com.princeniithompson.rapcha.data.OnboardingRepository
import com.princeniithompson.rapcha.data.RecentDictations
import com.princeniithompson.rapcha.data.ReplyIntent
import com.princeniithompson.rapcha.data.ReplyPersona
import com.princeniithompson.rapcha.data.ReplyPersonaRepository
import com.princeniithompson.rapcha.data.SyncedRateLimitData
import com.princeniithompson.rapcha.data.ThemeRepository
import com.princeniithompson.rapcha.data.ToneRepository
import com.princeniithompson.rapcha.diagnostics.DictationFallbackReason
import com.princeniithompson.rapcha.diagnostics.DictationSessionOutcome
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryEvent
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.service.floating.BubbleChromeStyle
import com.princeniithompson.rapcha.service.floating.FailedDictationRetryManager
import com.princeniithompson.rapcha.ui.theme.MyApplicationTheme
import java.io.File

object ScreensCommon {
    const val QUALIFIERS = "w411dp-h914dp-420dpi"
    const val DEMO_API_KEY = "AQ.DEMO-not-a-real-key-EMO1"
    const val TALK_1 = "Running ten minutes late, start without me."
    const val TALK_2 = "Buy watermelon, pineapple and eggs."
    const val TALK_3 = "Remember to send the invoice before Friday."

    val SAMPLE_WORDS = listOf("Rapcha", "Ama", "Kwame", "Accra", "Silver Potato", "ama@example.com")

    const val OWN_MODULE_NAME = "Work email"
    const val OWN_MODULE_BODY = "Make my words a short, polite work email."

    const val WORDS_SAID = 6387L
    // 6387 * 60 / 4033 = 95.02 -> 95 wpm
    const val SECONDS_FOR_95_WPM = 4033L

    val SAMPLE_TOTALS = DictationStats.Totals(words = WORDS_SAID, seconds = SECONDS_FOR_95_WPM)

    val OUTSIDE_BG = Color(0xFFE6E8EC)

    fun app(): Application = ApplicationProvider.getApplicationContext()

    fun outPath(fileName: String): String {
        val root = ScreensCheckTest.resolveProjectRoot()
        val dir = File(root, "docs/screens")
        dir.mkdirs()
        return File(dir, "$fileName.png").absolutePath
    }

    fun sampleItems(nowMs: Long = 1_767_000_000_000L): List<RecentDictations.Item> = listOf(
        RecentDictations.Item(1L, TALK_1, nowMs),
        RecentDictations.Item(2L, TALK_2, nowMs - 15 * 60_000L),
        RecentDictations.Item(3L, TALK_3, nowMs - 45 * 60_000L)
    )

    fun sampleCandidate(): LearningCandidate = LearningCandidate.CustomWord(term = "Kofi")

    fun resetAll(dark: Boolean = false, completeOnboarding: Boolean = true, validKey: Boolean = true) {
        val ctx = app()
        ThemeRepository.init(ctx)
        ThemeRepository.setDarkTheme(ctx, dark)

        OnboardingRepository.init(ctx)
        if (completeOnboarding) {
            OnboardingRepository.completeOnboarding()
            com.princeniithompson.rapcha.kitchen.KitchenLink.choose(ctx, false)
        } else {
            OnboardingRepository.resetOnboarding()
        }

        // Clear stats prefs
        ctx.getSharedPreferences("rapcha_stats", Context.MODE_PRIVATE)
            .edit().clear().commit()
        DictationStats.load(ctx)

        // Clear recent dictations
        RecentDictations.load(ctx)
        RecentDictations.clear()

        // Clear vocabulary
        ctx.getSharedPreferences("custom_vocabulary_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        CustomVocabularyRepository.clearForTest()
        CustomVocabularyRepository.init(ctx)

        // Clear tones/modules/languages
        ctx.getSharedPreferences("rapcha_modules_tones_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        ToneRepository.resetForTests()
        ToneRepository.init(ctx)

        // Clear reply personas
        ctx.getSharedPreferences("rapcha_reply_personas_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        File(ctx.filesDir, "reply_personas").deleteRecursively()
        ReplyPersonaRepository.resetForTests()
        ReplyPersonaRepository.init(ctx)

        // Clear telemetry
        DictationTelemetryRepository.clearAll(ctx)

        // Clear failed talks
        FailedDictationRetryManager.resetForTest()
        FailedDictationRetryManager.clearPending(ctx)

        // Clear API usage
        ctx.getSharedPreferences("rapcha_api_usage_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
        ApiUsageRepository.init(ctx)
        ApiUsageRepository.resetForAccountChange()

        // Clear API key vault in-memory state & prefs
        ApiKeyVault.resetForTesting()
        val sp = ctx.getSharedPreferences(ApiKeyVault.SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
        val editor = sp.edit().clear()
        if (validKey) {
            editor.putString(ApiKeyVault.KEY_CUSTOM_API_KEY, DEMO_API_KEY)
        }
        editor.commit()
        ApiKeyVault.init(ctx)
        if (validKey) {
            ApiKeyVault.markApiKeyVerified(ctx, DEMO_API_KEY)
        }

        // Clear home place resume prefs
        ctx.getSharedPreferences("rapcha_home_place", Context.MODE_PRIVATE)
            .edit().clear().commit()

        // Reset bubble chrome to Original
        FloatingBubbleManager.setBubbleChrome(ctx, BubbleChromeStyle.ORIGINAL)
    }

    fun seedTalks(count: Int = 3) {
        val ctx = app()
        RecentDictations.load(ctx)
        RecentDictations.clear()
        val now = System.currentTimeMillis()
        if (count == 3) {
            RecentDictations.add(TALK_3, now - 45 * 60_000L)
            RecentDictations.add(TALK_2, now - 15 * 60_000L)
            RecentDictations.add(TALK_1, now - 2 * 60_000L)
        } else {
            val pool = listOf(TALK_1, TALK_2, TALK_3)
            for (i in (count - 1) downTo 0) {
                val base = pool[i % pool.size]
                val ts = if (i < 4) now - (i * 12L + 2L) * 60_000L else now - (24L + i) * 3_600_000L
                RecentDictations.add(base, ts)
            }
        }
    }

    fun seedStats() {
        val ctx = app()
        ctx.getSharedPreferences("rapcha_stats", Context.MODE_PRIVATE)
            .edit()
            .putLong("total_words", WORDS_SAID)
            .putLong("total_seconds", SECONDS_FOR_95_WPM)
            .commit()
        DictationStats.load(ctx)
    }

    fun seedUsage() {
        val ctx = app()
        ApiUsageRepository.init(ctx)
        ApiUsageRepository.applySyncedRateLimits(
            SyncedRateLimitData(
                tierLabel = "Free",
                modulesUsed = 14,
                modulesLimit = 500,
                offlineUsed = 3,
                offlineLimit = 25
            )
        )
    }

    fun seedWords() {
        val ctx = app()
        CustomVocabularyRepository.init(ctx)
        SAMPLE_WORDS.forEach { CustomVocabularyRepository.addTerm(it) }
    }

    fun seedOwnModule() {
        val ctx = app()
        ToneRepository.init(ctx)
        ToneRepository.addCustomModule(
            name = OWN_MODULE_NAME,
            query = OWN_MODULE_BODY,
            iconKey = "mail",
            iconColorKey = "blue"
        )
    }

    fun seedAmaPersona(withReplies: Boolean = true): ReplyPersona {
        val ctx = app()
        ReplyPersonaRepository.init(ctx)
        val persona = ReplyPersonaRepository.createPersona(
            name = "Ama",
            iconEmoji = "",
            iconKey = "person",
            iconColorKey = "teal",
            pinnedToMainBar = true,
            userSpeakerName = "Me",
            partnerSpeakerName = "Ama",
            relationshipType = "Friend",
            styleProfile = "Warm, casual, short sentences.",
            importedFileCount = 1,
            importedMessageCount = 24
        ) ?: error("Could not create Ama persona")

        if (withReplies) {
            ReplyPersonaRepository.commitTurn(
                personaId = persona.id,
                incomingMessage = "Are we still meeting at five?",
                intent = ReplyIntent.YES,
                generatedReply = "Yes! Running ten minutes late, start without me."
            )
            ReplyPersonaRepository.commitTurn(
                personaId = persona.id,
                incomingMessage = "Should I bring snacks?",
                intent = ReplyIntent.YES,
                generatedReply = "Buy watermelon, pineapple and eggs."
            )
            ReplyPersonaRepository.commitTurn(
                personaId = persona.id,
                incomingMessage = "Did you check the invoice?",
                intent = ReplyIntent.NO,
                generatedReply = "Not yet. Remember to send the invoice before Friday."
            )
            ReplyPersonaRepository.commitTurn(
                personaId = persona.id,
                incomingMessage = "See you soon in Accra!",
                intent = ReplyIntent.YES,
                generatedReply = "See you soon, Kwame is coming too."
            )
            ReplyPersonaRepository.applyCoachingUpgrade(
                personaId = persona.id,
                newDirective = "Keep replies under 12 words",
                updatedStyleProfile = "Warm, casual, short sentences."
            )
            ReplyPersonaRepository.applyCoachingUpgrade(
                personaId = persona.id,
                newDirective = "Sound friendly and relaxed",
                updatedStyleProfile = "Warm, casual, short sentences."
            )
        }
        return ReplyPersonaRepository.getPersonaById(persona.id) ?: persona
    }

    fun seedFailedTalks(count: Int = 3): List<FailedDictationRetryManager.PendingRetryDictation> {
        val ctx = app()
        FailedDictationRetryManager.resetForTest()
        FailedDictationRetryManager.clearPending(ctx)
        val pkgs = listOf("com.android.mms", "com.android.email", "com.android.contacts")
        val secs = listOf(14, 28, 42)
        val out = mutableListOf<FailedDictationRetryManager.PendingRetryDictation>()
        for (i in 0 until count) {
            FailedDictationRetryManager.noteTalkStarted(pkgs[i % pkgs.size])
            Thread.sleep(4)
            val saved = FailedDictationRetryManager.saveFailedAudio(
                context = ctx,
                exported = SessionAudioBackup.ExportedAudio(
                    bytes = ByteArray(16_384) { (it % 100).toByte() },
                    mimeType = "audio/mp4",
                    durationMs = secs[i % secs.size] * 1000L,
                    pcmBytes = secs[i % secs.size] * 32_000L
                ),
                audioSec = secs[i % secs.size],
                smartMode = true,
                encodeMs = 95L,
                waitMs = 1_200L,
                rawRmsMean = 700,
                rawRmsMax = 1800,
                boostedRmsMean = 2400,
                boostedRmsMax = 5200,
                audioSource = "MIC"
            )
            if (saved != null) out.add(saved)
        }
        return out
    }

    fun seedTelemetry5Talks() {
        val ctx = app()
        DictationTelemetryRepository.clearAll(ctx)
        val now = System.currentTimeMillis()
        val outcomes = listOf(
            DictationSessionOutcome.LIVE_OK to DictationFallbackReason.NONE_LIVE_OK,
            DictationSessionOutcome.LIVE_OK to DictationFallbackReason.NONE_LIVE_OK,
            DictationSessionOutcome.BATCH_FALLBACK to DictationFallbackReason.LIVE_TIMEOUT_WITH_PREVIEW,
            DictationSessionOutcome.LIVE_OK to DictationFallbackReason.NONE_LIVE_OK,
            DictationSessionOutcome.BATCH_FALLBACK to DictationFallbackReason.NETWORK_OFFLINE_AT_COMPLETE
        )
        outcomes.forEachIndexed { idx, (outcome, reason) ->
            DictationTelemetryRepository.recordSession(
                context = ctx,
                event = DictationTelemetryEvent(
                    timestampMs = now - (5 - idx) * 600_000L,
                    outcome = outcome,
                    reason = reason,
                    audioSec = 8 + idx * 4,
                    smartMode = true,
                    tailMs = 120L,
                    liveMs = if (outcome == DictationSessionOutcome.LIVE_OK) 540L + idx * 60 else 5500L,
                    liveTimeoutBudgetMs = 5500L,
                    encodeMs = if (outcome == DictationSessionOutcome.LIVE_OK) 0L else 140L,
                    batchMs = if (outcome == DictationSessionOutcome.BATCH_FALLBACK) 2200L else 0L,
                    totalMs = if (outcome == DictationSessionOutcome.LIVE_OK) 660L + idx * 60 else 7840L,
                    hadPreview = true,
                    socketState = if (idx == 4) "closed" else "open",
                    wsReconnects = if (idx == 2) 1 else 0,
                    rmsMean = 850,
                    rmsMax = 2400,
                    batchMime = if (outcome == DictationSessionOutcome.LIVE_OK) "none" else "audio/mp4",
                    batchBytes = if (outcome == DictationSessionOutcome.LIVE_OK) 0 else 28_000,
                    batchHttpCode = if (outcome == DictationSessionOutcome.BATCH_FALLBACK) 200 else 0,
                    batchAttempts = if (outcome == DictationSessionOutcome.LIVE_OK) 0 else 1,
                    networkType = if (idx == 4) "NONE" else "WIFI"
                )
            )
        }
    }

    fun show(
        rule: ComposeContentTestRule,
        dark: Boolean = false,
        bgColor: Color? = null,
        content: @Composable () -> Unit
    ) {
        rule.setContent { ThemeBox(dark = dark, bgColor = bgColor, content = content) }
    }

    @Composable
    fun ThemeBox(
        dark: Boolean = false,
        bgColor: Color? = null,
        content: @Composable () -> Unit
    ) {
        val base = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(base.density, 1.0f)) {
            MyApplicationTheme(darkTheme = dark, dynamicColor = true) {
                if (bgColor != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(bgColor),
                        contentAlignment = Alignment.Center
                    ) { content() }
                } else {
                    Surface(modifier = Modifier.fillMaxSize()) { content() }
                }
            }
        }
    }

    fun settle(rule: ComposeTestRule, ms: Long = 1500L) {
        var remaining = ms.coerceAtLeast(16L)
        while (remaining > 0L) {
            val step = minOf(remaining, 350L)
            rule.mainClock.advanceTimeBy(step)
            try {
                rule.waitForIdle()
            } catch (_: Throwable) {
                // Animation loops stay paused under autoAdvance = false
            }
            remaining -= step
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    fun captureScreen(name: String) {
        captureScreenRoboImage(outPath(name))
    }

    fun captureRoot(rule: ComposeTestRule, name: String) {
        rule.onRoot().captureRoboImage(outPath(name))
    }
}
