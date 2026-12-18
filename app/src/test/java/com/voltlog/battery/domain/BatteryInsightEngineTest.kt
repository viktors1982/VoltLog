package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryInsightEngineTest {

    @Test
    fun analyze_detectsVampireDrainHotChargingSlowCableAndFullTopOffs() {
        val now = 1_750_000_000_000L
        val hour = 3_600_000L

        val hotFullCharge1 = chargeSession(1L, now - 4 * hour, now - 3 * hour, 20, 100, 18.0, 43.2)
        val hotFullCharge2 = chargeSession(2L, now - 30 * hour, now - 29 * hour, 30, 100, 17.0, 39.0)
        val slowAcCharge = chargeSession(3L, now - 50 * hour, now - 48 * hour, 25, 45, 3.2, 32.0)
        val fullCharge3 = chargeSession(4L, now - 72 * hour, now - 71 * hour, 40, 100, 15.0, 36.0)

        val vampireIdle = BatterySessionEntity(
            id = 5L,
            mode = SessionMode.IDLE_SCREEN_OFF,
            plugType = PlugType.NONE,
            isActive = false,
            startTimeMs = now - 10 * hour,
            endTimeMs = now - 4 * hour,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = 6 * hour,
            startUptimeMs = 0L,
            endUptimeMs = 2 * hour, // 66% deep sleep -> wakelock warning!
            startLevel = 80,
            endLevel = 65, // 15% in 6h = 2.5%/h
            startChargeCounterUah = null,
            endChargeCounterUah = null,
            avgCurrentMa = -130.0,
            peakAbsCurrentMa = 130.0,
            avgPowerW = -0.5,
            peakAbsPowerW = 0.5,
            avgTempC = 25.0,
            maxTempC = 27.0,
            minVoltageMv = 3900,
            maxVoltageMv = 4050,
            sampleCount = 4,
            currentSampleCount = 4,
            powerSampleCount = 4
        )
        val scorecard = OvernightStandbyEvaluator.findLatestScorecard(listOf(vampireIdle), 5200)

        val insights = BatteryInsightEngine.analyze(
            sessions = listOf(hotFullCharge1, hotFullCharge2, slowAcCharge, fullCharge3),
            designCapacityMah = 5200,
            overnightScorecard = scorecard,
            nowMs = now
        )

        val types = insights.map { it.type }.toSet()
        assertTrue(BatteryInsightType.OVERNIGHT_VAMPIRE_DRAIN in types)
        assertTrue(BatteryInsightType.HOT_CHARGING_STRESS in types)
        assertTrue(BatteryInsightType.SLOW_AC_CABLE_DETECTED in types)
        assertTrue(BatteryInsightType.HIGH_WEAR_HABIT in types)
        assertTrue(BatteryInsightType.HEALTHY_STREAK !in types)
    }

    @Test
    fun analyze_reportsPositiveHealthyStreakWhenNoWarningsExist() {
        val now = 1_750_000_000_000L
        val hour = 3_600_000L
        val cleanCharge = chargeSession(1L, now - 3 * hour, now - 2 * hour, 25, 80, 22.0, 35.0)
        val insights = BatteryInsightEngine.analyze(
            sessions = listOf(cleanCharge),
            designCapacityMah = 5200,
            thermalReport = ThermalExposureAnalyzer.analyze(emptyList()),
            nowMs = now
        )
        val streak = insights.firstOrNull { it.type == BatteryInsightType.HEALTHY_STREAK }
        assertTrue(streak != null && streak.severity == InsightSeverity.POSITIVE)
        // Must not fabricate 100/100 score when thermal report has 0 samples
        assertNull(streak?.primaryValue)
    }

    @Test
    fun analyze_picksMostRecentSlowAcSessionAndUsesThermalPeakForCriticalSeverity() {
        val now = 1_750_000_000_000L
        val hour = 3_600_000L
        val olderSlow = chargeSession(1L, now - 100 * hour, now - 99 * hour, 20, 40, 2.5, 32.0)
        val newerSlow = chargeSession(2L, now - 2 * hour, now - 1 * hour, 20, 45, 4.4, 33.0)
        val hotReport = ThermalExposureReport(
            totalDurationMs = 10 * 60_000L,
            coolDurationMs = 0L,
            optimalDurationMs = 0L,
            warmDurationMs = 0L,
            hotDurationMs = 10 * 60_000L,
            hotChargingDurationMs = 10 * 60_000L,
            hotActiveDurationMs = 0L,
            weightedAvgTempC = 43.5,
            peakTempC = 44.2,
            minTempC = 42.0,
            safetyScore = 10,
            sampleCount = 60
        )

        val insights = BatteryInsightEngine.analyze(
            sessions = listOf(olderSlow, newerSlow),
            designCapacityMah = 5200,
            thermalReport = hotReport,
            nowMs = now
        )
        val slow = insights.first { it.type == BatteryInsightType.SLOW_AC_CABLE_DETECTED }
        assertEquals(4.4, slow.primaryValue!!, 0.01)

        val hot = insights.first { it.type == BatteryInsightType.HOT_CHARGING_STRESS }
        assertEquals(InsightSeverity.CRITICAL, hot.severity)
        assertEquals(44.2, hot.primaryValue!!, 0.01)
    }

    private fun chargeSession(
        id: Long,
        startMs: Long,
        endMs: Long,
        startLvl: Int,
        endLvl: Int,
        avgPowerW: Double,
        maxTempC: Double
    ) = BatterySessionEntity(
        id = id,
        mode = SessionMode.CHARGING,
        plugType = PlugType.AC,
        isActive = false,
        startTimeMs = startMs,
        endTimeMs = endMs,
        startElapsedRealtimeMs = 0L,
        endElapsedRealtimeMs = endMs - startMs,
        startUptimeMs = 0L,
        endUptimeMs = endMs - startMs,
        startLevel = startLvl,
        endLevel = endLvl,
        startChargeCounterUah = null,
        endChargeCounterUah = null,
        avgCurrentMa = avgPowerW * 1000.0 / 4.2,
        peakAbsCurrentMa = avgPowerW * 1000.0 / 4.2,
        avgPowerW = avgPowerW,
        peakAbsPowerW = avgPowerW,
        avgTempC = maxTempC - 2.0,
        maxTempC = maxTempC,
        minVoltageMv = 4000,
        maxVoltageMv = 4350,
        sampleCount = 60,
        currentSampleCount = 60,
        powerSampleCount = 60
    )
}
