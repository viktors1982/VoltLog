package com.voltlog.battery.domain

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class DiagnosticReportInput(
    val deviceName: String,
    val androidVersion: String,
    val appVersion: String,
    val designCapacityMah: Int,
    val hardwareCycleCount: Int? = null,
    val healthReport: BatteryHealthReport? = null,
    val rulForecast: BatteryRulForecast? = null,
    val internalResistance: InternalResistanceEstimate? = null,
    val calendarAging: CalendarAgingReport? = null,
    val socWindow: SocWindowReport? = null,
    val voltageProfile: VoltageProfileReport? = null,
    val icaReport: IncrementalCapacityReport? = null,
    val thermalExposure: ThermalExposureReport? = null,
    val trickleSoak: TrickleSoakReport? = null,
    val chargingSources: ChargingSourceComparison? = null,
    val networkComparison: NetworkDrainComparison? = null,
    val displayPower: DisplayPowerReport? = null,
    val dozeReport: DozeEfficiencyReport? = null,
    val powerSaveRoi: PowerSaveRoiReport? = null,
    val hourlyHeatmap: HourlyDrainHeatmap? = null,
    val optimizationPlan: BatteryOptimizationPlan? = null,
    // v4.0 Safety, Security & Advanced Physics fields
    val safetyShield: BatterySafetyShieldReport? = null,
    val microShort: MicroShortReport? = null,
    val chargerSafety: ChargerSafetyReport? = null,
    val usbSecurity: UsbSecurityAuditReport? = null,
    val copperGuard: CopperDissolutionReport? = null,
    val thermalTrap: ThermalTrapReport? = null,
    val dvDqReport: DifferentialVoltageReport? = null,
    val tempCompResistance: TempCompensatedResistanceReport? = null,
    val hysteresisReport: VoltageHysteresisReport? = null,
    val coldShutdown: ColdShutdownPeukertReport? = null,
    val weeklyTrend: LongitudinalTrendReport? = null,
    val chargingEfficiency: ChargingEfficiencyReport? = null,
    val redactDeviceInfo: Boolean = false,
    val generatedAtMs: Long = System.currentTimeMillis()
)

/**
 * Generates a structured, privacy-safe Markdown diagnostic report covering VoltLog v3.0
 * electrochemical, charging, thermal, display, network, and Doze telemetry — ready to share
 * on forums (Reddit / XDA / Telegram) or save for long-term battery health records.
 */
object BatteryDiagnosticReportGenerator {

    fun generateMarkdown(input: DiagnosticReportInput): String {
        val body = buildString {
            val dateStr = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)
                .withZone(ZoneId.systemDefault())
                .format(Instant.ofEpochMilli(input.generatedAtMs))

            val displayedDevice = if (input.redactDeviceInfo) {
                "Redacted Android Device"
            } else {
                "${input.deviceName} (${input.androidVersion})"
            }

            appendLine("# VoltLog Battery Diagnostic Report")
            appendLine("- **Device:** $displayedDevice")
            appendLine("- **App:** VoltLog ${input.appVersion} (100% Offline, Zero INTERNET Permission)")
            appendLine("- **Generated:** $dateStr")
            appendLine("- **Design Capacity:** ${input.designCapacityMah} mAh" +
                (input.hardwareCycleCount?.let { " | **Hardware Cycles:** $it" } ?: ""))
            appendLine()

        input.optimizationPlan?.let { plan ->
            appendLine("## Overall Battery Care Score: ${plan.careScore}/100")
            if (plan.estimatedExtraSotMinutes > 0 || plan.estimatedExtraLifespanPercent > 0) {
                appendLine("- Potential Gain: +${plan.estimatedExtraSotMinutes} min SoT / +${plan.estimatedExtraLifespanPercent}% lifespan")
            }
            appendLine()
        }

        appendLine("## 1. Electrochemical Health & RUL")
        val h = input.healthReport
        if (h?.measuredFullCapacityMah != null && h.healthPercent != null) {
            appendLine(
                String.format(
                    Locale.US,
                    "- **Measured Capacity:** %.0f / %d mAh (%.1f%%, %s confidence, %d sessions)",
                    h.measuredFullCapacityMah,
                    input.designCapacityMah,
                    h.healthPercent,
                    h.confidence.name,
                    h.qualifyingSessionCount
                )
            )
        } else {
            appendLine("- **Measured Capacity:** Gathering qualifying charge sessions (>=15% gain)")
        }
        input.rulForecast?.let { rul ->
            val m80 = rul.estimatedMonthsTo80?.let { "$it mo" } ?: "N/A"
            val m70 = rul.estimatedMonthsTo70Eol?.let { "$it mo" } ?: "N/A"
            appendLine(
                String.format(
                    Locale.US,
                    "- **Lifecycle Stage:** %s | **Fade Rate:** %.2f%%/100 cycles | **RUL to 80%%:** ~%d cycles (%s) | **to 70%%:** %s",
                    formatLifecycleStage(rul.stage),
                    rul.degradationPctPer100Cycles,
                    rul.estimatedRemainingCyclesTo80,
                    m80,
                    m70
                )
            )
        }
        input.internalResistance?.let { ir ->
            appendLine(
                String.format(
                    Locale.US,
                    "- **Internal Resistance:** %.0f mOhm (%s, %.0f mV/A sag, %d transitions)",
                    ir.medianMilliohms,
                    ir.condition.name.lowercase(Locale.US).replaceFirstChar { it.uppercaseChar() },
                    ir.voltageSagPerAmpMv,
                    ir.pairCount
                )
            )
        }
        input.calendarAging?.takeIf { it.sampleCount > 0 }?.let { cal ->
            appendLine(
                String.format(
                    Locale.US,
                    "- **Calendar Aging (SEI Index):** %.2fx (%s) | Est. Calendar Fade: %.1f%%/yr | >=85%% SoC Dwell: %.0f%%",
                    cal.seiStressMultiplier,
                    cal.risk.name.lowercase(Locale.US).replaceFirstChar { it.uppercaseChar() },
                    cal.estimatedAnnualFadePct,
                    cal.highSocPercent
                )
            )
        }
        input.socWindow?.takeIf { it.sampleCount > 0 }?.let { soc ->
            appendLine(
                String.format(
                    Locale.US,
                    "- **SoC Window (20–80%% Sweet Spot):** %.0f%% | Peak >=90%%: %.0f%% | Deep <15%%: %.0f%% | Life Multiplier: %.2fx",
                    soc.optimalPct,
                    soc.peakVoltagePct,
                    soc.deepLowPct,
                    soc.cycleLifeMultiplier
                )
            )
        }
        input.voltageProfile?.takeIf { it.sampleCount > 0 }?.let { vp ->
            appendLine(
                String.format(
                    Locale.US,
                    "- **Voltage & Fuel Gauge:** %s | Range: %d–%d mV | Sudden %% Jumps: %d",
                    formatFuelGaugeHealth(vp.fuelGaugeHealth),
                    vp.minObservedMv ?: 0,
                    vp.maxObservedMv ?: 0,
                    vp.suddenPercentJumpCount
                )
            )
        }
        input.icaReport?.let { ica ->
            if (ica.peakVoltageMv != null || ica.coulombicBalancePercent != null) {
                val peakStr = ica.peakVoltageMv?.let { String.format(Locale.US, "%.2f V (%d mV)", it / 1000.0, it) } ?: "N/A"
                val cbStr = ica.coulombicBalancePercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "N/A"
                appendLine("- **dQ/dV Peak Voltage:** $peakStr | **Coulombic Balance:** $cbStr")
            }
        }
        appendLine()

        appendLine("## 2. Thermal & Charging Intelligence")
        input.thermalExposure?.takeIf { it.sampleCount > 0 }?.let { th ->
            appendLine(
                String.format(
                    Locale.US,
                    "- **Thermal Safety Score:** %d/100 | Avg: %.1f C | Peak: %.1f C | Hot (>=40 C): %.1f%%",
                    th.safetyScore,
                    th.weightedAvgTempC ?: 0.0,
                    th.peakTempC ?: 0.0,
                    th.hotPercent
                )
            )
        }
        input.trickleSoak?.let { soak ->
            val soakMin = soak.totalSoakDurationMs / 60_000L
            val bypassMin = soak.bypassHoldDurationMs / 60_000L
            appendLine(
                "- **100% Trickle Soak Grade:** ${soak.grade.badge} (${soakMin} min total, ${soak.overnightSoakCount} overnight) | **80% Bypass Hold:** ${bypassMin} min"
            )
        }
        input.chargingSources?.stats?.takeIf { it.isNotEmpty() }?.let { list ->
            val parts = list.joinToString("; ") {
                String.format(Locale.US, "%s: %.1fW avg / %.1f C", it.plugType.name, it.avgPowerW, it.avgTempC)
            }
            appendLine("- **Charging Sources:** $parts")
        }
        appendLine()

        appendLine("## 3. Drain, Display, Radio & Doze")
        input.dozeReport?.takeIf { it.idleSessionCount > 0 || it.overnightHistory.isNotEmpty() }?.let { d ->
            val drainStr = d.avgOvernightDrainPctPerHour?.let { String.format(Locale.US, "%.2f%%/h", it) } ?: "N/A"
            val dsStr = d.avgDeepSleepPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "N/A"
            appendLine("- **Doze & Overnight (${d.overnightHistory.size} nights):** Score ${d.dozeEfficiencyScore}/100 | Avg Drain: $drainStr | Deep Sleep: $dsStr | Trend: ${d.trend.name}")
        }
        input.networkComparison?.buckets?.takeIf { it.isNotEmpty() }?.let { buckets ->
            val summary = buckets.joinToString("; ") {
                String.format(Locale.US, "%s: %.0f mA", it.networkType.name, it.avgCurrentMa)
            }
            appendLine("- **Radio Drain:** $summary")
        }
        input.displayPower?.takeIf { it.totalMeasuredSamples > 0 }?.let { dp ->
            val bPen = dp.highVsLowBrightnessPenaltyPct?.let { String.format(Locale.US, "+%.0f%% High vs Low Brightness", it) }
            val rPen = dp.highRefreshPenaltyPct?.let { String.format(Locale.US, "+%.0f%% >60Hz vs 60Hz", it) }
            val joined = listOfNotNull(bPen, rPen).joinToString(" | ").ifEmpty { "${dp.totalMeasuredSamples} samples collected" }
            appendLine("- **Display Power Impact:** $joined")
        }
        input.powerSaveRoi?.takeIf { it.hasComparisonData }?.let { roi ->
            appendLine(
                String.format(
                    Locale.US,
                    "- **Battery Saver ROI:** %.1f%% drain reduction (+%d min Est. SoT)",
                    roi.powerSavedPercent ?: 0.0,
                    roi.extraSotMinutesPerCharge ?: 0
                )
            )
        }
        input.hourlyHeatmap?.takeIf { it.totalSamples > 0 }?.let { hm ->
            val peakD = hm.peakDrainHour?.let { String.format(Locale.US, "%02d:00", it) } ?: "N/A"
            val peakH = hm.peakHeatHour?.let { String.format(Locale.US, "%02d:00", it) } ?: "N/A"
            appendLine("- **24h Circadian Peaks:** Highest Drain at $peakD | Highest Heat at $peakH")
        }

        input.optimizationPlan?.recommendations?.takeIf { it.isNotEmpty() }?.let { recs ->
            appendLine()
            appendLine("## 4. Top Optimization Actions")
            recs.take(5).forEachIndexed { idx, rec ->
                appendLine("${idx + 1}. [${rec.impact.name}] ${formatRecommendationSummary(rec)}")
            }
        }

        val hasSafetyOrScience = input.safetyShield != null ||
            input.microShort?.takeIf { it.risk != MicroShortRisk.INSUFFICIENT_DATA } != null ||
            input.chargerSafety?.takeIf { it.evaluatedSamples > 0 } != null ||
            input.usbSecurity != null ||
            input.copperGuard?.takeIf { it.sampleCount > 0 } != null ||
            input.thermalTrap?.takeIf { it.status != ThermalDissipationStatus.INSUFFICIENT_DATA } != null ||
            input.tempCompResistance?.compensated25CMilliohms != null ||
            input.dvDqReport?.takeIf { it.degradationMode != DegradationMode.INSUFFICIENT_DATA } != null ||
            input.hysteresisReport?.takeIf { it.health != PolarizationHealth.INSUFFICIENT_DATA } != null ||
            input.coldShutdown != null ||
            input.weeklyTrend?.takeIf { it.verdict != WeeklyTrendVerdict.INSUFFICIENT_DATA } != null ||
            input.chargingEfficiency?.takeIf { it.sessionCount > 0 } != null

        if (hasSafetyOrScience) {
            appendLine()
            appendLine("## 5. Safety Shield, Security & Advanced Physics")
            input.safetyShield?.let { sh ->
                appendLine("- **UL/IEC Safety Shield:** ${sh.safetyScore}/100 (${sh.riskLevel.name}) | Checks Passed: ${sh.passedChecksCount}/${sh.totalChecksCount}")
            }
            input.microShort?.takeIf { it.risk != MicroShortRisk.INSUFFICIENT_DATA }?.let { ms ->
                appendLine(
                    String.format(
                        Locale.US,
                        "- **Micro-Short / Self-Discharge:** %s | High-Deep-Sleep Median: %.2f%%/h (%d sessions)",
                        ms.risk.name,
                        ms.medianHighSleepDrainPctPerHour ?: 0.0,
                        ms.evaluatedHighSleepSessions
                    )
                )
            }
            input.chargerSafety?.takeIf { it.evaluatedSamples > 0 }?.let { cs ->
                val ripple = cs.ccCurrentRipplePercent?.let { String.format(Locale.US, "%.1f%% ripple", it) } ?: "N/A"
                appendLine("- **Charger & Cable Safety:** Grade ${cs.grade.badge} (${cs.safetyScore}/100) | CC $ripple | Over-V: ${cs.overVoltageEventCount} | Disconnect Loops: ${cs.disconnectLoopCount}")
            }
            input.usbSecurity?.let { usb ->
                appendLine("- **USB Port Security:** Live=${usb.liveStatus.level.name} | USB Sessions: ${usb.usbChargingSessionCount} vs Safe AC/Wireless: ${usb.safeAcOrWirelessSessionCount}")
            }
            input.copperGuard?.takeIf { it.sampleCount > 0 }?.let { cg ->
                appendLine("- **Copper Dissolution Guard:** ${cg.risk.name} | Lowest: ${cg.lowestVoltageMv ?: 0} mV | <3.50V: ${cg.below3500MvMinutes} min | <=10% Sessions: ${cg.deepBelow10PctSessions}")
            }
            input.thermalTrap?.takeIf { it.status != ThermalDissipationStatus.INSUFFICIENT_DATA }?.let { tt ->
                val coolStr = tt.avgCoolingRateCPerMin?.let { String.format(Locale.US, "%.2f C/min", it) } ?: "N/A"
                appendLine("- **Thermal Trap & Cooling:** ${tt.status.name} | External Heat Trap: ${tt.externalHeatTrapMinutes} min | Cooling Rate: $coolStr")
            }
            input.tempCompResistance?.takeIf { it.compensated25CMilliohms != null }?.let { tc ->
                appendLine(
                    String.format(
                        Locale.US,
                        "- **Temp-Compensated R_i (25 C):** %.0f mOhm (raw %.0f mOhm at %.1f C) | Trend: %s",
                        tc.compensated25CMilliohms ?: 0.0,
                        tc.rawMedianMilliohms ?: 0.0,
                        tc.avgMeasurementTempC ?: 25.0,
                        tc.trend.name
                    )
                )
            }
            input.dvDqReport?.takeIf { it.degradationMode != DegradationMode.INSUFFICIENT_DATA }?.let { dv ->
                appendLine("- **dV/dQ Degradation Mode:** ${dv.degradationMode.name} | Peak at ${dv.primaryPeakSocPercent ?: 0}% SoC")
            }
            input.hysteresisReport?.takeIf { it.health != PolarizationHealth.INSUFFICIENT_DATA }?.let { hy ->
                val hMv = hy.meanHysteresisMv?.let { String.format(Locale.US, "%.0f mV", it) } ?: "N/A"
                val rMv = hy.avgPostChargeRelaxationDropMv?.let { String.format(Locale.US, "%.0f mV", it) } ?: "N/A"
                appendLine("- **OCV Hysteresis & Relaxation:** ${hy.health.name} | Mean Hysteresis: $hMv | Post-Charge Relaxation: $rMv")
            }
            input.coldShutdown?.let { cs ->
                appendLine(
                    String.format(
                        Locale.US,
                        "- **Shutdown Margin & Peukert:** Margin %d mV (%s, 0 C Risk: %s) | Peukert Effective Capacity: %.1f%% (%d mAh)",
                        cs.shutdownMarginMv,
                        cs.liveShutdownRisk.name,
                        cs.coldZeroCShutdownRisk.name,
                        cs.peukertEffectiveCapacityPercent,
                        cs.peukertEffectiveCapacityMah
                    )
                )
            }
            input.weeklyTrend?.takeIf { it.verdict != WeeklyTrendVerdict.INSUFFICIENT_DATA }?.let { wt ->
                appendLine("- **Week-over-Week Trend:** ${wt.verdict.name}")
            }
            input.chargingEfficiency?.takeIf { it.sessionCount > 0 }?.let { eff ->
                appendLine(
                    String.format(
                        Locale.US,
                        "- **Wall Charging Efficiency & CO2:** %.1f%% avg | Wasted Heat: %.1f Wh | Projected CO2: %.2f kg/yr",
                        eff.weightedEfficiencyPercent,
                        eff.wastedHeatEnergyWh,
                        eff.projectedAnnualCo2Kg
                    )
                )
            }
        }
        }
        val sha256 = ReportIntegritySigner.computeSha256Hex(body)
        return buildString {
            append(body)
            appendLine()
            appendLine("---")
            appendLine("- **Integrity SHA-256:** `$sha256`")
        }
    }

    private fun formatLifecycleStage(stage: BatteryLifecycleStage): String = when (stage) {
        BatteryLifecycleStage.FRESH -> "Fresh Linear Plateau"
        BatteryLifecycleStage.STEADY_DECLINE -> "Steady Linear Decline"
        BatteryLifecycleStage.APPROACHING_KNEE -> "Approaching Knee Point"
        BatteryLifecycleStage.PAST_KNEE -> "Past Knee Point (<80%)"
    }

    private fun formatFuelGaugeHealth(health: FuelGaugeHealth): String = when (health) {
        FuelGaugeHealth.CALIBRATED -> "Calibrated"
        FuelGaugeHealth.MINOR_DRIFT -> "Minor Drift"
        FuelGaugeHealth.RECALIBRATION_RECOMMENDED -> "Recalibration Recommended"
    }

    private fun formatRecommendationSummary(rec: OptimizationRecommendation): String = when (rec.type) {
        OptimizationRecommendationType.ENABLE_80_LIMIT ->
            "Stop charging near ${(rec.secondaryMetric ?: 80.0).toInt()}% more often (current compliance: ${(rec.primaryMetric ?: 0.0).toInt()}%)"
        OptimizationRecommendationType.AVOID_100_SOAK ->
            String.format(Locale.US, "Avoid overnight 100%% trickle soak (%.1f h logged at 98–100%%)", rec.primaryMetric ?: 0.0)
        OptimizationRecommendationType.COOL_CHARGING_HABITS ->
            String.format(Locale.US, "Reduce high-temperature stress (thermal score %.0f/100, peak %.1f °C)", rec.secondaryMetric ?: 60.0, rec.primaryMetric ?: 40.0)
        OptimizationRecommendationType.REDUCE_WIRELESS_HEAT ->
            String.format(Locale.US, "Prefer wired charging when warm (wireless ran +%.1f °C hotter)", rec.primaryMetric ?: 3.0)
        OptimizationRecommendationType.LOWER_DISPLAY_DRAIN ->
            String.format(Locale.US, "Optimize display brightness & 120 Hz (+%.0f%% draw penalty, ~+%.0f min SoT gain)", rec.primaryMetric ?: 25.0, rec.secondaryMetric ?: 45.0)
        OptimizationRecommendationType.SWITCH_5G_TO_4G ->
            String.format(Locale.US, "Prefer 4G/LTE or Wi-Fi in weak signal (+%.0f%% 5G drain penalty)", rec.primaryMetric ?: 20.0)
        OptimizationRecommendationType.FIX_OVERNIGHT_WAKELOCKS ->
            String.format(Locale.US, "Restrict noisy overnight background apps (avg -%.2f%%/h idle drain)", rec.primaryMetric ?: 1.5)
        OptimizationRecommendationType.REDUCE_DEEP_DISCHARGES ->
            "Avoid deep discharges below 15% (${(rec.primaryMetric ?: 2.0).toInt()} deep cycles detected)"
        OptimizationRecommendationType.USE_BATTERY_SAVER ->
            String.format(Locale.US, "Use Battery Saver when needed (saves %.0f%%, ~+%.0f min SoT)", rec.primaryMetric ?: 15.0, rec.secondaryMetric ?: 35.0)
        OptimizationRecommendationType.FUEL_GAUGE_CALIBRATION_CHECK ->
            "Recalibrate battery fuel gauge (${(rec.primaryMetric ?: 3.0).toInt()} sudden % jumps detected)"
        OptimizationRecommendationType.FIX_UNSTABLE_CHARGER -> {
            val ripple = rec.primaryMetric ?: 0.0
            val loops = (rec.secondaryMetric ?: 0.0).toInt()
            if (ripple >= 1.0 || loops > 0) {
                String.format(Locale.US, "Inspect or replace unstable charger/USB-C cable (%.0f%% ripple, %d disconnect loops)", ripple, loops)
            } else {
                "Inspect or replace unstable charger/USB-C cable (over-voltage or brownout events detected)"
            }
        }
        OptimizationRecommendationType.AVOID_DEEP_VOLTAGE_DISCHARGE ->
            String.format(Locale.US, "Avoid deep discharges below 10%% / 3.40 V (lowest %.0f mV) to prevent copper dissolution", rec.primaryMetric ?: 3400.0)
        OptimizationRecommendationType.CHECK_SELF_DISCHARGE_SAFETY ->
            String.format(Locale.US, "Inspect battery for abnormal idle self-discharge (%.2f%%/h during deep sleep)", rec.primaryMetric ?: 1.8)
        OptimizationRecommendationType.CHECK_THERMAL_TRAP -> {
            val trapMin = (rec.primaryMetric ?: 0.0).toInt()
            if (trapMin > 0) {
                String.format(Locale.US, "Avoid charging under pillows/blankets or thick insulated cases (%d min external heat trap)", trapMin)
            } else {
                String.format(Locale.US, "Slow post-load battery cooling (%.2f C/min) — remove thick case or ventilate when charging", rec.secondaryMetric ?: 0.15)
            }
        }
        OptimizationRecommendationType.EXCELLENT_CARE_HABITS ->
            "Top-tier battery care habits — thermal, charging, and standby telemetry are healthy"
    }
}
