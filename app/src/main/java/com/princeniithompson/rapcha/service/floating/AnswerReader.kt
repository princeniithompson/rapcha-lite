package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Reads an answer out loud with the phone's own voice and tells which word is being read, so the box can
 * light it up. Nothing is sent anywhere.
 */
internal class AnswerReader(private val context: Context) {

    /** The word from [from] to [to] is being read. Both 0 = the voice is about to start. */
    data class Reading(val text: String, val from: Int = 0, val to: Int = 0)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val current = MutableStateFlow<Reading?>(null)
    private var voice: TextToSpeech? = null
    private var ready = false
    private var job: Job? = null
    private var turn = 0
    private var lastPart = ""

    val reading: StateFlow<Reading?> = current.asStateFlow()

    /** Starts reading, or stops when this text is being read already. */
    fun toggle(text: String, language: Locale?, onProblem: () -> Unit) {
        if (current.value != null) {
            val same = current.value?.text == text
            stop()
            if (same) return
        }
        if (text.isBlank()) return
        val mine = ++turn
        current.value = Reading(text)
        job = scope.launch {
            val spoken = language ?: withContext(Dispatchers.Default) { guessLanguage(text) }
            if (mine != turn) return@launch
            withVoice(
                onReady = { if (mine == turn) speak(it, text, spoken, mine, onProblem) },
                onProblem = {
                    if (mine == turn) {
                        current.value = null
                        onProblem()
                    }
                }
            )
        }
    }

    fun stop() {
        turn++
        job?.cancel()
        job = null
        current.value = null
        runCatching { voice?.stop() }
    }

    /** The box is closed: give the voice back, so it costs no memory. */
    fun release() {
        stop()
        val old = voice
        voice = null
        ready = false
        runCatching { old?.shutdown() }
        scope.cancel()
    }

    private fun withVoice(onReady: (TextToSpeech) -> Unit, onProblem: () -> Unit) {
        val existing = voice
        if (existing != null && ready) {
            onReady(existing)
            return
        }
        try {
            existing?.shutdown()
            var created: TextToSpeech? = null
            created = TextToSpeech(context.applicationContext ?: context) { status ->
                mainHandler.post {
                    val engine = created
                    if (engine == null || voice !== engine) return@post
                    if (status == TextToSpeech.SUCCESS) {
                        ready = true
                        onReady(engine)
                    } else {
                        voice = null
                        runCatching { engine.shutdown() }
                        onProblem()
                    }
                }
            }
            voice = created
        } catch (t: Throwable) {
            Log.w(TAG, "No voice on this phone: ${t.javaClass.simpleName}")
            onProblem()
        }
    }

    private fun speak(engine: TextToSpeech, text: String, language: Locale?, mine: Int, onProblem: () -> Unit) {
        runCatching {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        }
        val wanted = language ?: Locale.getDefault()
        val answer = runCatching { engine.setLanguage(wanted) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (answer < TextToSpeech.LANG_AVAILABLE) runCatching { engine.language = Locale.getDefault() }

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                val offset = utteranceId?.substringAfter(':')?.toIntOrNull() ?: return
                mainHandler.post {
                    if (mine == turn && current.value != null) {
                        val from = (offset + start).coerceIn(0, text.length)
                        current.value = Reading(text, from, (offset + end).coerceIn(from, text.length))
                    }
                }
            }

            override fun onDone(utteranceId: String?) {
                mainHandler.post { if (mine == turn && utteranceId == lastPart) current.value = null }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                mainHandler.post {
                    if (mine == turn && current.value != null) {
                        current.value = null
                        onProblem()
                    }
                }
            }
        })

        var queue = TextToSpeech.QUEUE_FLUSH
        var failed = false
        for ((offset, part) in parts(text)) {
            lastPart = "$mine:$offset"
            if (engine.speak(part, queue, Bundle(), lastPart) != TextToSpeech.SUCCESS) failed = true
            queue = TextToSpeech.QUEUE_ADD
        }
        if (failed) {
            stop()
            onProblem()
        }
    }

    private fun guessLanguage(text: String): Locale? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val helper = context.getSystemService(TextClassificationManager::class.java)?.textClassifier ?: return null
            val found = helper.detectLanguage(TextLanguage.Request.Builder(text.take(600)).build())
            if (found.localeHypothesisCount == 0) return null
            val best = found.getLocale(0)
            if (found.getConfidenceScore(best) >= 0.6f) best.toLocale() else null
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        private const val TAG = "AnswerReader"
        private const val MOST_LETTERS = 3_000

        /** A very long text goes to the voice in parts that end at a space. Each part knows where it starts. */
        fun parts(text: String, most: Int = MOST_LETTERS): List<Pair<Int, String>> {
            val out = ArrayList<Pair<Int, String>>()
            var at = 0
            while (at < text.length) {
                var end = (at + most).coerceAtMost(text.length)
                if (end < text.length) {
                    val space = text.lastIndexOfAny(charArrayOf('\n', '.', ' '), end - 1)
                    if (space > at) end = space + 1
                }
                out.add(at to text.substring(at, end))
                at = end
            }
            return out
        }
    }
}
