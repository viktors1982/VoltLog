package com.voltlog.battery.domain

import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryChargingPolicy
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.BatteryPartStatus
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.monitor.BatteryHardwareReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OptimizationAndPlannerTest {

    @Test
    fun optimizationAdvisor_generatesPrioritizedPlanAndCareScore() {
        val poorLongevity = LongevityCoachReport(
            goalCapPercent = 80, currentHealthyStreak = 0, bestHealthyStreak = 1,
            compliantSessionsCount = 1, totalEvaluatedSessions = 6, compliancePercent = 17,
            wearCyclesActual30d = 18.0, wearCyclesIf100Percent30d = 20.0, wearCyclesSaved30d = 2.0,
            projectedMonthsTo80Health = 24
        )
        val hotThermal = ThermalExposureReport(
            totalDurationMs = 3_600_000L, coolDurationMs = 0L, optimalDurationMs = 600_000L,
            warmDurationMs = 1_500_000L, hotDurationMs = 1_500_000L, hotChargingDurationMs = 900_000L,
            hotActiveDurationMs = 600_000L, weightedAvgTempC = 39.2, peakTempC = 44.0, minTempC = 32.0,
            safetyScore = 42, sampleCount = 100
        )
        val badSoak = TrickleSoakReport(
            totalSoakDurationMs = 5L * 3_600_000L, longestSingleSoakMs = 5L * 3_600_000L,
            highTempSoakDurationMs = 2L * 3_600_000L, soakEventCount = 2, overnightSoakCount = 1,
            bypassHoldDurationMs = 0L, grade = SoakRiskGrade.C
        )

        val plan = BatteryOptimizationAdvisor.buildPlan(
            longevityCoach = poorLongevity,
            thermalExposure = hotThermal,
            trickleSoak = badSoak
        )
        assertTrue(plan.careScore < 60)
        assertTrue(plan.recommendations.any { it.type == OptimizationRecommendationType.ENABLE_80_LIMIT })
        assertTrue(plan.recommendations.any { it.type == OptimizationRecommendationType.AVOID_100_SOAK })
        assertTrue(plan.recommendations.any { it.type == OptimizationRecommendationType.COOL_CHARGING_HABITS })
        assertTrue(plan.estimatedExtraLifespanPercent >= 70)

        val emptyPlan = BatteryOptimizationAdvisor.buildPlan()
        assertEquals(100, emptyPlan.careScore)
        assertEquals(OptimizationRecommendationType.EXCELLENT_CARE_HABITS, emptyPlan.recommendations.first().type)
    }

    @Test
    fun lifespanProjectionEngine_proves20To80Outlasts0To100AndHeatReducesLifespan() {
        val optimal = LifespanProjectionEngine.simulate(20, 80, 25.0, 0.8, 5200)
        val full = LifespanProjectionEngine.simulate(0, 100, 25.0, 0.8, 5200)
        val hotFull = LifespanProjectionEngine.simulate(0, 100, 40.0, 0.8, 5200)

        assertTrue(optimal.yearsTo80Health > full.yearsTo80Health * 1.4)
        assertTrue(optimal.lifespanMultiplierVsFull > 1.4)
        assertTrue(full.yearsTo80Health > hotFull.yearsTo80Health * 1.4)

        val storage = LifespanProjectionEngine.storageAdvice(20.0)
        assertEquals(45, storage.recommendedMinSoc)
        assertEquals(55, storage.recommendedMaxSoc)
        assertTrue(storage.estimatedMonthsBeforeTopUp >= 6)
    }

    @Test
    fun smartChargePlanner_handlesMidnightWraparoundAndSoakAvoidance() {
        // 23:00 (1380 min) -> wake 07:00 (420 min) = 8 hours = 480 min away
        val plan = SmartChargePlanner.plan(
            currentLevelPercent = 25,
            targetLevelPercent = 80,
            currentMinuteOfDay = 23 * 60,
            wakeUpMinuteOfDay = 7 * 60,
            chargerWatts = 25.0,
            designCapacityMah = 5200
        )
        assertFalse(plan.needsImmediatePlugIn)
        assertTrue(plan.soakAvoidedMinutes >= 360L)
        assertTrue(plan.idealPlugInMinuteOfDay in (5 * 60)..(6 * 60 + 45))
        assertEquals(10, plan.recommendedCoolChargerWatts)

        // 06:40 -> wake 07:00 (only 20 min away) -> must plug in immediately!
        val urgent = SmartChargePlanner.plan(
            currentLevelPercent = 20,
            targetLevelPercent = 80,
            currentMinuteOfDay = 6 * 60 + 40,
            wakeUpMinuteOfDay = 7 * 60,
            chargerWatts = 25.0,
            designCapacityMah = 5200
        )
        assertTrue(urgent.needsImmediatePlugIn)
        assertEquals(0L, urgent.soakAvoidedMinutes)
    }

    @Test
    fun diagnosticReportGenerator_producesStructuredMarkdown() {
        val md = BatteryDiagnosticReportGenerator.generateMarkdown(
            DiagnosticReportInput(
                deviceName = "Google Pixel 10 Pro XL",
                androidVersion = "Android 17 (API 36)",
                appVersion = "v3.0.0",
                designCapacityMah = 5200,
                hardwareCycleCount = 42,
                optimizationPlan = BatteryOptimizationAdvisor.buildPlan()
            )
        )
        assertTrue(md.contains("# VoltLog Battery Diagnostic Report"))
        assertTrue(md.contains("Google Pixel 10 Pro XL"))
        assertTrue(md.contains("5200 mAh"))
        assertTrue(md.contains("Hardware Cycles:** 42"))
        assertTrue(md.contains("Overall Battery Care Score: 100/100"))
    }

    @Test
    fun alertEngineV3_firesLithiumPlatingTrickleSoakAndRapidHeatingWithQuietHoursBypass() {
        val engine = BatteryAlertEngine(alertCooldownMs = 60_000L)
        val thresholds = AlertThresholds(
            lithiumPlatingAlertEnabled = true,
            trickleSoakAlertEnabled = true,
            rapidHeatingAlertEnabled = true,
            quietHoursEnabled = true,
            quietHoursStartHour = 23,
            quietHoursEndHour = 7,
            quietHoursBypassCriticalTemp = true,
            designCapacityMah = 5000
        )

        fun reading(elapsedMs: Long, level: Int, tempTenths: Int, ma: Double, mode: SessionMode) = LiveBatteryReading(
            timestampMs = 1_750_000_000_000L + elapsedMs,
            elapsedRealtimeMs = elapsedMs,
            uptimeMs = elapsedMs,
            levelPercent = level,
            currentNowMa = ma,
            currentAvgMa = ma,
            powerMw = ma * 4.1,
            voltageMv = 4100,
            temperatureTenthsC = tempTenths,
            chargeCounterUah = 3_000_000L,
            plugType = PlugType.AC,
            chargeStatus = if (mode == SessionMode.CHARGING) BatteryChargeStatus.CHARGING else BatteryChargeStatus.FULL,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 12,
            mode = mode,
            rawCurrentNow = (-ma * 1000).toInt(),
            rawCurrentAvg = (-ma * 1000).toInt(),
            detectedPolarity = DetectedPolarity.INVERTED
        )

        // 1. Cold fast charge at 8°C + 0.50C -> LITHIUM_PLATING_RISK fires even during Quiet Hours (02:00)
        val platingAlerts = engine.evaluate(
            reading(10_000L, 40, 80, 2500.0, SessionMode.CHARGING),
            thresholds,
            localHourOfDay = 2
        )
        assertTrue(platingAlerts.any { it.type == BatteryAlertType.LITHIUM_PLATING_RISK })

        // 2. Rapid heating: 35°C -> 38.5°C within 2 minutes -> RAPID_HEATING fires even at 02:00
        engine.reset()
        engine.evaluate(reading(100_000L, 50, 350, 2000.0, SessionMode.CHARGING), thresholds, localHourOfDay = 2)
        val heatAlerts = engine.evaluate(reading(200_000L, 55, 385, 2000.0, SessionMode.CHARGING), thresholds, localHourOfDay = 2)
        assertTrue(heatAlerts.any { it.type == BatteryAlertType.RAPID_HEATING })

        // 3. Trickle soak: plugged at 100% for 50 minutes -> suppressed in Quiet Hours (02:00), fires in daytime (14:00)
        engine.reset()
        engine.evaluate(reading(1_000_000L, 100, 300, 15.0, SessionMode.FULL_PLUGGED), thresholds, localHourOfDay = 14)
        val soakAlerts = engine.evaluate(
            reading(1_000_000L + 50L * 60_000L, 100, 300, 10.0, SessionMode.FULL_PLUGGED),
            thresholds,
            localHourOfDay = 14
        )
        assertTrue(soakAlerts.any { it.type == BatteryAlertType.TRICKLE_SOAK_WARNING })
    }

    @Test
    fun hardwareReader_mapsHalChargingPolicyAndPartStatusSafely() {
        assertEquals(BatteryChargingPolicy.DEFAULT, BatteryHardwareReader.mapChargingPolicy(1))
        assertEquals(BatteryChargingPolicy.ADAPTIVE_AC, BatteryHardwareReader.mapChargingPolicy(3))
        assertEquals(BatteryChargingPolicy.STATIC_CAP, BatteryHardwareReader.mapChargingPolicy(5))
        assertEquals(BatteryChargingPolicy.UNKNOWN, BatteryHardwareReader.mapChargingPolicy(99))

        assertEquals(BatteryPartStatus.ORIGINAL, BatteryHardwareReader.mapPartStatus(1))
        assertEquals(BatteryPartStatus.REPLACED, BatteryHardwareReader.mapPartStatus(2))
        assertEquals(BatteryPartStatus.UNSUPPORTED, BatteryHardwareReader.mapPartStatus(0))
        assertEquals(BatteryPartStatus.UNKNOWN, BatteryHardwareReader.mapPartStatus(null))
    }

    @Test
    fun liveReading_computesNegotiatedMaxPowerAndRemainingWhSafely() {
        val reading = LiveBatteryReading(
            timestampMs = 1_750_000_000_000L,
            elapsedRealtimeMs = 10_000L,
            uptimeMs = 10_000L,
            levelPercent = 80,
            currentNowMa = 3000.0,
            currentAvgMa = 2900.0,
            powerMw = 12_600.0,
            voltageMv = 4200,
            temperatureTenthsC = 320,
            chargeCounterUah = 4_000_000L,
            plugType = PlugType.AC,
            chargeStatus = BatteryChargeStatus.CHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 10,
            mode = SessionMode.CHARGING,
            rawCurrentNow = -3_000_000,
            rawCurrentAvg = -2_900_000,
            detectedPolarity = DetectedPolarity.INVERTED,
            brightnessPercent = 65,
            refreshRateHz = 120,
            energyCounterNwh = 16_500_000_000L, // 16.5 Wh
            maxChargingCurrentUa = 3_000_000,   // 3.0 A
            maxChargingVoltageUv = 9_000_000    // 9.0 V -> 27.0 W
        )
        assertEquals(27.0, reading.negotiatedMaxPowerW!!, 0.01)
        assertEquals(16.5, reading.remainingEnergyWh!!, 0.01)

        // Fallback Wh from chargeCounter * voltage when HAL energy counter is unavailable
        val fallback = reading.copy(energyCounterNwh = null)
        assertEquals(16.8, fallback.remainingEnergyWh!!, 0.05)

        // Out-of-bounds / missing negotiated charging values return null
        assertEquals(null, reading.copy(maxChargingCurrentUa = 0).negotiatedMaxPowerW)
    }

    @Test
    fun v5ExportImportRoundTrip_preservesDisplayAndEnergyFields() {
        val session = com.voltlog.battery.data.local.BatterySessionEntity(
            id = 1L, mode = SessionMode.DISCHARGING_ACTIVE, plugType = PlugType.NONE, isActive = false,
            startTimeMs = 1_750_000_000_000L, endTimeMs = 1_750_001_000_000L,
            startElapsedRealtimeMs = 0L, endElapsedRealtimeMs = 1_000_000L,
            startUptimeMs = 0L, endUptimeMs = 1_000_000L,
            startLevel = 80, endLevel = 75,
            startChargeCounterUah = 4_000_000L, endChargeCounterUah = 3_750_000L,
            avgCurrentMa = -500.0, peakAbsCurrentMa = 800.0, avgPowerW = -2.0, peakAbsPowerW = 3.2,
            avgTempC = 32.0, maxTempC = 34.0, minVoltageMv = 3900, maxVoltageMv = 4000,
            sampleCount = 10, currentSampleCount = 10, powerSampleCount = 10
        )
        val sample = com.voltlog.battery.data.local.BatterySampleEntity(
            id = 1L, sessionId = 1L, timestampMs = 1_750_000_050_000L,
            elapsedRealtimeMs = 50_000L, uptimeMs = 50_000L,
            mode = SessionMode.DISCHARGING_ACTIVE, levelPercent = 79,
            currentNowMa = -550.0, currentAvgMa = -520.0, powerMw = -2150.0,
            voltageMv = 3940, temperatureTenthsC = 325, chargeCounterUah = 3_950_000L,
            plugType = PlugType.NONE, chargeStatus = BatteryChargeStatus.DISCHARGING,
            health = BatteryHealthState.GOOD, isScreenOn = true, isPowerSaveMode = true,
            cycleCount = 10, rawCurrentNow = 550_000,
            brightnessPercent = 74, refreshRateHz = 120, energyCounterNwh = 15_500_000_000L
        )
        val json = BatteryDataExporter.exportJson(
            sessions = listOf(session),
            samples = listOf(sample),
            deviceInfo = ExportDeviceInfo("Google", "Pixel 10 Pro XL", "17", 36, 5200)
        )
        val parsed = BatteryDataImporter.parseArchiveJson(json)
        val importedSample = parsed.samples.single().entity
        assertEquals(74, importedSample.brightnessPercent)
        assertEquals(120, importedSample.refreshRateHz)
        assertEquals(15_500_000_000L, importedSample.energyCounterNwh)
        assertTrue(importedSample.isPowerSaveMode)
    }

    @Test
    fun lifespanAndSmartPlanner_baselineSymmetryAndLargeBatteryWattageFit() {
        // 0-100% at cool 20°C must compare as exact 1.00x against the 0-100% baseline at the same temp
        val coolFull = LifespanProjectionEngine.simulate(0, 100, 20.0, 1.0, 5000)
        assertEquals(1.0, coolFull.lifespanMultiplierVsFull, 0.01)

        // Large 10,000 mAh tablet from 5% -> 100% with 3h 05m (185 min) until wake-up:
        // 15W needs ~190 min + 10m buffer = 200 min (> 185 min), so planner must NOT blindly pick 15W;
        // it must pick >= 20W so charging actually finishes before wake-up!
        val tabletPlan = SmartChargePlanner.plan(
            currentLevelPercent = 5,
            targetLevelPercent = 100,
            currentMinuteOfDay = 3 * 60 + 55,
            wakeUpMinuteOfDay = 7 * 60,
            chargerWatts = 45.0,
            designCapacityMah = 10_000
        )
        assertTrue(
            "Expected recommended wattage >= 20W for 10,000 mAh tablet in 185 min, got ${tabletPlan.recommendedCoolChargerWatts}W",
            tabletPlan.recommendedCoolChargerWatts >= 20
        )
        val simAtRec = BatteryRuntimeSimulator.simulateCharge(
            startLevelPercent = 5,
            targetLevelPercent = 100,
            designCapacityMah = 10_000,
            chargerWatts = tabletPlan.recommendedCoolChargerWatts.toDouble()
        )
        assertTrue(
            "Recommended ${tabletPlan.recommendedCoolChargerWatts}W charger (${simAtRec.estimatedMinutes}m) must finish before wake-up (185m)",
            simAtRec.estimatedMinutes + 10L <= 185L
        )
    }

    @Test
    fun alertEngine_quietHoursAllowsSilentAutomationBroadcasts_andRapidHeatingWorksAt2sSampling_andFreezingPlatingGuardWorksWhenColdOff() {
        val engine = BatteryAlertEngine(alertCooldownMs = 60_000L)
        fun mkReading(elapsedMs: Long, level: Int, tempTenths: Int, ma: Double) = LiveBatteryReading(
            timestampMs = 1_750_000_000_000L + elapsedMs,
            elapsedRealtimeMs = elapsedMs,
            uptimeMs = elapsedMs,
            levelPercent = level,
            currentNowMa = ma,
            currentAvgMa = ma,
            powerMw = ma * 4.1,
            voltageMv = 4100,
            temperatureTenthsC = tempTenths,
            chargeCounterUah = 3_000_000L,
            plugType = PlugType.AC,
            chargeStatus = BatteryChargeStatus.CHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = false,
            isPowerSaveMode = false,
            cycleCount = 12,
            mode = SessionMode.CHARGING,
            rawCurrentNow = (-ma * 1000).toInt(),
            rawCurrentAvg = (-ma * 1000).toInt(),
            detectedPolarity = DetectedPolarity.INVERTED
        )

        // 1. Quiet Hours at 02:00: 80% notification is silenced, but allTriggeredAlerts STILL includes
        //    CHARGE_TARGET_REACHED so offline Tasker smart-plug cutoffs execute overnight!
        val quietThresholds = AlertThresholds(
            chargeAlarmEnabled = true,
            chargeTargetPercent = 80,
            coldChargeWarningEnabled = false,
            thermalThrottleAlertEnabled = false,
            quietHoursEnabled = true,
            quietHoursStartHour = 23,
            quietHoursEndHour = 7
        )
        val dispatch = engine.evaluateWithQuietSplit(
            reading = mkReading(1_000L, 80, 300, 2000.0),
            thresholds = quietThresholds,
            localHourOfDay = 2
        )
        assertTrue("Notification must be silenced during quiet hours", dispatch.notifiableAlerts.isEmpty())
        assertTrue(
            "Automation trigger must still fire during quiet hours",
            dispatch.allTriggeredAlerts.any { it.type == BatteryAlertType.CHARGE_TARGET_REACHED }
        )

        // 2. Rapid heating over 85 samples at 2-second sampling (2m 50s total, +3.4°C rise)
        engine.reset()
        val heatThresholds = AlertThresholds(
            coldChargeWarningEnabled = false,
            thermalThrottleAlertEnabled = false,
            rapidHeatingAlertEnabled = true
        )
        var rapidFired = false
        for (i in 0..85) {
            val tempTenths = 345 + (i * 34) / 85 // 34.5°C -> 37.9°C over 170 seconds
            val res = engine.evaluate(mkReading(i * 2_000L, 50, tempTenths, 2000.0), heatThresholds, localHourOfDay = 12)
            if (res.any { it.type == BatteryAlertType.RAPID_HEATING }) rapidFired = true
        }
        assertTrue("RAPID_HEATING must fire across 85 samples at 2s sampling (< 3 min)", rapidFired)

        // 3. Freezing charging at 3.0°C when coldChargeWarningEnabled = false -> LITHIUM_PLATING_RISK must still protect!
        engine.reset()
        val platingOnly = AlertThresholds(
            coldChargeWarningEnabled = false,
            thermalThrottleAlertEnabled = false,
            lithiumPlatingAlertEnabled = true,
            designCapacityMah = 5000
        )
        val freezingAlerts = engine.evaluate(mkReading(5_000L, 40, 30, 1500.0), platingOnly, localHourOfDay = 12)
        assertTrue(
            "LITHIUM_PLATING_RISK must protect freezing cells when coldChargeWarningEnabled is false",
            freezingAlerts.any { it.type == BatteryAlertType.LITHIUM_PLATING_RISK }
        )
    }

    @Test
    fun diagnosticReportGenerator_usesHumanReadableLabelsInsteadOfRawEnumNames() {
        val plan = BatteryOptimizationPlan(
            careScore = 68,
            recommendations = listOf(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.ENABLE_80_LIMIT,
                    impact = RecommendationImpact.HIGH,
                    target = com.voltlog.battery.data.model.OptimizationActionTarget.CHARGING_LIMIT,
                    primaryMetric = 25.0,
                    secondaryMetric = 80.0
                )
            ),
            estimatedExtraSotMinutes = 0,
            estimatedExtraLifespanPercent = 45
        )
        val md = BatteryDiagnosticReportGenerator.generateMarkdown(
            DiagnosticReportInput(
                deviceName = "Google Pixel 10 Pro XL",
                androidVersion = "Android 17 (API 36)",
                appVersion = "v3.0.0",
                designCapacityMah = 5200,
                icaReport = IncrementalCapacityReport(emptyList(), 3960, 14500.0, 99.1, 3000.0, 2973.0),
                optimizationPlan = plan
            )
        )
        assertFalse("Should not leak raw enum ENABLE_80_LIMIT", md.contains("ENABLE_80_LIMIT"))
        assertTrue("Should contain human-readable recommendation", md.contains("Stop charging near 80%"))
        assertTrue("Should format peak voltage cleanly", md.contains("3.96 V (3960 mV)"))
    }
}
