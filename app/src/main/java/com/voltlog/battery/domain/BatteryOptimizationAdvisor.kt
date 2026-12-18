package com.voltlog.battery.domain

import com.voltlog.battery.data.model.OptimizationActionTarget
import kotlin.math.roundToInt

enum class RecommendationImpact {
    HIGH,
    MEDIUM,
    LOW
}

enum class OptimizationRecommendationType {
    ENABLE_80_LIMIT,
    AVOID_100_SOAK,
    REDUCE_WIRELESS_HEAT,
    LOWER_DISPLAY_DRAIN,
    SWITCH_5G_TO_4G,
    FIX_OVERNIGHT_WAKELOCKS,
    COOL_CHARGING_HABITS,
    REDUCE_DEEP_DISCHARGES,
    USE_BATTERY_SAVER,
    FUEL_GAUGE_CALIBRATION_CHECK,
    FIX_UNSTABLE_CHARGER,
    AVOID_DEEP_VOLTAGE_DISCHARGE,
    CHECK_SELF_DISCHARGE_SAFETY,
    CHECK_THERMAL_TRAP,
    EXCELLENT_CARE_HABITS
}

data class OptimizationRecommendation(
    val type: OptimizationRecommendationType,
    val impact: RecommendationImpact,
    val target: OptimizationActionTarget,
    val primaryMetric: Double? = null,
    val secondaryMetric: Double? = null
)

data class BatteryOptimizationPlan(
    val careScore: Int, // 0..100 composite battery care & efficiency score
    val recommendations: List<OptimizationRecommendation>,
    val estimatedExtraSotMinutes: Int,
    val estimatedExtraLifespanPercent: Int
)

/**
 * Synthesizes all empirical VoltLog telemetry reports into a single Battery Care Score (0–100)
 * and a prioritized, actionable Optimization Action Plan with estimated SoT & lifespan gains.
 */
object BatteryOptimizationAdvisor {

    fun buildPlan(
        longevityCoach: LongevityCoachReport? = null,
        thermalExposure: ThermalExposureReport? = null,
        calendarAging: CalendarAgingReport? = null,
        socWindow: SocWindowReport? = null,
        trickleSoak: TrickleSoakReport? = null,
        chargingSources: ChargingSourceComparison? = null,
        networkComparison: NetworkDrainComparison? = null,
        displayPower: DisplayPowerReport? = null,
        dozeReport: DozeEfficiencyReport? = null,
        powerSaveRoi: PowerSaveRoiReport? = null,
        voltageProfile: VoltageProfileReport? = null,
        chargerSafety: ChargerSafetyReport? = null,
        copperGuard: CopperDissolutionReport? = null,
        microShort: MicroShortReport? = null,
        thermalTrap: ThermalTrapReport? = null
    ): BatteryOptimizationPlan {
        val recs = mutableListOf<OptimizationRecommendation>()
        var penaltyPoints = 0
        var extraSotMin = 0
        var extraLifespanPct = 0

        // 1. 80% Charge Limit / Longevity compliance
        if (longevityCoach != null && longevityCoach.totalEvaluatedSessions >= 3 && longevityCoach.compliancePercent < 60) {
            penaltyPoints += 16
            extraLifespanPct += 45
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.ENABLE_80_LIMIT,
                    impact = RecommendationImpact.HIGH,
                    target = OptimizationActionTarget.CHARGING_LIMIT,
                    primaryMetric = longevityCoach.compliancePercent.toDouble(),
                    secondaryMetric = longevityCoach.goalCapPercent.toDouble()
                )
            )
        }

        // 2. 100% Overnight Trickle Soak
        if (trickleSoak != null && (trickleSoak.overnightSoakCount >= 1 || trickleSoak.totalSoakDurationMs >= 2L * 3_600_000L)) {
            penaltyPoints += if (trickleSoak.highTempSoakDurationMs >= 30L * 60_000L) 18 else 12
            extraLifespanPct += 25
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.AVOID_100_SOAK,
                    impact = if (trickleSoak.highTempSoakDurationMs >= 30L * 60_000L) RecommendationImpact.HIGH else RecommendationImpact.MEDIUM,
                    target = OptimizationActionTarget.CALCULATOR_LAB,
                    primaryMetric = trickleSoak.totalSoakDurationMs / 3_600_000.0,
                    secondaryMetric = trickleSoak.overnightSoakCount.toDouble()
                )
            )
        }

        // 3. Hot charging / Thermal exposure stress
        if (thermalExposure != null && thermalExposure.sampleCount >= 5 &&
            (thermalExposure.safetyScore < 75 || thermalExposure.hotChargingDurationMs >= 5L * 60_000L)
        ) {
            penaltyPoints += if (thermalExposure.safetyScore < 55) 20 else 12
            extraLifespanPct += 30
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.COOL_CHARGING_HABITS,
                    impact = if (thermalExposure.safetyScore < 55) RecommendationImpact.HIGH else RecommendationImpact.MEDIUM,
                    target = OptimizationActionTarget.NONE,
                    primaryMetric = thermalExposure.peakTempC,
                    secondaryMetric = thermalExposure.safetyScore.toDouble()
                )
            )
        }

        // 4. Wireless charging thermal penalty vs Wired
        if (chargingSources != null && (chargingSources.wirelessTempPenaltyC ?: 0.0) >= 3.0) {
            penaltyPoints += 8
            extraLifespanPct += 15
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.REDUCE_WIRELESS_HEAT,
                    impact = RecommendationImpact.MEDIUM,
                    target = OptimizationActionTarget.NONE,
                    primaryMetric = chargingSources.wirelessTempPenaltyC
                )
            )
        }

        // 5. Display brightness / 120Hz drain
        if (displayPower != null &&
            ((displayPower.highVsLowBrightnessPenaltyPct ?: 0.0) >= 25.0 ||
                (displayPower.highRefreshPenaltyPct ?: 0.0) >= 12.0)
        ) {
            val gainMin = displayPower.estimatedExtraSotMinutesFromLowerDisplay ?: 45
            penaltyPoints += 10
            extraSotMin += gainMin
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.LOWER_DISPLAY_DRAIN,
                    impact = if (gainMin >= 60) RecommendationImpact.HIGH else RecommendationImpact.MEDIUM,
                    target = OptimizationActionTarget.DISPLAY_SETTINGS,
                    primaryMetric = displayPower.highVsLowBrightnessPenaltyPct ?: displayPower.highRefreshPenaltyPct,
                    secondaryMetric = gainMin.toDouble()
                )
            )
        }

        // 6. 5G vs 4G/Wi-Fi radio drain
        val fiveGVsFourG = networkComparison?.fiveGVsFourGDeltaPercent
        val fiveGVsWifi = networkComparison?.fiveGVsWifiDeltaPercent
        if ((fiveGVsFourG != null && fiveGVsFourG >= 18.0) || (fiveGVsWifi != null && fiveGVsWifi >= 35.0)) {
            penaltyPoints += 8
            extraSotMin += 40
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.SWITCH_5G_TO_4G,
                    impact = RecommendationImpact.MEDIUM,
                    target = OptimizationActionTarget.NETWORK_SETTINGS,
                    primaryMetric = fiveGVsFourG ?: fiveGVsWifi
                )
            )
        }

        // 7. Overnight Doze / Wakelock drain
        if (dozeReport != null && dozeReport.idleSessionCount >= 1 &&
            ((dozeReport.avgOvernightDrainPctPerHour ?: 0.0) >= 1.3 || dozeReport.dozeEfficiencyScore < 72)
        ) {
            penaltyPoints += if ((dozeReport.avgOvernightDrainPctPerHour ?: 0.0) >= 2.0) 16 else 10
            extraSotMin += 30
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.FIX_OVERNIGHT_WAKELOCKS,
                    impact = if ((dozeReport.avgOvernightDrainPctPerHour ?: 0.0) >= 2.0) RecommendationImpact.HIGH else RecommendationImpact.MEDIUM,
                    target = OptimizationActionTarget.BATTERY_SETTINGS,
                    primaryMetric = dozeReport.avgOvernightDrainPctPerHour,
                    secondaryMetric = dozeReport.avgDeepSleepPercent
                )
            )
        }

        // 8. Frequent Deep Discharges (<= 15%)
        if (socWindow != null && (socWindow.deepDischargeCount >= 2 || socWindow.deepLowPct >= 12.0)) {
            penaltyPoints += 8
            extraLifespanPct += 15
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.REDUCE_DEEP_DISCHARGES,
                    impact = RecommendationImpact.LOW,
                    target = OptimizationActionTarget.BATTERY_SETTINGS,
                    primaryMetric = socWindow.deepDischargeCount.toDouble()
                )
            )
        }

        // 9. Proven Battery Saver ROI
        if (powerSaveRoi != null && powerSaveRoi.hasComparisonData && (powerSaveRoi.powerSavedPercent ?: 0.0) >= 12.0) {
            val gainMin = powerSaveRoi.extraSotMinutesPerCharge ?: 35
            extraSotMin += gainMin / 2
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.USE_BATTERY_SAVER,
                    impact = RecommendationImpact.LOW,
                    target = OptimizationActionTarget.BATTERY_SETTINGS,
                    primaryMetric = powerSaveRoi.powerSavedPercent,
                    secondaryMetric = gainMin.toDouble()
                )
            )
        }

        // 10. Fuel gauge drift warning
        if (voltageProfile != null && voltageProfile.fuelGaugeHealth == FuelGaugeHealth.RECALIBRATION_RECOMMENDED) {
            penaltyPoints += 6
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.FUEL_GAUGE_CALIBRATION_CHECK,
                    impact = RecommendationImpact.MEDIUM,
                    target = OptimizationActionTarget.NONE,
                    primaryMetric = voltageProfile.suddenPercentJumpCount.toDouble()
                )
            )
        }

        // 11. v4.0 Unstable charger / faulty USB-C cable safety warning
        if (chargerSafety != null &&
            (chargerSafety.grade == ChargerSafetyGrade.D || chargerSafety.grade == ChargerSafetyGrade.F)
        ) {
            penaltyPoints += 14
            extraLifespanPct += 20
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.FIX_UNSTABLE_CHARGER,
                    impact = RecommendationImpact.HIGH,
                    target = OptimizationActionTarget.SAFETY_TAB,
                    primaryMetric = chargerSafety.ccCurrentRipplePercent,
                    secondaryMetric = chargerSafety.disconnectLoopCount.toDouble()
                )
            )
        }

        // 12. v4.0 Deep-discharge copper dissolution warning
        if (copperGuard != null &&
            (copperGuard.risk == CopperDissolutionRisk.HIGH || copperGuard.risk == CopperDissolutionRisk.MODERATE)
        ) {
            penaltyPoints += if (copperGuard.risk == CopperDissolutionRisk.HIGH) 14 else 8
            extraLifespanPct += 18
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.AVOID_DEEP_VOLTAGE_DISCHARGE,
                    impact = if (copperGuard.risk == CopperDissolutionRisk.HIGH) RecommendationImpact.HIGH else RecommendationImpact.MEDIUM,
                    target = OptimizationActionTarget.SAFETY_TAB,
                    primaryMetric = copperGuard.lowestVoltageMv?.toDouble(),
                    secondaryMetric = copperGuard.deepBelow10PctSessions.toDouble()
                )
            )
        }

        // 13. v4.0 Suspected internal self-discharge / micro-short check
        if (microShort != null && microShort.risk == MicroShortRisk.SUSPECTED_SELF_DISCHARGE) {
            penaltyPoints += 16
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.CHECK_SELF_DISCHARGE_SAFETY,
                    impact = RecommendationImpact.HIGH,
                    target = OptimizationActionTarget.SAFETY_TAB,
                    primaryMetric = microShort.medianHighSleepDrainPctPerHour
                )
            )
        }

        // 14. v4.0 External thermal trap / pillow charging risk
        if (thermalTrap != null &&
            (thermalTrap.status == ThermalDissipationStatus.EXTERNAL_HEAT_TRAP ||
                thermalTrap.status == ThermalDissipationStatus.INSULATED_SLOW_COOLING)
        ) {
            penaltyPoints += 10
            extraLifespanPct += 12
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.CHECK_THERMAL_TRAP,
                    impact = RecommendationImpact.MEDIUM,
                    target = OptimizationActionTarget.SAFETY_TAB,
                    primaryMetric = thermalTrap.externalHeatTrapMinutes.toDouble(),
                    secondaryMetric = thermalTrap.avgCoolingRateCPerMin
                )
            )
        }

        // Calendar aging SEI bonus penalty if high even without explicit soak sessions
        if (calendarAging != null && calendarAging.sampleCount >= 5 && calendarAging.risk == CalendarAgingRisk.HIGH) {
            penaltyPoints += 8
        }

        val careScore = (100 - penaltyPoints).coerceIn(15, 100)

        if (recs.isEmpty()) {
            recs.add(
                OptimizationRecommendation(
                    type = OptimizationRecommendationType.EXCELLENT_CARE_HABITS,
                    impact = RecommendationImpact.LOW,
                    target = OptimizationActionTarget.NONE,
                    primaryMetric = careScore.toDouble()
                )
            )
        }

        return BatteryOptimizationPlan(
            careScore = careScore,
            recommendations = recs.sortedBy { it.impact.ordinal },
            estimatedExtraSotMinutes = extraSotMin.coerceIn(0, 360),
            estimatedExtraLifespanPercent = extraLifespanPct.coerceIn(0, 180)
        )
    }
}
