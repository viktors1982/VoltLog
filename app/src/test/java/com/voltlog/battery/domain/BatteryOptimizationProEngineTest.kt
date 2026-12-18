package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryOptimizationProEngineTest {

    @Test
    fun dailyBudgetTracker_computesOnTrackAndOverBudgetPacingAndWraparound() {
        // 13:00 (780 min), target 23:00 -> 10h left, 70% SoC, 20% floor -> 5.0%/h safe budget
        val onTrack = DailyBudgetTracker.compute(
            currentLevelPercent = 70,
            isPluggedOrCharging = false,
            designCapacityMah = 5000,
            currentMinuteOfDay = 13 * 60,
            targetBedtimeHour = 23,
            observedBurnPctPerHour = 4.0
        )
        assertEquals(DailyBudgetStatus.ON_TRACK, onTrack.status)
        assertEquals(5.0, onTrack.safeBudgetPctPerHour, 0.05)
        assertEquals(250, onTrack.safeBudgetMa)
        assertEquals(30, onTrack.projectedLevelAtTarget)

        // Heavy burn (8.0%/h) -> OVER_BUDGET with trim recommendation ~3.0%/h
        val over = DailyBudgetTracker.compute(
            currentLevelPercent = 70,
            isPluggedOrCharging = false,
            designCapacityMah = 5000,
            currentMinuteOfDay = 13 * 60,
            targetBedtimeHour = 23,
            observedBurnPctPerHour = 8.0
        )
        assertEquals(DailyBudgetStatus.OVER_BUDGET, over.status)
        assertEquals(3.0, over.reductionNeededPctPerHour, 0.1)

        // Plugged in -> CHARGING
        val charging = DailyBudgetTracker.compute(
            currentLevelPercent = 40,
            isPluggedOrCharging = true,
            designCapacityMah = 5000,
            currentMinuteOfDay = 23 * 60 + 30, // past bedtime wraparound
            targetBedtimeHour = 23
        )
        assertEquals(DailyBudgetStatus.CHARGING, charging.status)
        assertTrue(charging.hoursRemainingToTarget > 20.0)
    }

    @Test
    fun smartChargeTargetAdvisor_adaptsCapToUsageAndSuggestsCoolingBreakWhenHot() {
        val day1 = DailyBatteryStat(
            date = java.time.LocalDate.of(2026, 12, 16),
            screenOnMs = 3_600_000L,
            idleMs = 36_000_000L,
            chargingMs = 1_800_000L,
            chargeAddedPercent = 35,
            dischargeUsedPercent = 35,
            peakTempC = 34.0
        )
        val day2 = day1.copy(
            date = java.time.LocalDate.of(2026, 12, 17),
            chargeAddedPercent = 40,
            dischargeUsedPercent = 40
        )
        val lightWeek = WeeklyBatteryBreakdown(
            days = listOf(day1, day2),
            avgScreenOnMs = 3_600_000L,
            totalScreenOnMs = 7_200_000L,
            totalChargeAddedPercent = 75,
            activeDayCount = 2,
            highestSotDay = day1
        )
        val hotCharging = LiveBatteryReading(
            timestampMs = 1_750_000_000_000L,
            elapsedRealtimeMs = 1000L,
            uptimeMs = 1000L,
            levelPercent = 55,
            currentNowMa = 3500.0,
            currentAvgMa = 3500.0,
            powerMw = 14_700.0,
            voltageMv = 4200,
            temperatureTenthsC = 402, // 40.2 °C hot charging!
            chargeCounterUah = 2_750_000L,
            plugType = PlugType.AC,
            chargeStatus = BatteryChargeStatus.CHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 30,
            mode = SessionMode.CHARGING,
            rawCurrentNow = 3_500_000,
            rawCurrentAvg = 3_500_000,
            detectedPolarity = DetectedPolarity.STANDARD
        )
        val advice = SmartChargeTargetAdvisor.advise(lightWeek, 95.0, hotCharging)
        assertEquals(75, advice.recommendedCapPercent)
        assertTrue(advice.coolingBreakRecommended)
        assertTrue(advice.coolingBreakMinutes in 8..16)
    }

    @Test
    fun healthEstimator_excludesManuallyExcludedOutlierSessionAndRoundTripsJson() {
        val goodSession = chargingSession(
            id = 1L,
            startLevel = 20,
            endLevel = 80,
            startUah = 1_000_000L,
            endUah = 4_000_000L, // implies 5000 mAh
            excludeFromHealth = false
        )
        val glitchOutlier = chargingSession(
            id = 2L,
            startLevel = 20,
            endLevel = 80,
            startUah = 1_000_000L,
            endUah = 2_800_000L, // implies 3000 mAh (bad glitch!)
            excludeFromHealth = true
        )
        val report = BatteryHealthEstimator.estimate(listOf(goodSession, glitchOutlier), 5000)
        assertEquals(1, report.qualifyingSessionCount)
        assertEquals(1, report.excludedSessionCount)
        assertEquals(5000.0, report.measuredFullCapacityMah!!, 1.0)

        // Verify JSON export + import preserves excludeFromHealth flag
        val json = BatteryDataExporter.exportJson(
            sessions = listOf(goodSession, glitchOutlier),
            samples = emptyList(),
            deviceInfo = ExportDeviceInfo("Google", "Pixel 10 Pro XL", "17", 36, 5200)
        )
        val parsed = BatteryDataImporter.parseArchiveJson(json)
        assertFalse(parsed.sessions[0].entity.excludeFromHealth)
        assertTrue(parsed.sessions[1].entity.excludeFromHealth)
    }

    @Test
    fun powerSavingSimulator_compoundsLeversAndCapsRealistically() {
        val none = PowerSavingSimulator.simulate(PowerSavingOptions(), 5000)
        assertEquals(0, none.extraSotMinutes)
        assertEquals(0.0, none.totalDrainReductionPercent, 0.01)

        val allOn = PowerSavingSimulator.simulate(
            options = PowerSavingOptions(
                limitRefresh60Hz = true,
                lowerBrightness30Pct = true,
                prefer4gOver5g = true,
                useOledPureBlack = true,
                enableBatterySaver = true,
                restrictOvernightWakelocks = true
            ),
            designCapacityMah = 5000
        )
        assertTrue(allOn.extraSotMinutes > 120)
        assertTrue(allOn.totalDrainReductionPercent in 30.0..60.1)
        assertTrue(allOn.dailyMahSaved > 500)
        assertTrue(allOn.annualWearCyclesSaved > 20.0)
    }

    @Test
    fun chargingEfficiencyAndCarbon_computesWirelessHeatPenaltyAndWiredSavings() {
        val wirelessSession = chargingSession(
            id = 1L,
            startLevel = 20,
            endLevel = 80,
            startUah = 1_000_000L,
            endUah = 4_000_000L,
            plugType = PlugType.WIRELESS
        )
        val report = ChargingEfficiencyAndCarbonAnalyzer.analyze(
            sessions = listOf(wirelessSession),
            designCapacityMah = 5000,
            windowDays = 7.0
        )
        assertEquals(1, report.sessionCount)
        assertEquals(68.0, report.weightedEfficiencyPercent, 0.5)
        assertEquals(100.0, report.wirelessSharePercent, 0.1)
        assertTrue(report.wastedHeatEnergyWh > 3.0)
        assertTrue(report.projectedAnnualCo2Kg > 0.1)
        assertTrue(report.potentialAnnualSavingsKwhIfWired > 0.1)
        assertTrue(report.potentialAnnualCo2SavedGramsIfWired > 30.0)
    }

    private fun chargingSession(
        id: Long,
        startLevel: Int,
        endLevel: Int,
        startUah: Long,
        endUah: Long,
        plugType: PlugType = PlugType.AC,
        excludeFromHealth: Boolean = false
    ) = BatterySessionEntity(
        id = id,
        mode = SessionMode.CHARGING,
        plugType = plugType,
        isActive = false,
        startTimeMs = 1_750_000_000_000L + id * 10_000_000L,
        endTimeMs = 1_750_003_600_000L + id * 10_000_000L,
        startElapsedRealtimeMs = 0L,
        endElapsedRealtimeMs = 3_600_000L,
        startUptimeMs = 0L,
        endUptimeMs = 3_600_000L,
        startLevel = startLevel,
        endLevel = endLevel,
        startChargeCounterUah = startUah,
        endChargeCounterUah = endUah,
        avgCurrentMa = 3000.0,
        peakAbsCurrentMa = 4500.0,
        avgPowerW = 12.6,
        peakAbsPowerW = 19.0,
        avgTempC = 34.0,
        maxTempC = 37.0,
        minVoltageMv = 3900,
        maxVoltageMv = 4350,
        sampleCount = 60,
        currentSampleCount = 60,
        powerSampleCount = 60,
        excludeFromHealth = excludeFromHealth
    )
}
