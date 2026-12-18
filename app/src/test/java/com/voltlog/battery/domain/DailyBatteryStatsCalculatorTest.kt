package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.ui.analytics.formatCompactBarDuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

class DailyBatteryStatsCalculatorTest {

    @Test
    fun compute_splitsSessionsAcrossMidnightAndCalculatesSevenDayAverage() {
        val zone = ZoneOffset.UTC
        val day7 = LocalDate.of(2026, 6, 10)
        val day6 = day7.minusDays(1)
        val day7MiddayMs = day7.atTime(12, 0).toInstant(zone).toEpochMilli()

        // Session spanning midnight between day6 23:00 and day7 01:00 (2 hours total -> 1h each day)
        val midnightStart = day6.atTime(23, 0).toInstant(zone).toEpochMilli()
        val midnightEnd = day7.atTime(1, 0).toInstant(zone).toEpochMilli()
        val spanSession = session(
            id = 1L,
            mode = SessionMode.DISCHARGING_ACTIVE,
            startMs = midnightStart,
            endMs = midnightEnd,
            startLvl = 80,
            endLvl = 60,
            maxTemp = 36.0
        )

        // Charging session on day7 adding +50%
        val chargeStart = day7.atTime(8, 0).toInstant(zone).toEpochMilli()
        val chargeEnd = day7.atTime(9, 0).toInstant(zone).toEpochMilli()
        val chargeSession = session(
            id = 2L,
            mode = SessionMode.CHARGING,
            startMs = chargeStart,
            endMs = chargeEnd,
            startLvl = 30,
            endLvl = 80,
            maxTemp = 38.5
        )

        val breakdown = DailyBatteryStatsCalculator.compute(
            sessions = listOf(spanSession, chargeSession),
            dayCount = 7,
            nowMs = day7MiddayMs,
            zoneId = zone
        )

        assertEquals(7, breakdown.days.size)
        val statDay6 = breakdown.days[5]
        val statDay7 = breakdown.days[6]
        assertEquals(3_600_000L, statDay6.screenOnMs)
        assertEquals(3_600_000L, statDay7.screenOnMs)
        assertEquals(50, statDay7.chargeAddedPercent)
        assertEquals(38.5, statDay7.peakTempC!!, 0.01)
        assertEquals(2, breakdown.activeDayCount)
        assertEquals(3_600_000L, breakdown.avgScreenOnMs)
        assertEquals(50, breakdown.totalChargeAddedPercent)
        assertNotNull(breakdown.highestSotDay)
    }

    @Test
    fun compute_fallsBackToWallClockOverlapWhenElapsedRealtimeIsZero() {
        val zone = ZoneOffset.UTC
        val day = LocalDate.of(2026, 6, 10)
        val start = day.atTime(10, 0).toInstant(zone).toEpochMilli()
        val end = day.atTime(12, 0).toInstant(zone).toEpochMilli()
        val zeroElapsed = session(1L, SessionMode.DISCHARGING_ACTIVE, start, end, 90, 70, 34.0).copy(
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = 0L,
            startUptimeMs = 0L,
            endUptimeMs = 0L
        )
        val breakdown = DailyBatteryStatsCalculator.compute(
            sessions = listOf(zeroElapsed),
            dayCount = 7,
            nowMs = day.atTime(18, 0).toInstant(zone).toEpochMilli(),
            zoneId = zone
        )
        assertEquals(2 * 3_600_000L, breakdown.days.last().screenOnMs)
    }

    @Test
    fun formatCompactBarDuration_staysShortForNarrowWeeklyColumns() {
        val lvLocale = Locale.forLanguageTag("lv-LV")
        assertEquals("—", formatCompactBarDuration(0L, Locale.US))
        assertEquals("45m", formatCompactBarDuration(45L * 60_000L, Locale.US))
        assertEquals("3.5h", formatCompactBarDuration(210L * 60_000L, Locale.US))
        assertEquals("3,5h", formatCompactBarDuration(210L * 60_000L, lvLocale))
        // 9.96h must round directly to "10h" instead of overflowing into "10.0h"
        assertEquals("10h", formatCompactBarDuration((9.96 * 3_600_000.0).toLong(), Locale.US))
        assertEquals("11h", formatCompactBarDuration(11L * 3_600_000L, Locale.US))

        val orig = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("3.5h", formatCompactBarDuration(210L * 60_000L))
            Locale.setDefault(lvLocale)
            assertEquals("3,5h", formatCompactBarDuration(210L * 60_000L))
        } finally {
            Locale.setDefault(orig)
        }
    }

    private fun session(
        id: Long,
        mode: SessionMode,
        startMs: Long,
        endMs: Long,
        startLvl: Int,
        endLvl: Int,
        maxTemp: Double
    ): BatterySessionEntity {
        val dur = endMs - startMs
        return BatterySessionEntity(
            id = id,
            mode = mode,
            plugType = if (mode == SessionMode.CHARGING) PlugType.AC else PlugType.NONE,
            isActive = false,
            startTimeMs = startMs,
            endTimeMs = endMs,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = dur,
            startUptimeMs = 0L,
            endUptimeMs = dur,
            startLevel = startLvl,
            endLevel = endLvl,
            startChargeCounterUah = null,
            endChargeCounterUah = null,
            avgCurrentMa = if (mode == SessionMode.CHARGING) 3000.0 else -500.0,
            peakAbsCurrentMa = 1000.0,
            avgPowerW = 2.0,
            peakAbsPowerW = 4.0,
            avgTempC = 32.0,
            maxTempC = maxTemp,
            minVoltageMv = 3800,
            maxVoltageMv = 4200,
            sampleCount = 10,
            currentSampleCount = 10,
            powerSampleCount = 10
        )
    }
}
