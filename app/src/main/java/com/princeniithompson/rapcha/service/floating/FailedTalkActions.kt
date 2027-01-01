package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Runs the Retry buttons of the pill, the list and the Home card. All three show the same state.
 * Talks are typed one after the other, never at the same time.
 */
object FailedTalkRunner {
    /** A short message under one talk, for example "No signal". */
    data class Problem(val talkId: String, val words: String)

    private const val PROBLEM_MS = 1_700L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val oneAtATime = Mutex()

    /** Talks without words that go away in a moment. Used only on the main thread. */
    private val leaving = mutableSetOf<String>()

    private val _busy = MutableStateFlow<Set<String>>(emptySet())
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

    private val _problem = MutableStateFlow<Problem?>(null)
    val problem: StateFlow<Problem?> = _problem.asStateFlow()

    private val _allRunning = MutableStateFlow(false)
    val allRunning: StateFlow<Boolean> = _allRunning.asStateFlow()

    fun retry(context: Context, talkId: String, source: String, copy: Boolean) {
        if (talkId in _busy.value) return
        val app = context.applicationContext
        scope.launch { runOne(app, talkId, source, copy) }
    }

    /** Oldest first, one by one. Stops at the first problem, and nothing gets lost. */
    fun retryAll(context: Context, source: String) {
        if (_allRunning.value) return
        val app = context.applicationContext
        _allRunning.value = true
        scope.launch {
            try {
                for (id in FailedDictationRetryManager.talks.value.map { it.id }.reversed()) {
                    if (FailedDictationRetryManager.talkById(id) == null || id in _busy.value) continue
                    if (!runOne(app, id, source, copy = false) && !wentAway(id)) break
                }
            } finally {
                _allRunning.value = false
            }
        }
    }

    /** A talk without words goes away by itself. That is no reason to stop the others. */
    private suspend fun wentAway(talkId: String): Boolean {
        if (talkId !in leaving) return false
        FailedDictationRetryManager.talks.first { list -> list.none { it.id == talkId } }
        return true
    }

    private suspend fun runOne(app: Context, talkId: String, source: String, copy: Boolean): Boolean {
        if (talkId in leaving) return false
        val talk = FailedDictationRetryManager.talkById(talkId)
        _busy.update { it + talkId }
        val result = try {
            oneAtATime.withLock {
                // An automatic retry may be running already. Wait for it.
                FailedDictationRetryManager.isRetrying.first { !it }
                if (FailedDictationRetryManager.typed.value.containsKey(talkId)) return true
                FailedDictationRetryManager.retryPending(
                    context = app,
                    triggerSource = source,
                    showToast = false,
                    id = talkId,
                    copy = copy
                )
            }
        } finally {
            _busy.update { it - talkId }
        }
        if (result is FailedDictationRetryManager.RetryResult.Success) return true
        val words = wordsFor(result) ?: return false
        val problem = Problem(talkId, words)
        _problem.value = problem
        val onlyNoise = FailedDictationRetryManager.wasOnlyNoise(talk, result)
        if (onlyNoise) leaving += talkId
        scope.launch {
            delay(PROBLEM_MS)
            // First the user reads "No words", then the talk goes away by itself.
            if (onlyNoise) {
                FailedDictationRetryManager.removeTalk(app, talkId)
                leaving -= talkId
            }
            _problem.compareAndSet(problem, null)
        }
        return false
    }

    internal fun wordsFor(result: FailedDictationRetryManager.RetryResult): String? = when (result) {
        is FailedDictationRetryManager.RetryResult.Success -> null
        FailedDictationRetryManager.RetryResult.NoPending -> null
        FailedDictationRetryManager.RetryResult.AlreadyRunning -> null
        FailedDictationRetryManager.RetryResult.NoInternet -> "No signal"
        FailedDictationRetryManager.RetryResult.MissingApiKey -> "No key"
        is FailedDictationRetryManager.RetryResult.Failed -> when (result.httpCode) {
            0 -> "No signal"
            in 200..299 -> "No words"
            400, 401, 403 -> "Check key"
            429 -> "Limit reached"
            else -> "Try again"
        }
    }
}

/** Delete with Undo. The talk is gone from the list at once. Its sound is deleted a moment later. */
object FailedTalkTrash {
    /** A little longer than the message with the Undo button stays on the screen. */
    private const val KEEP_MS = 9_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun delete(context: Context, talk: FailedDictationRetryManager.PendingRetryDictation): Boolean {
        if (FailedTalkPlayer.playingId.value == talk.id) FailedTalkPlayer.stop()
        if (!FailedDictationRetryManager.takeOut(context, talk.id)) return false
        scope.launch {
            delay(KEEP_MS)
            FailedDictationRetryManager.dropSound(talk)
        }
        return true
    }

    fun undo(context: Context, talk: FailedDictationRetryManager.PendingRetryDictation) {
        FailedDictationRetryManager.putBack(context, talk)
    }
}

/** Plays a saved talk, so the user can hear which one it is. Call from the main thread. */
object FailedTalkPlayer {
    private const val TAG = "FailedTalkPlayer"
    private var player: MediaPlayer? = null

    private val _playingId = MutableStateFlow<String?>(null)
    val playingId: StateFlow<String?> = _playingId.asStateFlow()

    fun toggle(talk: FailedDictationRetryManager.PendingRetryDictation) {
        if (_playingId.value == talk.id) stop() else play(talk)
    }

    private fun play(talk: FailedDictationRetryManager.PendingRetryDictation) {
        stop()
        val next = MediaPlayer()
        player = next
        try {
            next.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            next.setDataSource(talk.filePath)
            next.setOnPreparedListener { if (player === it) it.start() }
            next.setOnCompletionListener { if (player === it) stop() }
            next.setOnErrorListener { failed, _, _ ->
                if (player === failed) stop()
                true
            }
            _playingId.value = talk.id
            next.prepareAsync()
        } catch (t: Throwable) {
            Log.w(TAG, "Could not play the saved talk", t)
            stop()
        }
    }

    fun stop() {
        val old = player
        player = null
        _playingId.value = null
        if (old != null) {
            runCatching { old.release() }
        }
    }
}
