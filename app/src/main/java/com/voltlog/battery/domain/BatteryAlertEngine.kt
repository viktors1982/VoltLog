package com.voltlog.battery.domain

import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.ThermalState

enum class BatteryAlertType {
    CHARGE_TARGET_REACHED,  // e.g. >= 80% while charging/plugged
    LOW_BATTERY,            // e.g. <= 20% while discharging
    HIGH_TEMPERATURE,       // e.g. >= 40.0 °C
    COLD_CHARGING,          // e.g. <= 5.0 °C while charging (lithium plating risk)
    THERMAL_THROTTLING      // PowerManager.THERMAL_STATUS_SEVERE+
}

data class AlertThresholds(
    val chargeAlarmEnabled: Boolean = false,
    val chargeTargetPercent: Int = 80,
    val lowBatteryAlarmEnabled: Boolean = false,
    val lowBatteryPercent: Int = 20,
    val highTempAlarmEnabled: Boolean = false,
    val highTempCelsius: Int = 40,
    val coldChargeWarningEnabled: Boolean = true,
    val thermalThrottleAlertEnabled: Boolean = true
)

data class BatteryAlertEvent(
    val type: BatteryAlertType,
    val reading: LiveBatteryReading,
    val thresholdValue: Int? = null
)

/**
 * Pure domain alert engine with hysteresis and cooldown protection so transient fluctuations
 * (e.g. 79% <-> 80% or 39.8 °C <-> 40.1 °C) never spam notifications.
 */
class BatteryAlertEngine(
    private val alertCooldownMs: Long = DEFAULT_COOLDOWN_MS
) {
    private val lock = Any()

    private var chargeTargetTriggered = false
    private var lastChargeTargetPercent: Int? = null

    private var lowBatteryTriggered = false
    private var lastLowBatteryPercent: Int? = null

    private var highTempTriggered = false
    private var lastHighTempCelsius: Int? = null

    private var coldChargingTriggered = false
    private var thermalThrottlingTriggered = false

    private val lastFiredElapsedMs = mutableMapOf<BatteryAlertType, Long>()

    fun evaluate(
        reading: LiveBatteryReading,
        thresholds: AlertThresholds
    ): List<BatteryAlertEvent> = synchronized(lock) {
        val alerts = mutableListOf<BatteryAlertEvent>()
        val clockMs = reading.elapsedRealtimeMs

        evaluateChargeTarget(reading, thresholds, alerts)
        evaluateLowBattery(reading, thresholds, alerts)
        evaluateHighTemperature(reading, thresholds, clockMs, alerts)
        evaluateColdCharging(reading, thresholds, clockMs, alerts)
        evaluateThermalThrottling(reading, thresholds, clockMs, alerts)

        alerts
    }

    fun reset() = synchronized(lock) {
        chargeTargetTriggered = false
        lastChargeTargetPercent = null
        lowBatteryTriggered = false
        lastLowBatteryPercent = null
        highTempTriggered = false
        lastHighTempCelsius = null
        coldChargingTriggered = false
        thermalThrottlingTriggered = false
        lastFiredElapsedMs.clear()
    }

    private fun evaluateChargeTarget(
        reading: LiveBatteryReading,
        thresholds: AlertThresholds,
        out: MutableList<BatteryAlertEvent>
    ) {
        if (!thresholds.chargeAlarmEnabled) {
            chargeTargetTriggered = false
            lastChargeTargetPercent = null
            return
        }
        val target = thresholds.chargeTargetPercent.coerceIn(50, 100)
        if (lastChargeTargetPercent != null && lastChargeTargetPercent != target) {
            chargeTargetTriggered = false
        }
        lastChargeTargetPercent = target

        val isPlugged = reading.plugType != PlugType.NONE
        val isChargingOrFull = isPlugged &&
            (reading.mode == SessionMode.CHARGING || reading.mode == SessionMode.FULL_PLUGGED)

        if (reading.levelPercent <= (target - CHARGE_HYSTERESIS_PCT) ||
            (!isPlugged && reading.levelPercent < target)
        ) {
            chargeTargetTriggered = false
        }

        if (!chargeTargetTriggered && isChargingOrFull && reading.levelPercent >= target) {
            chargeTargetTriggered = true
            out.add(
                BatteryAlertEvent(
                    type = BatteryAlertType.CHARGE_TARGET_REACHED,
                    reading = reading,
                    thresholdValue = target
                )
            )
        }
    }

    private fun evaluateLowBattery(
        reading: LiveBatteryReading,
        thresholds: AlertThresholds,
        out: MutableList<BatteryAlertEvent>
    ) {
        if (!thresholds.lowBatteryAlarmEnabled) {
            lowBatteryTriggered = false
            lastLowBatteryPercent = null
            return
        }
        val threshold = thresholds.lowBatteryPercent.coerceIn(5, 50)
        if (lastLowBatteryPercent != null && lastLowBatteryPercent != threshold) {
            lowBatteryTriggered = false
        }
        lastLowBatteryPercent = threshold

        val isUnplugged = reading.plugType == PlugType.NONE
        if (!isUnplugged || reading.levelPercent >= (threshold + LOW_BATTERY_HYSTERESIS_PCT)) {
            lowBatteryTriggered = false
        }

        if (!lowBatteryTriggered && isUnplugged && reading.levelPercent <= threshold) {
            lowBatteryTriggered = true
            out.add(
                BatteryAlertEvent(
                    type = BatteryAlertType.LOW_BATTERY,
                    reading = reading,
                    thresholdValue = threshold
                )
            )
        }
    }

    private fun evaluateHighTemperature(
        reading: LiveBatteryReading,
        thresholds: AlertThresholds,
        clockMs: Long,
        out: MutableList<BatteryAlertEvent>
    ) {
        if (!thresholds.highTempAlarmEnabled) {
            highTempTriggered = false
            lastHighTempCelsius = null
            return
        }
        val maxTempC = thresholds.highTempCelsius.coerceIn(32, 55)
        if (lastHighTempCelsius != null && lastHighTempCelsius != maxTempC) {
            highTempTriggered = false
        }
        lastHighTempCelsius = maxTempC

        if (reading.temperatureC <= (maxTempC - TEMP_HYSTERESIS_C)) {
            highTempTriggered = false
        }

        if (!highTempTriggered &&
            reading.temperatureC >= maxTempC.toDouble() &&
            isCooldownElapsed(BatteryAlertType.HIGH_TEMPERATURE, clockMs)
        ) {
            highTempTriggered = true
            lastFiredElapsedMs[BatteryAlertType.HIGH_TEMPERATURE] = clockMs
            out.add(
                BatteryAlertEvent(
                    type = BatteryAlertType.HIGH_TEMPERATURE,
                    reading = reading,
                    thresholdValue = maxTempC
                )
            )
        }
    }

    private fun evaluateColdCharging(
        reading: LiveBatteryReading,
        thresholds: AlertThresholds,
        clockMs: Long,
        out: MutableList<BatteryAlertEvent>
    ) {
        if (!thresholds.coldChargeWarningEnabled) {
            coldChargingTriggered = false
            return
        }
        val isCharging = reading.plugType != PlugType.NONE && reading.mode == SessionMode.CHARGING
        if (!isCharging || reading.temperatureC >= COLD_CHARGE_RESET_C) {
            coldChargingTriggered = false
        }

        if (!coldChargingTriggered &&
            isCharging &&
            reading.temperatureC <= COLD_CHARGE_TRIGGER_C &&
            isCooldownElapsed(BatteryAlertType.COLD_CHARGING, clockMs)
        ) {
            coldChargingTriggered = true
            lastFiredElapsedMs[BatteryAlertType.COLD_CHARGING] = clockMs
            out.add(
                BatteryAlertEvent(
                    type = BatteryAlertType.COLD_CHARGING,
                    reading = reading,
                    thresholdValue = COLD_CHARGE_TRIGGER_C.toInt()
                )
            )
        }
    }

    private fun evaluateThermalThrottling(
        reading: LiveBatteryReading,
        thresholds: AlertThresholds,
        clockMs: Long,
        out: MutableList<BatteryAlertEvent>
    ) {
        if (!thresholds.thermalThrottleAlertEnabled) {
            thermalThrottlingTriggered = false
            return
        }
        if (reading.thermalState == ThermalState.NONE || reading.thermalState == ThermalState.LIGHT) {
            thermalThrottlingTriggered = false
        }

        if (!thermalThrottlingTriggered &&
            reading.thermalState.isThrottling &&
            isCooldownElapsed(BatteryAlertType.THERMAL_THROTTLING, clockMs)
        ) {
            thermalThrottlingTriggered = true
            lastFiredElapsedMs[BatteryAlertType.THERMAL_THROTTLING] = clockMs
            out.add(
                BatteryAlertEvent(
                    type = BatteryAlertType.THERMAL_THROTTLING,
                    reading = reading,
                    thresholdValue = null
                )
            )
        }
    }

    private fun isCooldownElapsed(type: BatteryAlertType, nowElapsedMs: Long): Boolean {
        val lastMs = lastFiredElapsedMs[type] ?: return true
        if (nowElapsedMs < lastMs) return true // Monotonic clock reset across reboot
        return (nowElapsedMs - lastMs) >= alertCooldownMs
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS = 15L * 60_000L
        const val CHARGE_HYSTERESIS_PCT = 3
        const val LOW_BATTERY_HYSTERESIS_PCT = 3
        const val TEMP_HYSTERESIS_C = 2.0
        const val COLD_CHARGE_TRIGGER_C = 5.0
        const val COLD_CHARGE_RESET_C = 8.0
    }
}
