package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryHealthEstimatorTest {

    @Test
    fun estimate_computesPercentWeightedCapacityAndConfidenceLevels() {
        val now = 1_750_000_000_000L
        // Session 1: +20% (20 -> 40), +1000 mAh -> implied 5000 mAh
        val s1 = chargingSession(
            id = 1L,
            endTimeMs = now - 3 * DAY_MS,
            startLevel = 20,
            endLevel = 40,
            startUah = 1_000_000L,
            endUah = 2_000_000L
        )
        // Session 2: +60% (20 -> 80), +3060 mAh -> implied 5100 mAh
        val s2 = chargingSession(
            id = 2L,
            endTimeMs = now - 2 * DAY_MS,
            startLevel = 20,
            endLevel = 80,
            startUah = 1_020_000L,
            endUah = 4_080_000L
        )
        // Session 3: +20% (60 -> 80), +1020 mAh -> implied 5100 mAh
        val s3 = chargingSession(
            id = 3L,
            endTimeMs = now - DAY_MS,
            startLevel = 60,
            endLevel = 80,
            startUah = 3_060_000L,
            endUah = 4_080_000L
        )

        // Weighted: (1000 + 3060 + 1020) / ((20 + 60 + 20) / 100.0) = 5080 / 1.0 = 5080 mAh
        // Note unweighted mean would be (5000 + 5100 + 5100) / 3 = 5066.67 mAh!
        val report = BatteryHealthEstimator.estimate(
            sessions = listOf(s1, s2, s3),
            designCapacityMah = 5200,
            nowMs = now
        )

        assertEquals(3, report.qualifyingSessionCount)
        assertEquals(100, report.totalPercentMeasured)
        assertEquals(HealthConfidence.MEDIUM, report.confidence)
        assertEquals(5080.0, report.measuredFullCapacityMah!!, 0.5)
        assertEquals(5080.0 / 5200.0 * 100.0, report.healthPercent!!, 0.05)
        assertEquals(3, report.trendPoints.size)
    }

    @Test
    fun estimate_filtersShortActiveDischargingAndImplausibleSessions() {
        val now = 1_750_000_000_000L
        val shortSession = chargingSession(
            id = 1L,
            endTimeMs = now - 10_000L,
            startLevel = 70,
            endLevel = 80, // Only 10% < 15% threshold
            startUah = 3_500_000L,
            endUah = 4_000_000L
        )
        val activeSession = chargingSession(
            id = 2L,
            endTimeMs = now,
            startLevel = 20,
            endLevel = 80,
            startUah = 1_000_000L,
            endUah = 4_000_000L,
            isActive = true
        )
        val glitchSession = chargingSession(
            id = 3L,
            endTimeMs = now - 20_000L,
            startLevel = 20,
            endLevel = 40,
            startUah = 1_000_000L,
            endUah = 4_000_000L // Implies 15,000 mAh on a 5200 mAh phone -> implausible
        )
        val dischargeSession = chargingSession(
            id = 4L,
            endTimeMs = now - 30_000L,
            startLevel = 80,
            endLevel = 40,
            startUah = 4_000_000L,
            endUah = 2_000_000L,
            mode = SessionMode.DISCHARGING_ACTIVE
        )

        val report = BatteryHealthEstimator.estimate(
            sessions = listOf(shortSession, activeSession, glitchSession, dischargeSession),
            designCapacityMah = 5200,
            nowMs = now
        )

        assertEquals(0, report.qualifyingSessionCount)
        assertEquals(HealthConfidence.INSUFFICIENT, report.confidence)
        assertNull(report.measuredFullCapacityMah)
        assertNull(report.healthPercent)
        // Wear cycles still count recent charging sessions even if < 15% or active
        assertTrue(report.estimatedWearCycles30d > 0.2)
    }

    @Test
    fun estimate_reachesHighConfidenceAtTenSessions_andRespects30DayWearWindow() {
        val now = 1_750_000_000_000L
        val tenSessions = (1..10).map { i ->
            chargingSession(
                id = i.toLong(),
                endTimeMs = now - i * 5L * DAY_MS, // 5d..50d ago (6 within 30d, 4 older)
                startLevel = 20,
                endLevel = 80,
                startUah = 1_000_000L,
                endUah = 4_000_000L // 5000 mAh
            )
        }

        val report = BatteryHealthEstimator.estimate(
            sessions = tenSessions,
            designCapacityMah = 5000,
            nowMs = now
        )

        assertEquals(10, report.qualifyingSessionCount)
        assertEquals(HealthConfidence.HIGH, report.confidence)
        assertEquals(5000.0, report.measuredFullCapacityMah!!, 0.1)
        assertEquals(100.0, report.healthPercent!!, 0.1)
        // Exactly 6 sessions within 30 days (5d, 10d, 15d, 20d, 25d, 30d), each 20->80 = 0.20 cycles => 1.20 cycles
        assertEquals(1.20, report.estimatedWearCycles30d, 0.01)
    }

    @Test
    fun wearCycleCurve_matchesLithiumIonVoltageStressAnchorsAndIsAdditive() {
        assertEquals(0.0, BatteryHealthEstimator.estimateSessionWearCycles(50, 50), 0.0001)
        assertEquals(0.0, BatteryHealthEstimator.estimateSessionWearCycles(80, 20), 0.0001)
        assertEquals(1.00, BatteryHealthEstimator.estimateSessionWearCycles(0, 100), 0.001)
        assertEquals(0.20, BatteryHealthEstimator.estimateSessionWearCycles(20, 80), 0.001)
        assertEquals(0.85, BatteryHealthEstimator.estimateSessionWearCycles(20, 100), 0.001)
        assertEquals(0.65, BatteryHealthEstimator.estimateSessionWearCycles(80, 100), 0.001)

        // Additivity across split charging sessions
        val split = BatteryHealthEstimator.estimateSessionWearCycles(20, 55) +
            BatteryHealthEstimator.estimateSessionWearCycles(55, 80)
        assertEquals(BatteryHealthEstimator.estimateSessionWearCycles(20, 80), split, 0.0001)
    }

    private fun chargingSession(
        id: Long,
        endTimeMs: Long,
        startLevel: Int,
        endLevel: Int,
        startUah: Long?,
        endUah: Long?,
        isActive: Boolean = false,
        mode: SessionMode = SessionMode.CHARGING
    ): BatterySessionEntity {
        val durationMs = 3_600_000L
        return BatterySessionEntity(
            id = id,
            mode = mode,
            plugType = if (mode == SessionMode.CHARGING) PlugType.AC else PlugType.NONE,
            isActive = isActive,
            startTimeMs = endTimeMs - durationMs,
            endTimeMs = endTimeMs,
            startElapsedRealtimeMs = 1_000L,
            endElapsedRealtimeMs = 1_000L + durationMs,
            startUptimeMs = 1_000L,
            endUptimeMs = 1_000L + durationMs,
            startLevel = startLevel,
            endLevel = endLevel,
            startChargeCounterUah = startUah,
            endChargeCounterUah = endUah,
            avgCurrentMa = 3000.0,
            peakAbsCurrentMa = 5000.0,
            avgPowerW = 13.0,
            peakAbsPowerW = 22.0,
            avgTempC = 34.0,
            maxTempC = 37.0,
            minVoltageMv = 4000,
            maxVoltageMv = 4400,
            sampleCount = 60,
            currentSampleCount = 60,
            powerSampleCount = 60
        )
    }

    companion object {
        private const val DAY_MS = 24L * 3_600_000L
    }
}
