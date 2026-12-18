package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalExposureAnalyzerTest {

    @Test
    fun analyze_handlesEmptyAndSingleSampleGracefully() {
        val empty = ThermalExposureAnalyzer.analyze(emptyList())
        assertEquals(0L, empty.totalDurationMs)
        assertNull(empty.weightedAvgTempC)
        assertEquals(100, empty.safetyScore)

        val singleHot = ThermalExposureAnalyzer.analyze(listOf(sample(1L, 0L, 420, SessionMode.CHARGING)))
        assertEquals(42.0, singleHot.peakTempC!!, 0.01)
        assertEquals(40, singleHot.safetyScore)

        // Multiple hot samples with identical timestamp (totalDurationMs == 0) must still score low
        val sameTsHot = ThermalExposureAnalyzer.analyze(
            listOf(
                sample(1L, 1000L, 425, SessionMode.CHARGING),
                sample(2L, 1000L, 430, SessionMode.CHARGING)
            )
        )
        assertEquals(0L, sameTsHot.totalDurationMs)
        assertTrue(sameTsHot.safetyScore <= 40)
    }

    @Test
    fun analyze_splitsFourThermalZonesCapsSleepGapsAndSeparatesChargingVsActiveHeat() {
        val t0 = 1_750_000_000_000L
        val samples = listOf(
            // 60s Cool (27C)
            sample(1L, t0, 270, SessionMode.DISCHARGING_ACTIVE),
            sample(2L, t0 + 60_000L, 280, SessionMode.DISCHARGING_ACTIVE),
            // 60s Optimal (32C)
            sample(3L, t0 + 120_000L, 320, SessionMode.DISCHARGING_ACTIVE),
            sample(4L, t0 + 180_000L, 330, SessionMode.DISCHARGING_ACTIVE),
            // 60s Hot while CHARGING (41.5C)
            sample(5L, t0 + 240_000L, 415, SessionMode.CHARGING),
            sample(6L, t0 + 300_000L, 425, SessionMode.CHARGING),
            // 10-hour gap should be capped to 120s instead of dominating the entire day
            sample(7L, t0 + 300_000L + 36_000_000L, 410, SessionMode.DISCHARGING_ACTIVE),
            sample(8L, t0 + 300_000L + 36_060_000L, 412, SessionMode.DISCHARGING_ACTIVE)
        )

        val report = ThermalExposureAnalyzer.analyze(samples)
        assertEquals(8, report.sampleCount)
        assertEquals(27.0, report.minTempC!!, 0.01)
        assertEquals(42.5, report.peakTempC!!, 0.01)
        assertTrue(report.coolDurationMs >= 60_000L)
        assertTrue(report.hotChargingDurationMs >= 60_000L)
        assertTrue(report.hotActiveDurationMs >= 60_000L)
        // Gap cap verification: total duration must be <= 600s, NOT 10 hours
        assertTrue(report.totalDurationMs <= 600_000L)
        assertTrue(report.safetyScore in 0..75)
        assertTrue(report.hasElevatedHeat)
    }

    private fun sample(
        id: Long,
        ts: Long,
        tempTenths: Int,
        mode: SessionMode
    ) = BatterySampleEntity(
        id = id,
        sessionId = 1L,
        timestampMs = ts,
        elapsedRealtimeMs = ts,
        uptimeMs = ts,
        mode = mode,
        levelPercent = 60,
        currentNowMa = -400.0,
        currentAvgMa = -400.0,
        powerMw = -1600.0,
        voltageMv = 3950,
        temperatureTenthsC = tempTenths,
        chargeCounterUah = 3_000_000L,
        plugType = if (mode == SessionMode.CHARGING) PlugType.AC else PlugType.NONE,
        chargeStatus = if (mode == SessionMode.CHARGING) BatteryChargeStatus.CHARGING else BatteryChargeStatus.DISCHARGING,
        health = BatteryHealthState.GOOD,
        isScreenOn = mode == SessionMode.DISCHARGING_ACTIVE,
        isPowerSaveMode = false,
        cycleCount = 10,
        rawCurrentNow = 400_000
    )
}
