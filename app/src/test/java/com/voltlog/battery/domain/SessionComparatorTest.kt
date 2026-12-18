package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class SessionComparatorTest {

    @Test
    fun filterAndCompare_matchesNotesTagsAndComputesExactDeltas() {
        val sA = BatterySessionEntity(
            id = 1L,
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
            startChargeCounterUah = 1_000_000L,
            endChargeCounterUah = 4_000_000L,
            avgCurrentMa = 3000.0,
            peakAbsCurrentMa = 4500.0,
            avgPowerW = 12.6,
            peakAbsPowerW = 19.0,
            avgTempC = 33.0,
            maxTempC = 36.0,
            minVoltageMv = 3950,
            maxVoltageMv = 4350,
            sampleCount = 120,
            currentSampleCount = 120,
            powerSampleCount = 120,
            note = "Anker 45W PPS brick",
            tag = "FAST_CHARGE"
        )
        val sB = sA.copy(
            id = 2L,
            plugType = PlugType.WIRELESS,
            endTimeMs = 1_750_007_200_000L,
            endElapsedRealtimeMs = 7_200_000L,
            endUptimeMs = 7_200_000L,
            avgCurrentMa = 1500.0,
            avgPowerW = 6.3,
            maxTempC = 39.5,
            note = "Pixel Stand Qi2",
            tag = "OVERNIGHT"
        )

        val filteredByNote = SessionComparator.filterSessions(listOf(sA, sB), query = "anker")
        assertEquals(listOf(1L), filteredByNote.map { it.id })

        val filteredByTag = SessionComparator.filterSessions(listOf(sA, sB), tagFilter = "OVERNIGHT")
        assertEquals(listOf(2L), filteredByTag.map { it.id })

        val verdict = SessionComparator.compare(sA, sB, designCapacityMah = 5000)
        assertTrue(verdict.sameMode)
        assertEquals(3_600_000L, verdict.durationDeltaMs)
        assertEquals(-1500.0, verdict.avgCurrentDeltaMa!!, 0.1)
        assertEquals(-6.3, verdict.avgPowerDeltaW!!, 0.05)
        assertEquals(3.5, verdict.maxTempDeltaC, 0.01)
    }

    @Test
    fun filterSessions_handlesTurkishLocaleAndLatvianDiacritics() {
        val wirelessSession = BatterySessionEntity(
            id = 10L,
            mode = SessionMode.CHARGING,
            plugType = PlugType.WIRELESS,
            isActive = false,
            startTimeMs = 1_750_000_000_000L,
            endTimeMs = 1_750_003_600_000L,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = 3_600_000L,
            startUptimeMs = 0L,
            endUptimeMs = 3_600_000L,
            startLevel = 30,
            endLevel = 80,
            startChargeCounterUah = null,
            endChargeCounterUah = null,
            avgCurrentMa = 1500.0,
            peakAbsCurrentMa = 2000.0,
            avgPowerW = 6.5,
            peakAbsPowerW = 9.0,
            avgTempC = 34.0,
            maxTempC = 37.0,
            minVoltageMv = 3900,
            maxVoltageMv = 4300,
            sampleCount = 60,
            currentSampleCount = 60,
            powerSampleCount = 60,
            note = "Pixel Stand Qi2 — Ātrā uzlāde",
            tag = "FAST_CHARGE"
        )

        val orig = Locale.getDefault()
        try {
            // Turkish locale maps ASCII 'I' -> dotless 'ı' if Locale.ROOT is omitted
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(
                listOf(10L),
                SessionComparator.filterSessions(listOf(wirelessSession), query = "wireless").map { it.id }
            )
            assertEquals(
                listOf(10L),
                SessionComparator.filterSessions(listOf(wirelessSession), query = "charging").map { it.id }
            )
            assertEquals(
                listOf(10L),
                SessionComparator.filterSessions(listOf(wirelessSession), query = "pixel").map { it.id }
            )

            // Latvian diacritics search works cleanly under lv-LV
            Locale.setDefault(Locale.forLanguageTag("lv-LV"))
            assertEquals(
                listOf(10L),
                SessionComparator.filterSessions(listOf(wirelessSession), query = "ātrā").map { it.id }
            )
            assertEquals(
                listOf(10L),
                SessionComparator.filterSessions(listOf(wirelessSession), query = "UZLĀDE").map { it.id }
            )
        } finally {
            Locale.setDefault(orig)
        }
    }
}
