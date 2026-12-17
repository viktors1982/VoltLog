package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OvernightStandbyEvaluatorTest {

    @Test
    fun findLatestScorecard_ignoresShortOrActiveSessions_andGradesLatestOvernight() {
        val twoHoursMs = 2L * 3_600_000L
        val eightHoursMs = 8L * 3_600_000L

        val shortIdle = idleSession(
            id = 1L,
            endTimeMs = 10_000_000_000L,
            durationMs = twoHoursMs, // < 3h -> must be ignored
            awakeMs = 120_000L,
            startLevel = 80,
            endLevel = 79,
            startUah = 4_160_000L,
            endUah = 4_108_000L
        )
        val activeLongIdle = idleSession(
            id = 2L,
            endTimeMs = 9_900_000_000L,
            durationMs = eightHoursMs,
            awakeMs = 600_000L,
            startLevel = 80,
            endLevel = 78,
            startUah = 4_160_000L,
            endUah = 4_056_000L,
            isActive = true // active -> must be ignored
        )
        val olderOvernight = idleSession(
            id = 3L,
            endTimeMs = 8_000_000_000L,
            durationMs = eightHoursMs,
            awakeMs = 3L * 3_600_000L, // 62.5% deep sleep
            startLevel = 80,
            endLevel = 64,
            startUah = 4_160_000L,
            endUah = 3_328_000L
        )
        val latestOvernight = idleSession(
            id = 4L,
            endTimeMs = 9_000_000_000L,
            durationMs = eightHoursMs,
            awakeMs = 20L * 60_000L, // 95.8% deep sleep
            startLevel = 80,
            endLevel = 77, // -3% / 8h = 0.375 %/h
            startUah = 4_160_000L,
            endUah = 4_004_000L // -156 mAh
        )

        val scorecard = OvernightStandbyEvaluator.findLatestScorecard(
            sessions = listOf(olderOvernight, latestOvernight, activeLongIdle, shortIdle),
            designCapacityMah = 5200
        )

        assertNotNull(scorecard)
        scorecard!!
        assertEquals(4L, scorecard.session.id)
        assertEquals(OvernightGrade.A_PLUS, scorecard.grade)
        assertEquals(0.375, scorecard.drainPercentPerHour, 0.01)
        assertEquals(95.83, scorecard.deepSleepPercent!!, 0.1)
        assertEquals(156.0, scorecard.totalLostMah!!, 0.5)
        assertFalse(scorecard.hasWakelockWarning)
    }

    @Test
    fun findLatestScorecard_returnsNullWhenNoSessionReachesThreeHours() {
        val oneHour = idleSession(
            id = 1L,
            endTimeMs = 1_000_000L,
            durationMs = 3_600_000L,
            awakeMs = 60_000L,
            startLevel = 80,
            endLevel = 79,
            startUah = 4_160_000L,
            endUah = 4_108_000L
        )
        assertNull(OvernightStandbyEvaluator.findLatestScorecard(listOf(oneHour), 5200))
    }

    @Test
    fun computeGrade_coversAllGradesAndWakelockThreshold() {
        assertEquals(OvernightGrade.A_PLUS, OvernightStandbyEvaluator.computeGrade(0.35, 94.0))
        assertEquals(OvernightGrade.A, OvernightStandbyEvaluator.computeGrade(0.65, 88.0))
        assertEquals(OvernightGrade.B, OvernightStandbyEvaluator.computeGrade(1.05, 78.0))
        assertEquals(OvernightGrade.C, OvernightStandbyEvaluator.computeGrade(1.45, 65.0))
        assertEquals(OvernightGrade.D, OvernightStandbyEvaluator.computeGrade(2.10, 92.0))
        // Even with low drain, severe wakelocks (<60% deep sleep) drop grade to D
        assertEquals(OvernightGrade.D, OvernightStandbyEvaluator.computeGrade(0.40, 55.0))

        val wakelockSession = idleSession(
            id = 10L,
            endTimeMs = 5_000_000L,
            durationMs = 6L * 3_600_000L,
            awakeMs = 2L * 3_600_000L, // 66.7% deep sleep (< 75%)
            startLevel = 80,
            endLevel = 73,
            startUah = 4_160_000L,
            endUah = 3_796_000L
        )
        val scorecard = OvernightStandbyEvaluator.findLatestScorecard(listOf(wakelockSession), 5200)!!
        assertTrue(scorecard.hasWakelockWarning)
        assertEquals(OvernightGrade.C, scorecard.grade)

        // Zero-drain overnight session must not produce IEEE-754 negative zero (-0.0)
        val zeroDrain = idleSession(
            id = 11L,
            endTimeMs = 6_000_000L,
            durationMs = 4L * 3_600_000L,
            awakeMs = 60_000L,
            startLevel = 80,
            endLevel = 80,
            startUah = 4_160_000L,
            endUah = 4_160_000L
        )
        val zeroCard = OvernightStandbyEvaluator.findLatestScorecard(listOf(zeroDrain), 5200)!!
        assertEquals(0L, zeroCard.totalLostMah!!.toRawBits())
        assertEquals(0L, zeroCard.drainPercentPerHour.toRawBits())

        // Cell resting rebound (+1% level with 0 mAh counter delta) must also avoid -0.0
        val reboundIdle = idleSession(
            id = 12L,
            endTimeMs = 7_000_000L,
            durationMs = 4L * 3_600_000L,
            awakeMs = 60_000L,
            startLevel = 79,
            endLevel = 80,
            startUah = 4_160_000L,
            endUah = 4_160_000L
        )
        val reboundCard = OvernightStandbyEvaluator.findLatestScorecard(listOf(reboundIdle), 5200)!!
        assertEquals(0L, reboundCard.totalLostMah!!.toRawBits())
        assertEquals(0L, reboundCard.drainPercentPerHour.toRawBits())
    }

    private fun idleSession(
        id: Long,
        endTimeMs: Long,
        durationMs: Long,
        awakeMs: Long,
        startLevel: Int,
        endLevel: Int,
        startUah: Long?,
        endUah: Long?,
        isActive: Boolean = false
    ): BatterySessionEntity {
        return BatterySessionEntity(
            id = id,
            mode = SessionMode.IDLE_SCREEN_OFF,
            plugType = PlugType.NONE,
            isActive = isActive,
            startTimeMs = endTimeMs - durationMs,
            endTimeMs = endTimeMs,
            startElapsedRealtimeMs = 1_000L,
            endElapsedRealtimeMs = 1_000L + durationMs,
            startUptimeMs = 1_000L,
            endUptimeMs = 1_000L + awakeMs,
            startLevel = startLevel,
            endLevel = endLevel,
            startChargeCounterUah = startUah,
            endChargeCounterUah = endUah,
            avgCurrentMa = -25.0,
            peakAbsCurrentMa = 250.0,
            avgPowerW = -0.1,
            peakAbsPowerW = 1.0,
            avgTempC = 24.0,
            maxTempC = 26.0,
            minVoltageMv = 3950,
            maxVoltageMv = 4020,
            sampleCount = 2,
            currentSampleCount = 2,
            powerSampleCount = 2
        )
    }
}
