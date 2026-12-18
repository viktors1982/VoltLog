package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.abs
import kotlin.math.roundToInt

// =================================================================================================
// Feature #14: Daily Energy Budget & Bedtime Pace Tracker ("Will My Battery Last Until Bedtime?")
// Research: PowerLine / GSam / r/androidapps pacing budget
// =================================================================================================

enum class DailyBudgetStatus {
    CHARGING,
    ON_TRACK,
    TIGHT,
    OVER_BUDGET
}

data class DailyBatteryBudget(
    val status: DailyBudgetStatus,
    val targetHour: Int,
    val reserveFloorPercent: Int,
    val hoursRemainingToTarget: Double,
    val safeBudgetPctPerHour: Double,
    val safeBudgetMa: Int,
    val currentBurnPctPerHour: Double,
    val projectedLevelAtTarget: Int,
    val reductionNeededPctPerHour: Double
)

object DailyBudgetTracker {

    const val DEFAULT_RESERVE_FLOOR_PCT = 20

    fun compute(
        currentLevelPercent: Int,
        isPluggedOrCharging: Boolean,
        designCapacityMah: Int,
        currentMinuteOfDay: Int,
        targetBedtimeHour: Int = 23,
        reserveFloorPercent: Int = DEFAULT_RESERVE_FLOOR_PCT,
        observedBurnPctPerHour: Double? = null
    ): DailyBatteryBudget {
        val level = currentLevelPercent.coerceIn(0, 100)
        val safeTargetHour = targetBedtimeHour.coerceIn(18, 23)
        val safeReserve = reserveFloorPercent.coerceIn(5, 40)
        val safeNowMin = currentMinuteOfDay.coerceIn(0, 23 * 60 + 59)
        val targetMin = safeTargetHour * 60

        val remainingMinutes = if (targetMin > safeNowMin) {
            targetMin - safeNowMin
        } else {
            // Past target bedtime -> compute budget until tomorrow's target bedtime (min 1h)
            (24 * 60 - safeNowMin) + targetMin
        }.coerceAtLeast(30)
        val hoursLeft = remainingMinutes / 60.0

        val spendablePct = (level - safeReserve).coerceAtLeast(0).toDouble()
        val safeBudgetPctPerHr = (spendablePct / hoursLeft).coerceIn(0.0, 100.0)
        val safeBudgetMa = ((safeBudgetPctPerHr / 100.0) * designCapacityMah.coerceAtLeast(500)).roundToInt()

        val burnRate = observedBurnPctPerHour?.takeIf { it.isFinite() && it >= 0.1 }?.coerceAtMost(60.0) ?: 5.5
        val projected = (level - burnRate * hoursLeft).roundToInt().coerceIn(0, 100)
        val reductionNeeded = (burnRate - safeBudgetPctPerHr).coerceAtLeast(0.0)

        val status = when {
            isPluggedOrCharging -> DailyBudgetStatus.CHARGING
            projected >= safeReserve + 5 -> DailyBudgetStatus.ON_TRACK
            projected >= safeReserve - 5 -> DailyBudgetStatus.TIGHT
            else -> DailyBudgetStatus.OVER_BUDGET
        }

        return DailyBatteryBudget(
            status = status,
            targetHour = safeTargetHour,
            reserveFloorPercent = safeReserve,
            hoursRemainingToTarget = hoursLeft,
            safeBudgetPctPerHour = safeBudgetPctPerHr,
            safeBudgetMa = safeBudgetMa,
            currentBurnPctPerHour = burnRate,
            projectedLevelAtTarget = projected,
            reductionNeededPctPerHour = reductionNeeded
        )
    }
}

// =================================================================================================
// Feature #15: Adaptive Smart-Charging Target & Thermal Cooling-Break Advisor
// Research: Battery University BU-808 + Pixel Adaptive Charging + EV thermal preconditioning
// =================================================================================================

data class AdaptiveChargeTargetAdvice(
    val recommendedCapPercent: Int, // 75, 80, 85, or 90
    val avgDailyUsagePercent: Double?,
    val peakDailyUsagePercent: Double?,
    val estimatedWearSavingsPercent: Int,
    val coolingBreakRecommended: Boolean,
    val coolingBreakMinutes: Int,
    val currentTempC: Double?
)

object SmartChargeTargetAdvisor {

    fun advise(
        weeklyBreakdown: WeeklyBatteryBreakdown?,
        measuredHealthPercent: Double?,
        liveReading: LiveBatteryReading?
    ): AdaptiveChargeTargetAdvice {
        val activeDays = weeklyBreakdown?.days?.filter { it.dischargeUsedPercent > 5 } ?: emptyList()
        val avgDaily = activeDays.takeIf { it.isNotEmpty() }?.map { it.dischargeUsedPercent.toDouble() }?.average()
        val peakDaily = activeDays.maxOfOrNull { it.dischargeUsedPercent.toDouble() }

        val healthFactor = if (measuredHealthPercent != null && measuredHealthPercent < 85.0) 5 else 0

        // Choose optimal cap so user keeps >= 20% buffer above typical daily usage while minimizing voltage stress
        val rawCap = when {
            avgDaily == null -> 80
            avgDaily <= 42.0 && (peakDaily ?: 0.0) <= 60.0 -> 75 + healthFactor
            avgDaily <= 58.0 -> 80 + healthFactor
            avgDaily <= 72.0 -> 85
            else -> 90
        }
        val recommendedCap = when {
            rawCap <= 77 -> 75
            rawCap <= 82 -> 80
            rawCap <= 87 -> 85
            else -> 90
        }

        val wearSavingsPct = when (recommendedCap) {
            75 -> 75
            80 -> 68
            85 -> 52
            else -> 32
        }

        val tempC = liveReading?.temperatureC?.takeIf { it.isFinite() }
        val isChargingHot = liveReading != null &&
            liveReading.mode == SessionMode.CHARGING &&
            tempC != null && tempC >= 38.0

        // Estimate minutes needed to cool to ~33 °C assuming ~0.6 °C/min passive cooling
        val coolingMins = if (isChargingHot && tempC != null) {
            (((tempC - 33.0) / 0.6).roundToInt()).coerceIn(5, 20)
        } else {
            0
        }

        return AdaptiveChargeTargetAdvice(
            recommendedCapPercent = recommendedCap,
            avgDailyUsagePercent = avgDaily,
            peakDailyUsagePercent = peakDaily,
            estimatedWearSavingsPercent = wearSavingsPct,
            coolingBreakRecommended = isChargingHot,
            coolingBreakMinutes = coolingMins,
            currentTempC = tempC
        )
    }
}

// =================================================================================================
// Feature #17: Interactive Power-Saving What-If Optimizer ("Gain +X Hours SoT")
// Research: ACM MobiSys / IEEE display, OLED dark-mode, 5G modem, refresh-rate & Doze studies
// =================================================================================================

data class PowerSavingOptions(
    val limitRefresh60Hz: Boolean = false,
    val lowerBrightness30Pct: Boolean = false,
    val prefer4gOver5g: Boolean = false,
    val useOledPureBlack: Boolean = false,
    val enableBatterySaver: Boolean = false,
    val restrictOvernightWakelocks: Boolean = false
)

data class PowerSavingSimulationResult(
    val baselineSotMinutes: Int,
    val projectedSotMinutes: Int,
    val extraSotMinutes: Int,
    val totalDrainReductionPercent: Double,
    val dailyMahSaved: Int,
    val annualWearCyclesSaved: Double
)

object PowerSavingSimulator {

    fun simulate(
        options: PowerSavingOptions,
        designCapacityMah: Int,
        baselineActiveDrainPctPerHour: Double = 12.5,
        measuredRefreshPenaltyPct: Double? = null,
        measuredBrightnessPenaltyPct: Double? = null,
        measured5gPenaltyPct: Double? = null,
        measuredBatterySaverPct: Double? = null,
        measuredOvernightExcessPctPerHour: Double? = null
    ): PowerSavingSimulationResult {
        val safeBaselineRate = baselineActiveDrainPctPerHour.coerceIn(4.0, 35.0)
        val safeDesignMah = designCapacityMah.coerceAtLeast(500)

        // Convert measured "penalty" (e.g., +20% more draw on 120Hz) into fractional reduction (1 - 1/1.20)
        var remainingFactor = 1.0
        if (options.limitRefresh60Hz) {
            val save = measuredRefreshPenaltyPct?.takeIf { it in 4.0..45.0 }
                ?.let { it / (100.0 + it) }
                ?: 0.12 // ACM MobiSys 120Hz -> 60Hz typical saving
            remainingFactor *= (1.0 - save)
        }
        if (options.lowerBrightness30Pct) {
            val save = measuredBrightnessPenaltyPct?.takeIf { it in 5.0..60.0 }
                ?.let { (it / (100.0 + it)) * 0.6 }
                ?: 0.15 // Display brightness reduction
            remainingFactor *= (1.0 - save)
        }
        if (options.prefer4gOver5g) {
            val save = measured5gPenaltyPct?.takeIf { it in 5.0..65.0 }
                ?.let { (it / (100.0 + it)) * 0.7 }
                ?: 0.14 // 5G -> 4G modem power saving
            remainingFactor *= (1.0 - save)
        }
        if (options.useOledPureBlack) {
            remainingFactor *= (1.0 - 0.11) // MobiSys OLED true-black UI saving
        }
        if (options.enableBatterySaver) {
            val save = measuredBatterySaverPct?.takeIf { it in 5.0..45.0 }
                ?.div(100.0)
                ?: 0.16
            remainingFactor *= (1.0 - save)
        }

        // Prevent unrealistic >60% compound reduction
        remainingFactor = remainingFactor.coerceIn(0.40, 1.0)
        val totalReductionPct = (1.0 - remainingFactor) * 100.0

        // Assume usable cycle span of 80% (e.g. 95% -> 15% or 80% -> 0%) for SoT comparison
        val usableSpanPct = 80.0
        val overnightSavedPct = if (options.restrictOvernightWakelocks) {
            val excessPerHr = measuredOvernightExcessPctPerHour?.coerceIn(0.2, 4.0) ?: 0.8
            (excessPerHr * 7.0).coerceIn(1.5, 18.0)
        } else {
            0.0
        }

        val baselineSotHours = usableSpanPct / safeBaselineRate
        val newRate = safeBaselineRate * remainingFactor
        val projectedSotHours = ((usableSpanPct + overnightSavedPct) / newRate).coerceAtMost(28.0)

        val baseMin = (baselineSotHours * 60.0).roundToInt()
        val projMin = (projectedSotHours * 60.0).roundToInt().coerceAtLeast(baseMin)
        val extraMin = (projMin - baseMin).coerceAtLeast(0)

        val dailyActiveSavedPct = (usableSpanPct * 0.65) * (1.0 - remainingFactor) + overnightSavedPct
        val dailyMahSaved = ((dailyActiveSavedPct / 100.0) * safeDesignMah).roundToInt()
        val annualWearSaved = (dailyActiveSavedPct / 100.0) * 365.0 * 0.65

        return PowerSavingSimulationResult(
            baselineSotMinutes = baseMin,
            projectedSotMinutes = projMin,
            extraSotMinutes = extraMin,
            totalDrainReductionPercent = totalReductionPct,
            dailyMahSaved = dailyMahSaved,
            annualWearCyclesSaved = annualWearSaved
        )
    }
}

// =================================================================================================
// Feature #18: Grid-to-Battery Charging Efficiency & CO2 Carbon Footprint Tracker
// Research: USB-PD PPS (~86%) vs Wireless Qi/Qi2 (~68%) conversion loss & EU/EPA grid CO2
// =================================================================================================

data class ChargingEfficiencyReport(
    val batteryEnergyStoredWh: Double,
    val estimatedWallEnergyWh: Double,
    val wastedHeatEnergyWh: Double,
    val weightedEfficiencyPercent: Double,
    val periodCo2Grams: Double,
    val projectedAnnualCo2Kg: Double,
    val wirelessSharePercent: Double,
    val potentialAnnualSavingsKwhIfWired: Double,
    val potentialAnnualCo2SavedGramsIfWired: Double,
    val sessionCount: Int
)

object ChargingEfficiencyAndCarbonAnalyzer {

    private const val NOMINAL_CELL_V = 3.88
    private const val GRID_CO2_GRAMS_PER_KWH = 300.0 // EU/OECD blended average

    fun efficiencyForPlug(plugType: PlugType): Double = when (plugType) {
        PlugType.AC -> 0.86
        PlugType.USB -> 0.80
        PlugType.DOCK -> 0.82
        PlugType.WIRELESS -> 0.68
        else -> 0.84
    }

    fun analyze(
        sessions: List<BatterySessionEntity>,
        designCapacityMah: Int,
        windowDays: Double = 7.0
    ): ChargingEfficiencyReport {
        val charging = sessions.filter { it.mode == SessionMode.CHARGING && it.endLevel > it.startLevel }
        if (charging.isEmpty()) {
            return ChargingEfficiencyReport(
                batteryEnergyStoredWh = 0.0,
                estimatedWallEnergyWh = 0.0,
                wastedHeatEnergyWh = 0.0,
                weightedEfficiencyPercent = 0.0,
                periodCo2Grams = 0.0,
                projectedAnnualCo2Kg = 0.0,
                wirelessSharePercent = 0.0,
                potentialAnnualSavingsKwhIfWired = 0.0,
                potentialAnnualCo2SavedGramsIfWired = 0.0,
                sessionCount = 0
            )
        }

        var storedWh = 0.0
        var wallWh = 0.0
        var wirelessStoredWh = 0.0

        for (s in charging) {
            val metrics = BatteryAnalyticsEngine.computeSessionMetrics(s, designCapacityMah)
            val deltaMah = (metrics.chargeDeltaMah ?: ((s.endLevel - s.startLevel) / 100.0 * designCapacityMah))
                .coerceAtLeast(0.0)
            val avgV = if (s.minVoltageMv in 3_000..4_600 && s.maxVoltageMv in 3_000..4_600) {
                (s.minVoltageMv + s.maxVoltageMv) / 2000.0
            } else {
                NOMINAL_CELL_V
            }
            val cellWh = (deltaMah / 1000.0) * avgV
            val eff = efficiencyForPlug(s.plugType)
            storedWh += cellWh
            wallWh += cellWh / eff
            if (s.plugType == PlugType.WIRELESS) {
                wirelessStoredWh += cellWh
            }
        }

        val wastedWh = (wallWh - storedWh).coerceAtLeast(0.0)
        val weightedEffPct = if (wallWh > 0.0) (storedWh / wallWh) * 100.0 else 0.0
        val periodCo2Grams = (wallWh / 1000.0) * GRID_CO2_GRAMS_PER_KWH

        val safeDays = windowDays.coerceIn(1.0, 365.0)
        val annualScale = 365.0 / safeDays
        val annualCo2Kg = (periodCo2Grams * annualScale) / 1000.0

        val wirelessSharePct = if (storedWh > 0.0) (wirelessStoredWh / storedWh) * 100.0 else 0.0
        val wirelessWallWh = wirelessStoredWh / efficiencyForPlug(PlugType.WIRELESS)
        val equivalentWiredWallWh = wirelessStoredWh / efficiencyForPlug(PlugType.AC)
        val periodSavedWh = (wirelessWallWh - equivalentWiredWallWh).coerceAtLeast(0.0)
        val annualSavedKwh = (periodSavedWh * annualScale) / 1000.0
        val annualSavedCo2G = annualSavedKwh * GRID_CO2_GRAMS_PER_KWH

        return ChargingEfficiencyReport(
            batteryEnergyStoredWh = storedWh,
            estimatedWallEnergyWh = wallWh,
            wastedHeatEnergyWh = wastedWh,
            weightedEfficiencyPercent = weightedEffPct,
            periodCo2Grams = periodCo2Grams,
            projectedAnnualCo2Kg = annualCo2Kg,
            wirelessSharePercent = wirelessSharePct,
            potentialAnnualSavingsKwhIfWired = annualSavedKwh,
            potentialAnnualCo2SavedGramsIfWired = annualSavedCo2G,
            sessionCount = charging.size
        )
    }
}
