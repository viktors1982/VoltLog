package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.monitor.PrivacySecurityAuditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatterySafetyAndSecurityEngineTest {

    @Test
    fun microShortDetector_separatesWakelockDrainFromHighDeepSleepSelfDischarge() {
        // Session 1: high drain but LOW deep sleep (40%) -> wakelock, NOT micro-short
        val wakelockNight = idleSession(
            id = 1L,
            durationHours = 6.0,
            deepSleepFraction = 0.40,
            startLevel = 80,
            endLevel = 65,
            startUah = 4_000_000L,
            endUah = 3_250_000L
        )
        val reportWakelockOnly = MicroShortDetector.analyze(listOf(wakelockNight), 5000)
        assertEquals(MicroShortRisk.INSUFFICIENT_DATA, reportWakelockOnly.risk)
        assertEquals(0, reportWakelockOnly.evaluatedHighSleepSessions)
        assertEquals(1, reportWakelockOnly.wakelockDominatedSessions)

        // Sessions 2 & 3: 95% deep sleep yet 2.3%/h drain (~115 mA) -> SUSPECTED_SELF_DISCHARGE
        val suspect1 = idleSession(
            id = 2L,
            durationHours = 6.0,
            deepSleepFraction = 0.95,
            startLevel = 80,
            endLevel = 66,
            startUah = 4_000_000L,
            endUah = 3_300_000L
        )
        val suspect2 = suspect1.copy(id = 3L, startTimeMs = suspect1.startTimeMs + 86_400_000L, endTimeMs = suspect1.endTimeMs + 86_400_000L)
        val suspectReport = MicroShortDetector.analyze(listOf(wakelockNight, suspect1, suspect2), 5000)
        assertEquals(MicroShortRisk.SUSPECTED_SELF_DISCHARGE, suspectReport.risk)
        assertEquals(2, suspectReport.evaluatedHighSleepSessions)
        assertEquals(2, suspectReport.anomalousSessionCount)

        // Healthy deep sleep night (0.3%/h)
        val healthy = idleSession(
            id = 4L,
            durationHours = 7.0,
            deepSleepFraction = 0.96,
            startLevel = 80,
            endLevel = 78,
            startUah = 4_000_000L,
            endUah = 3_900_000L
        )
        val healthyReport = MicroShortDetector.analyze(listOf(healthy), 5000)
        assertEquals(MicroShortRisk.NORMAL, healthyReport.risk)
    }

    @Test
    fun chargerSafetyAnalyzer_detectsRippleOvervoltageAndDisconnectFlapping() {
        val baseTs = 1_750_000_000_000L
        // Oscillating CC charging currents (4000 <-> 800 mA) + overvoltage spike (4600 mV)
        val badSamples = listOf(4000.0, 900.0, 3800.0, 850.0, 4100.0, 950.0).mapIndexed { i, ma ->
            sample(
                id = i.toLong() + 1L,
                ts = baseTs + i * 5_000L,
                mode = SessionMode.CHARGING,
                plug = PlugType.AC,
                level = 45,
                currentMa = ma,
                voltageMv = if (i == 2) 4_600 else 4_200,
                tempTenths = 330
            )
        }
        // 3 rapid short charging sessions (< 2 min each) within 10 minutes -> 1 disconnect loop
        val flapSessions = (0..2).map { i ->
            BatterySessionEntity(
                id = (i + 1).toLong(),
                mode = SessionMode.CHARGING,
                plugType = PlugType.AC,
                isActive = false,
                startTimeMs = baseTs + i * 180_000L,
                endTimeMs = baseTs + i * 180_000L + 45_000L,
                startElapsedRealtimeMs = i * 180_000L,
                endElapsedRealtimeMs = i * 180_000L + 45_000L,
                startUptimeMs = 0L,
                endUptimeMs = 45_000L,
                startLevel = 45,
                endLevel = 45,
                startChargeCounterUah = null,
                endChargeCounterUah = null,
                avgCurrentMa = 2000.0,
                peakAbsCurrentMa = 3000.0,
                avgPowerW = 8.4,
                peakAbsPowerW = 12.6,
                avgTempC = 32.0,
                maxTempC = 33.0,
                minVoltageMv = 4100,
                maxVoltageMv = 4200,
                sampleCount = 5,
                currentSampleCount = 5,
                powerSampleCount = 5
            )
        }

        val report = ChargerSafetyAnalyzer.analyze(badSamples, flapSessions)
        assertTrue((report.ccCurrentRipplePercent ?: 0.0) > 40.0)
        assertEquals(1, report.overVoltageEventCount)
        assertEquals(1, report.disconnectLoopCount)
        assertTrue(report.grade == ChargerSafetyGrade.D || report.grade == ChargerSafetyGrade.F)
        assertTrue(report.safetyScore < 55)
    }

    @Test
    fun usbSecurityGuard_classifiesSafeAcUsbCautionAndActiveHidAlert() {
        val acReading = liveReading(plug = PlugType.AC, mode = SessionMode.CHARGING)
        assertEquals(UsbSecurityLevel.SAFE_UNPLUGGED_OR_POWER_ONLY, UsbSecurityGuard.evaluateLive(acReading).level)

        val usbCaution = liveReading(plug = PlugType.USB, mode = SessionMode.CHARGING)
        assertEquals(UsbSecurityLevel.USB_DATA_PORT_CAUTION, UsbSecurityGuard.evaluateLive(usbCaution).level)

        val usbHidAlert = usbCaution.copy(externalHidInputCount = 1)
        assertEquals(UsbSecurityLevel.ACTIVE_HOST_OR_HID_ALERT, UsbSecurityGuard.evaluateLive(usbHidAlert).level)
    }

    @Test
    fun copperDissolutionGuard_flagsSevereLowVoltageExposure() {
        val baseTs = 1_750_000_000_000L
        val samples = (0..12).map { i ->
            sample(
                id = i.toLong() + 1L,
                ts = baseTs + i * 60_000L,
                mode = SessionMode.DISCHARGING_ACTIVE,
                plug = PlugType.NONE,
                level = (10 - i).coerceAtLeast(2),
                currentMa = -600.0,
                voltageMv = 3_460 - i * 20, // drops down to 3220 mV (i=6..12 => 6+ min <= 3350 mV)
                tempTenths = 300
            )
        }
        val report = CopperDissolutionGuard.analyze(samples, emptyList())
        assertEquals(CopperDissolutionRisk.HIGH, report.risk)
        assertEquals(3_220, report.lowestVoltageMv)
        assertTrue(report.below3350MvMinutes >= 6)

        // Empty input edge case must safely return NONE
        val emptyReport = CopperDissolutionGuard.analyze(emptyList(), emptyList())
        assertEquals(CopperDissolutionRisk.NONE, emptyReport.risk)
        assertEquals(0, emptyReport.sampleCount)
    }

    @Test
    fun emptyInputs_neverCrashAcrossAllV4Analyzers() {
        assertEquals(MicroShortRisk.INSUFFICIENT_DATA, MicroShortDetector.analyze(emptyList(), 5000).risk)
        assertEquals(ChargerSafetyGrade.A, ChargerSafetyAnalyzer.analyze(emptyList(), emptyList()).grade)
        assertEquals(UsbSecurityLevel.SAFE_UNPLUGGED_OR_POWER_ONLY, UsbSecurityGuard.evaluateLive(null).level)
        assertEquals(ThermalDissipationStatus.INSUFFICIENT_DATA, ThermalTrapAnalyzer.analyze(emptyList()).status)
        assertEquals(DegradationMode.INSUFFICIENT_DATA, DifferentialVoltageAnalyzer.analyze(emptyList(), 5000).degradationMode)
        assertEquals(ImpedanceTrend.INSUFFICIENT_DATA, TempCompensatedResistanceAnalyzer.analyze(emptyList()).trend)
        assertEquals(PolarizationHealth.INSUFFICIENT_DATA, VoltageHysteresisAnalyzer.analyze(emptyList()).health)
        assertEquals(null, ColdShutdownAndPeukertAnalyzer.analyze(null, 5000))
        assertEquals(WeeklyTrendVerdict.INSUFFICIENT_DATA, LongitudinalTrendAnalyzer.analyze(emptyList(), 5000).verdict)
        assertTrue(DrainAnomalyDetector.detect(emptyList(), 5000).anomalies.isEmpty())
        assertEquals(0, ChargingEfficiencyAndCarbonAnalyzer.analyze(emptyList(), 5000).sessionCount)
    }

    @Test
    fun thermalTrapAnalyzer_identifiesExternalHeatTrapAndMeasuresCoolingRate() {
        val baseTs = 1_750_000_000_000L
        // Hot (41.5 C -> 40.5 C) over 8 minutes while electrical draw is tiny (-0.4 W) -> external heat trap!
        val trapSamples = (0..8).map { i ->
            sample(
                id = i.toLong() + 1L,
                ts = baseTs + i * 60_000L,
                mode = SessionMode.IDLE_SCREEN_OFF,
                plug = PlugType.NONE,
                level = 70,
                currentMa = -100.0,
                powerMw = -400.0,
                voltageMv = 4_000,
                tempTenths = 415 - i // cooling slowly (~0.12 C/min)
            )
        }
        val report = ThermalTrapAnalyzer.analyze(trapSamples, internalResistanceMilliohms = 110.0)
        assertEquals(ThermalDissipationStatus.EXTERNAL_HEAT_TRAP, report.status)
        assertTrue(report.externalHeatTrapMinutes >= 7)
        assertNotNull(report.avgCoolingRateCPerMin)
        assertTrue((report.avgCoolingRateCPerMin ?: 1.0) < 0.25)
    }

    @Test
    fun swellingEvaluatorAndSafetyShield_escalateCriticalPhysicalRedFlags() {
        val criticalSwelling = BatterySwellingEvaluator.evaluate(
            liveHealthState = BatteryHealthState.GOOD,
            internalResistanceMilliohms = 110.0,
            measuredHealthPercent = 92.0,
            thermalExposure = null,
            microShort = null,
            checklist = SwellingChecklistInput(sweetOrChemicalOdor = true)
        )
        assertEquals(SwellingRiskLevel.CRITICAL_STOP_USING, criticalSwelling.riskLevel)
        assertTrue(criticalSwelling.hasCriticalPhysicalRedFlag)

        val shield = BatterySafetyShieldAnalyzer.evaluate(
            liveReading = liveReading(plug = PlugType.NONE, mode = SessionMode.DISCHARGING_ACTIVE),
            swelling = criticalSwelling
        )
        assertEquals(SafetyRiskLevel.CRITICAL, shield.riskLevel)
        assertTrue(SafetyFlagType.SWELLING_PRECURSOR in shield.activeFlags)
    }

    @Test
    fun alertEngine_v4SafetyAlertsFireAndRespectHysteresis() {
        val engine = BatteryAlertEngine(alertCooldownMs = 60_000L)
        val thresholds = AlertThresholds(
            coldChargeWarningEnabled = false,
            thermalThrottleAlertEnabled = false,
            unstableChargerAlertEnabled = true,
            usbSecurityAlertEnabled = true,
            deepDischargeAlertEnabled = true
        )

        // 1. Over-voltage while AC charging -> UNSTABLE_CHARGER_SAFETY
        val overV = liveReading(plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = 1_000L)
            .copy(voltageMv = 4_600)
        val e1 = engine.evaluate(overV, thresholds, localHourOfDay = 12)
        assertEquals(listOf(BatteryAlertType.UNSTABLE_CHARGER_SAFETY), e1.map { it.type })

        // 2. USB data port with external HID -> USB_DATA_PORT_SECURITY (thresholdValue = 2)
        val usbHid = liveReading(plug = PlugType.USB, mode = SessionMode.CHARGING, elapsed = 2_000L)
            .copy(externalHidInputCount = 1)
        val e2 = engine.evaluate(usbHid, thresholds, localHourOfDay = 12)
        assertEquals(listOf(BatteryAlertType.USB_DATA_PORT_SECURITY), e2.map { it.type })
        assertEquals(2, e2.single().thresholdValue)

        // 3. Unplugged low voltage <= 3400mV -> DEEP_DISCHARGE_VOLTAGE_GUARD
        val lowV = liveReading(plug = PlugType.NONE, mode = SessionMode.DISCHARGING_ACTIVE, elapsed = 3_000L)
            .copy(levelPercent = 6, voltageMv = 3_360)
        val e3 = engine.evaluate(lowV, thresholds, localHourOfDay = 12)
        assertEquals(listOf(BatteryAlertType.DEEP_DISCHARGE_VOLTAGE_GUARD), e3.map { it.type })
    }

    @Test
    fun diagnosticReport_embedsSha256AndSupportsDeviceRedaction() {
        val normal = BatteryDiagnosticReportGenerator.generateMarkdown(
            DiagnosticReportInput(
                deviceName = "Google Pixel 10 Pro XL",
                androidVersion = "Android 17 (API 36)",
                appVersion = "v4.0.0",
                designCapacityMah = 5200,
                redactDeviceInfo = false,
                generatedAtMs = 1_750_000_000_000L
            )
        )
        val redacted = BatteryDiagnosticReportGenerator.generateMarkdown(
            DiagnosticReportInput(
                deviceName = "Google Pixel 10 Pro XL",
                androidVersion = "Android 17 (API 36)",
                appVersion = "v4.0.0",
                designCapacityMah = 5200,
                redactDeviceInfo = true,
                generatedAtMs = 1_750_000_000_000L
            )
        )
        assertTrue(normal.contains("Google Pixel 10 Pro XL"))
        assertFalse(redacted.contains("Pixel 10 Pro XL"))
        assertTrue(redacted.contains("Redacted Android Device"))
        assertTrue(normal.contains("Integrity SHA-256:"))
        assertNotEquals(
            ReportIntegritySigner.computeSha256Hex(normal),
            ReportIntegritySigner.computeSha256Hex(redacted)
        )
        assertEquals(100, PrivacySecurityAuditor.computeSecurityScore(true, true, true))
        assertEquals(50, PrivacySecurityAuditor.computeSecurityScore(false, true, true))
    }

    @Test
    fun chargerSafetyAnalyzer_doesNotFalseAlarmOnMultipleChargersOrUsbPdSoftStartRamp() {
        val baseTs = 1_750_000_000_000L
        // Session 1: smooth 30W USB-PD brick (~4200 mA)
        val fastSessionSamples = (0..6).map { i ->
            sample(
                id = (i + 1).toLong(),
                ts = baseTs + i * 10_000L,
                mode = SessionMode.CHARGING,
                plug = PlugType.AC,
                level = 30 + i,
                currentMa = 4200.0 + (i % 2) * 20.0,
                voltageMv = 4_200,
                tempTenths = 330
            ).copy(sessionId = 10L)
        }
        // Session 2: smooth 10W wireless pad (~800 mA) next day
        val wirelessSessionSamples = (0..6).map { i ->
            sample(
                id = (100 + i).toLong(),
                ts = baseTs + 86_400_000L + i * 10_000L,
                mode = SessionMode.CHARGING,
                plug = PlugType.WIRELESS,
                level = 40 + i,
                currentMa = 800.0 + (i % 2) * 10.0,
                voltageMv = 4_150,
                tempTenths = 350
            ).copy(sessionId = 20L)
        }
        val multiChargerReport = ChargerSafetyAnalyzer.analyze(
            samples = fastSessionSamples + wirelessSessionSamples,
            sessions = emptyList()
        )
        assertEquals(ChargerSafetyGrade.A, multiChargerReport.grade)
        assertEquals(100, multiChargerReport.safetyScore)
        assertTrue((multiChargerReport.ccCurrentRipplePercent ?: 100.0) < 5.0)

        // Monotonic USB-PD PPS soft-start ramp (500 -> 4500 mA) must NOT trigger live instability or alert
        val rampReadings = listOf(500.0, 1200.0, 2200.0, 3400.0, 4500.0, 4520.0).mapIndexed { i, ma ->
            liveReading(plug = PlugType.AC, mode = SessionMode.CHARGING, elapsed = (i + 1) * 5_000L)
                .copy(levelPercent = 40, currentNowMa = ma, temperatureTenthsC = 300)
        }
        assertFalse(
            "Monotonic USB-PD ramp must not be flagged as unstable charger",
            ChargerSafetyAnalyzer.isLiveBufferUnstable(rampReadings)
        )

        val engine = BatteryAlertEngine(alertCooldownMs = 60_000L)
        val thresholds = AlertThresholds(
            coldChargeWarningEnabled = false,
            thermalThrottleAlertEnabled = false,
            unstableChargerAlertEnabled = true
        )
        val rampAlerts = rampReadings.flatMap { engine.evaluate(it, thresholds, localHourOfDay = 12) }
        assertTrue("Monotonic USB-PD ramp must not fire UNSTABLE_CHARGER_SAFETY", rampAlerts.isEmpty())
    }

    @Test
    fun usbSecurityAndAlertEngine_detectsAcRoleSwapAndEscalatesThroughQuietHours() {
        // USB-C PD AC port performing DR_SWAP / AOAP HID injection must trigger ACTIVE_HOST_OR_HID_ALERT
        val acAttack = liveReading(plug = PlugType.AC, mode = SessionMode.CHARGING)
            .copy(usbConnectedHostOrDeviceCount = 1, externalHidInputCount = 1)
        assertEquals(UsbSecurityLevel.ACTIVE_HOST_OR_HID_ALERT, UsbSecurityGuard.evaluateLive(acAttack).level)

        // Level 1 USB caution followed 2 seconds later by Level 2 active HID attack during Quiet Hours (02:00)
        val engine = BatteryAlertEngine(alertCooldownMs = 300_000L)
        val thresholds = AlertThresholds(
            coldChargeWarningEnabled = false,
            thermalThrottleAlertEnabled = false,
            usbSecurityAlertEnabled = true,
            quietHoursEnabled = true,
            quietHoursStartHour = 23,
            quietHoursEndHour = 7
        )
        val usbLevel1 = liveReading(plug = PlugType.USB, mode = SessionMode.CHARGING, elapsed = 10_000L)
        val dispatch1 = engine.evaluateWithQuietSplit(usbLevel1, thresholds, localHourOfDay = 2)
        // Passive USB caution is silenced during Quiet Hours
        assertTrue(dispatch1.notifiableAlerts.isEmpty())
        assertEquals(1, dispatch1.allTriggeredAlerts.single().thresholdValue)

        // 2 seconds later, kiosk initiates BadUSB HID attack -> MUST immediately escalate & bypass Quiet Hours!
        val usbLevel2 = usbLevel1.copy(elapsedRealtimeMs = 12_000L, externalHidInputCount = 1)
        val dispatch2 = engine.evaluateWithQuietSplit(usbLevel2, thresholds, localHourOfDay = 2)
        assertEquals(listOf(BatteryAlertType.USB_DATA_PORT_SECURITY), dispatch2.notifiableAlerts.map { it.type })
        assertEquals(2, dispatch2.notifiableAlerts.single().thresholdValue)
    }

    @Test
    fun thermalTrapAnalyzer_handlesMissingPowerSensorsNoCoolingEpisodesAndStagnantInsulation() {
        val baseTs = 1_750_000_000_000L
        // 1. Missing current/power sensors while hot must NOT false-positive as EXTERNAL_HEAT_TRAP
        val unknownPowerHot = (0..8).map { i ->
            sample(
                id = (i + 1).toLong(),
                ts = baseTs + i * 60_000L,
                mode = SessionMode.DISCHARGING_ACTIVE,
                plug = PlugType.NONE,
                level = 60 - i,
                currentMa = -1000.0,
                voltageMv = 3_950,
                tempTenths = 410
            ).copy(currentNowMa = null, currentAvgMa = null, powerMw = null)
        }
        val unknownReport = ThermalTrapAnalyzer.analyze(unknownPowerHot)
        assertEquals(ThermalDissipationStatus.INSUFFICIENT_DATA, unknownReport.status)
        assertEquals(0, unknownReport.externalHeatTrapMinutes)

        // 2. High-load hot samples with zero low-load cooling episodes must NOT falsely claim GOOD_COOLING
        val highLoadOnly = (0..5).map { i ->
            sample(
                id = (50 + i).toLong(),
                ts = baseTs + i * 60_000L,
                mode = SessionMode.CHARGING,
                plug = PlugType.AC,
                level = 40 + i,
                currentMa = 3500.0,
                powerMw = 14_700.0,
                voltageMv = 4_200,
                tempTenths = 405
            )
        }
        assertEquals(ThermalDissipationStatus.INSUFFICIENT_DATA, ThermalTrapAnalyzer.analyze(highLoadOnly).status)

        // 3. Insulated slow/stagnant cooling at 38.5C -> 38.4C over 6 min (<0.3C drop) -> INSULATED_SLOW_COOLING
        val insulatedSamples = (0..6).map { i ->
            sample(
                id = (100 + i).toLong(),
                ts = baseTs + i * 60_000L,
                mode = SessionMode.IDLE_SCREEN_OFF,
                plug = PlugType.NONE,
                level = 65,
                currentMa = -120.0,
                powerMw = -480.0,
                voltageMv = 4_000,
                tempTenths = if (i < 5) 385 else 384
            )
        }
        val insulatedReport = ThermalTrapAnalyzer.analyze(insulatedSamples)
        assertEquals(ThermalDissipationStatus.INSULATED_SLOW_COOLING, insulatedReport.status)
        assertEquals(1, insulatedReport.coolingEpisodeCount)
    }

    @Test
    fun safetyShield_countsAll8ChecksAccuratelyAndReportHasNoDoublePercent() {
        val shield = BatterySafetyShieldAnalyzer.evaluate(
            liveReading = liveReading(plug = PlugType.AC, mode = SessionMode.CHARGING)
                .copy(usbConnectedHostOrDeviceCount = 1),
            usbAudit = UsbSecurityAuditReport(
                liveStatus = UsbPortSecurityStatus(UsbSecurityLevel.ACTIVE_HOST_OR_HID_ALERT, PlugType.AC, 1, 0),
                usbChargingSessionCount = 0,
                safeAcOrWirelessSessionCount = 1,
                usbChargingPercent = 0.0
            ),
            thermalTrap = ThermalTrapReport(
                status = ThermalDissipationStatus.EXTERNAL_HEAT_TRAP,
                avgJouleHeatingMwAtPeak = 40.0,
                externalHeatTrapMinutes = 8,
                avgCoolingRateCPerMin = 0.1,
                coolingEpisodeCount = 1,
                hotSampleCount = 10
            ),
            swelling = SwellingAssessment(SwellingRiskLevel.HIGH_INSPECT, 3, 0, false)
        )
        assertEquals(8, shield.totalChecksCount)
        assertEquals(3, shield.activeFlags.size)
        assertEquals(5, shield.passedChecksCount)

        val md = BatteryDiagnosticReportGenerator.generateMarkdown(
            DiagnosticReportInput(
                deviceName = "Pixel",
                androidVersion = "Android 17",
                appVersion = "v4.0.0",
                designCapacityMah = 5200,
                copperGuard = CopperDissolutionReport(CopperDissolutionRisk.LOW, 3450, 4, 0, 1, 0, 10)
            )
        )
        assertTrue(md.contains("<=10% Sessions: 1"))
        assertFalse("Markdown must not contain literal double-percent %%", md.contains("%%"))
    }

    private fun idleSession(
        id: Long,
        durationHours: Double,
        deepSleepFraction: Double,
        startLevel: Int,
        endLevel: Int,
        startUah: Long,
        endUah: Long
    ): BatterySessionEntity {
        val durMs = (durationHours * 3_600_000.0).toLong()
        val awakeMs = (durMs * (1.0 - deepSleepFraction)).toLong()
        return BatterySessionEntity(
            id = id,
            mode = SessionMode.IDLE_SCREEN_OFF,
            plugType = PlugType.NONE,
            isActive = false,
            startTimeMs = 1_750_000_000_000L,
            endTimeMs = 1_750_000_000_000L + durMs,
            startElapsedRealtimeMs = 0L,
            endElapsedRealtimeMs = durMs,
            startUptimeMs = 0L,
            endUptimeMs = awakeMs,
            startLevel = startLevel,
            endLevel = endLevel,
            startChargeCounterUah = startUah,
            endChargeCounterUah = endUah,
            avgCurrentMa = -30.0,
            peakAbsCurrentMa = 50.0,
            avgPowerW = -0.12,
            peakAbsPowerW = 0.2,
            avgTempC = 25.0,
            maxTempC = 26.0,
            minVoltageMv = 3_920,
            maxVoltageMv = 4_060,
            sampleCount = 4,
            currentSampleCount = 4,
            powerSampleCount = 4
        )
    }

    private fun sample(
        id: Long,
        ts: Long,
        mode: SessionMode,
        plug: PlugType,
        level: Int,
        currentMa: Double,
        voltageMv: Int,
        tempTenths: Int,
        powerMw: Double = currentMa * voltageMv / 1000.0
    ): BatterySampleEntity = BatterySampleEntity(
        id = id,
        sessionId = 1L,
        timestampMs = ts,
        elapsedRealtimeMs = ts,
        uptimeMs = ts,
        mode = mode,
        levelPercent = level,
        currentNowMa = currentMa,
        currentAvgMa = currentMa,
        powerMw = powerMw,
        voltageMv = voltageMv,
        temperatureTenthsC = tempTenths,
        chargeCounterUah = level * 50_000L,
        plugType = plug,
        chargeStatus = if (mode == SessionMode.CHARGING) BatteryChargeStatus.CHARGING else BatteryChargeStatus.DISCHARGING,
        health = BatteryHealthState.GOOD,
        isScreenOn = mode != SessionMode.IDLE_SCREEN_OFF,
        isPowerSaveMode = false,
        cycleCount = 20,
        rawCurrentNow = null
    )

    private fun liveReading(
        plug: PlugType,
        mode: SessionMode,
        elapsed: Long = 1_000L
    ): LiveBatteryReading = LiveBatteryReading(
        timestampMs = 1_750_000_000_000L + elapsed,
        elapsedRealtimeMs = elapsed,
        uptimeMs = elapsed,
        levelPercent = 60,
        currentNowMa = if (mode == SessionMode.CHARGING) 2500.0 else -500.0,
        currentAvgMa = if (mode == SessionMode.CHARGING) 2500.0 else -500.0,
        powerMw = if (mode == SessionMode.CHARGING) 10_500.0 else -1_950.0,
        voltageMv = 4_100,
        temperatureTenthsC = 310,
        chargeCounterUah = 3_000_000L,
        plugType = plug,
        chargeStatus = if (mode == SessionMode.CHARGING) BatteryChargeStatus.CHARGING else BatteryChargeStatus.DISCHARGING,
        health = BatteryHealthState.GOOD,
        technology = "Li-ion",
        isScreenOn = true,
        isPowerSaveMode = false,
        cycleCount = 15,
        mode = mode,
        rawCurrentNow = 500_000,
        rawCurrentAvg = 500_000,
        detectedPolarity = DetectedPolarity.STANDARD
    )
}
