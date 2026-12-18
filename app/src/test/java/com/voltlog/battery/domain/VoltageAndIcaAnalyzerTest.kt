package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoltageAndIcaAnalyzerTest {

    private fun sample(
        id: Long,
        tsMs: Long,
        level: Int,
        voltageMv: Int,
        currentMa: Double,
        chargeCounterUah: Long,
        mode: SessionMode = SessionMode.CHARGING
    ) = BatterySampleEntity(
        id = id,
        sessionId = 1L,
        timestampMs = tsMs,
        elapsedRealtimeMs = tsMs,
        uptimeMs = tsMs,
        mode = mode,
        levelPercent = level,
        currentNowMa = currentMa,
        currentAvgMa = currentMa,
        powerMw = currentMa * voltageMv / 1000.0,
        voltageMv = voltageMv,
        temperatureTenthsC = 320,
        chargeCounterUah = chargeCounterUah,
        plugType = if (mode == SessionMode.CHARGING) PlugType.AC else PlugType.NONE,
        chargeStatus = if (mode == SessionMode.CHARGING) BatteryChargeStatus.CHARGING else BatteryChargeStatus.DISCHARGING,
        health = BatteryHealthState.GOOD,
        isScreenOn = true,
        isPowerSaveMode = false,
        cycleCount = 15,
        rawCurrentNow = (-currentMa * 1000).toInt()
    )

    @Test
    fun voltageProfile_buildsMonotonicOcvCurveAndFlagsCeilingAndJumps() {
        val healthy = listOf(
            sample(1L, 0L, 15, 3680, -300.0, 750_000L, SessionMode.DISCHARGING_ACTIVE),
            sample(2L, 3_600_000L, 35, 3810, -300.0, 1_750_000L, SessionMode.DISCHARGING_ACTIVE),
            sample(3L, 7_200_000L, 55, 3930, -300.0, 2_750_000L, SessionMode.DISCHARGING_ACTIVE),
            sample(4L, 10_800_000L, 85, 4180, -300.0, 4_250_000L, SessionMode.DISCHARGING_ACTIVE)
        )
        val okReport = VoltageProfileAnalyzer.analyze(healthy, internalResistanceMilliohms = 100.0)
        assertEquals(FuelGaugeHealth.CALIBRATED, okReport.fuelGaugeHealth)
        assertFalse(okReport.highVoltageCeilingStress)
        assertFalse(okReport.lowVoltageKneeSag)
        assertEquals(0, okReport.suddenPercentJumpCount)
        assertEquals(4, okReport.bins.size)

        val drifted = listOf(
            sample(1L, 0L, 95, 4440, 1500.0, 4_750_000L, SessionMode.CHARGING),
            sample(2L, 20_000L, 88, 4100, -500.0, 4_400_000L, SessionMode.DISCHARGING_ACTIVE), // 7% jump!
            sample(3L, 40_000L, 80, 4020, -500.0, 4_000_000L, SessionMode.DISCHARGING_ACTIVE), // 8% jump!
            sample(4L, 60_000L, 70, 3500, -500.0, 3_500_000L, SessionMode.DISCHARGING_ACTIVE)  // 10% jump + sag!
        )
        val driftReport = VoltageProfileAnalyzer.analyze(drifted)
        assertTrue(driftReport.highVoltageCeilingStress)
        assertTrue(driftReport.lowVoltageKneeSag)
        assertEquals(3, driftReport.suddenPercentJumpCount)
        assertEquals(FuelGaugeHealth.RECALIBRATION_RECOMMENDED, driftReport.fuelGaugeHealth)
    }

    @Test
    fun incrementalCapacity_extractsDqDvPeakAndCoulombicBalance() {
        // Simulated slow staging plateau around 3960-4040 mV where dQ/dV peaks sharply
        val chargeSamples = listOf(
            sample(1L, 0L, 20, 3840, 2000.0, 1_000_000L),
            sample(2L, 60_000L, 25, 3900, 2000.0, 1_250_000L),      // dQ=250, dV=60mV -> 4167 mAh/V
            sample(3L, 120_000L, 38, 3940, 2000.0, 1_900_000L),     // dQ=650, dV=40mV -> 16250 mAh/V (peak!)
            sample(4L, 180_000L, 52, 3980, 2000.0, 2_600_000L),     // dQ=700, dV=40mV -> 17500 mAh/V (peak!)
            sample(5L, 240_000L, 62, 4060, 2000.0, 3_100_000L),     // dQ=500, dV=80mV -> 6250 mAh/V
            sample(6L, 300_000L, 70, 4160, 1800.0, 3_500_000L)      // dQ=400, dV=100mV -> 4000 mAh/V
        )
        val chargeSession = BatterySessionEntity(
            id = 1L, mode = SessionMode.CHARGING, plugType = PlugType.AC, isActive = false,
            startTimeMs = 0L, endTimeMs = 3_600_000L, startElapsedRealtimeMs = 0L, endElapsedRealtimeMs = 3_600_000L,
            startUptimeMs = 0L, endUptimeMs = 3_600_000L, startLevel = 20, endLevel = 80,
            startChargeCounterUah = 1_000_000L, endChargeCounterUah = 4_000_000L, // 50 mAh/%
            avgCurrentMa = 3000.0, peakAbsCurrentMa = 3500.0, avgPowerW = 12.0, peakAbsPowerW = 14.0,
            avgTempC = 32.0, maxTempC = 34.0, minVoltageMv = 3840, maxVoltageMv = 4200,
            sampleCount = 60, currentSampleCount = 60, powerSampleCount = 60
        )
        val dischargeSession = chargeSession.copy(
            id = 2L, mode = SessionMode.DISCHARGING_ACTIVE, plugType = PlugType.NONE,
            startLevel = 80, endLevel = 40,
            startChargeCounterUah = 4_000_000L, endChargeCounterUah = 2_020_000L // 49.5 mAh/% -> 99.0% balance
        )

        val ica = IncrementalCapacityAnalyzer.analyze(chargeSamples, listOf(chargeSession, dischargeSession))
        assertNotNull(ica.peakVoltageMv)
        assertTrue(ica.peakVoltageMv!! in 3900..4020)
        assertNotNull(ica.peakDqDvMahPerV)
        assertTrue(ica.peakDqDvMahPerV!! > 10_000.0)
        assertNotNull(ica.coulombicBalancePercent)
        assertEquals(99.0, ica.coulombicBalancePercent!!, 0.5)
    }

    @Test
    fun incrementalCapacity_handlesHighFrequency2SecondSamplesWithTinyVoltageStepsAndNoise() {
        // Simulates real Android 2-5s telemetry where consecutive dV is only 0..2 mV (with ±1 mV jitter)
        // and voltage flattens around the 3960-4000 mV graphite staging plateau.
        val samples = mutableListOf<BatterySampleEntity>()
        var qUah = 1_000_000L
        var ts = 0L
        var id = 1L

        // Region 1: 3820 -> 3940 mV steep rise (120 mV over 40 samples = 3 mV/sample, 10 mAh/sample -> ~3333 mAh/V)
        for (i in 0 until 40) {
            val v = 3820 + i * 3 + (if (i % 3 == 0) -1 else 1)
            samples.add(sample(id++, ts, 20 + i / 4, v, 2000.0, qUah))
            qUah += 10_000L
            ts += 5_000L
        }
        // Region 2: 3940 -> 3990 mV flat staging plateau (50 mV over 60 samples = <1 mV/sample, 12 mAh/sample -> ~14400 mAh/V PEAK!)
        for (i in 0 until 60) {
            val v = 3940 + (i * 50) / 60 + (if (i % 4 == 0) -1 else 0)
            samples.add(sample(id++, ts, 30 + i / 2, v, 2000.0, qUah))
            qUah += 12_000L
            ts += 5_000L
        }
        // Region 3: 3990 -> 4150 mV steep tail (160 mV over 40 samples = 4 mV/sample, 10 mAh/sample -> ~2500 mAh/V)
        for (i in 0 until 40) {
            val v = 3990 + i * 4
            samples.add(sample(id++, ts, 60 + i / 2, v, 1800.0, qUah))
            qUah += 10_000L
            ts += 5_000L
        }

        val ica = IncrementalCapacityAnalyzer.analyze(samples)
        assertNotNull("Expected non-null dQ/dV peak on 5s noisy telemetry", ica.peakVoltageMv)
        assertTrue("Expected peak near 3940-4010 mV plateau, got ${ica.peakVoltageMv}", ica.peakVoltageMv!! in 3920..4020)
        assertTrue("Expected plateau peak > 9000 mAh/V, got ${ica.peakDqDvMahPerV}", (ica.peakDqDvMahPerV ?: 0.0) > 9_000.0)
    }

    @Test
    fun voltageProfile_doesNotFalseFlagNormalFastChargingAsFuelGaugeJump() {
        // 65W+ fast charging can legitimately rise +5% within 60 seconds
        val fastCharge = listOf(
            sample(1L, 0L, 20, 3900, 6000.0, 1_000_000L, SessionMode.CHARGING),
            sample(2L, 55_000L, 25, 3960, 6000.0, 1_250_000L, SessionMode.CHARGING),
            sample(3L, 110_000L, 30, 4010, 6000.0, 1_500_000L, SessionMode.CHARGING)
        )
        val report = VoltageProfileAnalyzer.analyze(fastCharge, internalResistanceMilliohms = 80.0)
        assertEquals(0, report.suddenPercentJumpCount)
        assertEquals(FuelGaugeHealth.CALIBRATED, report.fuelGaugeHealth)
    }
}
