package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargingIntelligenceAnalyzerTest {

    private fun session(
        id: Long,
        mode: SessionMode,
        plugType: PlugType,
        durationMs: Long,
        startLevel: Int,
        endLevel: Int,
        avgPowerW: Double = 15.0,
        peakPowerW: Double = 20.0,
        avgCurrentMa: Double = 3500.0,
        peakCurrentMa: Double = 4500.0,
        avgTempC: Double = 32.0,
        maxTempC: Double = 34.0
    ) = BatterySessionEntity(
        id = id,
        mode = mode,
        plugType = plugType,
        isActive = false,
        startTimeMs = 1_750_000_000_000L,
        endTimeMs = 1_750_000_000_000L + durationMs,
        startElapsedRealtimeMs = 0L,
        endElapsedRealtimeMs = durationMs,
        startUptimeMs = 0L,
        endUptimeMs = durationMs,
        startLevel = startLevel,
        endLevel = endLevel,
        startChargeCounterUah = startLevel * 50_000L,
        endChargeCounterUah = endLevel * 50_000L,
        avgCurrentMa = avgCurrentMa,
        peakAbsCurrentMa = peakCurrentMa,
        avgPowerW = avgPowerW,
        peakAbsPowerW = peakPowerW,
        avgTempC = avgTempC,
        maxTempC = maxTempC,
        minVoltageMv = 3900,
        maxVoltageMv = 4350,
        sampleCount = 60,
        currentSampleCount = 60,
        powerSampleCount = 60
    )

    @Test
    fun chargingSourceComparator_quantifiesWirelessHeatPenaltyAndWiredSpeedRatio() {
        val wired = session(1L, SessionMode.CHARGING, PlugType.AC, 1_800_000L, 20, 80, avgPowerW = 24.0, avgTempC = 33.0, maxTempC = 35.0)
        val wireless = session(2L, SessionMode.CHARGING, PlugType.WIRELESS, 3_600_000L, 20, 80, avgPowerW = 8.0, avgTempC = 39.5, maxTempC = 42.0)

        val comp = ChargingSourceComparator.compare(listOf(wired, wireless))
        assertEquals(2, comp.stats.size)
        assertNotNull(comp.wirelessTempPenaltyC)
        assertEquals(6.5, comp.wirelessTempPenaltyC!!, 0.1)
        assertEquals(3.0, comp.wiredSpeedAdvantageRatio!!, 0.1)
    }

    @Test
    fun trickleSoakAnalyzer_distinguishes100PercentSoakFrom80PercentBypassHold() {
        val bypass80 = session(1L, SessionMode.FULL_PLUGGED, PlugType.AC, 6L * 3_600_000L, 80, 80, avgTempC = 27.0, maxTempC = 28.0)
        val onlyBypass = TrickleSoakAnalyzer.analyze(listOf(bypass80))
        assertEquals(SoakRiskGrade.A_PLUS, onlyBypass.grade)
        assertEquals(0L, onlyBypass.totalSoakDurationMs)
        assertEquals(6L * 3_600_000L, onlyBypass.bypassHoldDurationMs)

        val overnightHotSoak = session(2L, SessionMode.FULL_PLUGGED, PlugType.WIRELESS, 5L * 3_600_000L, 100, 100, avgTempC = 37.0, maxTempC = 39.0)
        val badSoak = TrickleSoakAnalyzer.analyze(listOf(bypass80, overnightHotSoak))
        assertEquals(5L * 3_600_000L, badSoak.totalSoakDurationMs)
        assertEquals(1, badSoak.overnightSoakCount)
        assertEquals(SoakRiskGrade.C, badSoak.grade)
    }

    @Test
    fun bypassChargingDetector_identifies80LimitBypassThermalPauseAndFullFloat() {
        val base = LiveBatteryReading(
            timestampMs = 1_750_000_000_000L,
            elapsedRealtimeMs = 10_000L,
            uptimeMs = 10_000L,
            levelPercent = 80,
            currentNowMa = 12.0,
            currentAvgMa = 10.0,
            powerMw = 50.0,
            voltageMv = 4150,
            temperatureTenthsC = 300,
            chargeCounterUah = 4_000_000L,
            plugType = PlugType.AC,
            chargeStatus = BatteryChargeStatus.NOT_CHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 12,
            mode = SessionMode.FULL_PLUGGED,
            rawCurrentNow = -12_000,
            rawCurrentAvg = -10_000,
            detectedPolarity = DetectedPolarity.INVERTED
        )

        val limit80 = BypassChargingDetector.detectLive(base)
        assertEquals(BypassPowerMode.LIMIT_80_BYPASS, limit80.mode)
        assertTrue(limit80.isBypassActive)

        val thermalPause = BypassChargingDetector.detectLive(base.copy(levelPercent = 55, temperatureTenthsC = 410))
        assertEquals(BypassPowerMode.THERMAL_PAUSE, thermalPause.mode)
        assertTrue(thermalPause.isBypassActive)

        val fullFloat = BypassChargingDetector.detectLive(base.copy(levelPercent = 100, chargeStatus = BatteryChargeStatus.FULL))
        assertEquals(BypassPowerMode.FULL_FLOAT_HOLD, fullFloat.mode)
        assertFalse(fullFloat.isBypassActive)

        val activelyCharging = BypassChargingDetector.detectLive(
            base.copy(mode = SessionMode.CHARGING, chargeStatus = BatteryChargeStatus.CHARGING, currentNowMa = 3000.0)
        )
        assertEquals(BypassPowerMode.INACTIVE, activelyCharging.mode)
    }

    @Test
    fun chargingSessionScorer_awardsAPlusToCool80ChargeAndLowGradeToHot100Charge() {
        val ideal = session(
            id = 1L, mode = SessionMode.CHARGING, plugType = PlugType.AC,
            durationMs = 2_400_000L, startLevel = 25, endLevel = 80,
            avgPowerW = 12.0, peakPowerW = 14.0, avgCurrentMa = 2800.0, peakCurrentMa = 3200.0,
            avgTempC = 30.5, maxTempC = 33.0
        )
        val harsh = session(
            id = 2L, mode = SessionMode.CHARGING, plugType = PlugType.AC,
            durationMs = 3_600_000L, startLevel = 5, endLevel = 100,
            avgPowerW = 28.0, peakPowerW = 45.0, avgCurrentMa = 6800.0, peakCurrentMa = 9500.0,
            avgTempC = 41.5, maxTempC = 45.5
        )

        val idealScore = ChargingSessionScorer.score(ideal, 5000)!!
        val harshScore = ChargingSessionScorer.score(harsh, 5000)!!

        assertEquals(ChargeQualityGrade.A_PLUS, idealScore.grade)
        assertTrue(idealScore.score >= 90)
        assertTrue(idealScore.ccPhaseDurationMs > 0L)
        assertEquals(0L, idealScore.cvTaperDurationMs)

        assertEquals(ChargeQualityGrade.D, harshScore.grade)
        assertTrue(harshScore.score < 54)
        assertTrue(harshScore.cvTaperDurationMs > 0L)
    }

    @Test
    fun chargingSessionScorer_ignoresUnrelatedSessionSamplesAndScalesCcCvToSessionDuration() {
        val targetSession = session(
            id = 42L,
            mode = SessionMode.CHARGING,
            plugType = PlugType.AC,
            durationMs = 3_600_000L, // 60 min total
            startLevel = 40,
            endLevel = 100
        )
        fun sampleFor(sessId: Long, tsOffsetMs: Long, level: Int) =
            com.voltlog.battery.data.local.BatterySampleEntity(
                id = tsOffsetMs,
                sessionId = sessId,
                timestampMs = targetSession.startTimeMs + tsOffsetMs,
                elapsedRealtimeMs = tsOffsetMs,
                uptimeMs = tsOffsetMs,
                mode = SessionMode.CHARGING,
                levelPercent = level,
                currentNowMa = 2500.0,
                currentAvgMa = 2500.0,
                powerMw = 10_000.0,
                voltageMv = 4150,
                temperatureTenthsC = 320,
                chargeCounterUah = level * 50_000L,
                plugType = PlugType.AC,
                chargeStatus = BatteryChargeStatus.CHARGING,
                health = BatteryHealthState.GOOD,
                isScreenOn = false,
                isPowerSaveMode = false,
                cycleCount = 10,
                rawCurrentNow = -2_500_000
            )

        // Mix target session samples (50% CC below 80%, 50% CV >= 80%, with 15-min downsampled gaps!)
        // PLUS unrelated session 99 samples all at 100% that must NOT contaminate session 42.
        val mixedSamples = listOf(
            sampleFor(42L, 0L, 40),
            sampleFor(42L, 900_000L, 60),
            sampleFor(42L, 1_800_000L, 80),
            sampleFor(42L, 2_700_000L, 92),
            sampleFor(42L, 3_600_000L, 100),
            sampleFor(99L, 100_000L, 100),
            sampleFor(99L, 200_000L, 100),
            sampleFor(99L, 3_500_000L, 100)
        )

        val score = ChargingSessionScorer.score(targetSession, 5000, mixedSamples)!!
        assertEquals(3_600_000L, score.ccPhaseDurationMs + score.cvTaperDurationMs)
        assertEquals(1_800_000L, score.ccPhaseDurationMs)
        assertEquals(1_800_000L, score.cvTaperDurationMs)
    }
}
