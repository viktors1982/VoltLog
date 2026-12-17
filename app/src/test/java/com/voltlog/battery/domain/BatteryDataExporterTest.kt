package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringWriter
import java.util.Locale

class BatteryDataExporterTest {

    @Test
    fun csvExport_usesDotDecimalsEvenUnderLatvianLocale_andPreservesColumnCount() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("lv-LV"))

            val sample = BatterySampleEntity(
                id = 1L,
                sessionId = 7L,
                timestampMs = 1_734_450_000_000L,
                elapsedRealtimeMs = 123_456L,
                uptimeMs = 120_000L,
                mode = SessionMode.CHARGING,
                levelPercent = 65,
                currentNowMa = 4125.75,
                currentAvgMa = 4010.5,
                powerMw = 17947.0,
                voltageMv = 4350,
                temperatureTenthsC = 345,
                chargeCounterUah = 3_380_000L,
                plugType = PlugType.AC,
                chargeStatus = BatteryChargeStatus.CHARGING,
                health = BatteryHealthState.GOOD,
                isScreenOn = true,
                isPowerSaveMode = false,
                cycleCount = 14,
                rawCurrentNow = -4_125_750
            )

            val csv = BatteryDataExporter.exportSamplesCsv(listOf(sample))
            val lines = csv.trim().lines()
            assertEquals(2, lines.size)

            val headerCols = lines[0].split(",")
            val dataCols = lines[1].split(",")
            assertEquals(headerCols.size, dataCols.size)
            assertTrue(lines[1].contains("4125.75"))
            assertTrue(lines[1].contains("34.5"))
            assertTrue(lines[1].contains("3380.00"))
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun sessionsCsvAndJsonExport_containExpectedTelemetryAndEscaping() {
        val session = BatterySessionEntity(
            id = 5L,
            mode = SessionMode.IDLE_SCREEN_OFF,
            plugType = PlugType.NONE,
            isActive = false,
            startTimeMs = 1_734_400_000_000L,
            endTimeMs = 1_734_403_600_000L,
            startElapsedRealtimeMs = 1_000_000L,
            endElapsedRealtimeMs = 4_600_000L,
            startUptimeMs = 100_000L,
            endUptimeMs = 280_000L, // 3 min awake in 60 min -> 95% deep sleep
            startLevel = 90,
            endLevel = 89,
            startChargeCounterUah = 4_680_000L,
            endChargeCounterUah = 4_654_000L,
            avgCurrentMa = -26.0,
            peakAbsCurrentMa = 45.0,
            avgPowerW = -0.10,
            peakAbsPowerW = 0.18,
            avgTempC = 25.0,
            maxTempC = 26.5,
            minVoltageMv = 4050,
            maxVoltageMv = 4100,
            sampleCount = 3,
            currentSampleCount = 3,
            powerSampleCount = 3
        )

        val sessionsCsv = BatteryDataExporter.exportSessionsCsv(listOf(session), 5200)
        val lines = sessionsCsv.trim().lines()
        assertEquals(2, lines.size)
        val headerCols = lines[0].split(",")
        val dataCols = lines[1].split(",")
        assertEquals(headerCols.size, dataCols.size)
        assertTrue(lines[1].contains("95.00"))
        // IDLE_SCREEN_OFF must not export transition-spike peaks
        val peakCurrentIdx = headerCols.indexOf("peak_abs_current_ma")
        val peakPowerIdx = headerCols.indexOf("peak_abs_power_w")
        assertEquals("", dataCols[peakCurrentIdx])
        assertEquals("", dataCols[peakPowerIdx])

        val json = BatteryDataExporter.exportJson(
            sessions = listOf(session),
            samples = emptyList(),
            deviceInfo = ExportDeviceInfo(
                manufacturer = "Google",
                model = "Pixel 10 Pro XL \"Test\"",
                androidRelease = "16",
                sdkInt = 36,
                designCapacityMah = 5200
            )
        )
        assertTrue(json.contains("\"schemaVersion\": 1"))
        assertTrue(json.contains("Pixel 10 Pro XL \\\"Test\\\""))
        assertTrue(json.contains("\"deepSleepPct\":95.00"))
        assertTrue(json.contains("\"awakeMs\":180000"))
        assertTrue(json.contains("\"avgTempC\":25.0"))
        assertTrue(json.contains("\"minVoltageMv\":4050"))
        assertTrue(json.contains("\"maxVoltageMv\":4100"))
        assertTrue(json.contains("\"peakAbsCurrentMa\":null"))
        assertTrue(json.contains("\"peakAbsPowerW\":null"))
    }

    @Test
    fun sessionsExport_respectsSampleCountGuardsForPeaks() {
        val base = BatterySessionEntity(
            id = 10L,
            mode = SessionMode.CHARGING,
            plugType = PlugType.AC,
            isActive = false,
            startTimeMs = 1_734_400_000_000L,
            endTimeMs = 1_734_403_600_000L,
            startElapsedRealtimeMs = 1_000_000L,
            endElapsedRealtimeMs = 4_600_000L,
            startUptimeMs = 1_000_000L,
            endUptimeMs = 4_600_000L,
            startLevel = 20,
            endLevel = 80,
            startChargeCounterUah = 1_040_000L,
            endChargeCounterUah = 4_160_000L,
            avgCurrentMa = 3200.0,
            peakAbsCurrentMa = 5400.0,
            avgPowerW = 13.8,
            peakAbsPowerW = 24.3,
            avgTempC = 35.0,
            maxTempC = 38.0,
            minVoltageMv = 4000,
            maxVoltageMv = 4450,
            sampleCount = 100,
            currentSampleCount = 100,
            powerSampleCount = 100
        )
        val noPowerSamples = base.copy(id = 11L, powerSampleCount = 0)
        val noCurrentOrPowerSamples = base.copy(
            id = 12L,
            mode = SessionMode.DISCHARGING_ACTIVE,
            plugType = PlugType.NONE,
            currentSampleCount = 0,
            powerSampleCount = 0
        )

        val csvLines = BatteryDataExporter.exportSessionsCsv(
            listOf(base, noPowerSamples, noCurrentOrPowerSamples),
            5200
        ).trim().lines()
        val header = csvLines[0].split(",")
        val peakCurrentIdx = header.indexOf("peak_abs_current_ma")
        val peakPowerIdx = header.indexOf("peak_abs_power_w")

        val row0 = csvLines[1].split(",")
        val row1 = csvLines[2].split(",")
        val row2 = csvLines[3].split(",")

        assertEquals("5400.00", row0[peakCurrentIdx])
        assertEquals("24.300", row0[peakPowerIdx])
        assertEquals("5400.00", row1[peakCurrentIdx])
        assertEquals("", row1[peakPowerIdx])
        assertEquals("", row2[peakCurrentIdx])
        assertEquals("", row2[peakPowerIdx])

        val json = BatteryDataExporter.exportJson(
            sessions = listOf(base, noPowerSamples, noCurrentOrPowerSamples),
            samples = emptyList(),
            deviceInfo = ExportDeviceInfo("Google", "Pixel 10 Pro XL", "16", 36, 5200)
        )
        val jsonLines = json.lines()
        val jsonRow10 = jsonLines.first { it.contains("\"id\":10,") }
        val jsonRow11 = jsonLines.first { it.contains("\"id\":11,") }
        val jsonRow12 = jsonLines.first { it.contains("\"id\":12,") }

        assertTrue(jsonRow10.contains("\"peakAbsCurrentMa\":5400.00"))
        assertTrue(jsonRow10.contains("\"peakAbsPowerW\":24.300"))
        assertTrue(jsonRow11.contains("\"peakAbsCurrentMa\":5400.00"))
        assertTrue(jsonRow11.contains("\"peakAbsPowerW\":null"))
        assertTrue(jsonRow12.contains("\"peakAbsCurrentMa\":null"))
        assertTrue(jsonRow12.contains("\"peakAbsPowerW\":null"))
    }

    @Test
    fun pagedStreamingExports_matchInMemoryExportsAcrossMultiplePages() = runTest {
        val samples = (1L..5L).map { id ->
            BatterySampleEntity(
                id = id,
                sessionId = 1L,
                timestampMs = 1_734_450_000_000L + id * 5_000L,
                elapsedRealtimeMs = id * 5_000L,
                uptimeMs = id * 5_000L,
                mode = SessionMode.DISCHARGING_ACTIVE,
                levelPercent = (80 - id).toInt(),
                currentNowMa = -400.0 - id * 10.0,
                currentAvgMa = -405.0,
                powerMw = -1600.0,
                voltageMv = 3950,
                temperatureTenthsC = 315,
                chargeCounterUah = 4_000_000L - id * 1_000L,
                plugType = PlugType.NONE,
                chargeStatus = BatteryChargeStatus.DISCHARGING,
                health = BatteryHealthState.GOOD,
                isScreenOn = true,
                isPowerSaveMode = false,
                cycleCount = 14,
                rawCurrentNow = 400_000
            )
        }
        val sessions = (1L..3L).map { id ->
            BatterySessionEntity(
                id = id,
                mode = SessionMode.DISCHARGING_ACTIVE,
                plugType = PlugType.NONE,
                isActive = false,
                startTimeMs = 1_734_400_000_000L + id * 3_600_000L,
                endTimeMs = 1_734_400_000_000L + (id + 1) * 3_600_000L,
                startElapsedRealtimeMs = id * 3_600_000L,
                endElapsedRealtimeMs = (id + 1) * 3_600_000L,
                startUptimeMs = id * 3_600_000L,
                endUptimeMs = (id + 1) * 3_600_000L,
                startLevel = 90,
                endLevel = 80,
                startChargeCounterUah = 4_680_000L,
                endChargeCounterUah = 4_160_000L,
                avgCurrentMa = -520.0,
                peakAbsCurrentMa = 900.0,
                avgPowerW = -2.0,
                peakAbsPowerW = 3.5,
                avgTempC = 32.0,
                maxTempC = 35.0,
                minVoltageMv = 3850,
                maxVoltageMv = 4050,
                sampleCount = 20,
                currentSampleCount = 20,
                powerSampleCount = 20
            )
        }

        val samplesWriter = StringWriter()
        val sampleCount = BatteryDataExporter.writeSamplesCsvPaged(samplesWriter) { afterId ->
            samples.filter { it.id > afterId }.take(2)
        }
        assertEquals(5, sampleCount)
        assertEquals(BatteryDataExporter.exportSamplesCsv(samples), samplesWriter.toString())

        val sessionsWriter = StringWriter()
        val sessionCount = BatteryDataExporter.writeSessionsCsvPaged(sessionsWriter, 5200) { afterId ->
            sessions.filter { it.id > afterId }.take(2)
        }
        assertEquals(3, sessionCount)
        assertEquals(BatteryDataExporter.exportSessionsCsv(sessions, 5200), sessionsWriter.toString())

        val deviceInfo = ExportDeviceInfo("Google", "Pixel 10 Pro XL", "16", 36, 5200)
        val jsonWriter = StringWriter()
        BatteryDataExporter.writeJsonPaged(
            out = jsonWriter,
            deviceInfo = deviceInfo,
            fetchNextSessionPage = { afterId -> sessions.filter { it.id > afterId }.take(2) },
            fetchNextSamplePage = { afterId -> samples.filter { it.id > afterId }.take(2) }
        )
        val streamedJson = jsonWriter.toString()
        val inMemoryJson = BatteryDataExporter.exportJson(sessions, samples, deviceInfo)
        val normalizeExportedAt = { s: String ->
            s.replace(Regex("\"exportedAt\": \"[^\"]+\""), "\"exportedAt\": \"<ts>\"")
        }
        assertEquals(normalizeExportedAt(inMemoryJson), normalizeExportedAt(streamedJson))
        assertFalse(streamedJson.contains(",\n  ]"))
    }

    @Test
    fun csvFieldAndJsonString_escapeSpecialCharacters() {
        assertEquals("plain", BatteryDataExporter.csvField("plain"))
        assertEquals("\"a,b\"", BatteryDataExporter.csvField("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", BatteryDataExporter.csvField("say \"hi\""))
        assertEquals("\"line1\\nline2\\\\end\"", BatteryDataExporter.jsonString("line1\nline2\\end"))
    }
}
