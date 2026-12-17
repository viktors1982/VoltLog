package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDrainCorrelatorTest {

    @Test
    fun correlate_attributesDrainAcrossAppSwitchesAndScreenOffAccurately() {
        val base = 1_750_000_000_000L
        val minute = 60_000L

        // YouTube runs 0..30m (switches directly to Camera without explicit BACKGROUND event)
        // Camera runs 30..40m (terminated by SCREEN_OFF)
        val events = listOf(
            AppUsageEvent("com.google.android.youtube", base, AppUsageEventType.FOREGROUND),
            AppUsageEvent("com.google.android.GoogleCamera", base + 30 * minute, AppUsageEventType.FOREGROUND),
            AppUsageEvent("", base + 40 * minute, AppUsageEventType.SCREEN_OFF)
        )

        // 1 sample every minute: YouTube draws -600 mA for 30m (= 300 mAh);
        // Camera draws -1200 mA for 10m (= 200 mAh)
        val samples = mutableListOf<BatterySampleEntity>()
        var id = 1L
        for (m in 0 until 30) {
            samples.add(
                makeSample(
                    id = id++,
                    sessionId = 1L,
                    ts = base + m * minute,
                    currentMa = -600.0
                )
            )
        }
        for (m in 30 until 40) {
            samples.add(
                makeSample(
                    id = id++,
                    sessionId = 1L,
                    ts = base + m * minute,
                    currentMa = -1200.0
                )
            )
        }

        val stats = AppDrainCorrelator.correlate(
            events = events,
            samples = samples,
            designCapacityMah = 5000,
            windowStartMs = base,
            windowEndMs = base + 45 * minute
        )

        assertEquals(2, stats.size)
        // Sorted descending by estimatedDrainMah: YouTube (300 mAh) > Camera (200 mAh)
        val yt = stats[0]
        assertEquals("com.google.android.youtube", yt.packageName)
        assertEquals(30 * minute, yt.foregroundDurationMs)
        assertEquals(-600.0, yt.avgDrainMa, 0.5)
        assertEquals(300.0, yt.estimatedDrainMah, 1.0)
        assertEquals(6.0, yt.estimatedPercentDrain, 0.05)

        val cam = stats[1]
        assertEquals("com.google.android.GoogleCamera", cam.packageName)
        assertEquals(10 * minute, cam.foregroundDurationMs)
        assertEquals(-1200.0, cam.avgDrainMa, 0.5)
        assertEquals(200.0, cam.estimatedDrainMah, 1.0)
        assertEquals(4.0, cam.estimatedPercentDrain, 0.05)
    }

    @Test
    fun correlate_ignoresChargingSamples_andDoesNotExtrapolateAcrossLongGaps() {
        val base = 1_750_000_000_000L
        val minute = 60_000L

        val events = listOf(
            AppUsageEvent("com.example.game", base, AppUsageEventType.FOREGROUND),
            AppUsageEvent("com.example.game", base + 60 * minute, AppUsageEventType.BACKGROUND)
        )

        // Two samples separated by 30 minutes (e.g. service stopped in between) + one charging sample
        val samples = listOf(
            makeSample(id = 1L, sessionId = 1L, ts = base, currentMa = -1000.0),
            makeSample(id = 2L, sessionId = 1L, ts = base + 10_000L, currentMa = -1000.0),
            // 30-minute gap: must NOT extrapolate 30 min of -1000 mA!
            makeSample(id = 3L, sessionId = 1L, ts = base + 30 * minute, currentMa = -1000.0),
            // Charging sample must be completely ignored
            makeSample(
                id = 4L,
                sessionId = 2L,
                ts = base + 31 * minute,
                currentMa = 4500.0,
                mode = SessionMode.CHARGING
            )
        )

        val stats = AppDrainCorrelator.correlate(
            events = events,
            samples = samples,
            designCapacityMah = 5000,
            windowStartMs = base,
            windowEndMs = base + 60 * minute
        )

        assertEquals(1, stats.size)
        // 3 slices of ~10s each = 30s total (NOT 30 minutes!)
        assertTrue(stats[0].foregroundDurationMs <= 35_000L)
        assertTrue(stats[0].estimatedDrainMah < 15.0)
    }

    @Test
    fun correlate_handlesEmptyInputsAndDuplicateTimestampsSafely() {
        val base = 1_750_000_000_000L
        assertTrue(AppDrainCorrelator.correlate(emptyList(), emptyList(), 5000, base, base + 60_000L).isEmpty())

        val events = listOf(
            AppUsageEvent("com.example.browser", base, AppUsageEventType.FOREGROUND),
            AppUsageEvent("com.example.browser", base + 60_000L, AppUsageEventType.BACKGROUND)
        )
        val duplicateTsSamples = listOf(
            makeSample(id = 1L, sessionId = 1L, ts = base + 10_000L, currentMa = -500.0),
            makeSample(id = 2L, sessionId = 1L, ts = base + 10_000L, currentMa = -500.0),
            makeSample(id = 3L, sessionId = 1L, ts = base + 20_000L, currentMa = -500.0)
        )
        val stats = AppDrainCorrelator.correlate(
            events = events,
            samples = duplicateTsSamples,
            designCapacityMah = 5000,
            windowStartMs = base,
            windowEndMs = base + 60_000L
        )
        assertEquals(1, stats.size)
        // 10s between ts=10s and ts=20s + 10s trailing slice = 20s (not 30s!)
        assertEquals(20_000L, stats[0].foregroundDurationMs)
    }

    @Test
    fun correlate_doesNotCloseForegroundWindowOnDelayedActivityStoppedFromPriorActivity() {
        val base = 1_750_000_000_000L
        val minute = 60_000L

        // Realistic Android multi-activity transition inside YouTube:
        // MainActivity pauses -> WatchActivity resumes -> 500ms later MainActivity stops.
        val events = listOf(
            AppUsageEvent("com.google.android.youtube", base, AppUsageEventType.FOREGROUND, "MainActivity"),
            AppUsageEvent("com.google.android.youtube", base + 10_000L, AppUsageEventType.BACKGROUND, "MainActivity"),
            AppUsageEvent("com.google.android.youtube", base + 10_050L, AppUsageEventType.FOREGROUND, "WatchActivity"),
            AppUsageEvent("com.google.android.youtube", base + 10_500L, AppUsageEventType.BACKGROUND, "MainActivity"),
            AppUsageEvent("com.google.android.youtube", base + 10 * minute, AppUsageEventType.BACKGROUND, "WatchActivity")
        )

        val samples = (0 until 10).map { m ->
            makeSample(
                id = (m + 1).toLong(),
                sessionId = 1L,
                ts = base + m * minute,
                currentMa = -600.0
            )
        }

        val stats = AppDrainCorrelator.correlate(
            events = events,
            samples = samples,
            designCapacityMah = 5000,
            windowStartMs = base,
            windowEndMs = base + 11 * minute
        )

        assertEquals(1, stats.size)
        // Must attribute almost the full 10 minutes (minus 50ms transition gap), NOT stop at 10.5s!
        assertTrue(stats[0].foregroundDurationMs >= 9 * minute + 55_000L)
        assertEquals(100.0, stats[0].estimatedDrainMah, 2.0)
    }

    @Test
    fun correlate_capsSliceAtNextSampleAcrossSessionBoundaryWithoutDoubleCounting() {
        val base = 1_750_000_000_000L
        val events = listOf(
            AppUsageEvent("com.example.maps", base, AppUsageEventType.FOREGROUND),
            AppUsageEvent("com.example.maps", base + 180_000L, AppUsageEventType.BACKGROUND)
        )

        // Session 1 has 60s sampling cadence (lastValidStepMs = 60_000L), then session 2 starts
        // just 3 seconds after session 1's last sample. Session 1's last slice must NOT overlap
        // into session 2 for 57 seconds!
        val samples = listOf(
            makeSample(id = 1L, sessionId = 1L, ts = base, currentMa = -600.0),
            makeSample(id = 2L, sessionId = 1L, ts = base + 60_000L, currentMa = -600.0),
            makeSample(id = 3L, sessionId = 2L, ts = base + 63_000L, currentMa = -600.0),
            makeSample(id = 4L, sessionId = 2L, ts = base + 68_000L, currentMa = -600.0)
        )

        val stats = AppDrainCorrelator.correlate(
            events = events,
            samples = samples,
            designCapacityMah = 5000,
            windowStartMs = base,
            windowEndMs = base + 180_000L
        )

        assertEquals(1, stats.size)
        // Exact total duration: 60s + 3s + 5s + 5s = 73s (NEVER 130s!)
        assertEquals(73_000L, stats[0].foregroundDurationMs)
    }

    private fun makeSample(
        id: Long,
        sessionId: Long,
        ts: Long,
        currentMa: Double,
        mode: SessionMode = SessionMode.DISCHARGING_ACTIVE
    ): BatterySampleEntity {
        return BatterySampleEntity(
            id = id,
            sessionId = sessionId,
            timestampMs = ts,
            elapsedRealtimeMs = ts,
            uptimeMs = ts,
            mode = mode,
            levelPercent = 70,
            currentNowMa = currentMa,
            currentAvgMa = currentMa,
            powerMw = currentMa * 4.0,
            voltageMv = 4000,
            temperatureTenthsC = 320,
            chargeCounterUah = 3_500_000L,
            plugType = if (mode == SessionMode.CHARGING) PlugType.AC else PlugType.NONE,
            chargeStatus = if (mode == SessionMode.CHARGING) BatteryChargeStatus.CHARGING else BatteryChargeStatus.DISCHARGING,
            health = BatteryHealthState.GOOD,
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 10,
            rawCurrentNow = (-currentMa * 1000).toInt()
        )
    }
}
