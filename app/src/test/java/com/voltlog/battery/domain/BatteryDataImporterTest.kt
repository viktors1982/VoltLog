package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.local.ChargerBenchmarkEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.NetworkTransportType
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.repository.BatteryRepository
import com.voltlog.battery.ui.settings.SettingsViewModel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class BatteryDataImporterTest {

    @Test
    fun roundTrip_exportJsonThenImportJsonPreservesSessionsNotesSamplesAndBenchmarks() {
        val session = BatterySessionEntity(
            id = 42L,
            mode = SessionMode.CHARGING,
            plugType = PlugType.AC,
            isActive = false,
            startTimeMs = 1_750_000_000_000L,
            endTimeMs = 1_750_003_600_000L,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = 3_600_000L,
            startUptimeMs = 0L,
            endUptimeMs = 3_600_000L,
            startLevel = 20,
            endLevel = 80,
            startChargeCounterUah = 1_040_000L,
            endChargeCounterUah = 4_160_000L,
            avgCurrentMa = 3200.0,
            peakAbsCurrentMa = 5100.0,
            avgPowerW = 14.2,
            peakAbsPowerW = 22.8,
            avgTempC = 34.5,
            maxTempC = 38.0,
            minVoltageMv = 3950,
            maxVoltageMv = 4380,
            sampleCount = 60,
            currentSampleCount = 60,
            powerSampleCount = 60,
            note = "Google \"45W\" PPS\nCool room",
            tag = "FAST_CHARGE"
        )
        val sample = BatterySampleEntity(
            id = 100L,
            sessionId = 42L,
            timestampMs = 1_750_000_010_000L,
            elapsedRealtimeMs = 10_000L,
            uptimeMs = 10_000L,
            mode = SessionMode.CHARGING,
            levelPercent = 21,
            currentNowMa = 4500.0,
            currentAvgMa = 4300.0,
            powerMw = 19_350.0,
            voltageMv = 4300,
            temperatureTenthsC = 345,
            chargeCounterUah = 1_100_000L,
            plugType = PlugType.AC,
            chargeStatus = BatteryChargeStatus.CHARGING,
            health = BatteryHealthState.GOOD,
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 10,
            rawCurrentNow = -4_500_000,
            networkType = NetworkTransportType.WIFI
        )
        val benchmark = ChargerBenchmarkEntity(
            id = 7L,
            label = "Anker 65W + 2m Cable",
            plugType = PlugType.AC,
            timestampMs = 1_750_004_000_000L,
            durationSec = 60,
            startLevelPercent = 30,
            endLevelPercent = 34,
            avgCurrentMa = 5500.0,
            peakCurrentMa = 6000.0,
            avgPowerW = 24.2,
            peakPowerW = 26.8,
            minVoltageMv = 4300,
            maxVoltageMv = 4420,
            startTempC = 31.0,
            endTempC = 33.8,
            tempDeltaC = 2.8,
            stabilityPercent = 96.4,
            sampleCount = 60
        )

        val json = BatteryDataExporter.exportJson(
            sessions = listOf(session),
            samples = listOf(sample),
            deviceInfo = ExportDeviceInfo("Google", "Pixel 10 Pro XL", "17", 36, 5200),
            benchmarks = listOf(benchmark)
        )

        val parsed = BatteryDataImporter.parseArchiveJson(json)
        assertEquals(1, parsed.schemaVersion)
        assertEquals(1, parsed.sessions.size)
        assertEquals(42L, parsed.sessions[0].originalId)
        assertEquals("Google \"45W\" PPS\nCool room", parsed.sessions[0].entity.note)
        assertEquals("FAST_CHARGE", parsed.sessions[0].entity.tag)
        assertEquals(20, parsed.sessions[0].entity.startLevel)
        assertEquals(80, parsed.sessions[0].entity.endLevel)

        assertEquals(1, parsed.samples.size)
        assertEquals(42L, parsed.samples[0].originalSessionId)
        assertEquals(NetworkTransportType.WIFI, parsed.samples[0].entity.networkType)
        assertEquals(4300, parsed.samples[0].entity.voltageMv)

        assertEquals(1, parsed.benchmarks.size)
        assertEquals("Anker 65W + 2m Cable", parsed.benchmarks[0].label)
        assertEquals(24.2, parsed.benchmarks[0].avgPowerW, 0.01)
    }

    @Test
    fun roundTrip_preservesLargeNegativeDischargeCoulombDelta() {
        val heavyDischarge = BatterySessionEntity(
            id = 99L,
            mode = SessionMode.DISCHARGING_ACTIVE,
            plugType = PlugType.NONE,
            isActive = false,
            startTimeMs = 1_750_000_000_000L,
            endTimeMs = 1_750_010_800_000L,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = 10_800_000L,
            startUptimeMs = 0L,
            endUptimeMs = 10_800_000L,
            startLevel = 95,
            endLevel = 20,
            startChargeCounterUah = 4_900_000L,
            endChargeCounterUah = 1_000_000L, // -3900 mAh discharge
            avgCurrentMa = -1300.0,
            peakAbsCurrentMa = 2200.0,
            avgPowerW = -5.0,
            peakAbsPowerW = 8.5,
            avgTempC = 37.0,
            maxTempC = 40.5,
            minVoltageMv = 3700,
            maxVoltageMv = 4200,
            sampleCount = 300,
            currentSampleCount = 300,
            powerSampleCount = 300
        )

        val json = BatteryDataExporter.exportJson(
            sessions = listOf(heavyDischarge),
            samples = emptyList(),
            deviceInfo = ExportDeviceInfo("Google", "Pixel 10 Pro XL", "17", 36, 5200)
        )
        val parsed = BatteryDataImporter.parseArchiveJson(json)
        val imported = parsed.sessions.single().entity
        val metrics = BatteryAnalyticsEngine.computeSessionMetrics(imported, 5200)
        assertEquals(-3900.0, metrics.chargeDeltaMah!!, 0.5)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseArchiveJson_rejectsMalformedInput() {
        BatteryDataImporter.parseArchiveJson("not valid json {")
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseArchiveJson_rejectsNonVoltLogJsonObject() {
        BatteryDataImporter.parseArchiveJson("""{"hello": "world", "version": 1}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseArchiveJson_rejectsWrongSectionType() {
        BatteryDataImporter.parseArchiveJson("""{"schemaVersion": 1, "sessions": "not-an-array"}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseArchiveJson_rejectsTrailingGarbageAfterRootObject() {
        BatteryDataImporter.parseArchiveJson("""{"schemaVersion": 1, "sessions": []} trailing""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseArchiveJson_rejectsDeeplyNestedJsonWithoutStackOverflow() {
        val deep = "[".repeat(200) + "]".repeat(200)
        BatteryDataImporter.parseArchiveJson(deep)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseArchiveJson_rejectsMalformedNumbers() {
        BatteryDataImporter.parseArchiveJson("""{"schemaVersion": 1, "sessions": [{"startTimeMs": 1.}]}""")
    }

    @Test
    fun parseArchiveJson_roundsSampleTemperatureAccuratelyWithoutTruncation() {
        val json = """
            {
              "schemaVersion": 1,
              "sessions": [],
              "samples": [
                {"ts": 1750000000000, "sessionId": 1, "level": 50, "tempC": 36.3},
                {"ts": 1750000005000, "sessionId": 1, "level": 50, "tempC": -5.6}
              ],
              "benchmarks": []
            }
        """.trimIndent()
        val parsed = BatteryDataImporter.parseArchiveJson(json)
        assertEquals(363, parsed.samples[0].entity.temperatureTenthsC)
        assertEquals(-56, parsed.samples[1].entity.temperatureTenthsC)
    }

    @Test
    fun importParsedArchive_deduplicatesIntraFileAndReimportedSamplesInBatchedQueries() = runTest {
        val json = """
            {
              "schemaVersion": 1,
              "sessions": [
                {"id": 10, "mode": "CHARGING", "plugType": "AC", "startTimeMs": 1000, "endTimeMs": 5000, "startLevel": 20, "endLevel": 40}
              ],
              "samples": [
                {"ts": 1000, "sessionId": 10, "mode": "CHARGING", "level": 20, "tempC": 32.0},
                {"ts": 1000, "sessionId": 10, "mode": "CHARGING", "level": 20, "tempC": 32.0},
                {"ts": 2000, "sessionId": 10, "mode": "CHARGING", "level": 25, "tempC": 32.5},
                {"ts": 3000, "sessionId": 999, "mode": "CHARGING", "level": 30, "tempC": 33.0}
              ],
              "benchmarks": [
                {"label": "Anker 45W", "plugType": "AC", "timestampMs": 6000, "avgPowerW": 28.0}
              ]
            }
        """.trimIndent()
        val parsed = BatteryDataImporter.parseArchiveJson(json)

        val storedSessions = mutableListOf<BatterySessionEntity>()
        val storedSamples = mutableListOf<BatterySampleEntity>()
        val storedBenchmarks = mutableListOf<ChargerBenchmarkEntity>()
        var timestampQueryCount = 0

        suspend fun runImport(): ArchiveImportResult = BatteryRepository.importParsedArchive(
            parsed = parsed,
            findDuplicateSession = { startMs, endMs, mode ->
                storedSessions.firstOrNull { it.startTimeMs == startMs && it.endTimeMs == endMs && it.mode == mode }
            },
            insertSession = { entity ->
                val assigned = (storedSessions.size + 1).toLong()
                storedSessions.add(entity.copy(id = assigned))
                assigned
            },
            getSampleTimestampsForSession = { sessionId ->
                timestampQueryCount += 1
                storedSamples.filter { it.sessionId == sessionId }.map { it.timestampMs }
            },
            insertSamples = { batch -> storedSamples.addAll(batch) },
            findDuplicateBenchmark = { ts, label ->
                storedBenchmarks.firstOrNull { it.timestampMs == ts && it.label == label }
            },
            insertBenchmark = { b ->
                val assigned = (storedBenchmarks.size + 1).toLong()
                storedBenchmarks.add(b.copy(id = assigned))
                assigned
            }
        )

        val first = runImport()
        assertEquals(1, first.importedSessions)
        assertEquals(0, first.skippedDuplicateSessions)
        assertEquals(2, first.importedSamples) // 1000 & 2000 (duplicate 1000 skipped, orphan 999 ignored)
        assertEquals(1, first.skippedDuplicateSamples)
        assertEquals(1, first.importedBenchmarks)
        assertEquals(1, timestampQueryCount) // Batched: 1 query per session, NOT 1 per sample!
        assertEquals(2, storedSamples.size)

        // Second import of identical archive skips everything
        val second = runImport()
        assertEquals(0, second.importedSessions)
        assertEquals(1, second.skippedDuplicateSessions)
        assertEquals(0, second.importedSamples)
        assertEquals(3, second.skippedDuplicateSamples)
        assertEquals(0, second.importedBenchmarks)
        assertEquals(1, second.skippedDuplicateBenchmarks)
        assertEquals(2, storedSamples.size)
    }

    @Test
    fun readUtf8Bounded_enforcesSizeCapCleanly() {
        val ok = SettingsViewModel.readUtf8Bounded(ByteArrayInputStream("hello".toByteArray()), maxBytes = 10)
        assertEquals("hello", ok)

        var threw = false
        try {
            SettingsViewModel.readUtf8Bounded(ByteArrayInputStream(ByteArray(32)), maxBytes = 16)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected IllegalArgumentException for oversized backup", threw)
    }

    @Test
    fun parseArchiveJson_handlesLeadingUtf8Bom() {
        val jsonWithBom = "\uFEFF" + """{"schemaVersion": 1, "sessions": [], "samples": [], "benchmarks": []}"""
        val parsed = BatteryDataImporter.parseArchiveJson(jsonWithBom)
        assertEquals(1, parsed.schemaVersion)
        assertTrue(parsed.sessions.isEmpty())
    }
}
