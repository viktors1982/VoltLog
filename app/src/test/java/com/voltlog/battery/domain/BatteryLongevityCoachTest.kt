package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryLongevityCoachTest {

    @Test
    fun evaluate_tracksHealthyStreaksComplianceAndWearSavedVersus100Percent() {
        val now = 1_750_000_000_000L
        val day = 24L * 3_600_000L

        val sessions = listOf(
            // 2 healthy charges (streak 2)
            charge(1L, now - 6 * day, 20, 80),
            charge(2L, now - 5 * day, 25, 81), // within 80 + 2% tolerance -> healthy
            // 1 full 100% top-off -> breaks streak
            charge(3L, now - 4 * day, 20, 100),
            // 3 consecutive healthy charges -> current streak 3, best streak 3
            charge(4L, now - 3 * day, 30, 80),
            charge(5L, now - 2 * day, 20, 79),
            charge(6L, now - 1 * day, 25, 80)
        )

        val report = BatteryLongevityCoach.evaluate(
            chargingSessions = sessions,
            goalCapPercent = 80,
            measuredHealthPercent = 96.0,
            nowMs = now
        )

        assertEquals(6, report.totalEvaluatedSessions)
        assertEquals(5, report.compliantSessionsCount)
        assertEquals(3, report.currentHealthyStreak)
        assertEquals(3, report.bestHealthyStreak)
        assertEquals(83, report.compliancePercent)
        assertTrue(report.wearCyclesSaved30d > 2.0)
        assertTrue(report.wearCyclesIf100Percent30d > report.wearCyclesActual30d)
        assertNotNull(report.projectedMonthsTo80Health)
        // Normalized 6-day wear (~10-12 cycles/mo) must give a realistic multi-year projection, NOT 180-month clamp
        assertTrue(report.projectedMonthsTo80Health!! in 30..140)
    }

    @Test
    fun evaluate_normalizesShortSpanAndReturnsNullWithTooFewSessions() {
        val now = 1_750_000_000_000L
        val day = 24L * 3_600_000L

        val tooFew = BatteryLongevityCoach.evaluate(
            chargingSessions = listOf(
                charge(1L, now - 2 * day, 10, 100),
                charge(2L, now - 1 * day, 10, 100)
            ),
            goalCapPercent = 80,
            measuredHealthPercent = 100.0,
            nowMs = now
        )
        assertNull(tooFew.projectedMonthsTo80Health)

        // 3 heavy 0->100% charges in 3 days (~30 cycles/30d) -> ~33 months, NOT 180 months!
        val threeDaysHeavy = BatteryLongevityCoach.evaluate(
            chargingSessions = listOf(
                charge(1L, now - 2 * day, 0, 100),
                charge(2L, now - 1 * day, 0, 100),
                charge(3L, now - 3_600_000L, 0, 100)
            ),
            goalCapPercent = 80,
            measuredHealthPercent = 100.0,
            nowMs = now
        )
        assertNotNull(threeDaysHeavy.projectedMonthsTo80Health)
        assertTrue(threeDaysHeavy.projectedMonthsTo80Health!! in 15..60)

        // Already at 78% health -> 0 months remaining
        val degraded = BatteryLongevityCoach.evaluate(
            chargingSessions = listOf(
                charge(1L, now - 2 * day, 0, 100),
                charge(2L, now - 1 * day, 0, 100),
                charge(3L, now - 3_600_000L, 0, 100)
            ),
            goalCapPercent = 80,
            measuredHealthPercent = 78.0,
            nowMs = now
        )
        assertEquals(0, degraded.projectedMonthsTo80Health)
    }

    private fun charge(id: Long, endMs: Long, startLvl: Int, endLvl: Int) = BatterySessionEntity(
        id = id,
        mode = SessionMode.CHARGING,
        plugType = PlugType.AC,
        isActive = false,
        startTimeMs = endMs - 3_600_000L,
        endTimeMs = endMs,
        startElapsedRealtimeMs = 0L,
        endElapsedRealtimeMs = 3_600_000L,
        startUptimeMs = 0L,
        endUptimeMs = 3_600_000L,
        startLevel = startLvl,
        endLevel = endLvl,
        startChargeCounterUah = null,
        endChargeCounterUah = null,
        avgCurrentMa = 3000.0,
        peakAbsCurrentMa = 4000.0,
        avgPowerW = 12.0,
        peakAbsPowerW = 16.0,
        avgTempC = 33.0,
        maxTempC = 35.0,
        minVoltageMv = 3900,
        maxVoltageMv = 4250,
        sampleCount = 60,
        currentSampleCount = 60,
        powerSampleCount = 60
    )
}
