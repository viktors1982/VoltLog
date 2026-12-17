package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SinceLastChargeCalculatorTest {

    private val hourMs = 3_600_000L
    private val minuteMs = 60_000L

    @Test
    fun emptySessions_returnsNull() {
        assertNull(SinceLastChargeCalculator.compute(emptyList()))
    }

    @Test
    fun resetsAt80PercentLimitWithBypassHold_andComputesSotScreenOffAndProjection() {
        val t0 = 1_750_000_000_000L
        val sessions = listOf(
            // Prior day usage before charge (must be excluded after 80% reset)
            session(id = 1L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0, duration = 2 * hourMs, startLvl = 60, endLvl = 30),
            // Overnight charge to 80% + Pixel 80% limit FULL_PLUGGED hold
            session(id = 2L, mode = SessionMode.CHARGING, plug = PlugType.AC, start = t0 + 2 * hourMs, duration = 1 * hourMs, startLvl = 30, endLvl = 80),
            session(id = 3L, mode = SessionMode.FULL_PLUGGED, plug = PlugType.AC, start = t0 + 3 * hourMs, duration = 4 * hourMs, startLvl = 80, endLvl = 80),
            // Unplugged cycle: 4h SoT + 8h Screen Off, 80% -> 40%
            session(id = 4L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0 + 7 * hourMs, duration = 2 * hourMs, startLvl = 80, endLvl = 62),
            session(id = 5L, mode = SessionMode.IDLE_SCREEN_OFF, start = t0 + 9 * hourMs, duration = 8 * hourMs, startLvl = 62, endLvl = 58),
            session(id = 6L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0 + 17 * hourMs, duration = 2 * hourMs, startLvl = 58, endLvl = 40)
        )

        val stats = SinceLastChargeCalculator.compute(
            sessions = sessions,
            resetThresholdPercent = 80,
            designCapacityMah = 5200
        )

        assertNotNull(stats)
        stats!!
        assertEquals(SinceLastChargeAnchorType.CHARGE_THRESHOLD, stats.anchorType)
        assertEquals(t0 + 7 * hourMs, stats.anchorTimestampMs)
        assertEquals(80, stats.startLevelPercent)
        assertEquals(40, stats.currentLevelPercent)
        assertEquals(40, stats.usedPercent)
        assertEquals(4 * hourMs, stats.screenOnDurationMs)
        assertEquals(8 * hourMs, stats.screenOffDurationMs)
        assertEquals(12 * hourMs, stats.totalDurationMs)
        // Active drain: (18 + 18) = 36% in 4h = 9.0 %/h; Idle drain: 4% in 8h = 0.5 %/h
        assertEquals(9.0, stats.avgScreenOnDrainPctPerHour!!, 0.05)
        assertEquals(0.5, stats.avgScreenOffDrainPctPerHour!!, 0.02)
        // Projected full-cycle SoT: 4h * (80 / 40) = 8h
        assertEquals(8 * hourMs, stats.projectedTotalScreenOnMs)
    }

    @Test
    fun briefTwoMinutePartialPlugIn_doesNotResetSotAndAccountsForTopUpInUsedPercent() {
        val t0 = 1_750_000_000_000L
        val sessions = listOf(
            // Initial qualifying charge to 80%
            session(id = 1L, mode = SessionMode.CHARGING, plug = PlugType.AC, start = t0, duration = 1 * hourMs, startLvl = 20, endLvl = 80),
            // 2h SoT: 80 -> 60 (-20%)
            session(id = 2L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0 + 1 * hourMs, duration = 2 * hourMs, startLvl = 80, endLvl = 60),
            // Brief 2-min Android Auto / quick plug-in: 60 -> 62 (+2%, below 80% threshold!)
            session(id = 3L, mode = SessionMode.CHARGING, plug = PlugType.USB, start = t0 + 3 * hourMs, duration = 2 * minuteMs, startLvl = 60, endLvl = 62),
            // Another 1h SoT: 62 -> 52 (-10%)
            session(id = 4L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0 + 3 * hourMs + 2 * minuteMs, duration = 1 * hourMs, startLvl = 62, endLvl = 52)
        )

        val stats = SinceLastChargeCalculator.compute(
            sessions = sessions,
            resetThresholdPercent = 80,
            designCapacityMah = 5200
        )!!

        assertEquals(SinceLastChargeAnchorType.CHARGE_THRESHOLD, stats.anchorType)
        assertEquals(80, stats.startLevelPercent)
        assertEquals(52, stats.currentLevelPercent)
        // Total SoT must keep both segments: 2h + 1h = 3h
        assertEquals(3 * hourMs, stats.screenOnDurationMs)
        // Used percent accounts for +2% brief top-up: (80 - 52) + 2 = 30%
        assertEquals(30, stats.usedPercent)
    }

    @Test
    fun briefZeroGainPlugInAboveThresholdUnderOneMinute_doesNotResetCycle() {
        val t0 = 1_750_000_000_000L
        val sessions = listOf(
            session(id = 1L, mode = SessionMode.CHARGING, plug = PlugType.AC, start = t0, duration = 1 * hourMs, startLvl = 30, endLvl = 95),
            session(id = 2L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0 + 1 * hourMs, duration = 1 * hourMs, startLvl = 95, endLvl = 85),
            // 20-second USB data plug-in at 85% with 0% gain must not wipe SoT
            session(id = 3L, mode = SessionMode.FULL_PLUGGED, plug = PlugType.USB, start = t0 + 2 * hourMs, duration = 20_000L, startLvl = 85, endLvl = 85),
            session(id = 4L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0 + 2 * hourMs + 20_000L, duration = 1 * hourMs, startLvl = 85, endLvl = 75)
        )

        val stats = SinceLastChargeCalculator.compute(sessions, resetThresholdPercent = 80)!!
        assertEquals(95, stats.startLevelPercent)
        assertEquals(2 * hourMs, stats.screenOnDurationMs)
    }

    @Test
    fun anyChargePlus10ThresholdMode_resetsOnMidLevelChargeGainOfAtLeast10Percent() {
        val t0 = 1_750_000_000_000L
        val sessions = listOf(
            session(id = 1L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0, duration = 2 * hourMs, startLvl = 70, endLvl = 50),
            // Charged 50% -> 65% (+15% gain, even though below 80%)
            session(id = 2L, mode = SessionMode.CHARGING, plug = PlugType.AC, start = t0 + 2 * hourMs, duration = 20 * minuteMs, startLvl = 50, endLvl = 65),
            session(id = 3L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0 + 2 * hourMs + 20 * minuteMs, duration = 1 * hourMs, startLvl = 65, endLvl = 55)
        )

        val stats = SinceLastChargeCalculator.compute(
            sessions = sessions,
            resetThresholdPercent = SinceLastChargeCalculator.ANY_CHARGE_THRESHOLD
        )!!

        assertEquals(SinceLastChargeAnchorType.CHARGE_THRESHOLD, stats.anchorType)
        assertEquals(65, stats.startLevelPercent)
        assertEquals(1 * hourMs, stats.screenOnDurationMs)
    }

    @Test
    fun manualResetMidSession_clipsDurationAndOverridesOlderChargeAnchor() {
        val t0 = 1_750_000_000_000L
        val sessions = listOf(
            session(id = 1L, mode = SessionMode.CHARGING, plug = PlugType.AC, start = t0, duration = 1 * hourMs, startLvl = 20, endLvl = 90),
            // 2-hour active session from t0+1h to t0+3h (90% -> 70%)
            session(id = 2L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0 + 1 * hourMs, duration = 2 * hourMs, startLvl = 90, endLvl = 70)
        )

        // Manual reset right in the middle of session 2 (at t0 + 2h, interpolated level = 80%)
        val stats = SinceLastChargeCalculator.compute(
            sessions = sessions,
            resetThresholdPercent = 80,
            manualResetTimestampMs = t0 + 2 * hourMs
        )!!

        assertEquals(SinceLastChargeAnchorType.MANUAL_RESET, stats.anchorType)
        assertEquals(80, stats.startLevelPercent)
        assertEquals(70, stats.currentLevelPercent)
        assertEquals(1 * hourMs, stats.screenOnDurationMs)
    }

    @Test
    fun verySmallDrainUnderThreshold_suppressesNoisyProjection() {
        val t0 = 1_750_000_000_000L
        val sessions = listOf(
            session(id = 1L, mode = SessionMode.CHARGING, plug = PlugType.AC, start = t0, duration = 1 * hourMs, startLvl = 40, endLvl = 80),
            session(id = 2L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0 + 1 * hourMs, duration = 10 * minuteMs, startLvl = 80, endLvl = 79)
        )

        val stats = SinceLastChargeCalculator.compute(sessions, resetThresholdPercent = 80)!!
        assertEquals(1, stats.usedPercent)
        assertNull(stats.projectedTotalScreenOnMs)
        assertTrue(stats.avgScreenOnDrainPctPerHour != null)
    }

    @Test
    fun activeOngoingChargingSession_doesNotWipePriorUnpluggedCycleStats() {
        val t0 = 1_750_000_000_000L
        val sessions = listOf(
            session(id = 1L, mode = SessionMode.CHARGING, plug = PlugType.AC, start = t0, duration = 1 * hourMs, startLvl = 20, endLvl = 80),
            session(id = 2L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0 + 1 * hourMs, duration = 3 * hourMs, startLvl = 80, endLvl = 50),
            // Currently plugged in and charging (isActive = true) at 82%
            session(id = 3L, mode = SessionMode.CHARGING, plug = PlugType.AC, start = t0 + 4 * hourMs, duration = 30 * minuteMs, startLvl = 50, endLvl = 82, isActive = true)
        )

        val stats = SinceLastChargeCalculator.compute(sessions, resetThresholdPercent = 80)!!
        assertEquals(80, stats.startLevelPercent)
        assertEquals(3 * hourMs, stats.screenOnDurationMs)
    }

    @Test
    fun over72HoursSotWithoutReset_doesNotCrashProjectionCoercion() {
        val t0 = 1_750_000_000_000L
        // User has 95% threshold, charges only to 75% repeatedly, accumulating 80h of SoT (>72h cap).
        val sessions = listOf(
            session(id = 1L, mode = SessionMode.CHARGING, plug = PlugType.AC, start = t0, duration = 1 * hourMs, startLvl = 20, endLvl = 96),
            session(id = 2L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0 + 1 * hourMs, duration = 40 * hourMs, startLvl = 96, endLvl = 40),
            session(id = 3L, mode = SessionMode.CHARGING, plug = PlugType.AC, start = t0 + 41 * hourMs, duration = 30 * minuteMs, startLvl = 40, endLvl = 75),
            session(id = 4L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0 + 42 * hourMs, duration = 40 * hourMs, startLvl = 75, endLvl = 35)
        )

        val stats = SinceLastChargeCalculator.compute(
            sessions = sessions,
            resetThresholdPercent = 95,
            designCapacityMah = 5200
        )!!
        assertEquals(80 * hourMs, stats.screenOnDurationMs)
        assertNotNull(stats.projectedTotalScreenOnMs)
        assertTrue(stats.projectedTotalScreenOnMs!! >= stats.screenOnDurationMs)
    }

    @Test
    fun trailingClosedTopUpWithoutFollowingUnpluggedSession_doesNotDoubleCountUsedPercent() {
        val t0 = 1_750_000_000_000L
        val sessions = listOf(
            session(id = 1L, mode = SessionMode.CHARGING, plug = PlugType.AC, start = t0, duration = 1 * hourMs, startLvl = 20, endLvl = 80),
            session(id = 2L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0 + 1 * hourMs, duration = 3 * hourMs, startLvl = 80, endLvl = 40),
            // Closed partial top-up (below 80% threshold) with NO subsequent unplugged session yet
            session(id = 3L, mode = SessionMode.CHARGING, plug = PlugType.AC, start = t0 + 4 * hourMs, duration = 20 * minuteMs, startLvl = 40, endLvl = 75)
        )

        // Without unplugged live reading, currentLevel stays at lastUnpluggedLevel (40%);
        // usedPercent must remain 40%, NOT double-counted as (80 - 40) + 35 = 75%.
        val statsWithoutLive = SinceLastChargeCalculator.compute(
            sessions = sessions,
            resetThresholdPercent = 80
        )!!
        assertEquals(40, statsWithoutLive.currentLevelPercent)
        assertEquals(40, statsWithoutLive.usedPercent)
    }

    @Test
    fun chargingBlocksSeparatedByLargeGap_areNotMergedIntoSingleActiveBlock() {
        val t0 = 1_750_000_000_000L
        val sessions = listOf(
            // Yesterday's completed qualifying charge to 90%
            session(id = 1L, mode = SessionMode.CHARGING, plug = PlugType.AC, start = t0, duration = 1 * hourMs, startLvl = 25, endLvl = 90),
            // 24 hours later (monitoring stopped in between): active charging session currently at 45%
            session(id = 2L, mode = SessionMode.CHARGING, plug = PlugType.AC, start = t0 + 25 * hourMs, duration = 10 * minuteMs, startLvl = 35, endLvl = 45, isActive = true)
        )

        val stats = SinceLastChargeCalculator.compute(sessions, resetThresholdPercent = 80)!!
        assertEquals(SinceLastChargeAnchorType.CHARGE_THRESHOLD, stats.anchorType)
        assertEquals(90, stats.startLevelPercent)
        assertEquals(t0 + 1 * hourMs, stats.anchorTimestampMs)
    }

    @Test
    fun manualResetWithExplicitLevel_doesNotDriftAsActiveSessionContinues() {
        val t0 = 1_750_000_000_000L
        // Active session started at 70% at t0, dropped slightly to 64% by t0+1h, then heavy gaming dropped to 50% by t0+70m
        val sessions = listOf(
            session(id = 1L, mode = SessionMode.DISCHARGING_ACTIVE, start = t0, duration = 70 * minuteMs, startLvl = 70, endLvl = 50, isActive = true)
        )

        // User tapped Reset at t0 + 60m when exact battery level was 64%
        val stats = SinceLastChargeCalculator.compute(
            sessions = sessions,
            resetThresholdPercent = 80,
            manualResetTimestampMs = t0 + 60 * minuteMs,
            manualResetLevelPercent = 64
        )!!

        assertEquals(SinceLastChargeAnchorType.MANUAL_RESET, stats.anchorType)
        assertEquals(64, stats.startLevelPercent)
        assertEquals(50, stats.currentLevelPercent)
        assertEquals(14, stats.usedPercent)
        assertEquals(10 * minuteMs, stats.screenOnDurationMs)
    }

    private fun session(
        id: Long,
        mode: SessionMode,
        plug: PlugType = PlugType.NONE,
        start: Long,
        duration: Long,
        startLvl: Int,
        endLvl: Int,
        isActive: Boolean = false
    ): BatterySessionEntity {
        return BatterySessionEntity(
            id = id,
            mode = mode,
            plugType = plug,
            isActive = isActive,
            startTimeMs = start,
            endTimeMs = start + duration,
            startElapsedRealtimeMs = start,
            endElapsedRealtimeMs = start + duration,
            startUptimeMs = start,
            endUptimeMs = start + if (mode == SessionMode.IDLE_SCREEN_OFF) duration / 20 else duration,
            startLevel = startLvl,
            endLevel = endLvl,
            startChargeCounterUah = null,
            endChargeCounterUah = null,
            avgCurrentMa = if (mode == SessionMode.CHARGING) 3000.0 else -450.0,
            peakAbsCurrentMa = 1000.0,
            avgPowerW = if (mode == SessionMode.CHARGING) 12.0 else -1.8,
            peakAbsPowerW = 4.0,
            avgTempC = 32.0,
            maxTempC = 35.0,
            minVoltageMv = 3850,
            maxVoltageMv = 4200,
            sampleCount = 20,
            currentSampleCount = 20,
            powerSampleCount = 20
        )
    }
}
