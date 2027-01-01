package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.princeniithompson.rapcha.data.ApiUsageRepository
import com.princeniithompson.rapcha.service.FloatingBubbleManager
import com.princeniithompson.rapcha.service.FloatingBubbleService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Socket

/**
 * When the signal is back, Rapcha retries the LAST failed talk by itself.
 *
 * - Only the talk that just failed. Older talks wait until the user picks one, which saves the
 *   small daily number of offline uses.
 * - It stops when only 3 offline uses are left for the day.
 * - It never types anything by itself. When it works, the user sees Paste.
 * - It is light: a few tiny connection checks (no audio, no key), then it ends.
 */
internal object FailedDictationAutoRetry {
    private const val TAG = "FailedDictationAuto"
    private const val HOST = "generativelanguage.googleapis.com"

    /** How long to wait before each check, when the phone does not tell us about a change. */
    private val WAITS_MS = longArrayOf(
        10_000L, 15_000L, 25_000L, 40_000L, 60_000L, 90_000L, 120_000L, 180_000L, 240_000L
    )
    private const val MIN_GAP_MS = 8_000L
    private const val MAX_CHECKS = 14
    private const val MAX_TRIES = 2
    private const val MAX_AGE_MS = 30L * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    /** The user cleared the box away, so nothing may pop up again until a new talk fails. */
    @Volatile
    private var quiet = false

    @Synchronized
    fun onTalkFailed(context: Context, talkId: String) {
        val app = context.applicationContext
        quiet = false
        job?.cancel()
        job = scope.launch { watch(app, talkId) }
    }

    /** The user cleared the box away. The talk waits on Home and nothing comes back by itself. */
    fun keepQuiet() {
        quiet = true
    }

    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun watch(app: Context, talkId: String) {
        val wake = Channel<Unit>(Channel.CONFLATED)
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var wasValid = false
            private var lastUpKbps = 0

            override fun onAvailable(network: Network) {
                wake.trySend(Unit)
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val valid = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                val up = caps.linkUpstreamBandwidthKbps
                val better = (valid && !wasValid) || (lastUpKbps > 0 && up >= lastUpKbps * 2)
                wasValid = valid
                lastUpKbps = up
                if (better) wake.trySend(Unit)
            }
        }
        val registered = runCatching { cm?.registerDefaultNetworkCallback(callback) }.isSuccess && cm != null
        try {
            var step = 0
            var checks = 0
            var tries = 0
            while (checks < MAX_CHECKS && tries < MAX_TRIES) {
                val woken = withTimeoutOrNull(WAITS_MS[step.coerceAtMost(WAITS_MS.lastIndex)]) {
                    wake.receive()
                } != null
                if (woken) {
                    delay(MIN_GAP_MS)
                    wake.tryReceive()
                } else {
                    step++
                }

                val talk = FailedDictationRetryManager.talkById(talkId) ?: return
                if (quiet) return
                if (System.currentTimeMillis() - talk.createdAtMs > MAX_AGE_MS) return
                if (!isGoodMoment(app)) continue

                checks++
                if (!connectionIsGood()) continue
                if (quiet) return

                tries++
                val result = withContext(Dispatchers.Main) {
                    FailedDictationRetryManager.retryPending(
                        context = app,
                        triggerSource = "auto",
                        showToast = false,
                        id = talkId,
                        copy = false
                    )
                }
                Log.i(TAG, "Automatic retry $tries: ${result.javaClass.simpleName}")
                if (result is FailedDictationRetryManager.RetryResult.Success) {
                    withContext(Dispatchers.Main) {
                        if (!quiet) FloatingBubbleService.instance?.showDictationRetryReady(talkId)
                    }
                    return
                }
                if (FailedDictationRetryManager.hasNoWords(result)) {
                    // Google answered: no words in it. Trying again would cost a use for nothing.
                    if (FailedDictationRetryManager.wasOnlyNoise(talk, result)) {
                        FailedDictationRetryManager.removeTalk(app, talkId)
                    }
                    return
                }
            }
        } finally {
            if (registered) runCatching { cm?.unregisterNetworkCallback(callback) }
        }
    }

    /** Not while the user talks or plays sideways, not with the screen off, and not with the last few daily uses. */
    private fun isGoodMoment(app: Context): Boolean {
        val service = FloatingBubbleService.instance ?: return false
        if (service.isBubbleSessionActive()) return false
        // A game or a video: nothing may pop up there. The talk waits until the phone is upright or the keyboard opens.
        if (!FloatingBubbleManager.mayRestOnScreen() && !FloatingBubbleManager.isKeyboardVisible.value) return false
        if (FailedDictationRetryManager.isRetrying.value) return false
        val power = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (power?.isInteractive == false) return false
        return !FloatingDictationSessionManager.shouldProtectOfflineQuotaForRecheck(
            ApiUsageRepository.usage.value
        )
    }

    /** Opens and closes one connection. Sends no audio and no key, and uses no quota. */
    private suspend fun connectionIsGood(): Boolean = withContext(Dispatchers.IO) {
        val start = SystemClock.elapsedRealtime()
        val opened = runCatching {
            Socket().use { it.connect(InetSocketAddress(HOST, 443), 2_500) }
        }.isSuccess
        opened && SystemClock.elapsedRealtime() - start < 3_000L
    }
}
