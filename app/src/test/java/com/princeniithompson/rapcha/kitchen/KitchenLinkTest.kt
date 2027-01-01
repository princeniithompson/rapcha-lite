package com.princeniithompson.rapcha.kitchen

import com.princeniithompson.rapcha.diagnostics.DictationFallbackReason as Why
import com.princeniithompson.rapcha.diagnostics.DictationSessionOutcome as Outcome
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryEvent
import com.princeniithompson.rapcha.diagnostics.RetryTelemetryEvent
import java.util.zip.GZIPInputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The promises that Rapcha makes to people about the link to the Kitchen. Never change a test to make it green. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KitchenLinkTest {

    private val hour = 3_600_000L
    private val pixel = KitchenPhone("Google", "Pixel 7", "16", 36, "lean-34", 34)

    private fun talk(
        at: Long, outcome: Outcome = Outcome.LIVE_OK, why: Why = Why.NONE_LIVE_OK, total: Long = 900L, loud: Int = 400,
        http: Int = 0, net: String = "wifi", inet: String = "yes", to: String = "text_field", frames: String = "setup,final",
        events: List<String> = emptyList()
    ) = DictationTelemetryEvent(
        timestampMs = at, outcome = outcome, reason = why, audioSec = 12, smartMode = true, tailMs = 120L, liveMs = 800L,
        liveTimeoutBudgetMs = 4_000L, encodeMs = 0L, batchMs = 0L, totalMs = total, hadPreview = true, socketState = "ready",
        wsReconnects = 0, rmsMean = loud / 4, rmsMax = loud, batchMime = "none", batchBytes = 0, batchHttpCode = http,
        batchAttempts = 0, networkType = net, postEndFrames = frames, internetWorking = inet, netEvents = events,
        rawHeardText = "pineapple secret sentence", finalDeliveredText = "watermelon is my password", deliveryTarget = to,
        languageHint = "tw"
    )

    private fun retry(at: Long, outcome: String, reason: String, http: Int = 0) =
        RetryTelemetryEvent(timestampMs = at, triggerSource = "bubble", durationMs = 2_000L, outcome = outcome, reason = reason, httpCode = http)

    private fun make(talks: List<DictationTelemetryEvent>, retries: List<RetryTelemetryEvent> = emptyList(), crashes: Int = 0, closed: Int = 0) =
        KitchenLogMaker.make(pixel, "2026-12-30", talks, retries, crashes, closed, 0L, 1_000L)

    /** A phone and a counter that live only in this test. */
    private inner class Phone {
        val notes = HashMap<String, String>()
        val asked = ArrayList<Pair<String, String>>()
        var answer: (String, String) -> KitchenAnswer = { action, _ -> if (action == "commit") ok else nothingNew }
        var now = 1_798_642_800_000L
        val talks = ArrayList<DictationTelemetryEvent>()
        val ok = KitchenAnswer(200, """{"commitTime":"2026-12-30T15:00:00.123456Z"}""")
        val nothingNew = KitchenAnswer(200, """[{"readTime":"2026-12-30T15:00:00.123456Z"}]""")
        val engine = KitchenEngine(
            book = object : KitchenNotebook {
                override fun get(name: String) = notes[name].orEmpty()
                override fun put(vararg notes: Pair<String, String>) { notes.forEach { (k, v) -> this@Phone.notes[k] = v } }
            },
            post = { action, body -> asked += action to body.toString(); answer(action, body.toString()) },
            now = { now },
            phone = { pixel },
            makeLog = { day, since, until -> KitchenLogMaker.make(pixel, day, talks, emptyList(), 0, 0, since, until) },
            logArrived = { }
        )

        fun sync(): List<KitchenNews> {
            val fresh = engine.readNews(KitchenEngine.OPEN_GAP)
            engine.dropPhone()
            engine.dropLog(hurry = false)
            engine.dropSeen()
            return fresh
        }

        fun sent(what: String) = asked.count { (action, body) -> action == "commit" && "/documents\\/$what\\/" in body.replace("/", "\\/").replace("\\\\/", "\\/") }
    }

    private fun news(id: String, title: String, at: String) =
        """[{"document":{"name":"projects/p/databases/d/documents/news/$id","fields":{"v":{"integerValue":"1"},"title":{"stringValue":"$title"},""" +
            """"text":{"stringValue":"Hello"},"sentAt":{"timestampValue":"$at"}}},"readTime":"2026-12-30T15:00:00.123456Z"}]"""

    @Test
    fun spokenWordsNeverGetIntoTheLog() {
        val log = make(
            listOf(
                talk(1, frames = "hello my password is 123", events = listOf("14:02:11.120 drop(net_lost)", "14:02:12.000 I said something private")),
                talk(2, Outcome.EMPTY_RESULT, Why.LIVE_TIMEOUT_NO_PREVIEW)
            )
        )
        val sent = KitchenWire.log("id", "7f3a91c2-40d8", "2026-12-30", pixel, log).toString()
        for (word in listOf("pineapple", "secret", "sentence", "watermelon", "password", "private", "said", "hello", "14:02")) {
            assertFalse("'$word' is in the log", word in log.text)
            assertFalse("'$word' is in the message", word in sent)
        }
        assertTrue("The short code of the app is there", "drop(net_lost)" in log.text)
    }

    @Test
    fun problemsAreCountedTheWayTheKitchenUnderstands() {
        val log = make(
            listOf(
                talk(1), talk(2, total = 12_000), talk(3, Outcome.BATCH_FALLBACK, Why.LIVE_TIMEOUT_WITH_PREVIEW, total = 5_000),
                talk(4, Outcome.EMERGENCY_INTERIM, Why.NETWORK_OFFLINE_AT_COMPLETE, net = "none", inet = "no"),
                talk(5, Outcome.EMPTY_RESULT, Why.SOCKET_NOT_READY_AT_COMPLETE, http = 429), talk(6, Outcome.EMPTY_RESULT, Why.LIVE_TIMEOUT_NO_PREVIEW),
                talk(7, Outcome.SILENT_SKIPPED, Why.NO_SPEECH_IN_BACKUP), talk(8, Outcome.SILENT_SKIPPED, Why.NO_SPEECH_IN_BACKUP, loud = 0),
                talk(9, Outcome.CANCELLED, Why.CANCELLED_BY_USER), talk(10, Outcome.EMPTY_RESULT, Why.MANUAL_RETRY_OFFLINE), talk(11, to = "failed")
            ),
            listOf(retry(3, "worked", "ok"), retry(4, "failed", "http_500", 500), retry(5, "failed", "no_internet")),
            crashes = 1, closed = 2
        )
        assertEquals(8, log.talks)
        assertEquals(3, log.talksOk)
        assertEquals(5_000, log.waitMs)
        assertEquals(mapOf("late" to 1, "offline" to 1, "key" to 1, "noText" to 2, "noSound" to 1, "retryFailed" to 1, "bubbleClosed" to 2, "crash" to 1), log.problems)
    }

    @Test
    fun messagesHaveExactlyTheFieldsThatTheCounterWants() {
        fun check(message: JSONObject, timeField: String, vararg names: String) {
            val write = message.getJSONArray("writes").getJSONObject(0)
            val fields = write.getJSONObject("update").getJSONObject("fields")
            assertEquals(names.toSet(), fields.keys().asSequence().toSet())
            val time = write.getJSONArray("updateTransforms").getJSONObject(0)
            assertEquals(timeField, time.getString("fieldPath"))
            assertEquals("REQUEST_TIME", time.getString("setToServerValue"))
        }
        val log = make(listOf(talk(1)))
        check(
            KitchenWire.log("id", "name-1234", "2026-12-30", pixel, log), "sentAt",
            "v", "install", "day", "app", "appCode", "maker", "model", "android", "api", "talks", "talksOk", "waitMs", "problems", "log"
        )
        check(KitchenWire.phone("name-1234", pixel), "updatedAt", "v", "install", "maker", "model", "android", "api", "app", "appCode")
        check(KitchenWire.seen("news1234", "name-1234"), "at", "v", "news", "install")
    }

    @Test
    fun nothingGoesOutBeforeYesAndNothingAfterNo() {
        val p = Phone()
        p.talks += talk(p.now - 5_000)
        p.sync()
        p.engine.choose(false)
        p.now += hour
        assertFalse(p.engine.newsSeen("news1234"))
        p.sync()
        assertTrue(p.asked.isNotEmpty())
        assertTrue("Only questions for news", p.asked.all { it.first == "runQuery" && "Pixel" !in it.second })
        assertEquals("", p.engine.install)

        p.engine.choose(true)
        p.sync()
        assertEquals(1, p.sent("logs"))
        assertEquals(1, p.sent("phones"))
        p.engine.choose(false)
        p.now += 48 * hour
        p.talks += talk(p.now - 1)
        p.asked.clear()
        p.sync()
        assertTrue(p.asked.all { it.first == "runQuery" })
    }

    @Test
    fun oneLogADayAndNothingIsLostWithoutInternet() {
        val p = Phone()
        p.talks += talk(p.now - 5_000)
        p.engine.choose(true)
        p.answer = { _, _ -> KitchenAnswer(0) }
        p.sync()
        assertEquals("no internet", p.engine.state().problem)
        assertEquals(0L, p.engine.state().lastSentAt)
        p.answer = { action, _ -> if (action == "commit") p.ok else p.nothingNew }
        p.sync()
        assertEquals("", p.engine.state().problem)
        assertEquals("The talk from before is still there", 0, p.engine.nextLog().talks)
        p.asked.clear()
        p.now += 2 * hour
        p.talks += talk(p.now - 1)
        p.sync()
        assertEquals("Not two logs a day", 0, p.sent("logs"))
        p.now += 20 * hour
        assertEquals("Only the new talk", 1, p.engine.nextLog().talks)
        p.sync()
        assertEquals(1, p.sent("logs"))
    }

    @Test
    fun aPageOfAHotelIsNotAnAnswer() {
        val p = Phone()
        p.engine.choose(true)
        p.answer = { _, _ -> KitchenAnswer(200, "<html>Please sign in</html>") }
        assertTrue(p.sync().isEmpty())
        assertEquals(0L, p.engine.state().lastSentAt)
        assertNull(KitchenWire.readNews("<html>"))
    }

    @Test
    fun newsComesOneTimeAndCountsOneTime() {
        val p = Phone()
        p.answer = { action, _ -> if (action == "commit") p.ok else KitchenAnswer(200, news("OLD12345", "Old", "2026-12-01T10:00:00Z")) }
        assertTrue("Older than 7 days: a new phone does not show it", p.sync().isEmpty())
        p.engine.choose(true)
        p.now += hour
        p.answer = { action, _ -> if (action == "commit") p.ok else KitchenAnswer(200, news("NEWS1234", "Fixed", "2026-12-30T13:37:05.12Z")) }
        assertEquals(listOf("Fixed"), p.sync().map { it.title })
        p.answer = { action, _ -> if (action == "commit") p.ok else p.nothingNew }
        p.now += hour
        assertTrue(p.sync().isEmpty())
        assertEquals("It waits for OK", 1, p.engine.news().size)
        assertTrue(p.engine.newsSeen("NEWS1234"))
        assertFalse(p.engine.newsSeen("NEWS1234"))
        p.sync()
        p.sync()
        assertEquals(1, p.sent("seen"))
        p.engine.newsOk("NEWS1234")
        assertTrue(p.engine.news().isEmpty())
        assertTrue("The next question starts after this news", "2026-12-30T13:37:05.12Z" in p.asked.last { it.first == "runQuery" }.second)
    }

    @Test
    fun theNextNewsComesRightAfterOk() {
        val p = Phone()
        p.answer = { _, _ -> KitchenAnswer(200, news("FIRST123", "First", "2026-12-30T13:37:05.12Z")) }
        assertEquals(listOf("First"), p.engine.readNews(KitchenEngine.OPEN_GAP).map { it.title })
        // The second news comes a moment later, while the first card is still on the screen.
        p.answer = { _, _ -> KitchenAnswer(200, news("SECOND12", "Second", "2026-12-30T13:37:09.12Z")) }
        p.now += 3_000
        p.engine.newsOk("FIRST123")
        assertEquals(listOf("Second"), p.engine.readNews(KitchenEngine.OK_GAP).map { it.title })
        assertEquals(listOf("Second"), p.engine.news().map { it.title })
        // Two taps in the same moment ask one time only.
        p.asked.clear()
        assertTrue(p.engine.readNews(KitchenEngine.OK_GAP).isEmpty())
        assertTrue(p.asked.isEmpty())
        // Closed and opened again after a few seconds: it looks again.
        p.now += 6_000
        p.engine.readNews(KitchenEngine.OPEN_GAP)
        assertEquals(1, p.asked.size)
    }

    @Test
    fun aFullDayStaysSmallAndCanBeUnpacked() {
        val day = (1..150).map { talk(it.toLong(), Outcome.BATCH_FALLBACK, Why.LIVE_DISCONNECTED_DURING_FINALIZE, 4_000L + it * 37, http = 200, events = List(9) { k -> "14:02:1$k.120 switch(wifi->mobile_4G,+${it * k}ms)" }) }
        val log = make(day)
        val packed = KitchenWire.pack(log.text)
        assertTrue("${packed.size} bytes", packed.size < 20_000)
        assertEquals(log.text, GZIPInputStream(packed.inputStream()).readBytes().toString(Charsets.UTF_8))
    }

    @Test
    fun aClosedBubbleIsNotTheSameAsAStoppedApp() {
        assertEquals(KitchenHealth.Exit.Crash, KitchenHealth.kind(4, 400, false))
        assertEquals(KitchenHealth.Exit.BubbleClosed, KitchenHealth.kind(3, 125, true))
        assertNull("The bubble was off", KitchenHealth.kind(3, 125, false))
        assertNull("The app slept in the background", KitchenHealth.kind(3, 400, true))
        assertNull("The person stopped it", KitchenHealth.kind(10, 100, true))
        assertNull("An update", KitchenHealth.kind(16, 125, true))
    }

    @Test
    fun simpleWords() {
        assertEquals("1 talk, 1 worked", KitchenWords.talks(KitchenLog(1, 1, 0, emptyMap(), "")))
        assertEquals(listOf("No text yet", "0.9 seconds", "1 second", "13 seconds"), listOf(0, 900, 1_000, 12_600).map(KitchenWords::seconds))
        assertEquals("Waits for internet", KitchenWords.lastSent(KitchenState(true, KitchenChoice.Yes, 0L, "no internet"), 0L))
        assertEquals("Nothing was sent yet", KitchenWords.lastSent(KitchenState(true), 0L))
    }
}

/**
 * Asks the REAL counter, with the same code that runs on a phone. It runs only when you ask for it:
 *   KITCHEN_REAL=yes ./gradlew testDebugUnitTest --tests "*KitchenRealCounterCheck*"
 * It puts down one example log ("example-21"). "Remove examples" in the Kitchen takes it away again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KitchenRealCounterCheck {

    @Test
    fun askTheRealCounter() {
        assumeTrue("Runs only with KITCHEN_REAL=yes", System.getenv("KITCHEN_REAL") == "yes")
        val phone = KitchenPhone("Rapcha", "agent test", "16", 36, "lean-34", 34)
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val log = KitchenLogMaker.make(phone, day, emptyList(), emptyList(), 0, 0, 0L, 1L)
        val id = java.util.UUID.randomUUID().toString().replace("-", "").take(20)
        val answers = linkedMapOf(
            "1 read the news" to (200 to KitchenWire.post("runQuery", KitchenWire.newsQuery("", 1))),
            "2 put down a log" to (200 to KitchenWire.post("commit", KitchenWire.log(id, "example-21", day, phone, log))),
            "3 write the note of this phone" to (200 to KitchenWire.post("commit", KitchenWire.phone("example-21", phone))),
            "4 read other people's logs (must be refused)" to (
                403 to KitchenWire.post("runQuery", JSONObject(KitchenWire.newsQuery("", 1).toString().replace("\"news\"", "\"logs\"")))
                )
        )
        val text = answers.entries.joinToString("\n") { (name, a) ->
            "$name: wanted ${a.first}, got ${a.second.code}" + if (a.first == a.second.code) "" else "  " + a.second.body.replace(Regex("\\s+"), " ").take(400)
        }
        println("REAL COUNTER\n$text")
        assertTrue("REAL COUNTER\n$text", answers.values.all { it.first == it.second.code })
    }
}
