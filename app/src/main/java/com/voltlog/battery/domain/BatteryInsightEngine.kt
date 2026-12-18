package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.abs

enum class InsightSeverity {
    POSITIVE,
    INFO,
    WARNING,
    CRITICAL
}

enum class BatteryInsightType {
    OVERNIGHT_VAMPIRE_DRAIN,
    ACTIVE_DRAIN_SPIKE,
    HOT_CHARGING_STRESS,
    SLOW_AC_CABLE_DETECTED,
    HIGH_WEAR_HABIT,
    HEALTHY_STREAK
}

data class BatteryInsight(
    val type: BatteryInsightType,
    val severity: InsightSeverity,
    val primaryValue: Double? = null,
    val secondaryValue: Double? = null
)

/**
 * Automated anomaly & battery health advisor. Inspects recent sessions, overnight standby,
 * thermal exposure, and charging patterns to surface concise, non-spammy insights.
 */
object BatteryInsightEngine {

    private const val ONE_DAY_MS = 24L * 3_600_000L
    private const val SEVEN_DAYS_MS = 7L * ONE_DAY_MS

    fun analyze(
        sessions: List<BatterySessionEntity>,
        designCapacityMah: Int,
        overnightScorecard: OvernightScorecard? = null,
        thermalReport: ThermalExposureReport? = null,
        nowMs: Long = System.currentTimeMillis()
    ): List<BatteryInsight> {
        val insights = mutableListOf<BatteryInsight>()

        // 1. Overnight Vampire Drain
        if (overnightScorecard != null &&
            (overnightScorecard.drainPercentPerHour >= 1.5 || overnightScorecard.hasWakelockWarning)
        ) {
            insights.add(
                BatteryInsight(
                    type = BatteryInsightType.OVERNIGHT_VAMPIRE_DRAIN,
                    severity = if (overnightScorecard.drainPercentPerHour >= 2.5) {
                        InsightSeverity.CRITICAL
                    } else {
                        InsightSeverity.WARNING
                    },
                    primaryValue = overnightScorecard.drainPercentPerHour,
                    secondaryValue = overnightScorecard.deepSleepPercent
                )
            )
        }

        // 2. Active Drain Spike (last 24h vs 7d baseline)
        val activeSessions = sessions.filter { it.mode == SessionMode.DISCHARGING_ACTIVE }
        if (activeSessions.size >= 3) {
            val recent24h = BatteryAnalyticsEngine.summarizeSessions(
                sessions = activeSessions,
                designCapacityMah = designCapacityMah,
                windowStartMs = nowMs - ONE_DAY_MS,
                windowEndMs = nowMs
            ).discharge
            val baseline7d = BatteryAnalyticsEngine.summarizeSessions(
                sessions = activeSessions,
                designCapacityMah = designCapacityMah,
                windowStartMs = nowMs - SEVEN_DAYS_MS,
                windowEndMs = nowMs - ONE_DAY_MS
            ).discharge

            val recentRate = recent24h.weightedRatePercentPerHour?.let { abs(it) }
            val baseRate = baseline7d.weightedRatePercentPerHour?.let { abs(it) }
            if (recentRate != null && baseRate != null &&
                recent24h.totalDurationMs >= 30L * 60_000L &&
                baseline7d.totalDurationMs >= 60L * 60_000L &&
                baseRate >= 2.0 &&
                recentRate >= baseRate * 1.35
            ) {
                val increasePct = ((recentRate - baseRate) / baseRate) * 100.0
                insights.add(
                    BatteryInsight(
                        type = BatteryInsightType.ACTIVE_DRAIN_SPIKE,
                        severity = if (increasePct >= 60.0) InsightSeverity.CRITICAL else InsightSeverity.WARNING,
                        primaryValue = recentRate,
                        secondaryValue = increasePct
                    )
                )
            }
        }

        // 3. Hot Charging Stress
        val recentCharging = sessions.filter {
            it.mode == SessionMode.CHARGING && it.endTimeMs >= nowMs - SEVEN_DAYS_MS
        }
        val hotChargeSessions = recentCharging.filter { it.maxTempC >= 40.0 }
        val peakHotChargeC = hotChargeSessions.maxOfOrNull { it.maxTempC }
        if (hotChargeSessions.isNotEmpty() || (thermalReport != null && thermalReport.hotChargingDurationMs >= 5L * 60_000L)) {
            val peakHotC = peakHotChargeC ?: thermalReport?.peakTempC
            insights.add(
                BatteryInsight(
                    type = BatteryInsightType.HOT_CHARGING_STRESS,
                    severity = if ((peakHotC ?: 0.0) >= 43.0) InsightSeverity.CRITICAL else InsightSeverity.WARNING,
                    primaryValue = peakHotC,
                    secondaryValue = hotChargeSessions.size.toDouble()
                )
            )
        }

        // 4. Slow AC Charger / Cable Bottleneck (pick most recent qualifying session)
        val slowAcSession = recentCharging
            .filter { s ->
                s.plugType == PlugType.AC &&
                    s.startLevel < 70 &&
                    s.endLevel <= 80 &&
                    (s.endTimeMs - s.startTimeMs) >= 5L * 60_000L &&
                    s.powerSampleCount > 0 &&
                    s.avgPowerW in 0.5..5.5 &&
                    s.maxTempC < 40.0
            }
            .maxByOrNull { it.endTimeMs }
        if (slowAcSession != null) {
            insights.add(
                BatteryInsight(
                    type = BatteryInsightType.SLOW_AC_CABLE_DETECTED,
                    severity = InsightSeverity.INFO,
                    primaryValue = slowAcSession.avgPowerW
                )
            )
        }

        // 5. Frequent 100% Full Top-Offs (high cathode stress)
        val significantCharges = recentCharging.filter { !it.isActive && (it.endLevel - it.startLevel) >= 15 }
        val fullTopOffs = significantCharges.count { it.endLevel >= 98 }
        if (significantCharges.size >= 3 && fullTopOffs * 100 / significantCharges.size >= 70) {
            insights.add(
                BatteryInsight(
                    type = BatteryInsightType.HIGH_WEAR_HABIT,
                    severity = InsightSeverity.INFO,
                    primaryValue = fullTopOffs.toDouble(),
                    secondaryValue = significantCharges.size.toDouble()
                )
            )
        }

        // 6. Positive streak when no warnings/critical issues exist and user has real logged data
        val hasWarnings = insights.any { it.severity == InsightSeverity.WARNING || it.severity == InsightSeverity.CRITICAL }
        if (!hasWarnings && (sessions.isNotEmpty() || overnightScorecard != null)) {
            insights.add(
                BatteryInsight(
                    type = BatteryInsightType.HEALTHY_STREAK,
                    severity = InsightSeverity.POSITIVE,
                    primaryValue = thermalReport?.takeIf { it.sampleCount > 0 }?.safetyScore?.toDouble()
                )
            )
        }

        return insights.sortedByDescending { it.severity.ordinal }
    }
}
