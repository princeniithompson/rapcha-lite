package com.princeniithompson.rapcha.service.floating

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log

/**
 * When does the ring show? Every rule lives here, in plain Kotlin, so a test can check each case.
 *
 * - "Hide in landscape": sideways the ring does not rest on the screen (games, videos). The keyboard still brings it.
 * - "Hide when internet is off": the ring does not come. But a ring that is already here stays, and a talk never stops.
 */
internal object RingRules {

    /** May the ring rest on the screen without a keyboard? "Always on" takes a break when the phone is sideways. */
    fun mayRest(sideways: Boolean, hideSideways: Boolean): Boolean = !(sideways && hideSideways)

    /** No internet can stop the ring from coming. It can never take it away. */
    fun mayCome(internetOff: Boolean, hideWhenOff: Boolean, isHere: Boolean, busy: Boolean): Boolean =
        busy || isHere || !(internetOff && hideWhenOff)

    /** [busy] = talking, writing the text, or a module is open. [isHere] = the ring is on the screen now. */
    fun shouldShow(
        busy: Boolean,
        keyboard: Boolean,
        alwaysOn: Boolean,
        needsRepair: Boolean,
        sideways: Boolean,
        hideSideways: Boolean,
        internetOff: Boolean,
        hideWhenOff: Boolean,
        isHere: Boolean
    ): Boolean {
        val wanted = busy || keyboard || ((alwaysOn || needsRepair) && mayRest(sideways, hideSideways))
        return wanted && mayCome(internetOff, hideWhenOff, isHere, busy)
    }

    /** The screen goes off. A ring without internet goes with it, and waits for internet. */
    fun leavesWithTheScreen(internetOff: Boolean, hideWhenOff: Boolean, busy: Boolean): Boolean =
        internetOff && hideWhenOff && !busy
}

/** Sideways the screen is low, so the ring moves up. Upright again, it goes back to where the user left it. */
internal class UprightHeight {
    private var y: Int? = null

    /** Call it when the phone was turned. Returns the height to go back to, or null. */
    fun turned(sideways: Boolean, savedY: Int): Int? {
        val before = y
        y = if (sideways) savedY else null
        return if (sideways) null else before
    }
}

/**
 * Knows if the phone has a connection: mobile data or Wi-Fi, also a weak one. Android calls us, so it costs no battery.
 * A VPN alone is not a connection, because it can stay "on" while mobile data is off.
 */
internal class InternetWatch(context: Context, private val onChange: (off: Boolean) -> Unit) {

    private val manager = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val connected = HashSet<Network>()
    private var watching = false

    @Volatile
    private var lastNewsAt = 0L

    @Volatile
    var isOff = false
        private set

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = changed(network, on = true)
        override fun onLost(network: Network) = changed(network, on = false)
    }

    fun start() {
        val cm = manager ?: return
        if (watching) return
        isOff = !hasConnection(cm, unclearCounts = true)
        // The request already leaves out VPNs. It only listens, it never switches anything on.
        val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        watching = runCatching { cm.registerNetworkCallback(request, callback) }
            .onFailure { Log.w(TAG, "Cannot watch the internet: ${it.javaClass.simpleName}") }
            .isSuccess
        // Without news from Android the ring must never stay hidden by mistake.
        if (!watching) isOff = false
    }

    fun stop() {
        if (!watching) return
        watching = false
        runCatching { manager?.unregisterNetworkCallback(callback) }
        mainHandler.removeCallbacks(tell)
        synchronized(connected) { connected.clear() }
    }

    /**
     * The ring wants to come and we think the internet is off. Ask Android one more time, so a missed message can never
     * keep the ring away. Right after a change the messages are fresher than this answer.
     */
    fun isReallyOff(): Boolean {
        if (!isOff) return false
        val cm = manager ?: return false
        if (SystemClock.elapsedRealtime() - lastNewsAt < FRESH_MS) return true
        if (!hasConnection(cm, unclearCounts = false)) return true
        set(off = false)
        return false
    }

    private fun changed(network: Network, on: Boolean) {
        synchronized(connected) { if (on) connected += network else connected -= network }
        lastNewsAt = SystemClock.elapsedRealtime()
        mainHandler.removeCallbacks(tell)
        mainHandler.post(tell)
    }

    private val tell = Runnable { if (watching) set(off = synchronized(connected) { connected.isEmpty() }) }

    private fun set(off: Boolean) {
        if (isOff == off) return
        isOff = off
        onChange(off)
    }

    @Suppress("DEPRECATION") // The only question that also sees Wi-Fi and mobile data behind a VPN.
    private fun hasConnection(cm: ConnectivityManager, unclearCounts: Boolean): Boolean = runCatching {
        cm.allNetworks.any { network ->
            val can = cm.getNetworkCapabilities(network) ?: return@any unclearCounts
            can.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                can.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        }
    }.getOrDefault(true)

    companion object {
        private const val TAG = "InternetWatch"
        private const val FRESH_MS = 2_000L

        /** Android's own small page with the switches for mobile data and Wi-Fi. */
        fun switchPage(): Intent = Intent(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY
            else Settings.ACTION_WIRELESS_SETTINGS
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun openSwitchPage(context: Context) {
            runCatching { context.startActivity(switchPage()) }.onFailure {
                runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
        }
    }
}
