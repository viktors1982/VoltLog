package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnergyCostCalculatorTest {

    @Test
    fun compute_calculatesBatteryWhWallKwhCurrencyCostAndCo2ForWiredAndWireless() {
        val now = 1_750_000_000_000L
        val hour = 3_600_000L

        // Wired session: 4000 mAh added at avg 4.0 V => 16.0 Wh battery, 16 / 0.85 = 18.8235 Wh wall
        val wired = BatterySessionEntity(
            id = 1L,
            mode = SessionMode.CHARGING,
            plugType = PlugType.AC,
            isActive = false,
            startTimeMs = now - 2 * hour,
            endTimeMs = now - hour,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = hour,
            startUptimeMs = 0L,
            endUptimeMs = hour,
            startLevel = 10,
            endLevel = 90,
            startChargeCounterUah = 500_000L,
            endChargeCounterUah = 4_500_000L,
            avgCurrentMa = 4000.0,
            peakAbsCurrentMa = 5000.0,
            avgPowerW = 16.0,
            peakAbsPowerW = 20.0,
            avgTempC = 34.0,
            maxTempC = 37.0,
            minVoltageMv = 3800,
            maxVoltageMv = 4200,
            sampleCount = 60,
            currentSampleCount = 60,
            powerSampleCount = 60
        )

        // Wireless session: 2000 mAh at avg 4.0 V => 8.0 Wh battery, 8 / 0.70 = 11.4286 Wh wall
        val wireless = wired.copy(
            id = 2L,
            plugType = PlugType.WIRELESS,
            startTimeMs = now - 26 * hour,
            endTimeMs = now - 24 * hour,
            startChargeCounterUah = 1_000_000L,
            endChargeCounterUah = 3_000_000L
        )

        val summary = EnergyCostCalculator.compute(
            sessions = listOf(wired, wireless),
            designCapacityMah = 5000,
            pricePerKwh = 0.25
        )

        assertEquals(2, summary.chargingSessionCount)
        assertEquals(24.0, summary.totalBatteryWh, 0.05)
        val expectedWallKwh = ((16.0 / 0.85) + (8.0 / 0.70)) / 1000.0
        assertEquals(expectedWallKwh, summary.totalWallKwh, 0.0005)
        assertEquals(expectedWallKwh * 0.25, summary.totalCost, 0.0005)
        assertEquals(expectedWallKwh * 250.0, summary.co2Grams, 0.05)
        assertNotNull(summary.projectedYearlyKwh)
        assertTrue(summary.projectedYearlyCost!! > summary.totalCost)

        // New user on Day 2 viewing 30-day range: dataStartMs clamps spanDays to 2d instead of 30d
        val clamped30d = EnergyCostCalculator.compute(
            sessions = listOf(wired, wireless),
            designCapacityMah = 5000,
            pricePerKwh = 0.25,
            windowStartMs = now - 30L * 24L * hour,
            windowEndMs = now,
            dataStartMs = now - 2L * 24L * hour
        )
        assertEquals(2.0, clamped30d.spanDays, 0.05)
        assertEquals((expectedWallKwh / 2.0) * 365.0, clamped30d.projectedYearlyKwh!!, 0.05)
    }
}
