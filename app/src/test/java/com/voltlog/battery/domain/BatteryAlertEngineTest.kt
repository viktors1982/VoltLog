package com.voltlog.battery.domain

import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.ThermalState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryAlertEngineTest {

    @Test
    fun chargeTargetAlarm_firesOnceAtTarget_respectsHysteresis_andRearmsAfterDrop() {
        val engine = BatteryAlertEngine()
        val thresholds = AlertThresholds(
            chargeAlarmEnabled = true,
            chargeTargetPercent = 80,
            coldChargeWarningEnabled = false,
            thermalThrottleAlertEnabled = false
        )

        // 79% charging -> no alert
        assertTrue(
            engine.evaluate(
                reading(level = 79, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 1_000L),
                thresholds
            ).isEmpty()
        )

        // Hits 80% -> fires exactly once
        val first = engine.evaluate(
            reading(level = 80, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 2_000L),
            thresholds
        )
        assertEquals(listOf(BatteryAlertType.CHARGE_TARGET_REACHED), first.map { it.type })

        // Repeated 80% or 79% <-> 80% wobble while plugged must NOT re-trigger
        assertTrue(
            engine.evaluate(
                reading(level = 80, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 3_000L),
                thresholds
            ).isEmpty()
        )
        assertTrue(
            engine.evaluate(
                reading(level = 79, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 4_000L),
                thresholds
            ).isEmpty()
        )
        assertTrue(
            engine.evaluate(
                reading(level = 80, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 5_000L),
                thresholds
            ).isEmpty()
        )

        // Dropping to 77% (80 - 3% hysteresis) re-arms; reaching 80% again fires once
        assertTrue(
            engine.evaluate(
                reading(level = 77, plug = PlugType.NONE, mode = SessionMode.DISCHARGING_ACTIVE, elapsed = 6_000L),
                thresholds
            ).isEmpty()
        )
        val second = engine.evaluate(
            reading(level = 80, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 7_000L),
            thresholds
        )
        assertEquals(listOf(BatteryAlertType.CHARGE_TARGET_REACHED), second.map { it.type })
    }

    @Test
    fun chargeTargetAlarm_unplugAndReplugAtTargetDoesNotSpam_butChangingTargetRearms() {
        val engine = BatteryAlertEngine()
        val thresholds80 = AlertThresholds(
            chargeAlarmEnabled = true,
            chargeTargetPercent = 80,
            coldChargeWarningEnabled = false,
            thermalThrottleAlertEnabled = false
        )

        assertEquals(
            1,
            engine.evaluate(
                reading(level = 80, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 1_000L),
                thresholds80
            ).size
        )

        // Unplugging while still at 80% and replugging at 80% must not spam
        assertTrue(
            engine.evaluate(
                reading(level = 80, plug = PlugType.NONE, mode = SessionMode.DISCHARGING_ACTIVE, elapsed = 2_000L),
                thresholds80
            ).isEmpty()
        )
        assertTrue(
            engine.evaluate(
                reading(level = 80, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 3_000L),
                thresholds80
            ).isEmpty()
        )

        // Raising target to 85% re-arms and fires when hitting 85%
        val thresholds85 = thresholds80.copy(chargeTargetPercent = 85)
        assertTrue(
            engine.evaluate(
                reading(level = 84, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 4_000L),
                thresholds85
            ).isEmpty()
        )
        val at85 = engine.evaluate(
            reading(level = 85, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 5_000L),
            thresholds85
        )
        assertEquals(listOf(BatteryAlertType.CHARGE_TARGET_REACHED), at85.map { it.type })
    }

    @Test
    fun lowBatteryAlarm_firesOnlyWhenUnplugged_andRearmsWhenChargingOrAboveHysteresis() {
        val engine = BatteryAlertEngine()
        val thresholds = AlertThresholds(
            lowBatteryAlarmEnabled = true,
            lowBatteryPercent = 20,
            coldChargeWarningEnabled = false,
            thermalThrottleAlertEnabled = false
        )

        // Plugged at 18% must NOT fire
        assertTrue(
            engine.evaluate(
                reading(level = 18, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 1_000L),
                thresholds
            ).isEmpty()
        )

        // Unplugged at 20% -> fires once
        val fired = engine.evaluate(
            reading(level = 20, plug = PlugType.NONE, mode = SessionMode.DISCHARGING_ACTIVE, elapsed = 2_000L),
            thresholds
        )
        assertEquals(listOf(BatteryAlertType.LOW_BATTERY), fired.map { it.type })

        // Still unplugged at 19% -> no repeat
        assertTrue(
            engine.evaluate(
                reading(level = 19, plug = PlugType.NONE, mode = SessionMode.DISCHARGING_ACTIVE, elapsed = 3_000L),
                thresholds
            ).isEmpty()
        )

        // Plug in -> re-arms; later unplug at 20% -> fires again
        assertTrue(
            engine.evaluate(
                reading(level = 20, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 4_000L),
                thresholds
            ).isEmpty()
        )
        assertEquals(
            1,
            engine.evaluate(
                reading(level = 20, plug = PlugType.NONE, mode = SessionMode.DISCHARGING_ACTIVE, elapsed = 5_000L),
                thresholds
            ).size
        )
    }

    @Test
    fun highTempAlarm_respectsBothHysteresisAndCooldown() {
        val cooldownMs = 15L * 60_000L
        val engine = BatteryAlertEngine(alertCooldownMs = cooldownMs)
        val thresholds = AlertThresholds(
            highTempAlarmEnabled = true,
            highTempCelsius = 40,
            coldChargeWarningEnabled = false,
            thermalThrottleAlertEnabled = false
        )

        // Hits 40.2 °C -> fires
        val first = engine.evaluate(
            reading(tempTenths = 402, elapsed = 10_000L),
            thresholds
        )
        assertEquals(listOf(BatteryAlertType.HIGH_TEMPERATURE), first.map { it.type })

        // Drops to 37.5 °C (below 40 - 2 hysteresis) -> re-arms, but within cooldown must NOT fire
        assertTrue(engine.evaluate(reading(tempTenths = 375, elapsed = 60_000L), thresholds).isEmpty())
        assertTrue(engine.evaluate(reading(tempTenths = 410, elapsed = 120_000L), thresholds).isEmpty())

        // After cooldown expires -> fires again
        val second = engine.evaluate(
            reading(tempTenths = 410, elapsed = 10_000L + cooldownMs + 1_000L),
            thresholds
        )
        assertEquals(listOf(BatteryAlertType.HIGH_TEMPERATURE), second.map { it.type })
    }

    @Test
    fun coldChargingWarning_firesOnlyWhileChargingBelow5C() {
        val engine = BatteryAlertEngine(alertCooldownMs = 60_000L)
        val thresholds = AlertThresholds(
            coldChargeWarningEnabled = true,
            thermalThrottleAlertEnabled = false
        )

        // Discharging at 2.0 °C -> no cold charging warning
        assertTrue(
            engine.evaluate(
                reading(tempTenths = 20, plug = PlugType.NONE, mode = SessionMode.DISCHARGING_ACTIVE, elapsed = 1_000L),
                thresholds
            ).isEmpty()
        )

        // Charging at 4.5 °C -> fires once
        val fired = engine.evaluate(
            reading(tempTenths = 45, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 2_000L),
            thresholds
        )
        assertEquals(listOf(BatteryAlertType.COLD_CHARGING), fired.map { it.type })

        // Warms to 6.0 °C (still < 8.0 °C reset) and back to 4.5 °C -> does NOT refire
        assertTrue(
            engine.evaluate(
                reading(tempTenths = 60, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 100_000L),
                thresholds
            ).isEmpty()
        )
        assertTrue(
            engine.evaluate(
                reading(tempTenths = 45, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 110_000L),
                thresholds
            ).isEmpty()
        )

        // Warms to 8.5 °C -> resets; drops to 4.0 °C after cooldown -> fires again
        assertTrue(
            engine.evaluate(
                reading(tempTenths = 85, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 120_000L),
                thresholds
            ).isEmpty()
        )
        val second = engine.evaluate(
            reading(tempTenths = 40, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 200_000L),
            thresholds
        )
        assertEquals(listOf(BatteryAlertType.COLD_CHARGING), second.map { it.type })
    }

    @Test
    fun thermalThrottlingAlert_firesOnSevereOrCritical_andRearmsAfterCoolingToLightOrNone() {
        val engine = BatteryAlertEngine(alertCooldownMs = 60_000L)
        val thresholds = AlertThresholds(
            coldChargeWarningEnabled = false,
            thermalThrottleAlertEnabled = true
        )

        // MODERATE does not fire
        assertTrue(
            engine.evaluate(
                reading(thermalState = ThermalState.MODERATE, elapsed = 1_000L),
                thresholds
            ).isEmpty()
        )

        // SEVERE fires once
        val first = engine.evaluate(
            reading(thermalState = ThermalState.SEVERE, elapsed = 2_000L),
            thresholds
        )
        assertEquals(listOf(BatteryAlertType.THERMAL_THROTTLING), first.map { it.type })

        // Escalating to CRITICAL while already triggered does not spam
        assertTrue(
            engine.evaluate(
                reading(thermalState = ThermalState.CRITICAL, elapsed = 100_000L),
                thresholds
            ).isEmpty()
        )

        // Cooling to MODERATE does not re-arm; cooling to LIGHT re-arms
        assertTrue(
            engine.evaluate(
                reading(thermalState = ThermalState.MODERATE, elapsed = 110_000L),
                thresholds
            ).isEmpty()
        )
        assertTrue(
            engine.evaluate(
                reading(thermalState = ThermalState.SEVERE, elapsed = 120_000L),
                thresholds
            ).isEmpty()
        )
        assertTrue(
            engine.evaluate(
                reading(thermalState = ThermalState.LIGHT, elapsed = 130_000L),
                thresholds
            ).isEmpty()
        )

        val second = engine.evaluate(
            reading(thermalState = ThermalState.SEVERE, elapsed = 140_000L),
            thresholds
        )
        assertEquals(listOf(BatteryAlertType.THERMAL_THROTTLING), second.map { it.type })
    }

    @Test
    fun quietHours_handlesOvernightWraparoundAndCriticalTemperatureBypass() {
        assertTrue(BatteryAlertEngine.isWithinQuietHours(hourOfDay = 23, startHour = 23, endHour = 7))
        assertTrue(BatteryAlertEngine.isWithinQuietHours(hourOfDay = 2, startHour = 23, endHour = 7))
        assertTrue(!BatteryAlertEngine.isWithinQuietHours(hourOfDay = 7, startHour = 23, endHour = 7))
        assertTrue(!BatteryAlertEngine.isWithinQuietHours(hourOfDay = 15, startHour = 23, endHour = 7))
        assertTrue(BatteryAlertEngine.isWithinQuietHours(hourOfDay = 12, startHour = 9, endHour = 17))
        assertTrue(!BatteryAlertEngine.isWithinQuietHours(hourOfDay = 12, startHour = 8, endHour = 8))

        val engine = BatteryAlertEngine()
        val thresholds = AlertThresholds(
            chargeAlarmEnabled = true,
            chargeTargetPercent = 80,
            highTempAlarmEnabled = true,
            highTempCelsius = 40,
            coldChargeWarningEnabled = false,
            thermalThrottleAlertEnabled = false,
            quietHoursEnabled = true,
            quietHoursStartHour = 23,
            quietHoursEndHour = 7,
            quietHoursBypassCriticalTemp = true
        )

        // At 02:00 during quiet hours: 80% target is silenced, but 42C high temp STILL delivers!
        val events = engine.evaluate(
            reading = reading(level = 80, tempTenths = 420, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 1_000L),
            thresholds = thresholds,
            localHourOfDay = 2
        )
        assertEquals(listOf(BatteryAlertType.HIGH_TEMPERATURE), events.map { it.type })

        // With bypass disabled, even high temp is silenced in quiet hours
        engine.reset()
        val silenced = engine.evaluate(
            reading = reading(level = 80, tempTenths = 420, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 2_000L),
            thresholds = thresholds.copy(quietHoursBypassCriticalTemp = false),
            localHourOfDay = 2
        )
        assertTrue(silenced.isEmpty())
    }

    @Test
    fun fullChargeAndSlowChargerAlerts_triggerWithProperDebounceAndReset() {
        val engine = BatteryAlertEngine(alertCooldownMs = 60_000L)
        val thresholds = AlertThresholds(
            coldChargeWarningEnabled = false,
            thermalThrottleAlertEnabled = false,
            fullChargeAlertEnabled = true,
            slowChargerAlertEnabled = true
        )

        // Slow AC charger requires 3 consecutive slow readings (< 5W, < 75%, cool)
        val slow1 = reading(level = 40, plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 1_000L)
            .copy(powerMw = 3_000.0, currentNowMa = 750.0)
        assertTrue(engine.evaluate(slow1, thresholds, localHourOfDay = 12).isEmpty())
        assertTrue(engine.evaluate(slow1.copy(elapsedRealtimeMs = 2_000L), thresholds, localHourOfDay = 12).isEmpty())
        val slow3 = engine.evaluate(slow1.copy(elapsedRealtimeMs = 3_000L), thresholds, localHourOfDay = 12)
        assertEquals(listOf(BatteryAlertType.SLOW_CHARGER_DETECTED), slow3.map { it.type })

        // Full charge alert must NOT fire at 100% plugged while actively discharging under heavy load
        val heavyDrainPlugged = reading(level = 100, plug = PlugType.USB, mode = SessionMode.CHARGING, elapsed = 8_000L)
            .copy(currentNowMa = -650.0, powerMw = -2_600.0)
        assertTrue(engine.evaluate(heavyDrainPlugged, thresholds, localHourOfDay = 12).isEmpty())

        // Full charge trickle complete at 100% with 40 mA maintenance current
        val fullTrickle = reading(level = 100, plug = PlugType.AC, mode = SessionMode.FULL_PLUGGED, elapsed = 10_000L)
            .copy(currentNowMa = 40.0, powerMw = 170.0)
        val fullEvents = engine.evaluate(fullTrickle, thresholds, localHourOfDay = 12)
        assertEquals(listOf(BatteryAlertType.FULL_CHARGE_COMPLETE), fullEvents.map { it.type })
        // Repeat at 100% must not spam
        assertTrue(engine.evaluate(fullTrickle.copy(elapsedRealtimeMs = 15_000L), thresholds, localHourOfDay = 12).isEmpty())
    }

    private fun reading(
        level: Int = 55,
        tempTenths: Int = 300,
        plug: PlugType = PlugType.NONE,
        mode: SessionMode = SessionMode.DISCHARGING_ACTIVE,
        thermalState: ThermalState = ThermalState.NONE,
        elapsed: Long = 1_000L
    ): LiveBatteryReading {
        return LiveBatteryReading(
            timestampMs = 1_700_000_000_000L + elapsed,
            elapsedRealtimeMs = elapsed,
            uptimeMs = elapsed,
            levelPercent = level,
            currentNowMa = if (mode == SessionMode.CHARGING) 3000.0 else -400.0,
            currentAvgMa = if (mode == SessionMode.CHARGING) 3000.0 else -400.0,
            powerMw = if (mode == SessionMode.CHARGING) 12_000.0 else -1_600.0,
            voltageMv = 4000,
            temperatureTenthsC = tempTenths,
            chargeCounterUah = 2_800_000L,
            plugType = plug,
            chargeStatus = if (mode == SessionMode.CHARGING) BatteryChargeStatus.CHARGING else BatteryChargeStatus.DISCHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 20,
            mode = mode,
            rawCurrentNow = 400_000,
            rawCurrentAvg = 400_000,
            detectedPolarity = DetectedPolarity.INVERTED,
            thermalState = thermalState
        )
    }
}
