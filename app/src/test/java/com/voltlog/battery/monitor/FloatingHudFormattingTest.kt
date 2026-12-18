package com.voltlog.battery.monitor

import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.HudMetricMode
import com.voltlog.battery.data.model.HudSizeMode
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.data.model.ThermalState
import com.voltlog.battery.util.ShortcutAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingHudFormattingTest {

    @Test
    fun formatHudText_supportsAllFourMetricModesUnitsAndThermalBadges() {
        val reading = LiveBatteryReading(
            timestampMs = 1_750_000_000_000L,
            elapsedRealtimeMs = 10_000L,
            uptimeMs = 10_000L,
            levelPercent = 74,
            currentNowMa = -1380.0,
            currentAvgMa = -1300.0,
            powerMw = -5_410.0,
            voltageMv = 3920,
            temperatureTenthsC = 382,
            chargeCounterUah = 3_800_000L,
            plugType = PlugType.NONE,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 10,
            mode = SessionMode.DISCHARGING_ACTIVE,
            rawCurrentNow = 1_380_000,
            rawCurrentAvg = 1_300_000,
            detectedPolarity = DetectedPolarity.INVERTED,
            thermalState = ThermalState.NONE
        )

        assertEquals(
            "-5.4W • 38.2°C • 74%",
            FloatingHudOverlay.formatHudText(reading, TemperatureUnit.CELSIUS, HudMetricMode.POWER_TEMP)
        )
        assertEquals(
            "-1380mA • 3.92V • 74%",
            FloatingHudOverlay.formatHudText(reading, TemperatureUnit.CELSIUS, HudMetricMode.CURRENT_VOLT)
        )
        assertEquals(
            "-5.4W • 38°C",
            FloatingHudOverlay.formatHudText(reading, TemperatureUnit.CELSIUS, HudMetricMode.COMPACT_WATTS)
        )
        assertEquals(
            "-5.4W • -1380mA • 38.2°C • 74%",
            FloatingHudOverlay.formatHudText(reading, TemperatureUnit.CELSIUS, HudMetricMode.FULL_TELEMETRY)
        )

        val throttled = reading.copy(thermalState = ThermalState.SEVERE)
        assertTrue(
            FloatingHudOverlay.formatHudText(throttled, TemperatureUnit.FAHRENHEIT, HudMetricMode.POWER_TEMP)
                .contains("THROT")
        )
        assertTrue(
            FloatingHudOverlay.formatHudText(throttled, TemperatureUnit.FAHRENHEIT, HudMetricMode.POWER_TEMP)
                .contains("°F")
        )

        assertTrue(FloatingHudOverlay.textSizeSpFor(HudSizeMode.COMPACT) < FloatingHudOverlay.textSizeSpFor(HudSizeMode.NORMAL))
        assertTrue(FloatingHudOverlay.textSizeSpFor(HudSizeMode.NORMAL) < FloatingHudOverlay.textSizeSpFor(HudSizeMode.LARGE))
    }

    @Test
    fun shortcutAction_parsesKnownAndUnknownTargetsSafely() {
        assertEquals(ShortcutAction.CHARGER_BENCHMARK, ShortcutAction.fromExtra("benchmark"))
        assertEquals(ShortcutAction.CALCULATOR, ShortcutAction.fromExtra("CALCULATOR"))
        assertEquals(ShortcutAction.ANALYTICS, ShortcutAction.fromExtra("analytics"))
        assertEquals(ShortcutAction.SESSIONS, ShortcutAction.fromExtra("sessions"))
        assertNull(ShortcutAction.fromExtra(""))
        assertNull(ShortcutAction.fromExtra("unknown"))
        assertNull(ShortcutAction.fromExtra(null))
    }
}
