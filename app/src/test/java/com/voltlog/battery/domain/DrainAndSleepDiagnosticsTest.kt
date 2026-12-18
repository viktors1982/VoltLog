package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.monitor.DisplayTelemetryReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class DrainAndSleepDiagnosticsTest {

    private fun activeSample(
        id: Long,
        tsMs: Long,
        currentMa: Double,
        tempTenthsC: Int = 310,
        brightness: Int? = null,
        refreshHz: Int? = null,
        powerSave: Boolean = false
    ) = BatterySampleEntity(
        id = id,
        sessionId = 1L,
        timestampMs = tsMs,
        elapsedRealtimeMs = tsMs,
        uptimeMs = tsMs,
        mode = SessionMode.DISCHARGING_ACTIVE,
        levelPercent = 70,
        currentNowMa = currentMa,
        currentAvgMa = currentMa,
        powerMw = currentMa * 3.9,
        voltageMv = 3900,
        temperatureTenthsC = tempTenthsC,
        chargeCounterUah = 3_500_000L,
        plugType = PlugType.NONE,
        chargeStatus = BatteryChargeStatus.DISCHARGING,
        health = BatteryHealthState.GOOD,
        isScreenOn = true,
        isPowerSaveMode = powerSave,
        cycleCount = 10,
        rawCurrentNow = (-currentMa * 1000).toInt(),
        brightnessPercent = brightness,
        refreshRateHz = refreshHz
    )

    @Test
    fun hourlyHeatmap_identifiesPeakDrainPeakHeatAndCoolestHour() {
        val base = ZonedDateTime.of(2026, 6, 15, 0, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val samples = listOf(
            // 03:00 cool & low drain
            activeSample(1L, base + 3L * 3_600_000L, -220.0, tempTenthsC = 250),
            activeSample(2L, base + 3L * 3_600_000L + 10_000L, -230.0, tempTenthsC = 250),
            // 14:00 outdoor sun & heavy 5G drain
            activeSample(3L, base + 14L * 3_600_000L, -1100.0, tempTenthsC = 410),
            activeSample(4L, base + 14L * 3_600_000L + 10_000L, -1200.0, tempTenthsC = 415)
        )
        val heatmap = HourlyDrainHeatmapAnalyzer.analyze(samples, ZoneOffset.UTC)
        assertEquals(24, heatmap.buckets.size)
        assertEquals(14, heatmap.peakDrainHour)
        assertEquals(14, heatmap.peakHeatHour)
        assertEquals(3, heatmap.coolestHour)
    }

    @Test
    fun displayPowerAnalyzer_measuresBrightnessAnd120HzPenalties() {
        val samples = mutableListOf<BatterySampleEntity>()
        var ts = 1_000_000L
        // 5 samples at Low brightness + 60Hz (-350 mA)
        repeat(5) { idx ->
            samples.add(activeSample(idx.toLong() + 1, ts, -350.0, brightness = 25, refreshHz = 60))
            ts += 10_000L
        }
        // 5 samples at High brightness + 120Hz (-700 mA -> +100% penalty!)
        repeat(5) { idx ->
            samples.add(activeSample(idx.toLong() + 10, ts, -700.0, brightness = 90, refreshHz = 120))
            ts += 10_000L
        }

        val report = DisplayPowerAnalyzer.analyze(samples, designCapacityMah = 5000)
        assertNotNull(report.highVsLowBrightnessPenaltyPct)
        assertEquals(100.0, report.highVsLowBrightnessPenaltyPct!!, 5.0)
        assertNotNull(report.highRefreshPenaltyPct)
        assertEquals(100.0, report.highRefreshPenaltyPct!!, 5.0)
        assertTrue((report.estimatedExtraSotMinutesFromLowerDisplay ?: 0) >= 120)

        // Verify brightness normalization across 255, 1023, 4095 OEM scales
        assertEquals(50, DisplayTelemetryReader.normalizeBrightnessToPercent(128))
        assertEquals(100, DisplayTelemetryReader.normalizeBrightnessToPercent(255))
        assertEquals(50, DisplayTelemetryReader.normalizeBrightnessToPercent(512))
        assertEquals(100, DisplayTelemetryReader.normalizeBrightnessToPercent(4095))
        assertNull(DisplayTelemetryReader.normalizeBrightnessToPercent(-1))
    }

    @Test
    fun dozeEfficiencyAnalyzer_tracks7NightTrendAndAwakeMinutes() {
        val sevenHoursMs = 7L * 3_600_000L
        fun night(id: Long, dayOffset: Long, drainPct: Int, awakeMs: Long) = BatterySessionEntity(
            id = id,
            mode = SessionMode.IDLE_SCREEN_OFF,
            plugType = PlugType.NONE,
            isActive = false,
            startTimeMs = 1_750_000_000_000L + dayOffset * 86_400_000L,
            endTimeMs = 1_750_000_000_000L + dayOffset * 86_400_000L + sevenHoursMs,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = sevenHoursMs,
            startUptimeMs = 0L,
            endUptimeMs = awakeMs,
            startLevel = 80,
            endLevel = 80 - drainPct,
            startChargeCounterUah = 4_000_000L,
            endChargeCounterUah = 4_000_000L - (drainPct * 50_000L),
            avgCurrentMa = -30.0,
            peakAbsCurrentMa = 50.0,
            avgPowerW = -0.1,
            peakAbsPowerW = 0.2,
            avgTempC = 24.0,
            maxTempC = 25.0,
            minVoltageMv = 3950,
            maxVoltageMv = 4000,
            sampleCount = 2,
            currentSampleCount = 2,
            powerSampleCount = 2
        )

        val improvingNights = listOf(
            night(1L, 0L, 14, 60L * 60_000L), // 2.0%/h
            night(2L, 1L, 12, 45L * 60_000L), // 1.7%/h
            night(3L, 2L, 4, 15L * 60_000L),  // 0.57%/h
            night(4L, 3L, 3, 10L * 60_000L)   // 0.43%/h
        )

        val report = DozeEfficiencyAnalyzer.analyze(improvingNights, 5000)
        assertEquals(4, report.overnightHistory.size)
        assertEquals(SleepDrainTrend.IMPROVING, report.trend)
        assertEquals(130, report.totalAwakeWhileScreenOffMinutes)
        assertTrue(report.dozeEfficiencyScore in 50..100)
    }

    @Test
    fun powerSaveRoiAnalyzer_computesExactSavingsAndExtraSot() {
        val samples = mutableListOf<BatterySampleEntity>()
        var ts = 1_000_000L
        repeat(5) { idx ->
            samples.add(activeSample(idx.toLong() + 1, ts, -600.0, powerSave = false))
            ts += 10_000L
        }
        repeat(5) { idx ->
            samples.add(activeSample(idx.toLong() + 10, ts, -450.0, powerSave = true))
            ts += 10_000L
        }

        val roi = PowerSaveRoiAnalyzer.analyze(samples, 5000)
        assertTrue(roi.hasComparisonData)
        assertEquals(25.0, roi.powerSavedPercent!!, 2.0)
        assertTrue((roi.extraSotMinutesPerCharge ?: 0) >= 150)
    }

    @Test
    fun powerSpikeDetector_detectsHeatingFastAndCurrentSpike() {
        fun live(idx: Int, tempTenths: Int, ma: Double) = LiveBatteryReading(
            timestampMs = 1_750_000_000_000L + idx * 10_000L,
            elapsedRealtimeMs = idx * 10_000L,
            uptimeMs = idx * 10_000L,
            levelPercent = 60,
            currentNowMa = ma,
            currentAvgMa = ma,
            powerMw = ma * 3.9,
            voltageMv = 3900,
            temperatureTenthsC = tempTenths,
            chargeCounterUah = 3_000_000L,
            plugType = PlugType.NONE,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 10,
            mode = SessionMode.DISCHARGING_ACTIVE,
            rawCurrentNow = (-ma * 1000).toInt(),
            rawCurrentAvg = (-ma * 1000).toInt(),
            detectedPolarity = DetectedPolarity.INVERTED
        )

        val buffer = listOf(
            live(0, 320, -400.0),
            live(1, 323, -410.0),
            live(2, 326, -390.0),
            live(3, 330, -420.0),
            live(4, 334, -405.0),
            live(5, 338, -1450.0) // 1.8C rise in 50s (~2.16 C/min) + 3.5x current spike!
        )
        val status = PowerSpikeDetector.analyze(buffer)!!
        assertEquals(ThermalVelocityTrend.HEATING_FAST, status.trend)
        assertTrue(status.isPowerSpike)
        assertTrue((status.spikeRatioVsBaseline ?: 0.0) > 3.0)

        val coolingBuffer = listOf(
            live(0, 380, -350.0),
            live(1, 376, -340.0),
            live(2, 372, -355.0),
            live(3, 368, -345.0)
        )
        val coolStatus = PowerSpikeDetector.analyze(coolingBuffer)!!
        assertEquals(ThermalVelocityTrend.COOLING, coolStatus.trend)
        assertFalse(coolStatus.isPowerSpike)
    }

    @Test
    fun displayTelemetryReader_normalizes4095OemScaleMonotonicallyWithoutJump() {
        // On a 12-bit 0..4095 OEM backlight, raw=245 is ~6% and raw=286 is ~7% (must NEVER jump 96% -> 28%!)
        assertEquals(6, DisplayTelemetryReader.normalizeBrightnessToPercent(245, configuredMaxScale = 4095))
        assertEquals(7, DisplayTelemetryReader.normalizeBrightnessToPercent(286, configuredMaxScale = 4095))
        assertEquals(50, DisplayTelemetryReader.normalizeBrightnessToPercent(2048, configuredMaxScale = 4095))
        assertEquals(100, DisplayTelemetryReader.normalizeBrightnessToPercent(4095, configuredMaxScale = 4095))
    }

    @Test
    fun dozeEfficiencyAnalyzer_emptySessionsReturnsZeroScoreInsteadOfMisleading100() {
        val empty = DozeEfficiencyAnalyzer.analyze(emptyList(), 5000)
        assertEquals(0, empty.idleSessionCount)
        assertEquals(0, empty.dozeEfficiencyScore)
    }

    @Test
    fun powerSpikeDetector_detectsRecentRapidHeatingEvenAfterLongStableBuffer() {
        fun live(elapsedSec: Long, tempTenths: Int, ma: Double) = LiveBatteryReading(
            timestampMs = 1_750_000_000_000L + elapsedSec * 1000L,
            elapsedRealtimeMs = elapsedSec * 1000L,
            uptimeMs = elapsedSec * 1000L,
            levelPercent = 60,
            currentNowMa = ma,
            currentAvgMa = ma,
            powerMw = ma * 3.9,
            voltageMv = 3900,
            temperatureTenthsC = tempTenths,
            chargeCounterUah = 3_000_000L,
            plugType = PlugType.NONE,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 10,
            mode = SessionMode.DISCHARGING_ACTIVE,
            rawCurrentNow = (-ma * 1000).toInt(),
            rawCurrentAvg = (-ma * 1000).toInt(),
            detectedPolarity = DetectedPolarity.INVERTED
        )

        // 25 minutes of stable 31.0 °C followed by +2.4 °C rise over the last 2 minutes (~1.2 °C/min -> HEATING_FAST)
        val buffer = mutableListOf<LiveBatteryReading>()
        for (min in 0..25) {
            buffer.add(live(min * 60L, 310, -400.0))
        }
        buffer.add(live(26 * 60L, 322, -900.0))
        buffer.add(live(27 * 60L, 334, -950.0))

        val status = PowerSpikeDetector.analyze(buffer)!!
        assertEquals(ThermalVelocityTrend.HEATING_FAST, status.trend)
        assertTrue("Expected slope >= 0.7 C/min, got ${status.tempSlopeCPerMin}", status.tempSlopeCPerMin >= 0.7)
    }
}
