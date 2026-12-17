package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryAnalyticsEngineTest {

    @Test
    fun overnightIdleSession_computesDeepSleepAndTrueCoulombDrainRate() {
        val eightHoursMs = 8L * 3_600_000L
        val twentyMinMs = 20L * 60_000L

        val overnightIdle = BatterySessionEntity(
            id = 1L,
            mode = SessionMode.IDLE_SCREEN_OFF,
            plugType = PlugType.NONE,
            isActive = false,
            startTimeMs = 1_000_000L,
            endTimeMs = 1_000_000L + eightHoursMs,
            startElapsedRealtimeMs = 1_000_000L,
            endElapsedRealtimeMs = 1_000_000L + eightHoursMs,
            startUptimeMs = 500_000L,
            endUptimeMs = 500_000L + twentyMinMs,
            startLevel = 80,
            endLevel = 77,
            startChargeCounterUah = 4_160_000L,
            endChargeCounterUah = 4_004_000L, // -156 mAh over 8h = -19.5 mA
            avgCurrentMa = -300.0, // Stale boundary reading, must be superseded by Coulomb delta
            peakAbsCurrentMa = 300.0,
            avgPowerW = -1.2,
            peakAbsPowerW = 1.2,
            avgTempC = 24.0,
            maxTempC = 26.0,
            minVoltageMv = 3980,
            maxVoltageMv = 4020,
            sampleCount = 4,
            currentSampleCount = 4,
            powerSampleCount = 4
        )

        val metrics = BatteryAnalyticsEngine.computeSessionMetrics(overnightIdle, 5200)

        assertEquals(eightHoursMs, metrics.durationMs)
        assertEquals(twentyMinMs, metrics.awakeDurationMs)
        assertEquals(eightHoursMs - twentyMinMs, metrics.deepSleepDurationMs)
        assertEquals(95.833, metrics.deepSleepPercent!!, 0.05)
        assertEquals(-3, metrics.levelDelta)
        assertEquals(-156.0, metrics.chargeDeltaMah!!, 0.01)
        assertEquals(-0.375, metrics.ratePercentPerHour!!, 0.001)
        assertEquals(-19.5, metrics.effectiveAvgCurrentMa!!, 0.05)
    }

    @Test
    fun shortIdleSessionWithZeroIntegerPercentDrop_usesCoulombSubPercentAccuracy() {
        val fifteenMinMs = 15L * 60_000L // 0.25h
        val shortIdle = BatterySessionEntity(
            id = 2L,
            mode = SessionMode.IDLE_SCREEN_OFF,
            plugType = PlugType.NONE,
            isActive = false,
            startTimeMs = 0L,
            endTimeMs = fifteenMinMs,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = fifteenMinMs,
            startUptimeMs = 0L,
            endUptimeMs = 60_000L,
            startLevel = 80,
            endLevel = 80, // Integer % didn't move yet
            startChargeCounterUah = 4_160_000L,
            endChargeCounterUah = 4_147_000L, // -13 mAh = -0.25% of 5200 mAh -> -1.0 %/h
            avgCurrentMa = -50.0,
            peakAbsCurrentMa = 50.0,
            avgPowerW = -0.2,
            peakAbsPowerW = 0.2,
            avgTempC = 26.0,
            maxTempC = 26.0,
            minVoltageMv = 4000,
            maxVoltageMv = 4000,
            sampleCount = 2,
            currentSampleCount = 2,
            powerSampleCount = 2
        )

        val metrics = BatteryAnalyticsEngine.computeSessionMetrics(shortIdle, 5200)
        assertEquals(-1.0, metrics.ratePercentPerHour!!, 0.01)
        assertEquals(-52.0, metrics.effectiveAvgCurrentMa!!, 0.1)
    }

    @Test
    fun microSessionUnderOneMinute_returnsNullHourlyRate() {
        val micro = BatterySessionEntity(
            id = 3L,
            mode = SessionMode.DISCHARGING_ACTIVE,
            plugType = PlugType.NONE,
            isActive = false,
            startTimeMs = 0L,
            endTimeMs = 5_000L, // 5 seconds
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = 5_000L,
            startUptimeMs = 0L,
            endUptimeMs = 5_000L,
            startLevel = 50,
            endLevel = 49,
            startChargeCounterUah = null,
            endChargeCounterUah = null,
            avgCurrentMa = -600.0,
            peakAbsCurrentMa = 600.0,
            avgPowerW = -2.3,
            peakAbsPowerW = 2.3,
            avgTempC = 30.0,
            maxTempC = 30.0,
            minVoltageMv = 3850,
            maxVoltageMv = 3850,
            sampleCount = 2,
            currentSampleCount = 2,
            powerSampleCount = 2
        )

        val metrics = BatteryAnalyticsEngine.computeSessionMetrics(micro, 5200)
        assertNull(metrics.ratePercentPerHour)
    }

    @Test
    fun summarizeSessions_computesTimeWeightedRatesAcrossMultipleSessions() {
        // Session A: 1 hour, -10% (active drain)
        val active1 = BatterySessionEntity(
            id = 10L,
            mode = SessionMode.DISCHARGING_ACTIVE,
            plugType = PlugType.NONE,
            isActive = false,
            startTimeMs = 0L,
            endTimeMs = 3_600_000L,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = 3_600_000L,
            startUptimeMs = 0L,
            endUptimeMs = 3_600_000L,
            startLevel = 90,
            endLevel = 80,
            startChargeCounterUah = null,
            endChargeCounterUah = null,
            avgCurrentMa = -520.0,
            peakAbsCurrentMa = 900.0,
            avgPowerW = -2.0,
            peakAbsPowerW = 3.5,
            avgTempC = 33.0,
            maxTempC = 36.0,
            minVoltageMv = 3800,
            maxVoltageMv = 4000,
            sampleCount = 100,
            currentSampleCount = 100,
            powerSampleCount = 100
        )

        // Session B: 3 hours, -18% (active drain = -6 %/h)
        // Time-weighted total = -28% / 4h = -7.0 %/h (NOT simple mean -8.0 %/h!)
        val active2 = active1.copy(
            id = 11L,
            startTimeMs = 4_000_000L,
            endTimeMs = 4_000_000L + 3L * 3_600_000L,
            startElapsedRealtimeMs = 4_000_000L,
            endElapsedRealtimeMs = 4_000_000L + 3L * 3_600_000L,
            startUptimeMs = 4_000_000L,
            endUptimeMs = 4_000_000L + 3L * 3_600_000L,
            startLevel = 80,
            endLevel = 62,
            avgCurrentMa = -312.0,
            peakAbsCurrentMa = 1100.0,
            maxTempC = 38.5
        )

        val summary = BatteryAnalyticsEngine.summarizeSessions(listOf(active1, active2), 5200)

        assertEquals(2, summary.discharge.sessionCount)
        assertEquals(4L * 3_600_000L, summary.discharge.totalDurationMs)
        assertEquals(-7.0, summary.discharge.weightedRatePercentPerHour!!, 0.01)
        assertEquals(1100.0, summary.discharge.peakAbsCurrentMa!!, 0.01)
        assertEquals(38.5, summary.discharge.maxTempC!!, 0.01)
        assertEquals(0, summary.charging.sessionCount)
        assertNull(summary.charging.weightedRatePercentPerHour)
    }

    @Test
    fun emptySessionList_returnsZeroedSummarySafely() {
        val summary = BatteryAnalyticsEngine.summarizeSessions(emptyList(), 5200)
        assertEquals(0L, summary.totalDurationMs)
        assertEquals(0, summary.discharge.sessionCount)
        assertEquals(0, summary.idle.sessionCount)
        assertEquals(0, summary.charging.sessionCount)
        assertNull(summary.idle.deepSleepPercent)
    }

    @Test
    fun capacityAndEtaEstimates_behaveAccuratelyForPixel10ProXl() {
        // 4,160,000 uAh at 80% -> 5200 mAh
        assertEquals(5200.0, BatteryAnalyticsEngine.estimateFullCapacityMah(4_160_000L, 80)!!, 0.1)
        // Below 15% rejected due to low-% quantization error
        assertNull(BatteryAnalyticsEngine.estimateFullCapacityMah(520_000L, 10))

        // Charging at +5200 mA from 30% -> 50% (2600 mAh) to 80% = 30 min; + 20% * 1.25 taper (1300 mAh) = +15 min -> 45 min
        val chargeEta = BatteryAnalyticsEngine.estimateEta(
            levelPercent = 30,
            chargeCounterUah = 1_560_000L,
            designCapacityMah = 5200,
            signedAvgCurrentMa = 5200.0,
            mode = SessionMode.CHARGING
        )
        assertEquals(30L, chargeEta.minutesTo80)
        assertEquals(45L, chargeEta.minutesToFull)
        assertNull(chargeEta.minutesToEmpty)

        // Discharging at -520 mA from 50% (2600 mAh) -> 5 hours = 300 min
        val dischargeEta = BatteryAnalyticsEngine.estimateEta(
            levelPercent = 50,
            chargeCounterUah = 2_600_000L,
            designCapacityMah = 5200,
            signedAvgCurrentMa = -520.0,
            mode = SessionMode.DISCHARGING_ACTIVE
        )
        assertEquals(300L, dischargeEta.minutesToEmpty)
        assertNull(dischargeEta.minutesToFull)
    }

    @Test
    fun idleWithoutChargeCounterAndZeroLevelDrop_doesNotReportScreenOffSpikeCurrent() {
        val twoHoursMs = 2L * 3_600_000L
        val idleNoCounter = BatterySessionEntity(
            id = 20L,
            mode = SessionMode.IDLE_SCREEN_OFF,
            plugType = PlugType.NONE,
            isActive = false,
            startTimeMs = 0L,
            endTimeMs = twoHoursMs,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = twoHoursMs,
            startUptimeMs = 0L,
            endUptimeMs = 300_000L,
            startLevel = 80,
            endLevel = 80,
            startChargeCounterUah = null,
            endChargeCounterUah = null,
            avgCurrentMa = -450.0, // Screen-off instant residual current
            peakAbsCurrentMa = 450.0,
            avgPowerW = -1.8,
            peakAbsPowerW = 1.8,
            avgTempC = 28.0,
            maxTempC = 28.0,
            minVoltageMv = 4000,
            maxVoltageMv = 4000,
            sampleCount = 1,
            currentSampleCount = 1,
            powerSampleCount = 1
        )

        val metrics = BatteryAnalyticsEngine.computeSessionMetrics(idleNoCounter, 5200)
        assertNull(metrics.effectiveAvgCurrentMa)
        assertNull(metrics.effectiveAvgPowerW)

        val summary = BatteryAnalyticsEngine.summarizeSessions(listOf(idleNoCounter), 5200)
        assertNull(summary.idle.weightedAvgCurrentMa)
        assertNull(summary.idle.weightedAvgPowerW)
        assertNull(summary.idle.peakAbsCurrentMa)
    }

    @Test
    fun staleChargeCounterWithOnePercentDrop_fallsBackToIntegerLevelRate() {
        val oneHourMs = 3_600_000L
        val session = BatterySessionEntity(
            id = 21L,
            mode = SessionMode.IDLE_SCREEN_OFF,
            plugType = PlugType.NONE,
            isActive = false,
            startTimeMs = 0L,
            endTimeMs = oneHourMs,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = oneHourMs,
            startUptimeMs = 0L,
            endUptimeMs = 120_000L,
            startLevel = 80,
            endLevel = 79,
            startChargeCounterUah = 4_000_000L,
            endChargeCounterUah = 4_000_000L, // Frozen/stale counter (delta = 0)
            avgCurrentMa = -30.0,
            peakAbsCurrentMa = 30.0,
            avgPowerW = -0.12,
            peakAbsPowerW = 0.12,
            avgTempC = 25.0,
            maxTempC = 25.0,
            minVoltageMv = 4000,
            maxVoltageMv = 4000,
            sampleCount = 2,
            currentSampleCount = 2,
            powerSampleCount = 2
        )

        val metrics = BatteryAnalyticsEngine.computeSessionMetrics(session, 5200)
        assertEquals(-1.0, metrics.ratePercentPerHour!!, 0.01)
        assertEquals(-52.0, metrics.effectiveAvgCurrentMa!!, 0.05)
        assertEquals(-0.208, metrics.effectiveAvgPowerW!!, 0.002)
    }

    @Test
    fun contradictoryChargeCounterInIdle_fallsBackToIntegerLevelCurrentAndPower() {
        val twoHoursMs = 2L * 3_600_000L
        val session = BatterySessionEntity(
            id = 23L,
            mode = SessionMode.IDLE_SCREEN_OFF,
            plugType = PlugType.NONE,
            isActive = false,
            startTimeMs = 0L,
            endTimeMs = twoHoursMs,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = twoHoursMs,
            startUptimeMs = 0L,
            endUptimeMs = 180_000L,
            startLevel = 80,
            endLevel = 78, // -2% over 2h = -1.0 %/h, -52 mA on 5200 mAh
            startChargeCounterUah = 4_000_000L,
            endChargeCounterUah = 4_015_000L, // Contradictory +15 mAh while level dropped
            avgCurrentMa = -350.0,
            peakAbsCurrentMa = 350.0,
            avgPowerW = -1.4,
            peakAbsPowerW = 1.4,
            avgTempC = 25.0,
            maxTempC = 25.0,
            minVoltageMv = 4000,
            maxVoltageMv = 4000,
            sampleCount = 2,
            currentSampleCount = 2,
            powerSampleCount = 2
        )

        val metrics = BatteryAnalyticsEngine.computeSessionMetrics(session, 5200)
        assertEquals(-1.0, metrics.ratePercentPerHour!!, 0.01)
        assertEquals(-52.0, metrics.effectiveAvgCurrentMa!!, 0.05)
        assertEquals(-0.208, metrics.effectiveAvgPowerW!!, 0.002)
    }

    @Test
    fun aggregateMode_zeroDurationPowerFallback_requiresNonZeroAvgPowerWhenPowerSampleCountZero() {
        val missingPowerSession = BatterySessionEntity(
            id = 24L,
            mode = SessionMode.CHARGING,
            plugType = PlugType.AC,
            isActive = true,
            startTimeMs = 1_000L,
            endTimeMs = 1_000L, // 0ms duration -> triggers powerWeightMs == 0 fallback
            startElapsedRealtimeMs = 1_000L,
            endElapsedRealtimeMs = 1_000L,
            startUptimeMs = 1_000L,
            endUptimeMs = 1_000L,
            startLevel = 50,
            endLevel = 50,
            startChargeCounterUah = null,
            endChargeCounterUah = null,
            avgCurrentMa = 2000.0,
            peakAbsCurrentMa = 2000.0,
            avgPowerW = 0.0,
            peakAbsPowerW = 0.0,
            avgTempC = 30.0,
            maxTempC = 30.0,
            minVoltageMv = 0,
            maxVoltageMv = 0,
            sampleCount = 2,
            currentSampleCount = 2,
            powerSampleCount = 0
        )

        val onlyMissing = BatteryAnalyticsEngine.summarizeSessions(listOf(missingPowerSession), 5200)
        assertEquals(2000.0, onlyMissing.charging.weightedAvgCurrentMa!!, 0.01)
        assertNull(onlyMissing.charging.weightedAvgPowerW)

        val validPowerSession = missingPowerSession.copy(
            id = 25L,
            avgPowerW = 15.0,
            peakAbsPowerW = 15.0,
            minVoltageMv = 4200,
            maxVoltageMv = 4200,
            sampleCount = 1,
            currentSampleCount = 1,
            powerSampleCount = 1
        )
        val combined = BatteryAnalyticsEngine.summarizeSessions(
            listOf(missingPowerSession, validPowerSession),
            5200
        )
        // Must not be diluted by missingPowerSession's currentSampleCount = 2
        assertEquals(15.0, combined.charging.weightedAvgPowerW!!, 0.01)

        val legacySession = missingPowerSession.copy(
            id = 26L,
            avgPowerW = 12.0,
            powerSampleCount = 0,
            currentSampleCount = 2
        )
        val legacySummary = BatteryAnalyticsEngine.summarizeSessions(listOf(legacySession), 5200)
        assertEquals(12.0, legacySummary.charging.weightedAvgPowerW!!, 0.01)
        assertNull(legacySummary.charging.peakAbsPowerW)
    }

    @Test
    fun aggregateMode_ignoresPeaksWhenSampleCountIsZero_andEtaRejectsNonFiniteCurrent() {
        val zeroCounts = BatterySessionEntity(
            id = 27L,
            mode = SessionMode.CHARGING,
            plugType = PlugType.AC,
            isActive = false,
            startTimeMs = 0L,
            endTimeMs = 3_600_000L,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = 3_600_000L,
            startUptimeMs = 0L,
            endUptimeMs = 3_600_000L,
            startLevel = 20,
            endLevel = 80,
            startChargeCounterUah = null,
            endChargeCounterUah = null,
            avgCurrentMa = 3000.0,
            peakAbsCurrentMa = 5000.0,
            avgPowerW = 12.0,
            peakAbsPowerW = 22.0,
            avgTempC = 32.0,
            maxTempC = 35.0,
            minVoltageMv = 4000,
            maxVoltageMv = 4300,
            sampleCount = 10,
            currentSampleCount = 0,
            powerSampleCount = 0
        )
        val summary = BatteryAnalyticsEngine.summarizeSessions(listOf(zeroCounts), 5200)
        assertNull(summary.charging.peakAbsCurrentMa)
        assertNull(summary.charging.peakAbsPowerW)

        val nanEta = BatteryAnalyticsEngine.estimateEta(
            levelPercent = 50,
            chargeCounterUah = 2_600_000L,
            designCapacityMah = 5200,
            signedAvgCurrentMa = Double.NaN,
            mode = SessionMode.CHARGING
        )
        assertNull(nanEta.minutesTo80)
        assertNull(nanEta.minutesToFull)
        assertNull(nanEta.minutesToEmpty)
    }

    @Test
    fun estimateLiveRatePercentPerHour_computesSignedRateAndHandlesEdgeCases() {
        // 4,160,000 uAh at 80% -> 5200 mAh estimated capacity; -520 mA -> -10.0 %/h
        assertEquals(
            -10.0,
            BatteryAnalyticsEngine.estimateLiveRatePercentPerHour(
                levelPercent = 80,
                chargeCounterUah = 4_160_000L,
                designCapacityMah = 5000,
                signedCurrentMa = -520.0
            )!!,
            0.01
        )
        // Missing counter falls back to designCapacityMah (5000 mAh); +2500 mA -> +50.0 %/h
        assertEquals(
            50.0,
            BatteryAnalyticsEngine.estimateLiveRatePercentPerHour(
                levelPercent = 40,
                chargeCounterUah = null,
                designCapacityMah = 5000,
                signedCurrentMa = 2500.0
            )!!,
            0.01
        )
        assertNull(
            BatteryAnalyticsEngine.estimateLiveRatePercentPerHour(
                levelPercent = 50,
                chargeCounterUah = null,
                designCapacityMah = 5000,
                signedCurrentMa = null
            )
        )
        assertNull(
            BatteryAnalyticsEngine.estimateLiveRatePercentPerHour(
                levelPercent = 50,
                chargeCounterUah = null,
                designCapacityMah = 0,
                signedCurrentMa = -500.0
            )
        )
    }

    @Test
    fun summarizeSessions_clipsOverlappingSessionsToRequestedWindow() {
        val hourMs = 3_600_000L
        // 8-hour overnight idle session from t=0h to t=8h (-156 mAh, -3%, 95% deep sleep)
        val overnight = BatterySessionEntity(
            id = 22L,
            mode = SessionMode.IDLE_SCREEN_OFF,
            plugType = PlugType.NONE,
            isActive = false,
            startTimeMs = 0L,
            endTimeMs = 8L * hourMs,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = 8L * hourMs,
            startUptimeMs = 0L,
            endUptimeMs = (8L * hourMs * 0.05).toLong(),
            startLevel = 80,
            endLevel = 77,
            startChargeCounterUah = 4_160_000L,
            endChargeCounterUah = 4_004_000L,
            avgCurrentMa = -19.5,
            peakAbsCurrentMa = 300.0,
            avgPowerW = -0.08,
            peakAbsPowerW = 1.2,
            avgTempC = 24.0,
            maxTempC = 26.0,
            minVoltageMv = 3980,
            maxVoltageMv = 4020,
            sampleCount = 2,
            currentSampleCount = 2,
            powerSampleCount = 2
        )

        // Query a 6-hour window from t=4h to t=10h -> only 4h (50%) of the overnight session overlaps
        val summary = BatteryAnalyticsEngine.summarizeSessions(
            sessions = listOf(overnight),
            designCapacityMah = 5200,
            windowStartMs = 4L * hourMs,
            windowEndMs = 10L * hourMs
        )

        assertEquals(1, summary.idle.sessionCount)
        assertEquals(4L * hourMs, summary.idle.totalDurationMs)
        assertEquals(4L * hourMs, summary.totalDurationMs)
        assertEquals(-0.375, summary.idle.weightedRatePercentPerHour!!, 0.005)
        assertEquals(-19.5, summary.idle.weightedAvgCurrentMa!!, 0.1)
        assertEquals(95.0, summary.idle.deepSleepPercent!!, 0.1)
        assertEquals(-78.0, summary.idle.totalChargeDeltaMah!!, 0.1)
    }
}
