package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.ChargerBenchmarkEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.NetworkTransportType
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.ThermalState
import com.voltlog.battery.monitor.BatteryMonitorService
import com.voltlog.battery.monitor.FloatingHudOverlay
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.buildChargingCurvePoints
import com.voltlog.battery.ui.share.BatteryReportCardRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ChargerBenchmarkComparisonTest {

    @Test
    fun computeGrade_assignsAccurateQualityGradesAcrossChargersAndCables() {
        val fastPd = benchmark(
            id = 1L,
            label = "Google 45W PPS",
            plugType = PlugType.AC,
            avgPowerW = 26.5,
            peakPowerW = 28.0,
            avgCurrentMa = 6000.0,
            stabilityPercent = 96.0,
            tempDeltaC = 2.0,
            endTempC = 34.0
        )
        val goodQi2 = benchmark(
            id = 2L,
            label = "Qi2 MagSafe",
            plugType = PlugType.WIRELESS,
            avgPowerW = 13.0,
            peakPowerW = 14.2,
            avgCurrentMa = 3000.0,
            stabilityPercent = 93.0,
            tempDeltaC = 2.2,
            endTempC = 36.5
        )
        val unstableCable = benchmark(
            id = 3L,
            label = "Flaky USB-C Cable",
            plugType = PlugType.AC,
            avgPowerW = 18.0,
            peakPowerW = 24.0,
            avgCurrentMa = 4100.0,
            stabilityPercent = 52.0,
            tempDeltaC = 3.5,
            endTempC = 38.0
        )
        val deadSlow = benchmark(
            id = 4L,
            label = "Broken Cable",
            plugType = PlugType.USB,
            avgPowerW = 1.4,
            peakPowerW = 1.8,
            avgCurrentMa = 350.0,
            stabilityPercent = 80.0,
            tempDeltaC = 0.2,
            endTempC = 28.0
        )

        assertEquals(BenchmarkGrade.A_PLUS, ChargerBenchmarkEngine.computeGrade(fastPd))
        assertEquals(BenchmarkGrade.A_PLUS, ChargerBenchmarkEngine.computeGrade(goodQi2))
        // Unstable (< 60% stability) capped at C or lower
        assertTrue(ChargerBenchmarkEngine.computeGrade(unstableCable).ordinal >= BenchmarkGrade.C.ordinal)
        assertEquals(BenchmarkGrade.D, ChargerBenchmarkEngine.computeGrade(deadSlow))
    }

    @Test
    fun compare_computesSideBySideDeltasAndWinnerCorrectly() {
        val cableA = benchmark(
            id = 10L,
            label = "Anker 100W Cable",
            plugType = PlugType.AC,
            avgPowerW = 27.6,
            peakPowerW = 29.0,
            avgCurrentMa = 6200.0,
            stabilityPercent = 97.0,
            tempDeltaC = 1.8,
            endTempC = 33.8
        )
        val cableB = benchmark(
            id = 11L,
            label = "Cheap Cable",
            plugType = PlugType.AC,
            avgPowerW = 20.0,
            peakPowerW = 22.0,
            avgCurrentMa = 4600.0,
            stabilityPercent = 78.0,
            tempDeltaC = 3.1,
            endTempC = 36.0
        )

        val cmp = ChargerBenchmarkEngine.compare(cableA, cableB)
        assertEquals(BenchmarkWinner.A, cmp.winner)
        assertEquals(7.6, cmp.avgPowerDeltaW, 0.01)
        assertEquals(38.0, cmp.avgPowerDeltaPercent!!, 0.1)
        assertEquals(38.0, cmp.winnerPowerAdvantagePercent!!, 0.1)
        assertEquals(1600.0, cmp.avgCurrentDeltaMa, 0.01)
        assertEquals(19.0, cmp.stabilityDeltaPercent, 0.01)
        assertEquals(-1.3, cmp.tempDeltaDiffC, 0.01) // Cable A ran 1.3 °C cooler

        // Comparing identical benchmarks yields TIE
        val tie = ChargerBenchmarkEngine.compare(cableA, cableA.copy(id = 12L))
        assertEquals(BenchmarkWinner.TIE, tie.winner)
    }

    @Test
    fun benchmarksCsvAndJsonExport_preserveDotDecimalsAndIncludeGrade() {
        val orig = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("lv-LV"))
            val b = benchmark(
                id = 5L,
                label = "Google 45W, PPS \"Official\"",
                plugType = PlugType.AC,
                avgPowerW = 25.45,
                peakPowerW = 27.8,
                avgCurrentMa = 5820.5,
                stabilityPercent = 96.4,
                tempDeltaC = 2.1,
                endTempC = 34.2
            )

            val csv = BatteryDataExporter.exportBenchmarksCsv(listOf(b))
            val lines = csv.trim().lines()
            assertEquals(2, lines.size)
            assertTrue(lines[0].contains("grade"))
            assertTrue(lines[1].contains("\"Google 45W, PPS \"\"Official\"\"\""))
            assertTrue(lines[1].contains("25.450"))
            assertTrue(lines[1].contains(",A+,"))

            val json = BatteryDataExporter.exportJson(
                sessions = emptyList(),
                samples = emptyList(),
                deviceInfo = ExportDeviceInfo("Google", "Pixel 10 Pro XL", "17", 36, 5200),
                benchmarks = listOf(b)
            )
            assertTrue(json.contains("\"benchmarks\": ["))
            assertTrue(json.contains("\"grade\":\"A+\""))
            assertTrue(json.contains("\"avgPowerW\":25.450"))
        } finally {
            Locale.setDefault(orig)
        }
    }

    @Test
    fun chargingCurvePointsAndWaveCHelpers_formatCleanly() {
        val samples = listOf(
            sampleEntity(1L, level = 20, powerMw = 26_000.0, tempTenths = 320),
            sampleEntity(2L, level = 20, powerMw = 28_000.0, tempTenths = 330),
            sampleEntity(3L, level = 80, powerMw = 14_000.0, tempTenths = 370),
            sampleEntity(4L, level = 95, powerMw = 6_000.0, tempTenths = 330)
        )
        val curve = buildChargingCurvePoints(samples)
        assertEquals(3, curve.size)
        assertEquals(20, curve[0].levelPercent)
        assertEquals(27.0, curve[0].avgPowerW, 0.01)
        assertEquals(32.5, curve[0].avgTempC, 0.01)
        assertEquals(80, curve[1].levelPercent)
        assertEquals(95, curve[2].levelPercent)

        // Android 16/17 Live Updates short critical text must stay <= 7 chars
        val shortCharging = BatteryMonitorService.formatLiveChargingShortText(64, 28.4)
        assertTrue(shortCharging.length <= 7)
        assertEquals("64% 28W", shortCharging)
        val shortHigh = BatteryMonitorService.formatLiveChargingShortText(100, 120.0)
        assertTrue(shortHigh.length <= 7)

        // Floating HUD text formatter
        val reading = LiveBatteryReading(
            timestampMs = 1000L,
            elapsedRealtimeMs = 1000L,
            uptimeMs = 1000L,
            levelPercent = 65,
            currentNowMa = -1350.0,
            currentAvgMa = -1300.0,
            powerMw = -5400.0,
            voltageMv = 4000,
            temperatureTenthsC = 382,
            chargeCounterUah = 3_380_000L,
            plugType = PlugType.NONE,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 12,
            mode = SessionMode.DISCHARGING_ACTIVE,
            rawCurrentNow = 1_350_000,
            rawCurrentAvg = 1_300_000,
            detectedPolarity = DetectedPolarity.INVERTED,
            thermalState = ThermalState.SEVERE,
            networkType = NetworkTransportType.MOBILE_5G
        )
        val hudText = FloatingHudOverlay.formatHudText(reading)
        assertNotNull(hudText)
        assertEquals("-5.4W • 38.2°C • THROT", hudText)

        // When both powerW and currentNowMa are unavailable, percentage must not appear twice
        val noCurrentReading = reading.copy(
            currentNowMa = null,
            currentAvgMa = null,
            powerMw = null,
            thermalState = ThermalState.NONE
        )
        assertEquals("65% • 38.2°C", FloatingHudOverlay.formatHudText(noCurrentReading))

        // Android 12-17 untrusted touch opacity compliance for click-through HUD
        val passAlpha = FloatingHudOverlay.resolveWindowAlpha(passThrough = true, maxObscuringOpacity = 0.8f)
        assertTrue(passAlpha <= 0.8f && passAlpha > 0f)
        val strictAlpha = FloatingHudOverlay.resolveWindowAlpha(passThrough = true, maxObscuringOpacity = 0.6f)
        assertTrue(strictAlpha <= 0.6f)
        assertEquals(1.0f, FloatingHudOverlay.resolveWindowAlpha(passThrough = false, maxObscuringOpacity = 0.8f), 0.001f)

        // Display bounds clamping across negative drag and landscape -> portrait rotation
        val (clampedNegX, clampedNegY) = FloatingHudOverlay.clampPosition(
            x = -200,
            y = 10,
            viewWidth = 320,
            viewHeight = 80,
            screenWidth = 1080,
            screenHeight = 2400,
            topInset = 120,
            bottomInset = 80
        )
        assertEquals(0, clampedNegX)
        assertEquals(120, clampedNegY)

        val (clampedRotX, clampedRotY) = FloatingHudOverlay.clampPosition(
            x = 2200,
            y = 2500,
            viewWidth = 320,
            viewHeight = 80,
            screenWidth = 1080,
            screenHeight = 2400,
            topInset = 120,
            bottomInset = 80
        )
        assertEquals(760, clampedRotX)
        assertEquals(2240, clampedRotY)

        // Device name deduplication & zero-rate report card formatting
        assertEquals("Google Pixel 10 Pro XL", FormatUtils.formatDeviceName("Google", "Pixel 10 Pro XL"))
        assertEquals("OnePlus 13", FormatUtils.formatDeviceName("OnePlus", "OnePlus 13"))
        assertEquals("0.0 %/h", BatteryReportCardRenderer.formatNegativeRate(0.0, decimals = 1, locale = Locale.US))
        assertEquals("-8.5 %/h", BatteryReportCardRenderer.formatNegativeRate(8.5, decimals = 1, locale = Locale.US))
        val lvLocale = Locale.forLanguageTag("lv-LV")
        assertEquals("0,0 %/h", BatteryReportCardRenderer.formatNegativeRate(0.0, decimals = 1, locale = lvLocale))
        assertEquals("-8,5 %/h", BatteryReportCardRenderer.formatNegativeRate(8.5, decimals = 1, locale = lvLocale))
    }

    @Test
    fun formatNegativeRate_respectsExplicitAndDefaultLocalesAndEdgeValues() {
        val lvLocale = Locale.forLanguageTag("lv-LV")

        // Non-finite and near-zero edge cases
        assertEquals("—", BatteryReportCardRenderer.formatNegativeRate(Double.NaN, decimals = 1, locale = Locale.US))
        assertEquals("—", BatteryReportCardRenderer.formatNegativeRate(Double.POSITIVE_INFINITY, decimals = 2, locale = lvLocale))
        assertEquals("—", BatteryReportCardRenderer.formatNegativeRate(Double.NEGATIVE_INFINITY, decimals = 1, locale = Locale.US))
        assertEquals("0.0 %/h", BatteryReportCardRenderer.formatNegativeRate(-0.04, decimals = 1, locale = Locale.US))
        assertEquals("0,0 %/h", BatteryReportCardRenderer.formatNegativeRate(-0.04, decimals = 1, locale = lvLocale))
        assertEquals("0.00 %/h", BatteryReportCardRenderer.formatNegativeRate(-0.004, decimals = 2, locale = Locale.US))
        assertEquals("0,00 %/h", BatteryReportCardRenderer.formatNegativeRate(0.004, decimals = 2, locale = lvLocale))
        assertEquals("-0.75 %/h", BatteryReportCardRenderer.formatNegativeRate(-0.75, decimals = 2, locale = Locale.US))
        assertEquals("-0,75 %/h", BatteryReportCardRenderer.formatNegativeRate(0.75, decimals = 2, locale = lvLocale))

        // Generalized decimals: 0, 3, negative, and > 6 clamping without -0 or exceptions
        assertEquals("0 %/h", BatteryReportCardRenderer.formatNegativeRate(0.4, decimals = 0, locale = Locale.US))
        assertEquals("0 %/h", BatteryReportCardRenderer.formatNegativeRate(-0.4, decimals = 0, locale = lvLocale))
        assertEquals("-1 %/h", BatteryReportCardRenderer.formatNegativeRate(0.6, decimals = 0, locale = Locale.US))
        assertEquals("-0.004 %/h", BatteryReportCardRenderer.formatNegativeRate(0.004, decimals = 3, locale = Locale.US))
        assertEquals("-0,004 %/h", BatteryReportCardRenderer.formatNegativeRate(0.004, decimals = 3, locale = lvLocale))
        assertEquals("0.000 %/h", BatteryReportCardRenderer.formatNegativeRate(0.0004, decimals = 3, locale = Locale.US))
        assertEquals("-1 %/h", BatteryReportCardRenderer.formatNegativeRate(1.0, decimals = -1, locale = Locale.US))
        assertEquals("0.000000 %/h", BatteryReportCardRenderer.formatNegativeRate(0.0, decimals = 10, locale = Locale.US))

        // Default locale parameter follows Locale.getDefault() cleanly across en_US and lv_LV
        val orig = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("0.0 %/h", BatteryReportCardRenderer.formatNegativeRate(0.0, decimals = 1))
            assertEquals("-8.5 %/h", BatteryReportCardRenderer.formatNegativeRate(8.5, decimals = 1))

            Locale.setDefault(lvLocale)
            assertEquals("0,0 %/h", BatteryReportCardRenderer.formatNegativeRate(0.0, decimals = 1))
            assertEquals("-8,5 %/h", BatteryReportCardRenderer.formatNegativeRate(8.5, decimals = 1))
        } finally {
            Locale.setDefault(orig)
        }
    }

    private fun benchmark(
        id: Long,
        label: String,
        plugType: PlugType,
        avgPowerW: Double,
        peakPowerW: Double,
        avgCurrentMa: Double,
        stabilityPercent: Double,
        tempDeltaC: Double,
        endTempC: Double
    ): ChargerBenchmarkEntity {
        return ChargerBenchmarkEntity(
            id = id,
            label = label,
            plugType = plugType,
            timestampMs = 1_750_000_000_000L,
            durationSec = 60,
            startLevelPercent = 25,
            endLevelPercent = 28,
            avgCurrentMa = avgCurrentMa,
            peakCurrentMa = avgCurrentMa * 1.05,
            avgPowerW = avgPowerW,
            peakPowerW = peakPowerW,
            minVoltageMv = 4200,
            maxVoltageMv = 4400,
            startTempC = endTempC - tempDeltaC,
            endTempC = endTempC,
            tempDeltaC = tempDeltaC,
            stabilityPercent = stabilityPercent,
            sampleCount = 60
        )
    }

    private fun sampleEntity(
        id: Long,
        level: Int,
        powerMw: Double,
        tempTenths: Int
    ): BatterySampleEntity {
        return BatterySampleEntity(
            id = id,
            sessionId = 1L,
            timestampMs = 1_750_000_000_000L + id * 10_000L,
            elapsedRealtimeMs = id * 10_000L,
            uptimeMs = id * 10_000L,
            mode = SessionMode.CHARGING,
            levelPercent = level,
            currentNowMa = powerMw / 4.2,
            currentAvgMa = powerMw / 4.2,
            powerMw = powerMw,
            voltageMv = 4200,
            temperatureTenthsC = tempTenths,
            chargeCounterUah = 2_500_000L,
            plugType = PlugType.AC,
            chargeStatus = BatteryChargeStatus.CHARGING,
            health = BatteryHealthState.GOOD,
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 15,
            rawCurrentNow = -5_000_000
        )
    }
}
