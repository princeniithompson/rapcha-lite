package com.princeniithompson.rapcha.diagnostics

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.telephony.CellInfo
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.princeniithompson.rapcha.BuildConfig
import java.util.Locale

/**
 * Read-only, crash-proof device, network, and thermal diagnostics collector.
 * Never guesses missing values: anything unavailable or disallowed by the OS is returned as
 * null or "unknown". Never touches microphone audio or dictated text.
 */
object DeviceDiagnosticsCollector {
    const val UNKNOWN = "unknown"
    /** 16 kHz * 16-bit mono PCM = 32,000 bytes/sec = 32 bytes/ms. */
    const val PCM_BYTES_PER_MS = 32L

    val currentAppVersionLabel: String
        get() = "${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE})"

    data class NetworkSnapshot(
        /** "wifi", "mobile", "ethernet", "other", "none", or "unknown". */
        val transport: String = UNKNOWN,
        /** Signal strength in dBm when provided by OS, else null ("unknown"). */
        val signalStrengthDbm: Int? = null,
        /** Signal bars in 0..4 when provided/allowed by OS, else null ("unknown"). */
        val signalBars: Int? = null,
        /** Cellular generation ("2G", "3G", "4G", "5G") when on mobile and allowed, else "none" or "unknown". */
        val cellularGen: String = UNKNOWN,
        /** Android OS estimated link upstream bandwidth in kbps (>0), else null ("unknown"). */
        val estUpKbps: Int? = null,
        /** Android OS estimated link downstream bandwidth in kbps (>0), else null ("unknown"). */
        val estDownKbps: Int? = null,
        /** "yes", "no", or "unknown" based on OS network validation. */
        val internetWorking: String = UNKNOWN,
        /** "yes", "no", or "unknown" based on Settings.Global.AIRPLANE_MODE_ON. */
        val airplaneMode: String = UNKNOWN
    )

    data class ThermalBatterySnapshot(
        /** PowerManager thermal status ("none", "light", "moderate", "severe", "critical", "emergency", "shutdown", or "unknown"). */
        val thermalStatus: String = UNKNOWN,
        /** Battery temperature in degrees Celsius, or null ("unknown"). */
        val batteryTempC: Float? = null,
        /** Battery percentage 0..100, or null ("unknown"). */
        val batteryPct: Int? = null,
        /** "yes", "no", or "unknown". */
        val charging: String = UNKNOWN
    )

    /** Optional test hooks for deterministic Robolectric verification. */
    internal var networkSnapshotProvider: ((Context) -> NetworkSnapshot)? = null
    internal var thermalBatteryProvider: ((Context) -> ThermalBatterySnapshot)? = null

    fun isAirplaneModeOn(context: Context): Boolean? {
        return try {
            val raw = Settings.Global.getInt(
                context.applicationContext.contentResolver,
                Settings.Global.AIRPLANE_MODE_ON,
                -1
            )
            when (raw) {
                1 -> true
                0 -> false
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun airplaneModeLabel(context: Context): String = when (isAirplaneModeOn(context)) {
        true -> "yes"
        false -> "no"
        null -> UNKNOWN
    }

    fun captureNetwork(context: Context, is5gOverrideActive: Boolean = false): NetworkSnapshot {
        networkSnapshotProvider?.let { return it(context) }
        val appContext = context.applicationContext
        val airplane = airplaneModeLabel(appContext)
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return NetworkSnapshot(airplaneMode = airplane)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = cm.activeNetwork
                    ?: return NetworkSnapshot(
                        transport = "none",
                        signalStrengthDbm = null,
                        signalBars = null,
                        cellularGen = "none",
                        estUpKbps = null,
                        estDownKbps = null,
                        internetWorking = "no",
                        airplaneMode = airplane
                    )
                val caps = cm.getNetworkCapabilities(network)
                    ?: return NetworkSnapshot(
                        transport = UNKNOWN,
                        signalStrengthDbm = null,
                        signalBars = null,
                        cellularGen = UNKNOWN,
                        estUpKbps = null,
                        estDownKbps = null,
                        internetWorking = UNKNOWN,
                        airplaneMode = airplane
                    )

                val transport = resolveTransport(caps)
                var signalDbm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val raw = caps.signalStrength
                    if (raw != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED &&
                        raw != Int.MIN_VALUE &&
                        raw in -150..-1
                    ) {
                        raw
                    } else {
                        null
                    }
                } else {
                    null
                }

                var signalBars: Int? = null
                var cellularGen = "none"
                if (transport == "mobile") {
                    val (mobileBars, mobileDbm) = captureMobileSignal(appContext)
                    signalBars = mobileBars
                    if (signalDbm == null && mobileDbm != null) {
                        signalDbm = mobileDbm
                    }
                    cellularGen = captureCellularGen(appContext, is5gOverrideActive)
                } else if (transport == "wifi") {
                    signalBars = wifiDbmToBars(signalDbm)
                    cellularGen = "none"
                } else if (transport == UNKNOWN) {
                    cellularGen = UNKNOWN
                }

                val upKbps = caps.linkUpstreamBandwidthKbps.takeIf { it > 0 }
                val downKbps = caps.linkDownstreamBandwidthKbps.takeIf { it > 0 }

                val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                val internetWorking = if (hasInternet && validated) "yes" else "no"

                NetworkSnapshot(
                    transport = transport,
                    signalStrengthDbm = signalDbm,
                    signalBars = signalBars,
                    cellularGen = cellularGen,
                    estUpKbps = upKbps,
                    estDownKbps = downKbps,
                    internetWorking = internetWorking,
                    airplaneMode = airplane
                )
            } else {
                @Suppress("DEPRECATION")
                val info = cm.activeNetworkInfo
                if (info == null || !info.isConnected) {
                    NetworkSnapshot(
                        transport = "none",
                        cellularGen = "none",
                        internetWorking = "no",
                        airplaneMode = airplane
                    )
                } else {
                    @Suppress("DEPRECATION")
                    val transport = when (info.type) {
                        ConnectivityManager.TYPE_WIFI -> "wifi"
                        ConnectivityManager.TYPE_MOBILE -> "mobile"
                        ConnectivityManager.TYPE_ETHERNET -> "ethernet"
                        else -> "other"
                    }
                    val cellularGen = if (transport == "mobile") {
                        captureCellularGen(appContext, is5gOverrideActive)
                    } else {
                        "none"
                    }
                    NetworkSnapshot(
                        transport = transport,
                        cellularGen = cellularGen,
                        internetWorking = UNKNOWN,
                        airplaneMode = airplane
                    )
                }
            }
        } catch (_: Throwable) {
            NetworkSnapshot(airplaneMode = airplane)
        }
    }

    internal fun resolveTransport(caps: NetworkCapabilities): String = when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> "other"
        else -> "none"
    }

    internal fun wifiDbmToBars(dbm: Int?): Int? {
        if (dbm == null || dbm < -127 || dbm >= 0) return null
        return when {
            dbm >= -55 -> 4
            dbm >= -66 -> 3
            dbm >= -77 -> 2
            dbm >= -88 -> 1
            else -> 0
        }
    }

    internal fun hasCellularTypePermission(context: Context): Boolean {
        return try {
            val hasPhoneState = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_PHONE_STATE
            ) == PackageManager.PERMISSION_GRANTED
            if (hasPhoneState) return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_BASIC_PHONE_STATE
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                Build.VERSION.SDK_INT < Build.VERSION_CODES.R
            }
        } catch (_: Throwable) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    internal fun captureCellularGen(context: Context, is5gOverrideActive: Boolean = false): String {
        if (is5gOverrideActive) return "5G"
        if (!hasCellularTypePermission(context)) return UNKNOWN
        return try {
            val tm = context.applicationContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                ?: return UNKNOWN
            val rawType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                tm.dataNetworkType
            } else {
                @Suppress("DEPRECATION")
                tm.networkType
            }
            mapCellularGen(rawType, is5gOverrideActive)
        } catch (_: SecurityException) {
            UNKNOWN
        } catch (_: Throwable) {
            UNKNOWN
        }
    }

    internal fun mapCellularGen(networkType: Int, is5gOverride: Boolean = false): String {
        if (is5gOverride) return "5G"
        return when (networkType) {
            TelephonyManager.NETWORK_TYPE_NR -> "5G"
            TelephonyManager.NETWORK_TYPE_LTE,
            TelephonyManager.NETWORK_TYPE_IWLAN,
            19 /* NETWORK_TYPE_LTE_CA */ -> "4G"
            TelephonyManager.NETWORK_TYPE_UMTS,
            TelephonyManager.NETWORK_TYPE_EVDO_0,
            TelephonyManager.NETWORK_TYPE_EVDO_A,
            TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_EVDO_B,
            TelephonyManager.NETWORK_TYPE_EHRPD,
            TelephonyManager.NETWORK_TYPE_HSPAP,
            TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "3G"
            TelephonyManager.NETWORK_TYPE_GPRS,
            TelephonyManager.NETWORK_TYPE_EDGE,
            TelephonyManager.NETWORK_TYPE_CDMA,
            TelephonyManager.NETWORK_TYPE_1xRTT,
            TelephonyManager.NETWORK_TYPE_IDEN,
            TelephonyManager.NETWORK_TYPE_GSM -> "2G"
            else -> UNKNOWN
        }
    }

    private fun captureMobileSignal(context: Context): Pair<Int?, Int?> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null to null
        return try {
            val tm = context.applicationContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                ?: return null to null
            val strength = tm.signalStrength ?: return null to null
            val bars = strength.level.takeIf { it in 0..4 }
            val dbm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                strength.cellSignalStrengths
                    .asSequence()
                    .mapNotNull { cell ->
                        runCatching { cell.dbm }.getOrNull()
                    }
                    .firstOrNull { it != CellInfo.UNAVAILABLE && it in -150..-30 }
            } else {
                null
            }
            bars to dbm
        } catch (_: SecurityException) {
            null to null
        } catch (_: Throwable) {
            null to null
        }
    }

    fun captureThermalAndBattery(context: Context): ThermalBatterySnapshot {
        thermalBatteryProvider?.let { return it(context) }
        val appContext = context.applicationContext

        val thermalStatus = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
                when (pm?.currentThermalStatus) {
                    PowerManager.THERMAL_STATUS_NONE -> "none"
                    PowerManager.THERMAL_STATUS_LIGHT -> "light"
                    PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
                    PowerManager.THERMAL_STATUS_SEVERE -> "severe"
                    PowerManager.THERMAL_STATUS_CRITICAL -> "critical"
                    PowerManager.THERMAL_STATUS_EMERGENCY -> "emergency"
                    PowerManager.THERMAL_STATUS_SHUTDOWN -> "shutdown"
                    else -> UNKNOWN
                }
            } else {
                UNKNOWN
            }
        } catch (_: Throwable) {
            UNKNOWN
        }

        var tempC: Float? = null
        var batteryPct: Int? = null
        var charging: String = UNKNOWN

        try {
            val batteryIntent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (batteryIntent != null) {
                val rawTenths = batteryIntent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                if (rawTenths != Int.MIN_VALUE && rawTenths > -500 && rawTenths < 1500) {
                    tempC = rawTenths / 10f
                }

                val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) {
                    batteryPct = ((level * 100f) / scale.toFloat()).toInt().coerceIn(0, 100)
                }

                val status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val plugged = batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
                charging = when {
                    status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL ||
                        plugged > 0 -> "yes"
                    status == BatteryManager.BATTERY_STATUS_DISCHARGING ||
                        status == BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "no"
                    else -> UNKNOWN
                }
            }
        } catch (_: Throwable) {
        }

        return ThermalBatterySnapshot(
            thermalStatus = thermalStatus,
            batteryTempC = tempC,
            batteryPct = batteryPct,
            charging = charging
        )
    }

    fun formatMsOrUnknown(ms: Long): String = if (ms >= 0L) "${ms}ms" else UNKNOWN

    fun formatDbmOrUnknown(dbm: Int?): String = if (dbm != null) "${dbm}dBm" else UNKNOWN

    fun formatSignalBarsOrUnknown(bars: Int?): String =
        if (bars != null && bars in 0..4) "${bars}/4" else UNKNOWN

    fun formatKbpsOrUnknown(kbps: Int?): String = if (kbps != null && kbps > 0) "${kbps}kbps" else UNKNOWN

    fun formatTempOrUnknown(tempC: Float?): String =
        if (tempC != null && tempC.isFinite()) String.format(Locale.US, "%.1fC", tempC) else UNKNOWN

    fun formatPercentOrUnknown(pct: Int?): String = if (pct != null && pct in 0..100) "${pct}%" else UNKNOWN

    fun formatSpeedKBpsOrUnknown(speedKBps: Double): String =
        if (speedKBps.isFinite() && speedKBps > 0.0) String.format(Locale.US, "%.1fKB/s", speedKBps) else UNKNOWN

    fun formatAudioSizeOrUnknown(bytes: Int): String = formatBytesOrUnknown(bytes.toLong())

    fun formatBytesOrUnknown(bytes: Long): String {
        if (bytes <= 0L) return UNKNOWN
        return when {
            bytes >= 1_048_576L -> String.format(Locale.US, "%.2fMB", bytes / 1_048_576.0)
            bytes >= 1024L -> String.format(Locale.US, "%.1fKB", bytes / 1024.0)
            else -> "${bytes}B"
        }
    }

    fun formatPcmAudioAmount(pcmBytes: Long): String {
        if (pcmBytes <= 0L) return "0ms"
        val ms = (pcmBytes / PCM_BYTES_PER_MS).coerceAtLeast(1L)
        val dur = if (ms >= 1000L) {
            String.format(Locale.US, "%.1fs", ms / 1000.0)
        } else {
            "${ms}ms"
        }
        return "$dur(${formatBytesOrUnknown(pcmBytes)})"
    }

    internal fun resetForTest() {
        networkSnapshotProvider = null
        thermalBatteryProvider = null
    }
}
