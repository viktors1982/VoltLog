package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvancedBatteryScienceAnalyzerTest {

    @Test
    fun differentialVoltageAnalyzer_computesCurveAndClassifiesLliVsLam() {
        val baseTs = 1_750_000_000_000L
        val samples = (0..15).map { i ->
            val soc = 20 + i * 4
            val uah = 1_000_000L + i * 200_000L // +200 mAh per step
            val volt = 3_750 + i * 35 + if (i in 7..9) 45 else 0 // staging peak around ~50% SoC
            BatterySampleEntity(
                id = i.toLong() + 1L,
                sessionId = 1L,
                timestampMs = baseTs + i * 30_000L,
                elapsedRealtimeMs = i * 30_000L,
                uptimeMs = i * 30_000L,
                mode = SessionMode.CHARGING,
                levelPercent = soc,
                currentNowMa = 1_500.0, // ~0.3C clean charging rate
                currentAvgMa = 1_500.0,
                powerMw = 6_000.0,
                voltageMv = volt,
                temperatureTenthsC = 300,
                chargeCounterUah = uah,
                plugType = PlugType.AC,
                chargeStatus = BatteryChargeStatus.CHARGING,
                health = BatteryHealthState.GOOD,
                isScreenOn = false,
                isPowerSaveMode = false,
                cycleCount = 50,
                rawCurrentNow = null
            )
        }

        val healthy = DifferentialVoltageAnalyzer.analyze(
            samples = samples,
            designCapacityMah = 5000,
            internalResistanceMilliohms = 95.0
        )
        assertTrue(healthy.points.size >= 5)
        assertNotNull(healthy.primaryPeakSocPercent)
        assertEquals(DegradationMode.HEALTHY_BALANCED, healthy.degradationMode)

        val highSeiCalendar = CalendarAgingReport(
            totalDurationMs = 10_000_000L,
            highSocDurationMs = 4_800_000L,
            hotHighSocDurationMs = 2_200_000L,
            meanSocPercent = 78.0,
            meanArrheniusFactor = 1.6,
            seiStressMultiplier = 2.4,
            estimatedAnnualFadePct = 7.5,
            risk = CalendarAgingRisk.HIGH,
            sampleCount = 100
        )
        val lli = DifferentialVoltageAnalyzer.analyze(
            samples = samples,
            designCapacityMah = 5000,
            internalResistanceMilliohms = 95.0,
            calendarAging = highSeiCalendar
        )
        assertEquals(DegradationMode.LLI_DOMINANT, lli.degradationMode)
    }

    @Test
    fun tempCompensatedResistance_removesColdWeatherBiasAndDetectsRisingTrend() {
        // Arrhenius symmetry check: predict(r25, T) -> normalize(..., T) == r25
        val rAt5C = TempCompensatedResistanceAnalyzer.predictResistanceAtTemp(100.0, 5.0)
        assertTrue("Cold 5°C resistance must exceed 25°C baseline", rAt5C > 150.0)
        val backTo25 = TempCompensatedResistanceAnalyzer.normalizeResistanceTo25C(rAt5C, 5.0)
        assertEquals(100.0, backTo25, 1.5)

        // Build 10 transitions: first 5 at 90 mOhm (at 25C), next 5 at 120 mOhm (at 25C) -> ACCELERATING (+33%)
        val samples = mutableListOf<BatterySampleEntity>()
        val baseTs = 1_750_000_000_000L
        var id = 1L
        for (pair in 0 until 10) {
            val trueR = if (pair < 5) 90.0 else 120.0
            val ts0 = baseTs + pair * 300_000L
            val v0 = 4_000
            val i0 = -300.0
            val i1 = -1_300.0 // dI = -1000 mA
            val v1 = v0 - trueR.toInt() // dV = -trueR mV
            samples.add(
                BatterySampleEntity(
                    id = id++, sessionId = 1L, timestampMs = ts0, elapsedRealtimeMs = ts0, uptimeMs = ts0,
                    mode = SessionMode.DISCHARGING_ACTIVE, levelPercent = 65,
                    currentNowMa = i0, currentAvgMa = i0, powerMw = i0 * v0 / 1000.0,
                    voltageMv = v0, temperatureTenthsC = 250, chargeCounterUah = 3_000_000L,
                    plugType = PlugType.NONE, chargeStatus = BatteryChargeStatus.DISCHARGING,
                    health = BatteryHealthState.GOOD, isScreenOn = true, isPowerSaveMode = false,
                    cycleCount = 10, rawCurrentNow = null
                )
            )
            samples.add(
                BatterySampleEntity(
                    id = id++, sessionId = 1L, timestampMs = ts0 + 5_000L, elapsedRealtimeMs = ts0 + 5_000L, uptimeMs = ts0 + 5_000L,
                    mode = SessionMode.DISCHARGING_ACTIVE, levelPercent = 65,
                    currentNowMa = i1, currentAvgMa = i1, powerMw = i1 * v1 / 1000.0,
                    voltageMv = v1, temperatureTenthsC = 250, chargeCounterUah = 3_000_000L,
                    plugType = PlugType.NONE, chargeStatus = BatteryChargeStatus.DISCHARGING,
                    health = BatteryHealthState.GOOD, isScreenOn = true, isPowerSaveMode = false,
                    cycleCount = 10, rawCurrentNow = null
                )
            )
        }
        val report = TempCompensatedResistanceAnalyzer.analyze(samples)
        assertEquals(ImpedanceTrend.ACCELERATING, report.trend)
        assertTrue((report.impedanceChangePercent ?: 0.0) > 25.0)
    }

    @Test
    fun voltageHysteresisAnalyzer_measuresChargeVsDischargeGapAndRelaxationDrop() {
        val baseTs = 1_750_000_000_000L
        val samples = listOf(
            // Charging at 50% SoC: 4050 mV @ +1000mA -> quasi-OCV = 3950 mV (with R=100 mOhm)
            sample(1L, baseTs, SessionMode.CHARGING, PlugType.AC, 50, 1000.0, 4_050),
            // 5 min later unplugged idle at 50% SoC: relaxed down to 3930 mV (drop 120 mV!)
            sample(2L, baseTs + 5 * 60_000L, SessionMode.IDLE_SCREEN_OFF, PlugType.NONE, 50, -50.0, 3_930),
            // Discharging at 50% SoC: 3820 mV @ -500mA -> quasi-OCV = 3870 mV => hysteresis = 80 mV
            sample(3L, baseTs + 20 * 60_000L, SessionMode.DISCHARGING_ACTIVE, PlugType.NONE, 50, -500.0, 3_820),
            sample(4L, baseTs + 25 * 60_000L, SessionMode.DISCHARGING_ACTIVE, PlugType.NONE, 50, -500.0, 3_820)
        )
        val report = VoltageHysteresisAnalyzer.analyze(samples, internalResistanceMilliohms = 100.0)
        assertEquals(1, report.pairedSocBins)
        assertNotNull(report.meanHysteresisMv)
        assertTrue((report.meanHysteresisMv ?: 0.0) in 40.0..120.0)
        assertEquals(1, report.relaxationEventCount)
        assertEquals(120.0, report.avgPostChargeRelaxationDropMv!!, 0.5)
    }

    @Test
    fun coldShutdownAndPeukert_warnsOnLowVoltageInColdWeatherAndComputesPeukertCapacity() {
        val coldLowReading = LiveBatteryReading(
            timestampMs = 1_750_000_000_000L,
            elapsedRealtimeMs = 10_000L,
            uptimeMs = 10_000L,
            levelPercent = 18,
            currentNowMa = -1_800.0,
            currentAvgMa = -1_800.0,
            powerMw = -6_500.0,
            voltageMv = 3_560,
            temperatureTenthsC = 20, // 2.0 °C freezing cold
            chargeCounterUah = 900_000L,
            plugType = PlugType.NONE,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 400,
            mode = SessionMode.DISCHARGING_ACTIVE,
            rawCurrentNow = 1_800_000,
            rawCurrentAvg = 1_800_000,
            detectedPolarity = DetectedPolarity.STANDARD
        )
        val report = ColdShutdownAndPeukertAnalyzer.analyze(
            liveReading = coldLowReading,
            designCapacityMah = 5000,
            r25Milliohms = 150.0
        )!!
        assertEquals(ShutdownRiskLevel.HIGH_SHUTDOWN_RISK, report.liveShutdownRisk)
        assertEquals(ShutdownRiskLevel.HIGH_SHUTDOWN_RISK, report.coldZeroCShutdownRisk)
        assertTrue("Cold Peukert capacity must be significantly reduced", report.peukertEffectiveCapacityPercent < 95.0)
        assertTrue(report.peukertEffectiveCapacityMah in 2_500..4_800)
    }

    @Test
    fun longitudinalTrendAndAnomalyDetector_identifyImprovementAndOutlierSession() {
        val nowMs = 1_750_000_000_000L
        val dayMs = 24L * 3_600_000L
        // Previous week: high active drain (-20%/h), warm (37C)
        val prevSessions = (8..12).map { d ->
            dischargeSession(
                id = d.toLong(),
                startMs = nowMs - d * dayMs,
                durationHours = 1.0,
                startLevel = 80,
                endLevel = 60,
                avgTempC = 37.0,
                maxTempC = 39.0
            )
        }
        // Current week: much lower drain (-10%/h), cooler (31C) -> IMPROVING
        val curSessions = (1..5).map { d ->
            dischargeSession(
                id = (100 + d).toLong(),
                startMs = nowMs - d * dayMs,
                durationHours = 1.0,
                startLevel = 80,
                endLevel = 70,
                avgTempC = 31.0,
                maxTempC = 33.0
            )
        }
        val trend = LongitudinalTrendAnalyzer.analyze(prevSessions + curSessions, 5000, nowMs)
        assertEquals(WeeklyTrendVerdict.IMPROVING, trend.verdict)
        assertTrue((trend.activeDrainDeltaPercent ?: 0.0) < -40.0)
        assertTrue((trend.tempDeltaC ?: 0.0) < -4.0)

        // Add 1 rogue active drain session (-35%/h, 44C) -> AnomalyDetector flags it!
        val rogue = dischargeSession(
            id = 999L,
            startMs = nowMs - 3_600_000L,
            durationHours = 1.0,
            startLevel = 85,
            endLevel = 50,
            avgTempC = 42.0,
            maxTempC = 44.5
        )
        val anomalyReport = DrainAnomalyDetector.detect(curSessions + rogue, 5000)
        assertTrue(anomalyReport.anomalies.any { it.sessionId == 999L && it.kind == SessionAnomalyKind.HIGH_ACTIVE_DRAIN })
        assertTrue(anomalyReport.anomalies.any { it.sessionId == 999L && it.kind == SessionAnomalyKind.THERMAL_SPIKE_SESSION })
    }

    @Test
    fun differentialVoltageAnalyzer_fallsBackToFastChargingRatesForModernPdPhones() {
        val baseTs = 1_750_000_000_000L
        // 5000 mAh battery fast-charging at 4750 mA (0.95C USB-PD PPS)
        val fastPdSamples = (0..14).map { i ->
            val soc = 20 + i * 4
            val uah = 1_000_000L + i * 200_000L
            val volt = 4_150 + i * 28 + if (i in 6..8) 35 else 0
            sample(
                id = (i + 1).toLong(),
                ts = baseTs + i * 20_000L,
                mode = SessionMode.CHARGING,
                plug = PlugType.AC,
                level = soc,
                currentMa = 4_750.0,
                voltageMv = volt
            ).copy(chargeCounterUah = uah)
        }
        val report = DifferentialVoltageAnalyzer.analyze(
            samples = fastPdSamples,
            designCapacityMah = 5000,
            internalResistanceMilliohms = 90.0
        )
        assertTrue("Expected fast-charge DVA fallback curve", report.points.size >= 4)
        assertNotNull(report.primaryPeakSocPercent)
        assertEquals(DegradationMode.HEALTHY_BALANCED, report.degradationMode)
    }

    @Test
    fun coldShutdownAndPeukert_subtractsChargingIrInflationForTrueOcvMargin() {
        // Low SoC (12%) at 5 C while charging at +2.5 A: V_term = 3950 mV is inflated by +I*R above OCV (~3500 mV)
        val coldChargingLow = LiveBatteryReading(
            timestampMs = 1_750_000_000_000L,
            elapsedRealtimeMs = 10_000L,
            uptimeMs = 10_000L,
            levelPercent = 12,
            currentNowMa = 2_500.0,
            currentAvgMa = 2_500.0,
            powerMw = 9_875.0,
            voltageMv = 3_950,
            temperatureTenthsC = 50, // 5.0 C
            chargeCounterUah = 600_000L,
            plugType = PlugType.AC,
            chargeStatus = BatteryChargeStatus.CHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 300,
            mode = SessionMode.CHARGING,
            rawCurrentNow = 2_500_000,
            rawCurrentAvg = 2_500_000,
            detectedPolarity = DetectedPolarity.STANDARD
        )
        val report = ColdShutdownAndPeukertAnalyzer.analyze(
            liveReading = coldChargingLow,
            designCapacityMah = 5000,
            r25Milliohms = 120.0
        )!!
        // At 5C with R_25=120mOhm, R(5C) ~= 222mOhm -> OCV ~= 3950 - 555 = 3395 mV,
        // so 2.5A burst predicts severe shutdown risk (NOT falsely inflated +95 mV SAFE/CAUTION)!
        assertEquals(ShutdownRiskLevel.HIGH_SHUTDOWN_RISK, report.liveShutdownRisk)
        assertTrue("Expected negative or near-zero margin after stripping charging IR", report.shutdownMarginMv < 0)
    }

    private fun sample(
        id: Long,
        ts: Long,
        mode: SessionMode,
        plug: PlugType,
        level: Int,
        currentMa: Double,
        voltageMv: Int
    ) = BatterySampleEntity(
        id = id, sessionId = 1L, timestampMs = ts, elapsedRealtimeMs = ts, uptimeMs = ts,
        mode = mode, levelPercent = level, currentNowMa = currentMa, currentAvgMa = currentMa,
        powerMw = currentMa * voltageMv / 1000.0, voltageMv = voltageMv, temperatureTenthsC = 280,
        chargeCounterUah = level * 50_000L, plugType = plug,
        chargeStatus = if (mode == SessionMode.CHARGING) BatteryChargeStatus.CHARGING else BatteryChargeStatus.DISCHARGING,
        health = BatteryHealthState.GOOD, isScreenOn = mode != SessionMode.IDLE_SCREEN_OFF,
        isPowerSaveMode = false, cycleCount = 15, rawCurrentNow = null
    )

    private fun dischargeSession(
        id: Long,
        startMs: Long,
        durationHours: Double,
        startLevel: Int,
        endLevel: Int,
        avgTempC: Double,
        maxTempC: Double
    ): BatterySessionEntity {
        val durMs = (durationHours * 3_600_000.0).toLong()
        return BatterySessionEntity(
            id = id,
            mode = SessionMode.DISCHARGING_ACTIVE,
            plugType = PlugType.NONE,
            isActive = false,
            startTimeMs = startMs,
            endTimeMs = startMs + durMs,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = durMs,
            startUptimeMs = 0L,
            endUptimeMs = durMs,
            startLevel = startLevel,
            endLevel = endLevel,
            startChargeCounterUah = startLevel * 50_000L,
            endChargeCounterUah = endLevel * 50_000L,
            avgCurrentMa = -500.0,
            peakAbsCurrentMa = 900.0,
            avgPowerW = -2.0,
            peakAbsPowerW = 3.6,
            avgTempC = avgTempC,
            maxTempC = maxTempC,
            minVoltageMv = 3800,
            maxVoltageMv = 4100,
            sampleCount = 60,
            currentSampleCount = 60,
            powerSampleCount = 60
        )
    }
}
