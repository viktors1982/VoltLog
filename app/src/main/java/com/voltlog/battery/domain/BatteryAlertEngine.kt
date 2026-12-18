package com.voltlog.battery.domain

import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.ThermalState
import java.time.Instant
import java.time.ZoneId

enum class BatteryAlertType {
    CHARGE_TARGET_REACHED,  // e.g. >= 80% while charging/plugged
    LOW_BATTERY,            // e.g. <= 20% while discharging
    HIGH_TEMPERATURE,       // e.g. >= 40.0 °C
    COLD_CHARGING,          // e.g. <= 5.0 °C while charging (lithium plating risk)
    THERMAL_THROTTLING,     // PowerManager.THERMAL_STATUS_SEVERE+
    FULL_CHARGE_COMPLETE,   // Reached 100% / FULL_PLUGGED maintenance trickle
    SLOW_CHARGER_DETECTED,  // AC plugged < 75% SoC, sustained < 5W (faulty cable / weak brick)
    LITHIUM_PLATING_RISK,   // High charging C-rate in cool temperature (< 12 °C)
    TRICKLE_SOAK_WARNING,   // Plugged at >= 98% / FULL_PLUGGED for >= 45 minutes
    RAPID_HEATING           // Temperature rose >= 3.0 °C within 3 minutes while >= 37 °C
}

data class AlertThresholds(
    val chargeAlarmEnabled: Boolean = false,
    val chargeTargetPercent: Int = 80,
    val lowBatteryAlarmEnabled: Boolean = false,
    val lowBatteryPercent: Int = 20,
    val highTempAlarmEnabled: Boolean = false,
    val highTempCelsius: Int = 40,
    val coldChargeWarningEnabled: Boolean = true,
    val thermalThrottleAlertEnabled: Boolean = true,
    val fullChargeAlertEnabled: Boolean = false,
    val slowChargerAlertEnabled: Boolean = false,
    val quietHoursEnabled: Boolean = false,
    val quietHoursStartHour: Int = 23,
    val quietHoursEndHour: Int = 7,
    val quietHoursBypassCriticalTemp: Boolean = true,
    val lithiumPlatingAlertEnabled: Boolean = false,
    val trickleSoakAlertEnabled: Boolean = false,
    val rapidHeatingAlertEnabled: Boolean = false,
    val designCapacityMah: Int = 5000
)

data class BatteryAlertEvent(
    val type: BatteryAlertType,
    val reading: LiveBatteryReading,
    val thresholdValue: Int? = null
)

data class AlertDispatchResult(
    val notifiableAlerts: List<BatteryAlertEvent>,
    val allTriggeredAlerts: List<BatteryAlertEvent>
)

/**
 * Pure domain alert engine with hysteresis, cooldown, and Quiet Hours scheduling so transient
 * fluctuations never spam notifications and nighttime alerts stay silent when desired.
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

    private var fullChargeTriggered = false
    private var slowChargerTriggered = false
    private var consecutiveSlowChargerReadings = 0

    private var lithiumPlatingTriggered = false
    private var trickleSoakStartElapsedMs: Long? = null
    private var trickleSoakTriggered = false
    private var rapidHeatingTriggered = false
    private val recentTempWindow = ArrayDeque<Pair<Long, Double>>()

    private val lastFiredElapsedMs = mutableMapOf<BatteryAlertType, Long>()

    fun evaluate(
        reading: LiveBatteryReading,
        thresholds: AlertThresholds,
        localHourOfDay: Int = Instant.ofEpochMilli(reading.timestampMs)
            .atZone(ZoneId.systemDefault())
            .hour
    ): List<BatteryAlertEvent> = evaluateWithQuietSplit(
        reading = reading,
        thresholds = thresholds,
        localHourOfDay = localHourOfDay
    ).notifiableAlerts

    /**
     * Evaluates all alerts once and splits notification-eligible alerts (filtered by Quiet Hours)
     * from all triggered alerts (so silent Tasker / MacroDroid smart-plug cutoff intents like 80%
     * charge target still fire overnight during Quiet Hours without waking the user).
     */
    fun evaluateWithQuietSplit(
        reading: LiveBatteryReading,
        thresholds: AlertThresholds,
        localHourOfDay: Int = Instant.ofEpochMilli(reading.timestampMs)
            .atZone(ZoneId.systemDefault())
            .hour
    ): AlertDispatchResult = synchronized(lock) {
        val alerts = mutableListOf<BatteryAlertEvent>()
        val clockMs = reading.elapsedRealtimeMs

        evaluateChargeTarget(reading, thresholds, alerts)
        evaluateLowBattery(reading, thresholds, alerts)
        evaluateHighTemperature(reading, thresholds, clockMs, alerts)
        evaluateColdCharging(reading, thresholds, clockMs, alerts)
        evaluateThermalThrottling(reading, thresholds, clockMs, alerts)
        evaluateFullChargeComplete(reading, thresholds, alerts)
        evaluateSlowCharger(reading, thresholds, clockMs, alerts)
        evaluateLithiumPlating(reading, thresholds, clockMs, alerts)
        evaluateTrickleSoak(reading, thresholds, clockMs, alerts)
        evaluateRapidHeating(reading, thresholds, clockMs, alerts)

        val notifiable = if (!thresholds.quietHoursEnabled) {
            alerts
        } else {
            val inQuietHours = isWithinQuietHours(
                hourOfDay = localHourOfDay,
                startHour = thresholds.quietHoursStartHour,
                endHour = thresholds.quietHoursEndHour
            )
            if (!inQuietHours) {
                alerts
            } else {
                alerts.filter { event ->
                    thresholds.quietHoursBypassCriticalTemp &&
                        (event.type == BatteryAlertType.HIGH_TEMPERATURE ||
                            event.type == BatteryAlertType.COLD_CHARGING ||
                            event.type == BatteryAlertType.LITHIUM_PLATING_RISK ||
                            event.type == BatteryAlertType.RAPID_HEATING)
                }
            }
        }
        AlertDispatchResult(
            notifiableAlerts = notifiable,
            allTriggeredAlerts = alerts
        )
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
        fullChargeTriggered = false
        slowChargerTriggered = false
        consecutiveSlowChargerReadings = 0
        lithiumPlatingTriggered = false
        trickleSoakStartElapsedMs = null
        trickleSoakTriggered = false
        rapidHeatingTriggered = false
        recentTempWindow.clear()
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

    private fun evaluateFullChargeComplete(
        reading: LiveBatteryReading,
        thresholds: AlertThresholds,
        out: MutableList<BatteryAlertEvent>
    ) {
        if (!thresholds.fullChargeAlertEnabled) {
            fullChargeTriggered = false
            return
        }
        val isPlugged = reading.plugType != PlugType.NONE
        if (!isPlugged || reading.levelPercent <= FULL_CHARGE_RESET_PCT) {
            fullChargeTriggered = false
        }

        val currentMa = reading.currentNowMa?.takeIf { it.isFinite() }
        val isTrickleOrFull = isPlugged && (
            (reading.mode == SessionMode.FULL_PLUGGED && reading.levelPercent >= 98) ||
                (reading.levelPercent >= 100 &&
                    currentMa != null &&
                    currentMa in -FULL_TRICKLE_MIN_DRAIN_MA..FULL_TRICKLE_CURRENT_MA)
            )

        if (!fullChargeTriggered && isTrickleOrFull) {
            fullChargeTriggered = true
            out.add(
                BatteryAlertEvent(
                    type = BatteryAlertType.FULL_CHARGE_COMPLETE,
                    reading = reading,
                    thresholdValue = 100
                )
            )
        }
    }

    private fun evaluateSlowCharger(
        reading: LiveBatteryReading,
        thresholds: AlertThresholds,
        clockMs: Long,
        out: MutableList<BatteryAlertEvent>
    ) {
        if (!thresholds.slowChargerAlertEnabled) {
            slowChargerTriggered = false
            consecutiveSlowChargerReadings = 0
            return
        }
        val isAcCharging = reading.plugType == PlugType.AC && reading.mode == SessionMode.CHARGING
        val powerW = reading.powerW?.takeIf { it.isFinite() }

        if (!isAcCharging || reading.levelPercent >= SLOW_CHARGER_MAX_LEVEL_PCT ||
            (powerW != null && powerW >= SLOW_CHARGER_RESET_W)
        ) {
            slowChargerTriggered = false
            consecutiveSlowChargerReadings = 0
            return
        }

        val isThermallyThrottled = reading.temperatureC >= 40.0 || reading.thermalState.isThrottling
        val isUnderperforming = powerW != null && powerW in 0.2..SLOW_CHARGER_TRIGGER_W && !isThermallyThrottled

        if (isUnderperforming) {
            consecutiveSlowChargerReadings += 1
        } else {
            consecutiveSlowChargerReadings = 0
        }

        if (!slowChargerTriggered &&
            consecutiveSlowChargerReadings >= SLOW_CHARGER_MIN_CONSECUTIVE_READINGS &&
            isCooldownElapsed(BatteryAlertType.SLOW_CHARGER_DETECTED, clockMs)
        ) {
            slowChargerTriggered = true
            lastFiredElapsedMs[BatteryAlertType.SLOW_CHARGER_DETECTED] = clockMs
            out.add(
                BatteryAlertEvent(
                    type = BatteryAlertType.SLOW_CHARGER_DETECTED,
                    reading = reading,
                    thresholdValue = SLOW_CHARGER_TRIGGER_W.toInt()
                )
            )
        }
    }

    private fun evaluateLithiumPlating(
        reading: LiveBatteryReading,
        thresholds: AlertThresholds,
        clockMs: Long,
        out: MutableList<BatteryAlertEvent>
    ) {
        if (!thresholds.lithiumPlatingAlertEnabled) {
            lithiumPlatingTriggered = false
            return
        }
        val isCharging = reading.plugType != PlugType.NONE && reading.mode == SessionMode.CHARGING
        val currentMa = reading.currentNowMa?.takeIf { it.isFinite() && it > 0.0 }
        val designMah = thresholds.designCapacityMah.coerceAtLeast(500).toDouble()
        val cRate = if (currentMa != null) currentMa / designMah else 0.0

        // Avoid duplicating COLD_CHARGING when <= 5C AND coldChargeWarningEnabled is ON;
        // if coldChargeWarningEnabled is OFF, still protect freezing cells from plating!
        val coveredByColdCharge = thresholds.coldChargeWarningEnabled && reading.temperatureC <= COLD_CHARGE_TRIGGER_C
        val isPlatingRisk = isCharging &&
            !coveredByColdCharge &&
            reading.temperatureC <= LITHIUM_PLATING_MAX_TEMP_C &&
            ((reading.temperatureC <= COLD_CHARGE_TRIGGER_C && cRate >= 0.15) ||
                (reading.temperatureC <= 10.0 && cRate >= 0.35) ||
                cRate >= 0.60)

        if (!isCharging || reading.temperatureC >= LITHIUM_PLATING_RESET_TEMP_C || cRate < 0.25) {
            lithiumPlatingTriggered = false
        }

        if (!lithiumPlatingTriggered &&
            isPlatingRisk &&
            isCooldownElapsed(BatteryAlertType.LITHIUM_PLATING_RISK, clockMs)
        ) {
            lithiumPlatingTriggered = true
            lastFiredElapsedMs[BatteryAlertType.LITHIUM_PLATING_RISK] = clockMs
            out.add(
                BatteryAlertEvent(
                    type = BatteryAlertType.LITHIUM_PLATING_RISK,
                    reading = reading,
                    thresholdValue = kotlin.math.round(cRate * 100.0).toInt()
                )
            )
        }
    }

    private fun evaluateTrickleSoak(
        reading: LiveBatteryReading,
        thresholds: AlertThresholds,
        clockMs: Long,
        out: MutableList<BatteryAlertEvent>
    ) {
        if (!thresholds.trickleSoakAlertEnabled) {
            trickleSoakStartElapsedMs = null
            trickleSoakTriggered = false
            return
        }
        val isPluggedHighSoc = reading.plugType != PlugType.NONE &&
            (reading.levelPercent >= TRICKLE_SOAK_MIN_LEVEL_PCT ||
                (reading.mode == SessionMode.FULL_PLUGGED && reading.levelPercent >= 95))

        if (!isPluggedHighSoc) {
            trickleSoakStartElapsedMs = null
            trickleSoakTriggered = false
            return
        }

        val startMs = trickleSoakStartElapsedMs
        if (startMs == null || clockMs < startMs) {
            trickleSoakStartElapsedMs = clockMs
            return
        }

        val soakDurationMs = clockMs - startMs
        if (!trickleSoakTriggered &&
            soakDurationMs >= TRICKLE_SOAK_THRESHOLD_MS &&
            isCooldownElapsed(BatteryAlertType.TRICKLE_SOAK_WARNING, clockMs)
        ) {
            trickleSoakTriggered = true
            lastFiredElapsedMs[BatteryAlertType.TRICKLE_SOAK_WARNING] = clockMs
            out.add(
                BatteryAlertEvent(
                    type = BatteryAlertType.TRICKLE_SOAK_WARNING,
                    reading = reading,
                    thresholdValue = (soakDurationMs / 60_000L).toInt()
                )
            )
        }
    }

    private fun evaluateRapidHeating(
        reading: LiveBatteryReading,
        thresholds: AlertThresholds,
        clockMs: Long,
        out: MutableList<BatteryAlertEvent>
    ) {
        if (!thresholds.rapidHeatingAlertEnabled) {
            rapidHeatingTriggered = false
            recentTempWindow.clear()
            return
        }
        val tempC = reading.temperatureC
        if (!tempC.isFinite() || tempC < -30.0 || tempC > 100.0) return

        // Reset window on reboot/backwards monotonic clock
        if (recentTempWindow.isNotEmpty() && clockMs < recentTempWindow.last().first) {
            recentTempWindow.clear()
        }
        recentTempWindow.addLast(clockMs to tempC)
        while (recentTempWindow.isNotEmpty() && (clockMs - recentTempWindow.first().first) > RAPID_HEAT_WINDOW_MS) {
            recentTempWindow.removeFirst()
        }
        while (recentTempWindow.size > RAPID_HEAT_MAX_WINDOW_ENTRIES) {
            recentTempWindow.removeFirst()
        }

        if (tempC <= RAPID_HEAT_RESET_TEMP_C) {
            rapidHeatingTriggered = false
        }

        if (recentTempWindow.size >= 2) {
            val minTempInWindow = recentTempWindow.minOf { it.second }
            val riseC = tempC - minTempInWindow
            if (!rapidHeatingTriggered &&
                tempC >= RAPID_HEAT_MIN_TEMP_C &&
                riseC >= RAPID_HEAT_DELTA_C &&
                isCooldownElapsed(BatteryAlertType.RAPID_HEATING, clockMs)
            ) {
                rapidHeatingTriggered = true
                lastFiredElapsedMs[BatteryAlertType.RAPID_HEATING] = clockMs
                out.add(
                    BatteryAlertEvent(
                        type = BatteryAlertType.RAPID_HEATING,
                        reading = reading,
                        thresholdValue = kotlin.math.round(riseC * 10.0).toInt()
                    )
                )
            }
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
        const val FULL_CHARGE_RESET_PCT = 95
        const val FULL_TRICKLE_CURRENT_MA = 80.0
        const val FULL_TRICKLE_MIN_DRAIN_MA = 25.0
        const val SLOW_CHARGER_MAX_LEVEL_PCT = 75
        const val SLOW_CHARGER_TRIGGER_W = 5.0
        const val SLOW_CHARGER_RESET_W = 7.0
        const val SLOW_CHARGER_MIN_CONSECUTIVE_READINGS = 3
        const val LITHIUM_PLATING_MAX_TEMP_C = 12.0
        const val LITHIUM_PLATING_RESET_TEMP_C = 15.0
        const val TRICKLE_SOAK_MIN_LEVEL_PCT = 98
        const val TRICKLE_SOAK_THRESHOLD_MS = 45L * 60_000L
        const val RAPID_HEAT_WINDOW_MS = 3L * 60_000L
        const val RAPID_HEAT_MAX_WINDOW_ENTRIES = 160
        const val RAPID_HEAT_MIN_TEMP_C = 37.0
        const val RAPID_HEAT_RESET_TEMP_C = 34.0
        const val RAPID_HEAT_DELTA_C = 3.0

        /**
         * Returns true if [hourOfDay] (0..23) falls inside [startHour, endHour).
         * Supports overnight wraparound (e.g. start=23, end=7) as well as daytime windows (e.g. 9..17).
         * Equal start and end means quiet hours are inactive (empty window).
         */
        fun isWithinQuietHours(hourOfDay: Int, startHour: Int, endHour: Int): Boolean {
            val h = hourOfDay.coerceIn(0, 23)
            val start = startHour.coerceIn(0, 23)
            val end = endHour.coerceIn(0, 23)
            if (start == end) return false
            return if (start < end) {
                h in start until end
            } else {
                h >= start || h < end
            }
        }
    }
}
