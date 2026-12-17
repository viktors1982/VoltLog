package com.voltlog.battery.domain

import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargerBenchmarkEngineTest {

    @Test
    fun summarize_returnsNullForEmptySamples() {
        assertNull(ChargerBenchmarkEngine.summarize("Empty", emptyList(), 60))
    }

    @Test
    fun summarize_steadyFastPdChargerProducesHighStabilityAndAccurateMetrics() {
        val samples = (0 until 10).map { i ->
            sample(
                ts = 1_750_000_000_000L + i * 1_000L,
                level = 30 + (i / 5),
                currentMa = 6000.0,
                voltageMv = 4400 + i * 10,
                tempTenths = 320 + i * 2,
                plugType = PlugType.AC
            )
        }

        val result = ChargerBenchmarkEngine.summarize("  Google 45W PPS  ", samples, 60)
        assertNotNull(result)
        result!!
        assertEquals("Google 45W PPS", result.label)
        assertEquals(PlugType.AC, result.plugType)
        assertEquals(60, result.durationSec)
        assertEquals(30, result.startLevelPercent)
        assertEquals(31, result.endLevelPercent)
        assertEquals(6000.0, result.avgCurrentMa, 0.01)
        assertEquals(6000.0, result.peakCurrentMa, 0.01)
        assertEquals(4400, result.minVoltageMv)
        assertEquals(4490, result.maxVoltageMv)
        assertEquals(1.8, result.tempDeltaC, 0.05)
        assertEquals(100.0, result.stabilityPercent, 0.01)
        assertEquals(10, result.sampleCount)
    }

    @Test
    fun summarize_unstableCableReducesStabilityPercent_andHandlesFallbackLabel() {
        val samples = listOf(
            sample(ts = 1_000L, level = 40, currentMa = 1000.0, voltageMv = 4100, tempTenths = 300, plugType = PlugType.USB),
            sample(ts = 2_000L, level = 40, currentMa = 3000.0, voltageMv = 4200, tempTenths = 310, plugType = PlugType.USB),
            sample(ts = 3_000L, level = 40, currentMa = 1000.0, voltageMv = 4100, tempTenths = 315, plugType = PlugType.USB),
            sample(ts = 4_000L, level = 41, currentMa = 3000.0, voltageMv = 4250, tempTenths = 320, plugType = PlugType.USB)
        )

        val result = ChargerBenchmarkEngine.summarize("   ", samples, 30)!!
        assertEquals("Charger Test", result.label)
        assertEquals(2000.0, result.avgCurrentMa, 0.01)
        assertEquals(3000.0, result.peakCurrentMa, 0.01)
        // mean = 2000, stddev = 1000 -> CV = 0.5 -> stability = 50%
        assertEquals(50.0, result.stabilityPercent, 0.1)
        assertTrue(result.peakPowerW > result.avgPowerW)
    }

    private fun sample(
        ts: Long,
        level: Int,
        currentMa: Double,
        voltageMv: Int,
        tempTenths: Int,
        plugType: PlugType
    ): LiveBatteryReading {
        return LiveBatteryReading(
            timestampMs = ts,
            elapsedRealtimeMs = ts,
            uptimeMs = ts,
            levelPercent = level,
            currentNowMa = currentMa,
            currentAvgMa = currentMa,
            powerMw = currentMa * (voltageMv / 1000.0),
            voltageMv = voltageMv,
            temperatureTenthsC = tempTenths,
            chargeCounterUah = 2_500_000L,
            plugType = plugType,
            chargeStatus = BatteryChargeStatus.CHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 15,
            mode = SessionMode.CHARGING,
            rawCurrentNow = (-currentMa * 1000).toInt(),
            rawCurrentAvg = (-currentMa * 1000).toInt(),
            detectedPolarity = DetectedPolarity.INVERTED
        )
    }
}
