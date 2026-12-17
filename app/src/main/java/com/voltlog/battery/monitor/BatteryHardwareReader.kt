package com.voltlog.battery.monitor

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.prefs.VoltLogSettings
import com.voltlog.battery.domain.BatterySignNormalizer
import com.voltlog.battery.domain.SessionClassifier
import kotlin.math.roundToInt

/**
 * Reads instantaneous battery hardware telemetry from Android's BatteryManager, sticky
 * ACTION_BATTERY_CHANGED intent, PowerManager, and monotonic system clocks.
 */
class BatteryHardwareReader(private val context: Context) {

    private val batteryManager: BatteryManager =
        context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val powerManager: PowerManager =
        context.getSystemService(Context.POWER_SERVICE) as PowerManager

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
        val chargeCounterUah = if (rawChargeCounter in 1 until Int.MAX_VALUE) {
            rawChargeCounter.toLong()
        } else {
            null
        }

        val cycleCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && batteryIntent != null) {
            val cycles = batteryIntent.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1)
            cycles.takeIf { it >= 0 }
        } else {
            null
        }

        val isScreenOn = screenOnOverride ?: powerManager.isInteractive
        val isPowerSaveMode = powerManager.isPowerSaveMode

        val normalized = BatterySignNormalizer.normalize(
            rawCurrentNow = rawCurrentNow,
            rawCurrentAvg = rawCurrentAvg,
            chargeStatus = chargeStatus,
            plugType = plugType,
            voltageMvRaw = voltageRaw,
            signMode = settings.signMode,
            persistedPolarity = settings.detectedPolarity,
            unitMode = settings.unitMode
        )

        val mode = SessionClassifier.determineMode(
            chargeStatus = chargeStatus,
            plugType = plugType,
            isScreenOn = isScreenOn
        )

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
            detectedPolarity = normalized.updatedPolarity
        )
    }

    companion object {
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
