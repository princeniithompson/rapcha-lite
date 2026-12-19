package com.princeniithompson.rapcha.diagnostics

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Lightweight, read-only per-talk internet & reconnect tracker.
 *
 * Observes OS connectivity drops/returns, airplane mode toggles, optional 5G NSA display info
 * (when permitted), and WebSocket reconnect lifecycle events during a single dictation session.
 * Never alters dictation behavior, never records voice or text, and keeps event storage strictly
 * bounded (`MAX_EVENTS_PER_SESSION`) so logs stay small.
 */
class SessionNetworkTracker(
    private val context: Context,
    private val wallClockMs: () -> Long = { System.currentTimeMillis() },
    private val elapsedClockMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val registerSystemListeners: Boolean = true
) {
    companion object {
        const val MAX_EVENTS_PER_SESSION = 120
        const val MAX_EVENT_LEN = 72

        private val backgroundExecutor: Executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "rapcha-net-observer").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY + 1
            }
        }
    }

    data class Summary(
        val dropCount: Int = 0,
        val returnCount: Int = 0,
        val airplaneEvents: Int = 0,
        val offlineMs: Long = 0L,
        val reconnectAttempts: Int = 0,
        val reconnectSuccesses: Int = 0,
        val reconnectFailures: Int = 0,
        val events: List<String> = emptyList(),
        val overflowCount: Int = 0
    ) {
        val hasNotableActivity: Boolean
            get() = dropCount > 0 ||
                returnCount > 0 ||
                airplaneEvents > 0 ||
                offlineMs > 0L ||
                reconnectAttempts > 0 ||
                reconnectSuccesses > 0 ||
                reconnectFailures > 0 ||
                events.isNotEmpty()
    }

    private val lock = Any()
    private val appContext = context.applicationContext
    private var started = false
    private var finished = false

    private var defaultNetworkCallback: ConnectivityManager.NetworkCallback? = null
    private var airplaneReceiver: BroadcastReceiver? = null
    private var telephonyCallback: Any? = null

    @Volatile
    var is5gOverrideActive: Boolean = false
        private set

    private var isOnline: Boolean = true
    private var isAirplaneOn: Boolean = false
    private var currentTransport: String = DeviceDiagnosticsCollector.UNKNOWN
    private var offlineStartedAtElapsedMs: Long = -1L
    private var accumulatedOfflineMs: Long = 0L

    private var dropCount: Int = 0
    private var returnCount: Int = 0
    private var airplaneEvents: Int = 0
    private var reconnectAttempts: Int = 0
    private var reconnectSuccesses: Int = 0
    private var reconnectFailures: Int = 0
    private val events = ArrayList<String>(MAX_EVENTS_PER_SESSION)
    private var overflowCount: Int = 0
    private var lastReconnectDetailIdx: Int = -1
    private var lastReconnectDetailTs: String = ""
    private var lastReconnectDetailReplaySec: Double = 0.0
    private var lastReconnectDetailFrozen: Boolean = false
    private var lastReconnectDetailDedupWords: Int = 0

    fun start(initialSnapshot: DeviceDiagnosticsCollector.NetworkSnapshot? = null) {
        synchronized(lock) {
            if (started || finished) return
            started = true
            val snap = initialSnapshot ?: runCatching {
                DeviceDiagnosticsCollector.captureNetwork(appContext, is5gOverrideActive)
            }.getOrElse { DeviceDiagnosticsCollector.NetworkSnapshot() }

            currentTransport = snap.transport
            isAirplaneOn = snap.airplaneMode == "yes"
            isOnline = snap.internetWorking == "yes" ||
                (snap.internetWorking == DeviceDiagnosticsCollector.UNKNOWN &&
                    snap.transport != "none" && snap.transport != DeviceDiagnosticsCollector.UNKNOWN)

            if (!isOnline) {
                offlineStartedAtElapsedMs = elapsedClockMs()
                val reason = if (isAirplaneOn) "airplane_start" else "offline_start"
                appendEventLocked(reason)
            }
        }
        if (registerSystemListeners) {
            registerDefaultNetworkObserver()
            registerAirplaneModeReceiver()
            registerDisplayInfoObserverIfAllowed()
        }
    }

    fun onAirplaneModeChanged(enabled: Boolean) {
        synchronized(lock) {
            if (!started || finished) return
            if (enabled == isAirplaneOn) return
            isAirplaneOn = enabled
            airplaneEvents += 1
            if (enabled) {
                appendEventLocked("airplane_on")
                if (isOnline) {
                    isOnline = false
                    currentTransport = "none"
                    dropCount += 1
                    offlineStartedAtElapsedMs = elapsedClockMs()
                    appendEventLocked("drop(airplane)")
                }
            } else {
                appendEventLocked("airplane_off")
            }
        }
    }

    fun onNetworkLost() {
        synchronized(lock) {
            if (!started || finished) return
            currentTransport = "none"
            if (isOnline) {
                isOnline = false
                dropCount += 1
                offlineStartedAtElapsedMs = elapsedClockMs()
                val reason = if (isAirplaneOn) "airplane" else "net_lost"
                appendEventLocked("drop($reason)")
            }
        }
    }

    fun onNetworkStateObserved(
        hasInternet: Boolean,
        validated: Boolean,
        transport: String,
        cellularGen: String? = null
    ) {
        synchronized(lock) {
            if (!started || finished) return
            val workingNow = hasInternet && validated
            val nowElapsed = elapsedClockMs()
            if (!workingNow) {
                val prevTransport = currentTransport
                currentTransport = transport
                if (isOnline) {
                    isOnline = false
                    dropCount += 1
                    offlineStartedAtElapsedMs = nowElapsed
                    val reason = when {
                        isAirplaneOn -> "airplane"
                        !hasInternet -> "no_inet"
                        else -> "unvalidated"
                    }
                    val detail = if (prevTransport != "none" && prevTransport != DeviceDiagnosticsCollector.UNKNOWN) {
                        "$reason,$prevTransport"
                    } else {
                        reason
                    }
                    appendEventLocked("drop($detail)")
                }
                return
            }

            // Internet is working now.
            val netLabel = buildNetLabel(transport, cellularGen)
            if (!isOnline) {
                isOnline = true
                returnCount += 1
                val outageMs = closeOfflineIntervalLocked(nowElapsed)
                currentTransport = transport
                val suffix = if (outageMs > 0L) ",+${outageMs}ms" else ""
                appendEventLocked("back($netLabel$suffix)")
            } else if (currentTransport != DeviceDiagnosticsCollector.UNKNOWN &&
                currentTransport != "none" &&
                transport != currentTransport
            ) {
                val prev = currentTransport
                currentTransport = transport
                appendEventLocked("switch($prev->$netLabel)")
            } else {
                currentTransport = transport
            }
        }
    }

    fun onSocketDropped(reasonTag: String) {
        synchronized(lock) {
            if (!started || finished) return
            val safeReason = sanitizeToken(reasonTag, 24)
            appendEventLocked("sock_drop($safeReason)")
        }
    }

    fun onReconnectStarted(attempt: Int, trigger: String) {
        synchronized(lock) {
            if (!started || finished) return
            reconnectAttempts += 1
            val safeTrigger = sanitizeToken(trigger, 16)
            appendEventLocked("reconn_try(#$attempt,$safeTrigger)")
        }
    }

    fun onReconnectSucceeded(connectMs: Long) {
        synchronized(lock) {
            if (!started || finished) return
            reconnectSuccesses += 1
            val msLabel = if (connectMs >= 0L) "${connectMs}ms" else DeviceDiagnosticsCollector.UNKNOWN
            appendEventLocked("reconn_ok($msLabel)")
        }
    }

    fun onReconnectFailed(reasonTag: String) {
        synchronized(lock) {
            if (!started || finished) return
            reconnectFailures += 1
            val safeReason = sanitizeToken(reasonTag, 20)
            appendEventLocked("reconn_fail($safeReason)")
        }
    }

    /**
     * Logs per-reconnect recovery details (replayed seconds, overlap words removed, and whether
     * an open preview piece was frozen early). Strictly numbers/flags — never dictated text.
     */
    fun onReconnectDetail(replaySec: Double, dedupWords: Int, frozen: Boolean) {
        synchronized(lock) {
            if (!started || finished) return
            val safeReplay = replaySec.coerceAtLeast(0.0)
            val safeDedup = dedupWords.coerceAtLeast(0)
            val ts = formatEventTime(wallClockMs())
            val action = formatReconnectDetailAction(safeReplay, safeDedup, frozen)
            if (events.size >= MAX_EVENTS_PER_SESSION) {
                overflowCount += 1
                lastReconnectDetailIdx = -1
                return
            }
            val entry = "$ts $action".take(MAX_EVENT_LEN)
            lastReconnectDetailIdx = events.size
            lastReconnectDetailTs = ts
            lastReconnectDetailReplaySec = safeReplay
            lastReconnectDetailFrozen = frozen
            lastReconnectDetailDedupWords = safeDedup
            events.add(entry)
        }
    }

    /**
     * Updates the most recent `reconn_detail(...)` entry in-place once the post-reconnect seam
     * join reports how many overlap words were removed.
     */
    fun updateLastReconnectDedup(dedupWords: Int) {
        synchronized(lock) {
            if (!started || finished) return
            val idx = lastReconnectDetailIdx
            if (idx < 0 || idx >= events.size) return
            val updatedDedup = (lastReconnectDetailDedupWords + dedupWords.coerceAtLeast(0))
            lastReconnectDetailDedupWords = updatedDedup
            val action = formatReconnectDetailAction(
                lastReconnectDetailReplaySec,
                updatedDedup,
                lastReconnectDetailFrozen
            )
            events[idx] = "$lastReconnectDetailTs $action".take(MAX_EVENT_LEN)
        }
    }

    private fun formatReconnectDetailAction(replaySec: Double, dedupWords: Int, frozen: Boolean): String {
        val replayStr = String.format(Locale.US, "%.1fs", replaySec)
        val frozenStr = if (frozen) "yes" else "no"
        return "reconn_detail(replay=$replayStr,dedup=${dedupWords}w,frozen=$frozenStr)"
    }

    fun finishAndSnapshot(): Summary {
        val summary = synchronized(lock) {
            if (!finished) {
                finished = true
                if (!isOnline && offlineStartedAtElapsedMs >= 0L) {
                    closeOfflineIntervalLocked(elapsedClockMs())
                }
            }
            Summary(
                dropCount = dropCount,
                returnCount = returnCount,
                airplaneEvents = airplaneEvents,
                offlineMs = accumulatedOfflineMs.coerceAtLeast(0L),
                reconnectAttempts = reconnectAttempts,
                reconnectSuccesses = reconnectSuccesses,
                reconnectFailures = reconnectFailures,
                events = events.toList(),
                overflowCount = overflowCount
            )
        }
        unregisterAllListeners()
        return summary
    }

    private fun closeOfflineIntervalLocked(nowElapsed: Long): Long {
        val start = offlineStartedAtElapsedMs
        if (start < 0L) return 0L
        offlineStartedAtElapsedMs = -1L
        val delta = (nowElapsed - start).coerceAtLeast(0L)
        accumulatedOfflineMs += delta
        return delta
    }

    private fun appendEventLocked(action: String) {
        if (events.size >= MAX_EVENTS_PER_SESSION) {
            overflowCount += 1
            return
        }
        val ts = formatEventTime(wallClockMs())
        val entry = "$ts $action".take(MAX_EVENT_LEN)
        events.add(entry)
    }

    private fun formatEventTime(epochMs: Long): String {
        return try {
            SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(epochMs))
        } catch (_: Throwable) {
            "00:00:00"
        }
    }

    private fun buildNetLabel(transport: String, cellularGen: String?): String {
        val cleanTransport = transport.ifBlank { DeviceDiagnosticsCollector.UNKNOWN }
        return if (cleanTransport == "mobile" &&
            !cellularGen.isNullOrBlank() &&
            cellularGen != DeviceDiagnosticsCollector.UNKNOWN &&
            cellularGen != "none"
        ) {
            "$cleanTransport/$cellularGen"
        } else {
            cleanTransport
        }
    }

    private fun sanitizeToken(raw: String?, maxLen: Int): String {
        if (raw.isNullOrBlank()) return DeviceDiagnosticsCollector.UNKNOWN
        val cleaned = buildString {
            for (ch in raw.trim()) {
                if (ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == '.' || ch == '/' || ch == '#') {
                    append(ch)
                } else if (ch == ' ') {
                    append('_')
                }
                if (length >= maxLen) break
            }
        }
        return cleaned.ifBlank { DeviceDiagnosticsCollector.UNKNOWN }
    }

    private fun registerDefaultNetworkObserver() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
                    if (caps != null) {
                        val transport = DeviceDiagnosticsCollector.resolveTransport(caps)
                        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        val cellGen = if (transport == "mobile") {
                            DeviceDiagnosticsCollector.captureCellularGen(appContext, is5gOverrideActive)
                        } else {
                            null
                        }
                        onNetworkStateObserved(hasInternet, validated, transport, cellGen)
                    }
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    val transport = DeviceDiagnosticsCollector.resolveTransport(networkCapabilities)
                    val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    val validated = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    val cellGen = if (transport == "mobile") {
                        DeviceDiagnosticsCollector.captureCellularGen(appContext, is5gOverrideActive)
                    } else {
                        null
                    }
                    onNetworkStateObserved(hasInternet, validated, transport, cellGen)
                }

                override fun onLost(network: Network) {
                    // Check if another active validated network immediately took over (e.g. Wi-Fi -> mobile handover).
                    val currentActive = runCatching { cm.activeNetwork }.getOrNull()
                    val activeCaps = currentActive?.let { runCatching { cm.getNetworkCapabilities(it) }.getOrNull() }
                    if (activeCaps != null &&
                        activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    ) {
                        val transport = DeviceDiagnosticsCollector.resolveTransport(activeCaps)
                        val cellGen = if (transport == "mobile") {
                            DeviceDiagnosticsCollector.captureCellularGen(appContext, is5gOverrideActive)
                        } else {
                            null
                        }
                        onNetworkStateObserved(
                            hasInternet = true,
                            validated = true,
                            transport = transport,
                            cellularGen = cellGen
                        )
                    } else {
                        onNetworkLost()
                    }
                }
            }
            cm.registerDefaultNetworkCallback(callback)
            defaultNetworkCallback = callback
        } catch (_: Throwable) {
        }
    }

    private fun registerAirplaneModeReceiver() {
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action != Intent.ACTION_AIRPLANE_MODE_CHANGED) return
                    val state = if (intent.hasExtra("state")) {
                        intent.getBooleanExtra("state", false)
                    } else {
                        DeviceDiagnosticsCollector.isAirplaneModeOn(appContext) ?: return
                    }
                    onAirplaneModeChanged(state)
                }
            }
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(Intent.ACTION_AIRPLANE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            airplaneReceiver = receiver
        } catch (_: Throwable) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerDisplayInfoObserverIfAllowed() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (!DeviceDiagnosticsCollector.hasCellularTypePermission(appContext)) return
        try {
            val tm = appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                ?: return
            val callback = object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
                override fun onDisplayInfoChanged(telephonyDisplayInfo: TelephonyDisplayInfo) {
                    val overrideType = telephonyDisplayInfo.overrideNetworkType
                    is5gOverrideActive = overrideType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA ||
                        overrideType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            overrideType == @Suppress("DEPRECATION") TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE)
                }
            }
            tm.registerTelephonyCallback(backgroundExecutor, callback)
            telephonyCallback = callback
        } catch (_: SecurityException) {
            is5gOverrideActive = false
        } catch (_: Throwable) {
            is5gOverrideActive = false
        }
    }

    private fun unregisterAllListeners() {
        val cb = defaultNetworkCallback
        defaultNetworkCallback = null
        if (cb != null) {
            try {
                val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                cm?.unregisterNetworkCallback(cb)
            } catch (_: Throwable) {
            }
        }

        val recv = airplaneReceiver
        airplaneReceiver = null
        if (recv != null) {
            try {
                appContext.unregisterReceiver(recv)
            } catch (_: Throwable) {
            }
        }

        val telCb = telephonyCallback
        telephonyCallback = null
        if (telCb != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val tm = appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                if (telCb is TelephonyCallback) {
                    tm?.unregisterTelephonyCallback(telCb)
                }
            } catch (_: Throwable) {
            }
        }
    }
}
