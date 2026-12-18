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
    val generatedAtMs: Long = System.currentTimeMillis()
)

/**
 * Generates a structured, privacy-safe Markdown diagnostic report covering VoltLog v3.0
 * electrochemical, charging, thermal, display, network, and Doze telemetry — ready to share
 * on forums (Reddit / XDA / Telegram) or save for long-term battery health records.
 */
object BatteryDiagnosticReportGenerator {

    fun generateMarkdown(input: DiagnosticReportInput): String = buildString {
        val dateStr = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(input.generatedAtMs))

        appendLine("# VoltLog Battery Diagnostic Report")
        appendLine("- **Device:** ${input.deviceName} (${input.androidVersion})")
        appendLine("- **App:** VoltLog ${input.appVersion} (100% Offline)")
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
                    rul.stage.name,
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
                    ir.condition.name,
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
                    cal.risk.name,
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
                    vp.fuelGaugeHealth.name,
                    vp.minObservedMv ?: 0,
                    vp.maxObservedMv ?: 0,
                    vp.suddenPercentJumpCount
                )
            )
        }
        input.icaReport?.let { ica ->
            if (ica.peakVoltageMv != null || ica.coulombicBalancePercent != null) {
                val peakStr = ica.peakVoltageMv?.let { "${it / 1000.0}V" } ?: "N/A"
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
                appendLine("${idx + 1}. [${rec.impact.name}] ${rec.type.name}")
            }
        }
    }
}
