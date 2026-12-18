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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElectrochemicalAgingAnalyzerTest {

    private fun sample(
        id: Long,
        tsMs: Long,
        level: Int,
        tempTenthsC: Int,
        mode: SessionMode = SessionMode.DISCHARGING_ACTIVE
    ) = BatterySampleEntity(
        id = id,
        sessionId = 1L,
        timestampMs = tsMs,
        elapsedRealtimeMs = tsMs,
        uptimeMs = tsMs,
        mode = mode,
        levelPercent = level,
        currentNowMa = -400.0,
        currentAvgMa = -400.0,
        powerMw = -1500.0,
        voltageMv = 3900,
        temperatureTenthsC = tempTenthsC,
        chargeCounterUah = 2_500_000L,
        plugType = if (mode == SessionMode.CHARGING) PlugType.AC else PlugType.NONE,
        chargeStatus = if (mode == SessionMode.CHARGING) BatteryChargeStatus.CHARGING else BatteryChargeStatus.DISCHARGING,
        health = BatteryHealthState.GOOD,
        isScreenOn = true,
        isPowerSaveMode = false,
        cycleCount = 10,
        rawCurrentNow = 400_000
    )

    @Test
    fun calendarAging_emptyAndSingleSampleHandledCleanly() {
        val empty = CalendarAgingAnalyzer.analyze(emptyList())
        assertEquals(0, empty.sampleCount)
        assertEquals(CalendarAgingRisk.OPTIMAL, empty.risk)
        assertNull(empty.meanSocPercent)

        val single = CalendarAgingAnalyzer.analyze(listOf(sample(1L, 1000L, 50, 250)))
        assertEquals(1, single.sampleCount)
        assertEquals(1.0, single.meanArrheniusFactor, 0.05)
        assertEquals(CalendarAgingRisk.OPTIMAL, single.risk)
    }

    @Test
    fun calendarAging_highTempAndHighSocTriggersSynergisticSeiStress() {
        val coolMid = (0..10).map { i -> sample(i.toLong(), i * 60_000L, 50, 240) }
        val hotFull = (0..10).map { i -> sample(i.toLong(), i * 60_000L, 98, 410) }

        val coolReport = CalendarAgingAnalyzer.analyze(coolMid)
        val hotReport = CalendarAgingAnalyzer.analyze(hotFull)

        assertEquals(CalendarAgingRisk.OPTIMAL, coolReport.risk)
        assertEquals(0L, coolReport.highSocDurationMs)

        assertEquals(CalendarAgingRisk.HIGH, hotReport.risk)
        assertTrue(hotReport.seiStressMultiplier > 3.5)
        assertTrue(hotReport.hotHighSocDurationMs > 0L)
        assertTrue(hotReport.estimatedAnnualFadePct > coolReport.estimatedAnnualFadePct * 3.0)
    }

    @Test
    fun cRateAndPlating_detectsColdFastChargingPlatingRisk() {
        val base = LiveBatteryReading(
            timestampMs = 1_750_000_000_000L,
            elapsedRealtimeMs = 10_000L,
            uptimeMs = 10_000L,
            levelPercent = 40,
            currentNowMa = 2600.0, // 0.52C on 5000 mAh
            currentAvgMa = 2500.0,
            powerMw = 10_500.0,
            voltageMv = 4050,
            temperatureTenthsC = 80, // 8.0 °C
            chargeCounterUah = 2_000_000L,
            plugType = PlugType.AC,
            chargeStatus = BatteryChargeStatus.CHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 20,
            mode = SessionMode.CHARGING,
            rawCurrentNow = -2_600_000,
            rawCurrentAvg = -2_500_000,
            detectedPolarity = DetectedPolarity.INVERTED
        )

        val coldFast = CRateAndPlatingAnalyzer.analyze(base, 5000)!!
        assertEquals(0.52, coldFast.cRate, 0.01)
        assertEquals(CRateTier.MODERATE, coldFast.tier)
        assertEquals(LithiumPlatingRisk.CRITICAL, coldFast.platingRisk)

        val warmSameCurrent = CRateAndPlatingAnalyzer.analyze(base.copy(temperatureTenthsC = 310), 5000)!!
        assertEquals(LithiumPlatingRisk.NONE, warmSameCurrent.platingRisk)

        val freezingAnyCharge = CRateAndPlatingAnalyzer.analyze(
            base.copy(temperatureTenthsC = 40, currentNowMa = 500.0),
            5000
        )!!
        assertEquals(LithiumPlatingRisk.CRITICAL, freezingAnyCharge.platingRisk)
    }

    @Test
    fun rulForecaster_classifiesFreshApproachingAndPastKneeCorrectly() {
        val freshHealth = BatteryHealthReport(
            measuredFullCapacityMah = 5050.0,
            healthPercent = 97.1,
            qualifyingSessionCount = 8,
            totalPercentMeasured = 480,
            confidence = HealthConfidence.MEDIUM,
            estimatedWearCycles30d = 12.0,
            trendPoints = emptyList()
        )
        val freshRul = BatteryRulForecaster.forecast(freshHealth, hardwareCycleCount = 45)
        assertNotNull(freshRul)
        assertEquals(BatteryLifecycleStage.FRESH, freshRul!!.stage)
        assertTrue(freshRul.estimatedRemainingCyclesTo80 > 400)
        assertTrue((freshRul.estimatedMonthsTo80 ?: 0) > 20)

        val agedHealth = freshHealth.copy(healthPercent = 83.0)
        val agedIr = InternalResistanceEstimate(260.0, 260.0, 12, ResistanceCondition.AGED)
        val kneeRul = BatteryRulForecaster.forecast(agedHealth, hardwareCycleCount = 620, internalResistance = agedIr)!!
        assertEquals(BatteryLifecycleStage.APPROACHING_KNEE, kneeRul.stage)
        assertTrue(kneeRul.resistancePenaltyApplied)

        val degradedHealth = freshHealth.copy(healthPercent = 77.5)
        val pastKnee = BatteryRulForecaster.forecast(degradedHealth, hardwareCycleCount = 950)!!
        assertEquals(BatteryLifecycleStage.PAST_KNEE, pastKnee.stage)
        assertEquals(0, pastKnee.estimatedRemainingCyclesTo80)
        assertEquals(0, pastKnee.estimatedMonthsTo80)
        assertTrue((pastKnee.estimatedMonthsTo70Eol ?: 0) > 0)
    }

    @Test
    fun socWindowAnalyzer_rewards20To80SweetSpotOverFullSwings() {
        val sweetSamples = (0..10).map { i -> sample(i.toLong(), i * 60_000L, 45 + (i % 20), 290) }
        val peakSamples = (0..10).map { i -> sample(i.toLong(), i * 60_000L, 96, 360) }

        val shallowSession = BatterySessionEntity(
            id = 1L, mode = SessionMode.CHARGING, plugType = PlugType.AC, isActive = false,
            startTimeMs = 0L, endTimeMs = 1_800_000L, startElapsedRealtimeMs = 0L, endElapsedRealtimeMs = 1_800_000L,
            startUptimeMs = 0L, endUptimeMs = 1_800_000L, startLevel = 35, endLevel = 75,
            startChargeCounterUah = null, endChargeCounterUah = null, avgCurrentMa = 2000.0, peakAbsCurrentMa = 2500.0,
            avgPowerW = 8.0, peakAbsPowerW = 10.0, avgTempC = 31.0, maxTempC = 33.0, minVoltageMv = 3900, maxVoltageMv = 4200,
            sampleCount = 20, currentSampleCount = 20, powerSampleCount = 20
        )
        val deepDischarge = shallowSession.copy(
            id = 2L, mode = SessionMode.DISCHARGING_ACTIVE, plugType = PlugType.NONE,
            startLevel = 98, endLevel = 8
        )

        val sweet = SocWindowAnalyzer.analyze(sweetSamples, listOf(shallowSession))
        val harsh = SocWindowAnalyzer.analyze(peakSamples, listOf(deepDischarge))

        assertEquals(100.0, sweet.optimalPct, 0.1)
        assertEquals(0, sweet.deepDischargeCount)
        assertTrue(sweet.cycleLifeMultiplier > 1.8)

        assertEquals(100.0, harsh.peakVoltagePct, 0.1)
        assertEquals(1, harsh.deepDischargeCount)
        assertTrue(sweet.cycleLifeMultiplier > harsh.cycleLifeMultiplier)
    }
}
