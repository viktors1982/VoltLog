package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class InternalResistanceEstimatorTest {

    @Test
    fun estimate_computesMedianMilliohmsFromLoadTransitionsAndFiltersNoise() {
        val t0 = 1_750_000_000_000L
        // Synthetic healthy cell with true R = 80 mOhm (80 mV sag per 1000 mA load step)
        // V_ocv = 4000 mV
        val samples = listOf(
            // Pair 1: I = -200 -> -1200 mA (ΔI = -1000 mA), V = 3984 -> 3904 mV (ΔV = -80 mV) => 80 mΩ
            sample(1L, t0, 75, -200.0, 3984),
            sample(2L, t0 + 5_000L, 75, -1200.0, 3904),
            // Pair 2: I = -1200 -> -400 mA (ΔI = +800 mA), V = 3904 -> 3972 mV (ΔV = +68 mV) => 85 mΩ
            sample(3L, t0 + 10_000L, 75, -400.0, 3972),
            // Pair 3: I = -400 -> -1400 mA (ΔI = -1000 mA), V = 3972 -> 3897 mV (ΔV = -75 mV) => 75 mΩ
            sample(4L, t0 + 15_000L, 75, -1400.0, 3897),
            // Noise pair 1: level changed (75 -> 74) -> must be ignored
            sample(5L, t0 + 20_000L, 74, -400.0, 3970),
            // Noise pair 2: gap > 60s -> must be ignored
            sample(6L, t0 + 120_000L, 74, -1400.0, 3500),
            // Noise pair 3: opposite unphysical sign (current dropped, voltage dropped too) -> ignored
            sample(7L, t0 + 125_000L, 74, -400.0, 3400)
        )

        val est = InternalResistanceEstimator.estimate(samples)
        assertNotNull(est)
        assertEquals(3, est!!.pairCount)
        assertEquals(80.0, est.medianMilliohms, 0.1)
        assertEquals(80.0, est.voltageSagPerAmpMv, 0.1)
        assertEquals(ResistanceCondition.HEALTHY, est.condition)
    }

    @Test
    fun estimate_returnsNullWhenFewerThanThreeValidPairs() {
        val t0 = 1_750_000_000_000L
        val samples = listOf(
            sample(1L, t0, 70, -200.0, 3980),
            sample(2L, t0 + 5_000L, 70, -300.0, 3970) // |ΔI| = 100 mA < 300 mA threshold
        )
        assertNull(InternalResistanceEstimator.estimate(samples))
    }

    private fun sample(
        id: Long,
        ts: Long,
        level: Int,
        currentMa: Double,
        voltageMv: Int
    ) = BatterySampleEntity(
        id = id,
        sessionId = 1L,
        timestampMs = ts,
        elapsedRealtimeMs = ts,
        uptimeMs = ts,
        mode = SessionMode.DISCHARGING_ACTIVE,
        levelPercent = level,
        currentNowMa = currentMa,
        currentAvgMa = currentMa,
        powerMw = currentMa * voltageMv / 1000.0,
        voltageMv = voltageMv,
        temperatureTenthsC = 300,
        chargeCounterUah = 3_500_000L,
        plugType = PlugType.NONE,
        chargeStatus = BatteryChargeStatus.DISCHARGING,
        health = BatteryHealthState.GOOD,
        isScreenOn = true,
        isPowerSaveMode = false,
        cycleCount = 12,
        rawCurrentNow = currentMa.toInt()
    )
}
