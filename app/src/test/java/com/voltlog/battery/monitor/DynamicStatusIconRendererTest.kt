package com.voltlog.battery.monitor

import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.StatusIconMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DynamicStatusIconRendererTest {

    @Test
    fun formatIconLines_formatsCurrentPowerTempAndBatteryModeProperly() {
        val discharging = makeReading(currentMa = -384.0, powerMw = -1536.0, tempTenths = 316)
        val fastCharging = makeReading(currentMa = 4260.0, powerMw = 18_700.0, tempTenths = 362)

        assertNull(DynamicStatusIconRenderer.formatIconLines(discharging, StatusIconMode.BATTERY))
        assertNull(DynamicStatusIconRenderer.formatIconLines(null, StatusIconMode.CURRENT_MA))

        assertEquals("-384" to "mA", DynamicStatusIconRenderer.formatIconLines(discharging, StatusIconMode.CURRENT_MA))
        assertEquals("+4.3" to "A", DynamicStatusIconRenderer.formatIconLines(fastCharging, StatusIconMode.CURRENT_MA))

        assertEquals("-1.5" to "W", DynamicStatusIconRenderer.formatIconLines(discharging, StatusIconMode.POWER_W))
        assertEquals("19" to "W", DynamicStatusIconRenderer.formatIconLines(fastCharging, StatusIconMode.POWER_W))

        assertEquals("32°" to "C", DynamicStatusIconRenderer.formatIconLines(discharging, StatusIconMode.TEMPERATURE_C))
        assertEquals("36°" to "C", DynamicStatusIconRenderer.formatIconLines(fastCharging, StatusIconMode.TEMPERATURE_C))

        // Rounding boundary at 999.6 mA must promote to A instead of "+1000" / "-1000" mA
        val nearOneAmpPos = makeReading(currentMa = 999.6, powerMw = 4000.0, tempTenths = 300)
        val nearOneAmpNeg = makeReading(currentMa = -999.6, powerMw = -4000.0, tempTenths = 300)
        assertEquals("+1.0" to "A", DynamicStatusIconRenderer.formatIconLines(nearOneAmpPos, StatusIconMode.CURRENT_MA))
        assertEquals("-1.0" to "A", DynamicStatusIconRenderer.formatIconLines(nearOneAmpNeg, StatusIconMode.CURRENT_MA))
    }

    @Test
    fun helperUtilities_normalizeHalEpochAndFallbackAppNames() {
        assertEquals(1_735_689_600_000L, BatteryHardwareReader.normalizeEpochSecondsToMs(1_735_689_600L))
        assertNull(BatteryHardwareReader.normalizeEpochSecondsToMs(0L))
        assertNull(BatteryHardwareReader.normalizeEpochSecondsToMs(-1L))
        assertNull(BatteryHardwareReader.normalizeEpochSecondsToMs(Long.MAX_VALUE))

        assertEquals("Youtube", AppUsageReader.fallbackNameFromPackage("com.google.android.youtube"))
        assertEquals("Camera", AppUsageReader.fallbackNameFromPackage("com.example.camera"))
    }

    private fun makeReading(
        currentMa: Double?,
        powerMw: Double?,
        tempTenths: Int
    ): LiveBatteryReading {
        return LiveBatteryReading(
            timestampMs = 1_750_000_000_000L,
            elapsedRealtimeMs = 10_000L,
            uptimeMs = 10_000L,
            levelPercent = 64,
            currentNowMa = currentMa,
            currentAvgMa = currentMa,
            powerMw = powerMw,
            voltageMv = 4000,
            temperatureTenthsC = tempTenths,
            chargeCounterUah = 3_200_000L,
            plugType = PlugType.NONE,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 12,
            mode = SessionMode.DISCHARGING_ACTIVE,
            rawCurrentNow = 384_000,
            rawCurrentAvg = 384_000,
            detectedPolarity = DetectedPolarity.INVERTED
        )
    }
}
