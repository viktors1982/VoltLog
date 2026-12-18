package com.voltlog.battery.monitor

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryChargingPolicy
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.BatteryPartStatus
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.NetworkTransportType
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.ThermalState
import com.voltlog.battery.data.prefs.VoltLogSettings
import com.voltlog.battery.domain.BatterySignNormalizer
import com.voltlog.battery.domain.SessionClassifier
import kotlin.math.roundToInt

/**
 * Optional hardware diagnostics unlocked only when the user grants BATTERY_STATS via ADB
 * (`adb shell pm grant <package> android.permission.BATTERY_STATS`) on Android 14+.
 * On Android 16+ with public SoH enabled, SoH may be visible without ADB.
 */
data class PrivilegedBatteryInfo(
    val hasBatteryStatsPermission: Boolean,
    val stateOfHealthPercent: Int? = null,
    val manufacturingDateMs: Long? = null,
    val firstUsageDateMs: Long? = null,
    val chargingPolicy: BatteryChargingPolicy = BatteryChargingPolicy.UNKNOWN,
    val partStatus: BatteryPartStatus = BatteryPartStatus.UNKNOWN
)

/**
 * Reads instantaneous battery hardware telemetry from Android's BatteryManager, sticky
 * ACTION_BATTERY_CHANGED intent, PowerManager (including thermal status, headroom, and Doze),
 * Display telemetry (zero-permission brightness & refresh rate), and monotonic system clocks.
 */
class BatteryHardwareReader(
    private val context: Context,
    private val networkTypeMonitor: NetworkTypeMonitor? = null,
    private val displayTelemetryReader: DisplayTelemetryReader? = null,
    private val usbSecurityMonitor: UsbSecurityMonitor? = null
) {

    private val batteryManager: BatteryManager =
        context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val powerManager: PowerManager =
        context.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val headroomLock = Any()
    private var lastHeadroomReadElapsedMs: Long = Long.MIN_VALUE
    private var cachedThermalHeadroom: Float? = null

    fun readSnapshot(
        settings: VoltLogSettings,
        batteryIntentOverride: Intent? = null,
        screenOnOverride: Boolean? = null
    ): LiveBatteryReading {
        val batteryIntent = batteryIntentOverride
            ?: context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

        val nowWallMs = System.currentTimeMillis()
        val elapsedRealtimeMs = SystemClock.elapsedRealtime()
        val uptimeMs = SystemClock.uptimeMillis()

        val rawLevel = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val rawScale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val levelPercent = if (rawLevel >= 0 && rawScale > 0) {
            ((rawLevel * 100.0) / rawScale).roundToInt().coerceIn(0, 100)
        } else {
            batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        }

        val statusRaw = batteryIntent?.getIntExtra(
            BatteryManager.EXTRA_STATUS,
            BatteryManager.BATTERY_STATUS_UNKNOWN
        ) ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val chargeStatus = mapChargeStatus(statusRaw)

        val pluggedRaw = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val plugType = mapPlugType(pluggedRaw)

        val healthRaw = batteryIntent?.getIntExtra(
            BatteryManager.EXTRA_HEALTH,
            BatteryManager.BATTERY_HEALTH_UNKNOWN
        ) ?: BatteryManager.BATTERY_HEALTH_UNKNOWN
        val health = mapHealthState(healthRaw)

        val technology = batteryIntent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)
            ?.takeIf { it.isNotBlank() } ?: "Li-ion"

        val voltageRaw = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val tempTenthsC = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0

        val rawCurrentNow = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val rawCurrentAvg = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)

        val rawChargeCounter = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val rawChargeCounterUah = BatterySignNormalizer.normalizeChargeCounterUah(
            rawChargeCounter = rawChargeCounter,
            dualCellMode = false
        )
        val chargeCounterUah = BatterySignNormalizer.normalizeChargeCounterUah(
            rawChargeCounter = rawChargeCounter,
            dualCellMode = settings.dualCellMode
        )

        val cycleCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && batteryIntent != null) {
            val cycles = batteryIntent.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1)
            cycles.takeIf { it >= 0 }
        } else {
            null
        }

        val isScreenOn = screenOnOverride ?: powerManager.isInteractive
        val isPowerSaveMode = powerManager.isPowerSaveMode
        val isDeviceIdleMode = runCatching { powerManager.isDeviceIdleMode }.getOrDefault(false)
        val isDeviceLightIdleMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { powerManager.isDeviceLightIdleMode }.getOrDefault(false)
        } else {
            false
        }

        val thermalState = readThermalState()
        val thermalHeadroom = readThermalHeadroomCached(elapsedRealtimeMs)
        val networkType = networkTypeMonitor?.currentNetworkType() ?: NetworkTransportType.UNKNOWN

        val brightnessPercent = if (isScreenOn) {
            displayTelemetryReader?.readBrightnessPercent()
        } else {
            null
        }
        val refreshRateHz = if (isScreenOn) {
            displayTelemetryReader?.readRefreshRateHz()
        } else {
            null
        }

        val rawEnergyCounter = runCatching {
            batteryManager.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)
        }.getOrNull()
        val energyCounterNwh = rawEnergyCounter
            ?.takeIf { it > 0L && it != Long.MIN_VALUE && it < 500_000_000_000L }

        val maxChargingCurrentUa = batteryIntent?.getIntExtra(EXTRA_MAX_CHARGING_CURRENT, -1)
            ?.takeIf { it in 10_000..50_000_000 }
        val maxChargingVoltageUv = batteryIntent?.getIntExtra(EXTRA_MAX_CHARGING_VOLTAGE, -1)
            ?.takeIf { it in 1_000_000..60_000_000 }

        val normalized = BatterySignNormalizer.normalize(
            rawCurrentNow = rawCurrentNow,
            rawCurrentAvg = rawCurrentAvg,
            chargeStatus = chargeStatus,
            plugType = plugType,
            voltageMvRaw = voltageRaw,
            signMode = settings.signMode,
            persistedPolarity = settings.detectedPolarity,
            unitMode = settings.unitMode,
            dualCellMode = settings.dualCellMode
        )

        val mode = SessionClassifier.determineMode(
            chargeStatus = chargeStatus,
            plugType = plugType,
            isScreenOn = isScreenOn
        )

        val osChargeTimeRemainingMs = if (mode == SessionMode.CHARGING && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { batteryManager.computeChargeTimeRemaining() }
                .getOrNull()
                ?.takeIf { it > 0L && it <= MAX_OS_CHARGE_ETA_MS }
        } else {
            null
        }

        val usbSecurity = if (plugType == PlugType.USB || plugType == PlugType.DOCK) {
            usbSecurityMonitor?.readSnapshot() ?: UsbHardwareSecuritySnapshot()
        } else {
            UsbHardwareSecuritySnapshot()
        }

        return LiveBatteryReading(
            timestampMs = nowWallMs,
            elapsedRealtimeMs = elapsedRealtimeMs,
            uptimeMs = uptimeMs,
            levelPercent = levelPercent,
            currentNowMa = normalized.currentNowMa,
            currentAvgMa = normalized.currentAvgMa,
            powerMw = normalized.powerMw,
            voltageMv = normalized.voltageMv,
            temperatureTenthsC = tempTenthsC,
            chargeCounterUah = chargeCounterUah,
            plugType = plugType,
            chargeStatus = chargeStatus,
            health = health,
            technology = technology,
            isScreenOn = isScreenOn,
            isPowerSaveMode = isPowerSaveMode,
            cycleCount = cycleCount,
            mode = mode,
            rawCurrentNow = rawCurrentNow.takeIf { BatterySignNormalizer.isValidRawCurrent(it) },
            rawCurrentAvg = rawCurrentAvg.takeIf { BatterySignNormalizer.isValidRawCurrent(it) },
            detectedPolarity = normalized.updatedPolarity,
            thermalState = thermalState,
            thermalHeadroom = thermalHeadroom,
            networkType = networkType,
            rawChargeCounterUah = rawChargeCounterUah,
            brightnessPercent = brightnessPercent,
            refreshRateHz = refreshRateHz,
            energyCounterNwh = energyCounterNwh,
            maxChargingCurrentUa = maxChargingCurrentUa,
            maxChargingVoltageUv = maxChargingVoltageUv,
            osChargeTimeRemainingMs = osChargeTimeRemainingMs,
            isDeviceIdleMode = isDeviceIdleMode,
            isDeviceLightIdleMode = isDeviceLightIdleMode,
            usbConnectedHostOrDeviceCount = usbSecurity.connectedUsbHostOrDeviceCount,
            externalHidInputCount = usbSecurity.externalHidInputCount
        )
    }

    /**
     * Reads Android 14+ HAL battery health properties.
     * - On Android 16+ where `state_of_health_public` is enabled, `BATTERY_PROPERTY_STATE_OF_HEALTH`
     *   may be readable without extra permissions.
     * - Manufacturing date, first usage date, charging policy & part status (and SoH on Android 14–15)
     *   require the user to explicitly grant `android.permission.BATTERY_STATS` via ADB. Safe no-op without permission.
     */
    fun readPrivilegedBatteryInfo(): PrivilegedBatteryInfo {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return PrivilegedBatteryInfo(hasBatteryStatsPermission = false)
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            PERMISSION_BATTERY_STATS
        ) == PackageManager.PERMISSION_GRANTED

        val sohPropertyId = resolveBatteryPropertyId("BATTERY_PROPERTY_STATE_OF_HEALTH", PROP_ID_STATE_OF_HEALTH)
        val soh = runCatching {
            batteryManager.getIntProperty(sohPropertyId).takeIf { it in 1..100 }
        }.getOrNull()

        val policyPropertyId = resolveBatteryPropertyId("BATTERY_PROPERTY_CHARGING_POLICY", PROP_ID_CHARGING_POLICY)
        val rawPolicy = runCatching {
            batteryManager.getIntProperty(policyPropertyId)
        }.getOrNull()
        val chargingPolicy = mapChargingPolicy(rawPolicy)

        val partStatusPropertyId = resolveBatteryPropertyId("BATTERY_PROPERTY_PART_STATUS", PROP_ID_PART_STATUS)
        val rawPartStatus = if (granted) {
            runCatching { batteryManager.getIntProperty(partStatusPropertyId) }.getOrNull()
        } else {
            // Without BATTERY_STATS, Android may return 0 (default int) rather than throwing;
            // only surface explicit ORIGINAL (1) / REPLACED (2) if an OEM exposes it publicly.
            runCatching { batteryManager.getIntProperty(partStatusPropertyId) }
                .getOrNull()
                ?.takeIf { it == 1 || it == 2 }
        }
        val partStatus = mapPartStatus(rawPartStatus)

        if (!granted) {
            return PrivilegedBatteryInfo(
                hasBatteryStatsPermission = false,
                stateOfHealthPercent = soh,
                chargingPolicy = chargingPolicy,
                partStatus = partStatus
            )
        }

        val mfgPropertyId = resolveBatteryPropertyId("BATTERY_PROPERTY_MANUFACTURING_DATE", PROP_ID_MANUFACTURING_DATE)
        val firstUsePropertyId = resolveBatteryPropertyId("BATTERY_PROPERTY_FIRST_USAGE_DATE", PROP_ID_FIRST_USAGE_DATE)

        val mfgMs = runCatching {
            val sec = batteryManager.getLongProperty(mfgPropertyId)
            normalizeEpochSecondsToMs(sec)
        }.getOrNull()

        val firstUseMs = runCatching {
            val sec = batteryManager.getLongProperty(firstUsePropertyId)
            normalizeEpochSecondsToMs(sec)
        }.getOrNull()

        return PrivilegedBatteryInfo(
            hasBatteryStatsPermission = true,
            stateOfHealthPercent = soh,
            manufacturingDateMs = mfgMs,
            firstUsageDateMs = firstUseMs,
            chargingPolicy = chargingPolicy,
            partStatus = partStatus
        )
    }

    private fun readThermalState(): ThermalState {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return ThermalState.UNKNOWN
        return runCatching {
            mapThermalStatus(powerManager.currentThermalStatus)
        }.getOrDefault(ThermalState.UNKNOWN)
    }

    /**
     * Android rate-limits `PowerManager.getThermalHeadroom(int)` (~once per 10 seconds),
     * returning NaN if called too frequently. Cache the last valid value for 12 seconds.
     */
    private fun readThermalHeadroomCached(elapsedRealtimeMs: Long): Float? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        synchronized(headroomLock) {
            val elapsedSinceLast = elapsedRealtimeMs - lastHeadroomReadElapsedMs
            if (lastHeadroomReadElapsedMs != Long.MIN_VALUE &&
                elapsedSinceLast in 0L until THERMAL_HEADROOM_MIN_INTERVAL_MS
            ) {
                return cachedThermalHeadroom
            }
            lastHeadroomReadElapsedMs = elapsedRealtimeMs
            val fresh = runCatching {
                powerManager.getThermalHeadroom(THERMAL_HEADROOM_FORECAST_SEC)
            }.getOrNull()
            if (fresh != null && fresh.isFinite() && fresh >= 0f) {
                cachedThermalHeadroom = fresh
            }
            return cachedThermalHeadroom
        }
    }

    private fun resolveBatteryPropertyId(fieldName: String, fallback: Int): Int {
        return runCatching {
            BatteryManager::class.java.getField(fieldName).getInt(null)
        }.getOrDefault(fallback)
    }

    companion object {
        private const val PERMISSION_BATTERY_STATS = "android.permission.BATTERY_STATS"
        private const val EXTRA_MAX_CHARGING_CURRENT = "max_charging_current"
        private const val EXTRA_MAX_CHARGING_VOLTAGE = "max_charging_voltage"
        private const val MAX_OS_CHARGE_ETA_MS = 24L * 3_600_000L
        private const val PROP_ID_MANUFACTURING_DATE = 7
        private const val PROP_ID_FIRST_USAGE_DATE = 8
        private const val PROP_ID_CHARGING_POLICY = 9
        private const val PROP_ID_STATE_OF_HEALTH = 10
        private const val PROP_ID_PART_STATUS = 12
        private const val MIN_VALID_EPOCH_SEC = 1_262_304_000L // 2010-01-01 UTC
        private const val MAX_VALID_EPOCH_SEC = 4_102_444_800L // 2100-01-01 UTC
        private const val THERMAL_HEADROOM_FORECAST_SEC = 10
        private const val THERMAL_HEADROOM_MIN_INTERVAL_MS = 12_000L

        internal fun mapChargingPolicy(raw: Int?): BatteryChargingPolicy = when (raw) {
            1 -> BatteryChargingPolicy.DEFAULT
            2 -> BatteryChargingPolicy.ADAPTIVE_AON
            3 -> BatteryChargingPolicy.ADAPTIVE_AC
            4 -> BatteryChargingPolicy.ADAPTIVE_LONGLIFE
            5 -> BatteryChargingPolicy.STATIC_CAP
            else -> BatteryChargingPolicy.UNKNOWN
        }

        internal fun mapPartStatus(raw: Int?): BatteryPartStatus = when (raw) {
            0 -> BatteryPartStatus.UNSUPPORTED
            1 -> BatteryPartStatus.ORIGINAL
            2 -> BatteryPartStatus.REPLACED
            else -> BatteryPartStatus.UNKNOWN
        }

        internal fun normalizeEpochSecondsToMs(epochSeconds: Long): Long? {
            if (epochSeconds in MIN_VALID_EPOCH_SEC..MAX_VALID_EPOCH_SEC) {
                return epochSeconds * 1000L
            }
            return null
        }

        internal fun mapThermalStatus(status: Int): ThermalState {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                when (status) {
                    PowerManager.THERMAL_STATUS_NONE -> ThermalState.NONE
                    PowerManager.THERMAL_STATUS_LIGHT -> ThermalState.LIGHT
                    PowerManager.THERMAL_STATUS_MODERATE -> ThermalState.MODERATE
                    PowerManager.THERMAL_STATUS_SEVERE -> ThermalState.SEVERE
                    PowerManager.THERMAL_STATUS_CRITICAL -> ThermalState.CRITICAL
                    PowerManager.THERMAL_STATUS_EMERGENCY -> ThermalState.EMERGENCY
                    PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalState.SHUTDOWN
                    else -> ThermalState.UNKNOWN
                }
            } else {
                ThermalState.UNKNOWN
            }
        }

        internal fun mapChargeStatus(status: Int): BatteryChargeStatus = when (status) {
            BatteryManager.BATTERY_STATUS_CHARGING -> BatteryChargeStatus.CHARGING
            BatteryManager.BATTERY_STATUS_DISCHARGING -> BatteryChargeStatus.DISCHARGING
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> BatteryChargeStatus.NOT_CHARGING
            BatteryManager.BATTERY_STATUS_FULL -> BatteryChargeStatus.FULL
            else -> BatteryChargeStatus.UNKNOWN
        }

        internal fun mapPlugType(plugged: Int): PlugType = when {
            plugged == 0 -> PlugType.NONE
            (plugged and BatteryManager.BATTERY_PLUGGED_AC) != 0 -> PlugType.AC
            (plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS) != 0 -> PlugType.WIRELESS
            (plugged and BatteryManager.BATTERY_PLUGGED_USB) != 0 -> PlugType.USB
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                (plugged and BatteryManager.BATTERY_PLUGGED_DOCK) != 0 -> PlugType.DOCK
            else -> PlugType.UNKNOWN
        }

        internal fun mapHealthState(health: Int): BatteryHealthState = when (health) {
            BatteryManager.BATTERY_HEALTH_GOOD -> BatteryHealthState.GOOD
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> BatteryHealthState.OVERHEAT
            BatteryManager.BATTERY_HEALTH_DEAD -> BatteryHealthState.DEAD
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> BatteryHealthState.OVER_VOLTAGE
            BatteryManager.BATTERY_HEALTH_COLD -> BatteryHealthState.COLD
            else -> BatteryHealthState.UNKNOWN
        }
    }
}
