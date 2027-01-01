package com.princeniithompson.rapcha.kitchen

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.princeniithompson.rapcha.BuildConfig
import com.princeniithompson.rapcha.MainActivity
import com.princeniithompson.rapcha.R
import com.princeniithompson.rapcha.diagnostics.BubbleHealthLog
import com.princeniithompson.rapcha.diagnostics.DictationFallbackReason
import com.princeniithompson.rapcha.diagnostics.DictationSessionOutcome
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryEvent
import com.princeniithompson.rapcha.diagnostics.DictationTelemetryRepository
import com.princeniithompson.rapcha.diagnostics.RetryTelemetryEvent
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.service.floating.FloatingNotificationManager
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.GZIPOutputStream
import kotlin.math.abs
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/*
 * The link between Rapcha and the maker's private app "Kitchen".
 *
 * Goes out, only after "Yes":  phone model, Android and app version, a random name for this phone, internet,
 *                              battery, heat, how many talks worked, how long they took, what went wrong.
 * Never goes out:              words, voice, the key, names, e-mail, the language, which apps are used, clock times.
 * Comes in, for everybody:     news (a title and a short text).
 *
 * There is no key and no password here, and none is needed. The address is only a name, like the name of a street.
 * The rules of the counter decide what a phone may do: put down a log and read news. Nothing else.
 */

internal object KitchenAddress {
    const val PROJECT = "gen-lang-client-0431523218"
    const val DATABASE = "ai-studio-android-kitchen-31bf2f6e-4604-4f23-9bc3-ae2362c8c33f"
    const val PARENT = "projects/$PROJECT/databases/$DATABASE/documents"
    const val URL = "https://firestore.googleapis.com/v1/$PARENT"
}

/** One news from the Kitchen. [sentAt] stays exactly as the server wrote it, because the next question needs it. */
data class KitchenNews(val id: String, val title: String, val text: String, val sentAt: String) {
    val sentAtMs: Long get() = KitchenWire.millis(sentAt)
}

/** This phone. Never the name that a person gave to the phone. */
data class KitchenPhone(
    val maker: String,
    val model: String,
    val android: String,
    val api: Int,
    val app: String,
    val appCode: Int
)

/** One finished log: the numbers for the counter, and the lines that get packed. */
data class KitchenLog(
    val talks: Int,
    val talksOk: Int,
    val waitMs: Int,
    val problems: Map<String, Int>,
    val text: String
) {
    val isEmpty: Boolean get() = talks == 0 && problems.isEmpty()
}

enum class KitchenChoice { NotAsked, Yes, No }

/** What the screens show. */
data class KitchenState(
    val ready: Boolean = false,
    val choice: KitchenChoice = KitchenChoice.NotAsked,
    /** 0 = nothing was sent yet. */
    val lastSentAt: Long = 0L,
    /** Empty = all is well. Else a short code, like "no internet" or "403". */
    val problem: String = "",
    /** News that wait for an "OK", the newest first. */
    val news: List<KitchenNews> = emptyList()
)

// ---------------------------------------------------------------------------------------------------------------------
// 1. The log. It reads a fixed list of numbers and short codes. It never touches rawHeardText and finalDeliveredText.
// ---------------------------------------------------------------------------------------------------------------------

internal object KitchenLogMaker {
    private const val LATE_MS = 10_000L

    /** The loudest sound of a microphone that gives nothing at all. A quiet room is always louder. */
    private const val DEAD_MIC = 2

    private class Judged(val worked: Boolean, val problem: String?)

    /** Null = this is no talk: the person stopped it, said nothing, or it is the retry of an older talk. */
    private fun judge(e: DictationTelemetryEvent): Judged? {
        val offline = e.reason == DictationFallbackReason.NETWORK_OFFLINE_AT_COMPLETE ||
            e.networkType == "none" || e.airplaneMode == "yes" || e.internetWorking == "no"
        return when {
            e.reason == DictationFallbackReason.MANUAL_RETRY_OFFLINE -> null
            e.outcome == DictationSessionOutcome.CANCELLED -> when (e.reason) {
                DictationFallbackReason.CANCELLED_MIC_ERROR -> Judged(false, "noSound")
                DictationFallbackReason.CANCELLED_CONNECT_ERROR -> Judged(false, if (offline) "offline" else "other")
                // The closed bubble is counted by KitchenHealth.
                DictationFallbackReason.CANCELLED_SERVICE_STOPPED -> Judged(false, null)
                else -> null
            }
            e.outcome == DictationSessionOutcome.SILENT_SKIPPED ->
                if (e.audioSec >= 2 && e.rmsMax <= DEAD_MIC) Judged(false, "noSound") else null
            e.outcome == DictationSessionOutcome.EMPTY_RESULT || e.deliveryTarget == "failed" ->
                Judged(false, if (offline) "offline" else if (keyProblem(e.batchHttpCode)) "key" else "noText")
            e.outcome == DictationSessionOutcome.EMERGENCY_INTERIM -> Judged(false, if (offline) "offline" else "late")
            else -> Judged(true, if (e.totalMs >= LATE_MS) "late" else null)
        }
    }

    /** 400, 401 and 403: Google does not accept the key. 429: the key is used up for now. */
    private fun keyProblem(code: Int) = code == 400 || code == 401 || code == 403 || code == 429

    fun make(
        phone: KitchenPhone,
        day: String,
        talks: List<DictationTelemetryEvent>,
        retries: List<RetryTelemetryEvent>,
        crashes: Int,
        bubbleClosed: Int,
        since: Long,
        until: Long
    ): KitchenLog {
        val mine = talks.filter { it.timestampMs > since && it.timestampMs <= until }.sortedByDescending { it.timestampMs }
        val tries = retries.filter { it.timestampMs > since && it.timestampMs <= until && it.reason != "no_internet" }
            .sortedByDescending { it.timestampMs }
        val judged = mine.mapNotNull(::judge)
        val waits = mine.filter { judge(it)?.worked == true && it.totalMs > 0L }.map { it.totalMs }.sorted()

        val count = LinkedHashMap<String, Int>()
        fun add(name: String, n: Int = 1) { if (n > 0) count[name] = (count[name] ?: 0) + n }
        judged.forEach { j -> j.problem?.let { add(it) } }
        tries.filter { it.outcome != "worked" }.forEach {
            add(if (it.reason == "missing_api_key" || keyProblem(it.httpCode)) "key" else "retryFailed")
        }
        add("bubbleClosed", bubbleClosed)
        add("crash", crashes)

        val worked = judged.count { it.worked }
        val wait = if (waits.isEmpty()) 0 else waits[waits.size / 2].coerceAtMost(3_600_000L).toInt()
        val text = buildString {
            appendLine("RAPCHA LOG 1")
            appendLine("Phone: ${phone.maker} ${phone.model}")
            appendLine("Android: ${phone.android} (${phone.api})")
            appendLine("Rapcha: ${phone.app} (${phone.appCode})")
            appendLine("Day: $day")
            appendLine("Talks: ${judged.size}")
            appendLine("Worked: $worked")
            appendLine("Middle wait: $wait ms")
            appendLine("Problems: " + if (count.isEmpty()) "none" else count.entries.joinToString(", ") { "${it.key} ${it.value}" })
            if (mine.isNotEmpty()) appendLine().appendLine("TALKS, newest first")
            mine.forEachIndexed { i, e -> appendLine(talkLine(i + 1, e)) }
            if (tries.isNotEmpty()) appendLine().appendLine("RETRIES, newest first")
            tries.forEachIndexed { i, e -> appendLine(retryLine(i + 1, e)) }
        }
        return KitchenLog(judged.size, worked, wait, count, text)
    }

    /** One line. A name is followed by a number or by a short code. Empty things are left out, so the log stays small. */
    private class Line(start: String) {
        private val out = StringBuilder(start)
        fun n(name: String, value: Number?) {
            if (value == null || value.toDouble() == 0.0 || value.toDouble() == -1.0) return
            out.append(' ').append(name).append('=')
            if (value is Float || value is Double) out.append(String.format(Locale.US, "%.1f", value.toDouble())) else out.append(value)
        }
        fun b(name: String, value: Boolean) { if (value) out.append(' ').append(name) }
        fun c(name: String, value: String) {
            val code = code(value)
            if (code.isNotEmpty() && code !in NOTHING) out.append(' ').append(name).append('=').append(code)
        }
        override fun toString() = out.toString()
    }

    private val NOTHING = setOf("unknown", "none", "no", "null", "pending", "0")

    /** Short codes of the app only. A code has no space in it, so a sentence is thrown away as a whole. */
    private fun code(value: String): String =
        if (value.any { it.isWhitespace() }) ""
        else value.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "_-.,:;#>+/()=" }.take(60)

    private fun talkLine(i: Int, e: DictationTelemetryEvent) = Line("$i ${e.outcome.name} ${e.reason.name}").apply {
        c("app", e.appVersion)
        b("smart", e.smartMode)
        n("sec", e.audioSec)
        n("total", e.totalMs); n("live", e.liveMs); n("limit", e.liveTimeoutBudgetMs); n("tail", e.tailMs)
        n("pack", e.encodeMs); n("batch", e.batchMs); n("up", e.offlineUploadMs); n("server", e.offlineServerWaitMs)
        b("preview", e.hadPreview)
        c("sock", e.socketState); n("again", e.wsReconnects); b("sockLate", e.socketTimedOut)
        n("connect", e.connectMs); c("frames", e.postEndFrames)
        n("loud", e.rmsMean); n("loudMax", e.rmsMax); n("boost", e.boostedRmsMean); n("boostMax", e.boostedRmsMax)
        c("mic", e.audioSource)
        c("net", e.networkType); c("gen", e.cellularGen); n("bars", e.signalBars); n("dbm", e.signalStrengthDbm)
        n("kbUp", e.estUpKbps); n("kbDown", e.estDownKbps); b("noInternet", e.internetWorking == "no"); b("plane", e.airplaneMode == "yes")
        n("drops", e.netDropCount); n("back", e.netReturnCount); n("offMs", e.netOfflineMs)
        n("reOk", e.netReconnectOk); n("reBad", e.netReconnectFail)
        n("lateB", e.lateAudioBytes); n("lostB", e.lostAudioBytes); n("catchUp", e.catchUpSendMs)
        b("full", e.queueOverflowed); n("fullB", e.queueOverflowBytes)
        n("queueEnd", e.wsQueueAtEndBytes); n("queueDone", e.wsQueueAtDoneBytes)
        n("http", e.batchHttpCode); n("tries", e.batchAttempts); n("size", e.batchBytes); n("speed", e.offlineSpeedKBps)
        n("pieces", e.piecesJoined.takeIf { it > 1 }); n("frozen", e.frozenPiecesCount); b("gap", e.possibleGap)
        c("check", e.optionBUsed); c("why", e.optionBTrigger)
        n("wordsLive", e.optionBLiveWordCount); n("wordsBatch", e.optionBOfflineWordCount)
        n("lastSpeech", e.lastSpeechMs); n("lastWord", e.lastWordMs); n("lastInterim", e.lastInterimAgeMs)
        c("heat", e.thermalEnd); n("bat", e.batteryPctEnd); n("batC", e.batteryTempEndC); c("charging", e.chargingEnd)
        c("micAfter", e.afterEndMic); c("sockAfter", e.afterEndSocket); c("wakeAfter", e.afterEndWakeLock)
        c("audio", e.fullBackupStatus); c("to", e.deliveryTarget)
        // An event looks like "14:02:11 drop(net_lost)". The clock time stays on the phone.
        c("events", e.netEvents.take(8).joinToString(";") { code(it.substringAfter(' ', "")).take(28) }.take(60))
    }.toString()

    private fun retryLine(i: Int, e: RetryTelemetryEvent) = Line("$i ${if (e.outcome == "worked") "WORKED" else "FAILED"}").apply {
        c("app", e.appVersion); c("by", e.triggerSource); c("reason", e.reason)
        n("sec", e.audioSec); n("total", e.durationMs); n("up", e.uploadMs); n("server", e.serverWaitMs); n("connect", e.connectMs)
        n("size", e.audioBytes); n("sent", e.uploadedBytes); n("speed", e.speedKBps)
        c("net", e.netTransport); c("gen", e.cellularGen); n("bars", e.signalBars)
        n("kbUp", e.estUpKbps); n("kbDown", e.estDownKbps); b("noInternet", e.internetWorking == "no"); b("plane", e.airplaneMode == "yes")
        n("http", e.httpCode)
    }.toString()
}

// ---------------------------------------------------------------------------------------------------------------------
// 2. The words that the counter understands
// ---------------------------------------------------------------------------------------------------------------------

/** [code] 0 = no answer, for example no internet. */
internal class KitchenAnswer(val code: Int, val body: String = "")

internal object KitchenWire {
    private const val MOST_BYTES = 95_000

    private fun value(kind: String, v: Any) = JSONObject().put(kind, v)
    fun text(v: String, most: Int = 100) = value("stringValue", v.trim().take(most).ifEmpty { "?" })
    fun number(v: Int) = value("integerValue", v.toString())
    fun bytes(v: ByteArray) = value("bytesValue", Base64.encodeToString(v, Base64.NO_WRAP))
    fun map(v: Map<String, Int>): JSONObject {
        val fields = JSONObject()
        v.forEach { (k, n) -> fields.put(k, number(n)) }
        return value("mapValue", JSONObject().put("fields", fields))
    }

    /** Packs the lines. If a log is ever too big, the oldest lines go first. */
    fun pack(text: String): ByteArray {
        var lines = text
        while (true) {
            val out = ByteArrayOutputStream()
            GZIPOutputStream(out).use { it.write(lines.toByteArray(Charsets.UTF_8)) }
            if (out.size() <= MOST_BYTES) return out.toByteArray()
            lines = lines.take(lines.length / 2).substringBeforeLast('\n')
        }
    }

    /** One write. The server fills in [timeField] with its own time. [onlyNew]: never write over something. */
    fun write(path: String, timeField: String, onlyNew: Boolean, vararg fields: Pair<String, JSONObject>): JSONObject {
        val all = JSONObject()
        fields.forEach { (k, v) -> all.put(k, v) }
        val write = JSONObject()
            .put("update", JSONObject().put("name", "${KitchenAddress.PARENT}/$path").put("fields", all))
            .put("updateTransforms", JSONArray().put(JSONObject().put("fieldPath", timeField).put("setToServerValue", "REQUEST_TIME")))
        if (onlyNew) write.put("currentDocument", JSONObject().put("exists", false))
        return JSONObject().put("writes", JSONArray().put(write))
    }

    fun log(id: String, install: String, day: String, p: KitchenPhone, l: KitchenLog) = write(
        "logs/$id", "sentAt", true,
        "v" to number(1), "install" to text(install, 64), "day" to text(day, 10),
        "app" to text(p.app, 40), "appCode" to number(p.appCode), "maker" to text(p.maker, 60), "model" to text(p.model, 60),
        "android" to text(p.android, 20), "api" to number(p.api),
        "talks" to number(l.talks), "talksOk" to number(l.talksOk), "waitMs" to number(l.waitMs),
        "problems" to map(l.problems), "log" to bytes(pack(l.text))
    )

    fun phone(install: String, p: KitchenPhone) = write(
        "phones/$install", "updatedAt", false,
        "v" to number(1), "install" to text(install, 64), "maker" to text(p.maker, 60), "model" to text(p.model, 60),
        "android" to text(p.android, 20), "api" to number(p.api), "app" to text(p.app, 40), "appCode" to number(p.appCode)
    )

    fun seen(news: String, install: String) = write(
        "seen/${news}_$install", "at", true,
        "v" to number(1), "news" to text(news, 40), "install" to text(install, 64)
    )

    /** The newest news after [after]. Empty = the newest one of all. */
    fun newsQuery(after: String, most: Int): JSONObject {
        val q = JSONObject()
            .put("from", JSONArray().put(JSONObject().put("collectionId", "news")))
            .put("orderBy", JSONArray().put(JSONObject().put("field", JSONObject().put("fieldPath", "sentAt")).put("direction", "DESCENDING")))
            .put("limit", most)
        if (after.isNotEmpty()) {
            q.put("where", JSONObject().put("fieldFilter", JSONObject()
                .put("field", JSONObject().put("fieldPath", "sentAt"))
                .put("op", "GREATER_THAN")
                .put("value", JSONObject().put("timestampValue", after))))
        }
        return JSONObject().put("structuredQuery", q)
    }

    class NewsAnswer(val news: List<KitchenNews>, val serverTime: String)

    /** Null = this is not an answer of the counter. */
    fun readNews(body: String): NewsAnswer? = runCatching {
        val list = JSONArray(body)
        val news = ArrayList<KitchenNews>()
        var time = ""
        for (i in 0 until list.length()) {
            val one = list.optJSONObject(i) ?: continue
            one.optString("readTime").takeIf { it.isNotEmpty() }?.let { time = it }
            val doc = one.optJSONObject("document") ?: continue
            val f = doc.optJSONObject("fields") ?: continue
            fun s(name: String, kind: String) = f.optJSONObject(name)?.optString(kind).orEmpty()
            val title = s("title", "stringValue").trim().take(40)
            val sent = s("sentAt", "timestampValue")
            if (title.isEmpty() || millis(sent) == 0L) continue
            news += KitchenNews(doc.optString("name").substringAfterLast('/'), title, s("text", "stringValue").trim().take(140), sent)
        }
        if (time.isEmpty()) null else NewsAnswer(news, time)
    }.getOrNull()

    private fun clock() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

    /** "2026-12-30T13:37:05.12Z" -> milliseconds. 0 = not a time. */
    fun millis(time: String): Long = runCatching { clock().parse(time.take(19))!!.time }.getOrDefault(0L)

    /** Sends one question. No key, no account. */
    fun post(action: String, body: JSONObject, address: String = KitchenAddress.URL): KitchenAnswer {
        var c: HttpURLConnection? = null
        return try {
            val bytes = body.toString().toByteArray(Charsets.UTF_8)
            c = (URL("$address:$action").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 15_000
                doOutput = true
                useCaches = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                // Without this line Android would write the phone model here, also for people who said "No".
                setRequestProperty("User-Agent", "Rapcha")
                setFixedLengthStreamingMode(bytes.size)
            }
            c.outputStream.use { it.write(bytes) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            KitchenAnswer(code, stream?.use { String(it.readBytes(), Charsets.UTF_8) }.orEmpty())
        } catch (e: IOException) {
            KitchenAnswer(0)
        } finally {
            c?.disconnect()
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// 3. When something is sent, and what is remembered. Plain Kotlin, so tests can play every case.
// ---------------------------------------------------------------------------------------------------------------------

/** A small notebook that stays on the phone. */
internal interface KitchenNotebook {
    fun get(name: String): String
    fun put(vararg notes: Pair<String, String>)
}

internal class KitchenEngine(
    private val book: KitchenNotebook,
    private val post: (action: String, body: JSONObject) -> KitchenAnswer,
    private val now: () -> Long,
    private val phone: () -> KitchenPhone,
    private val makeLog: (day: String, since: Long, until: Long) -> KitchenLog,
    private val logArrived: (KitchenLog) -> Unit
) {
    companion object {
        private const val HOUR = 3_600_000L
        private const val WEEK = 7 * 24 * HOUR
        /** The person opens the app: look at once, only not two times in the same moment. */
        const val OPEN_GAP = 5_000L
        /** The person tapped OK: is there one more? */
        const val OK_GAP = 1_000L
        /** While the app stays open. */
        const val STAY_GAP = 55_000L
        const val BACKGROUND_GAP = HOUR / 2
        private const val MOST_NEWS = 3
    }

    private fun long(name: String) = book.get(name).toLongOrNull() ?: 0L
    private fun list(name: String) = book.get(name).split(' ').filter { it.isNotEmpty() }
    /** True when [gap] went by. A clock that was set back does not block anything. */
    private fun past(name: String, gap: Long) = abs(now() - long(name)) >= gap

    val choice: KitchenChoice
        get() = when (book.get("choice")) { "yes" -> KitchenChoice.Yes; "no" -> KitchenChoice.No; else -> KitchenChoice.NotAsked }
    private val yes get() = choice == KitchenChoice.Yes

    /** A random name for this phone. It says nothing about the person. It is made at the first "Yes". */
    val install: String get() = book.get("install")

    fun choose(yes: Boolean) {
        if (yes && install.isEmpty()) book.put("install" to UUID.randomUUID().toString())
        book.put("choice" to if (yes) "yes" else "no", "problem" to "")
        if (!yes) book.put("seenTodo" to "")
    }

    fun state() = KitchenState(true, choice, long("lastSent"), book.get("problem"), news())

    private fun day() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now()))

    /** The next log, exactly as it will be sent. It never looks back more than 7 days. */
    fun nextLog(until: Long = now()): KitchenLog {
        val last = long("logUntil").takeIf { it <= until } ?: 0L
        return makeLog(day(), maxOf(last, until - WEEK), until)
    }

    // ---- news ----

    fun news(): List<KitchenNews> = runCatching {
        val a = JSONArray(book.get("news").ifEmpty { "[]" })
        (0 until a.length()).map { a.getJSONObject(it) }
            .map { KitchenNews(it.getString("id"), it.getString("title"), it.getString("text"), it.getString("sentAt")) }
    }.getOrDefault(emptyList())

    private fun saveNews(all: List<KitchenNews>) {
        val a = JSONArray()
        all.distinctBy { it.id }.sortedByDescending { it.sentAtMs }.take(MOST_NEWS).forEach {
            a.put(JSONObject().put("id", it.id).put("title", it.title).put("text", it.text).put("sentAt", it.sentAt))
        }
        book.put("news" to a.toString())
    }

    // A finger on "OK" and new news from the internet can come in the same moment. One after the other, nothing gets lost.
    @Synchronized
    private fun addNews(fresh: List<KitchenNews>) = saveNews(fresh + news())

    /** The person tapped OK. This news never comes back. */
    @Synchronized
    fun newsOk(id: String) = saveNews(news().filter { it.id != id })

    /** The card was really on the screen. It counts one time, and only after "Yes". */
    @Synchronized
    fun newsSeen(id: String): Boolean {
        if (!yes || id in list("seenDone") || id in list("seenTodo")) return false
        book.put("seenTodo" to (list("seenTodo") + id).joinToString(" "))
        return true
    }

    /** Asks for news. The answer is what is new since the last time. */
    fun readNews(gap: Long): List<KitchenNews> {
        if (!past("newsAsked", gap)) return emptyList()
        val after = book.get("newsAfter")
        val a = post("runQuery", KitchenWire.newsQuery(after, if (after.isEmpty()) 1 else MOST_NEWS))
        val got = (if (a.code == 200) KitchenWire.readNews(a.body) else null) ?: return emptyList()
        // The first time, only a news of the last 7 days. The server's clock decides, not the phone's.
        val fresh = if (after.isNotEmpty()) got.news
            else got.news.filter { KitchenWire.millis(got.serverTime) - it.sentAtMs <= WEEK }
        val newest = got.news.maxByOrNull { it.sentAtMs }?.sentAt ?: after.ifEmpty { got.serverTime }
        if (fresh.isNotEmpty()) addNews(fresh)
        book.put("newsAsked" to now().toString(), "newsAfter" to newest)
        return fresh
    }

    // ---- things that go out, only after "Yes" ----

    private enum class Drop { Arrived, Later, Refused }

    private fun drop(body: JSONObject): Pair<Drop, String> {
        val a = post("commit", body)
        return when {
            a.code == 200 && "commitTime" in a.body -> Drop.Arrived to ""
            a.code == 0 -> Drop.Later to "no internet"
            // A hotel or a cafe can answer with its own page.
            a.code in 200..399 -> Drop.Later to "wrong answer"
            a.code == 408 || a.code == 429 || a.code >= 500 -> Drop.Later to a.code.toString()
            else -> Drop.Refused to a.code.toString()
        }
    }

    /** The small note, so the Kitchen knows how many people there are. New app version or one week old: write it again. */
    fun dropPhone() {
        val p = phone()
        val same = "${p.appCode}/${p.api}/${p.model}"
        if (!yes || (book.get("noteFor") == same && !past("noteAt", WEEK))) return
        val (r, code) = drop(KitchenWire.phone(install, p))
        if (r == Drop.Arrived) book.put("noteFor" to same, "noteAt" to now().toString()) else book.put("problem" to code)
    }

    /** One log a day. The first one goes at once after "Yes". [hurry] skips the waiting. */
    fun dropLog(hurry: Boolean): Boolean {
        val first = long("lastSent") == 0L
        if (!yes || (!hurry && !first && !past("lastSent", 20 * HOUR))) return false
        val until = now()
        val log = nextLog(until)
        if (log.isEmpty && !first && !hurry) return false
        val id = UUID.randomUUID().toString().replace("-", "").take(20)
        val (r, code) = drop(KitchenWire.log(id, install, day(), phone(), log))
        book.put("problem" to code)
        if (r != Drop.Arrived) return false
        book.put("lastSent" to until.toString(), "logUntil" to until.toString())
        logArrived(log)
        return true
    }

    /** "This phone saw this news." If the counter says no (the news was taken back), it is not asked again. */
    fun dropSeen() {
        for (id in list("seenTodo")) {
            if (!yes) return
            if (drop(KitchenWire.seen(id, install)).first == Drop.Later) return
            seenIsDone(id)
        }
    }

    @Synchronized
    private fun seenIsDone(id: String) =
        book.put("seenTodo" to (list("seenTodo") - id).joinToString(" "), "seenDone" to (list("seenDone") + id).takeLast(20).joinToString(" "))
}

// ---------------------------------------------------------------------------------------------------------------------
// 4. How often the app or the bubble was closed by itself
// ---------------------------------------------------------------------------------------------------------------------

internal object KitchenHealth {
    enum class Exit { Crash, BubbleClosed }

    /**
     * What Android wrote down (numbers of ApplicationExitInfo). 4 crash, 5 native crash, 6 not answering, 7 could not start.
     * 2 killed, 3 low memory, 9 used too much, 12 a part died, 13 other, 14 freezer: only when it was working like the bubble
     * does (125 or less). A person who stops the app, an update or a new permission is not a problem.
     */
    fun kind(reason: Int, importance: Int, bubbleOn: Boolean): Exit? = when (reason) {
        4, 5, 6, 7 -> Exit.Crash
        2, 3, 9, 12, 13, 14 -> if (bubbleOn && importance <= 125) Exit.BubbleClosed else null
        else -> null
    }

    private fun book(context: Context) = context.getSharedPreferences("rapcha_kitchen_health", Context.MODE_PRIVATE)

    /** Android 10 and older do not write it down, so the app does it. Call it first thing in Application.onCreate. */
    fun watch(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return
        val p = book(context)
        val life = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0).toString() + "/" +
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        // The bubble was still marked as running, and the phone did not restart and the app was not updated.
        val closed = p.getString("life", "") == life && !p.getBoolean("crashed", false) && BubbleHealthLog.isServiceRunningFlag(context)
        p.edit().putString("life", life).putBoolean("crashed", false).putInt("closed", p.getInt("closed", 0) + if (closed) 1 else 0).apply()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { p.edit().putInt("crashes", p.getInt("crashes", 0) + 1).putBoolean("crashed", true).commit() }
            before?.uncaughtException(thread, error)
        }
    }

    /** Crashes and closed bubbles between two times. */
    fun count(context: Context, since: Long, until: Long): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            val p = book(context)
            return p.getInt("crashes", 0) to p.getInt("closed", 0)
        }
        val bubbleOn = FloatingBubbleManager.isBubbleEnabledSync(context)
        val all = runCatching {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
                .getHistoricalProcessExitReasons(null, 0, 0)
                .filter { it.processName == context.packageName && it.timestamp > since && it.timestamp <= until }
                .mapNotNull { kind(it.reason, it.importance, bubbleOn) }
        }.getOrDefault(emptyList())
        return all.count { it == Exit.Crash } to all.count { it == Exit.BubbleClosed }
    }

    fun sent(context: Context, log: KitchenLog) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return
        val p = book(context)
        p.edit()
            .putInt("crashes", (p.getInt("crashes", 0) - (log.problems["crash"] ?: 0)).coerceAtLeast(0))
            .putInt("closed", (p.getInt("closed", 0) - (log.problems["bubbleClosed"] ?: 0)).coerceAtLeast(0))
            .apply()
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// 5. What the rest of the app uses
// ---------------------------------------------------------------------------------------------------------------------

object KitchenLink {
    const val DEST_NEWS = "news"
    private const val JOB_ID = 2147440701
    private const val NEWS_CHANNEL = "rapcha_news_channel"
    private const val NEWS_NOTIFICATION = 2010

    /** Whatever goes wrong here, it stays here. The link never stops or slows down the voice typing. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> })
    private val gate = Mutex()
    private val _state = MutableStateFlow(KitchenState())
    val state: StateFlow<KitchenState> = _state.asStateFlow()

    @Volatile private var engine: KitchenEngine? = null
    @Volatile private var appIsOpen = false
    private var looking: Job? = null

    @Synchronized
    private fun engine(context: Context): KitchenEngine = engine ?: run {
        val app = context.applicationContext ?: context
        val prefs = app.getSharedPreferences("rapcha_kitchen", Context.MODE_PRIVATE)
        KitchenEngine(
            book = object : KitchenNotebook {
                override fun get(name: String) = prefs.getString(name, "").orEmpty()
                override fun put(vararg notes: Pair<String, String>) =
                    prefs.edit().apply { notes.forEach { (k, v) -> putString(k, v) } }.apply()
            },
            // Tests on a computer never touch the real counter.
            post = { action, body -> if (Build.FINGERPRINT == "robolectric") KitchenAnswer(0) else KitchenWire.post(action, body) },
            now = System::currentTimeMillis,
            phone = ::phone,
            makeLog = { day, since, until ->
                DictationTelemetryRepository.init(app)
                val (crashes, closed) = KitchenHealth.count(app, since, until)
                KitchenLogMaker.make(
                    phone(), day, DictationTelemetryRepository.snapshot.value.recentEvents,
                    DictationTelemetryRepository.recentRetryEvents(), crashes, closed, since, until
                )
            },
            logArrived = { KitchenHealth.sent(app, it) }
        ).also { engine = it }
    }

    fun phone(): KitchenPhone {
        val maker = Build.MANUFACTURER.orEmpty().trim().ifEmpty { "Unknown" }.replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.orEmpty().trim()
        val short = if (model.startsWith(maker, ignoreCase = true)) model.drop(maker.length).trim() else model
        return KitchenPhone(
            maker, short.ifEmpty { "Unknown" }, Build.VERSION.RELEASE.orEmpty().ifEmpty { "?" }, Build.VERSION.SDK_INT,
            BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE
        )
    }

    @Synchronized
    private fun show(context: Context) { _state.value = engine(context).state() }

    /** Call it one time when the app starts. */
    fun start(context: Context) {
        show(context)
        schedule(context)
    }

    /** The app is on the screen. Looks for news at once, and then one time in a minute until it is closed. */
    @Synchronized
    fun onAppOpened(context: Context) {
        appIsOpen = true
        show(context)
        val app = context.applicationContext ?: context
        scope.launch { sync(app, KitchenEngine.OPEN_GAP) }
        looking?.cancel()
        looking = scope.launch {
            while (isActive) {
                delay(60_000L)
                lookForNews(app, KitchenEngine.STAY_GAP)
            }
        }
    }

    @Synchronized
    fun onAppClosed() {
        appIsOpen = false
        // What is on its way still arrives. Only the look of every minute stops.
        looking?.cancel()
        looking = null
    }

    /** "Yes" or "No". Nothing goes out before "Yes". The first log goes out right after it. */
    fun choose(context: Context, yes: Boolean) {
        val e = engine(context)
        if ((e.choice == KitchenChoice.Yes) == yes && e.choice != KitchenChoice.NotAsked) return
        e.choose(yes)
        show(context)
        if (yes) scope.launch { sync(context, KitchenEngine.OPEN_GAP) }
    }

    /** The next log in plain lines, for "See what is sent". */
    fun whatIsSent(context: Context): KitchenLog = engine(context).nextLog()

    fun randomName(context: Context): String = engine(context).install

    fun newsOk(context: Context, id: String) {
        engine(context).newsOk(id)
        show(context)
        notifications(context)?.cancel(NEWS_NOTIFICATION)
        // Maybe one more came in the meantime. Then it shows right away.
        scope.launch { lookForNews(context, KitchenEngine.OK_GAP) }
    }

    /** Call it when the card is really on the screen. */
    fun newsSeen(context: Context, id: String) {
        if (engine(context).newsSeen(id)) scope.launch { gate.withLock { engine(context).dropSeen() } }
    }

    internal fun inBackground(context: Context, done: () -> Unit): Job = scope.launch {
        try { sync(context, KitchenEngine.BACKGROUND_GAP) } finally { done() }
    }

    /** Only news, no log. One small question, so it can be asked often. */
    private suspend fun lookForNews(context: Context, gap: Long) = gate.withLock {
        if (engine(context).readNews(gap).isNotEmpty()) show(context)
    }

    private suspend fun sync(context: Context, newsGap: Long) = gate.withLock {
        val e = engine(context)
        val fresh = e.readNews(newsGap)
        show(context)
        if (fresh.isNotEmpty() && !appIsOpen) e.news().firstOrNull()?.let { notify(context, it) }
        e.dropPhone()
        e.dropLog(hurry = false)
        e.dropSeen()
        show(context)
    }

    // ---- every 3 hours, also when the app is closed ----

    private const val EVERY = 3 * 3_600_000L

    private fun schedule(context: Context) {
        val app = context.applicationContext ?: context
        runCatching {
            val jobs = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            // An older version asked every 6 hours. Then plan it new.
            if (jobs.getPendingJob(JOB_ID)?.intervalMillis == EVERY) return
            jobs.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(app, KitchenJobService::class.java))
                    .setPeriodic(EVERY)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build()
            )
        }
    }

    // ---- the notification ----

    private fun notifications(context: Context) = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    private fun notify(context: Context, news: KitchenNews) {
        val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val nm = notifications(context)
        if (!allowed || nm == null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(NEWS_CHANNEL, "News from Rapcha", NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = "New things and fixes" }
            )
        }
        val open = PendingIntent.getActivity(
            context, NEWS_NOTIFICATION,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(FloatingNotificationManager.EXTRA_OPEN_DESTINATION, DEST_NEWS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        nm.notify(
            NEWS_NOTIFICATION,
            NotificationCompat.Builder(context, NEWS_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(news.title)
                .setContentText(news.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(news.text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        )
    }
}

/** Looks for news and sends the log of the day, also when the app is closed. */
class KitchenJobService : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = KitchenLink.inBackground(applicationContext) { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}
