package com.voltlog.battery.domain

import kotlin.math.pow
import kotlin.math.roundToInt

// =================================================================================================
// Feature #19: Interactive "What-If" Lifespan & Long-Term Storage Strategy Lab
// =================================================================================================

data class LifespanSimulationResult(
    val minSocPercent: Int,
    val maxSocPercent: Int,
    val avgTempC: Double,
    val dailyEnergyCycles: Double,
    val totalEquivalentCyclesTo80: Int,
    val yearsTo80Health: Double,
    val baselineYearsFull0To100: Double,
    val lifespanMultiplierVsFull: Double,
    val lifetimeEnergyDeliveredKwh: Double
)

data class StorageChargeAdvice(
    val recommendedMinSoc: Int,
    val recommendedMaxSoc: Int,
    val recommendedMaxTempC: Int,
    val estimatedMonthlySelfDischargePct: Double,
    val estimatedMonthsBeforeTopUp: Int
)

/**
 * Interactive electrochemical lifespan simulator based on Battery University BU-808 cycle-wear
 * tables combined with Arrhenius calendar aging kinetics, plus long-term storage calculator.
 */
object LifespanProjectionEngine {

    private const val NOMINAL_FULL_CYCLES_AT_25C = 900.0
    private const val NOMINAL_CELL_VOLTAGE = 3.85

    fun simulate(
        minSocPercent: Int,
        maxSocPercent: Int,
        avgTempC: Double,
        dailyEnergyCycles: Double,
        designCapacityMah: Int
    ): LifespanSimulationResult {
        val safeMin = minSocPercent.coerceIn(0, 75)
        val safeMax = maxSocPercent.coerceIn((safeMin + 10).coerceAtMost(100), 100)
        val safeTemp = avgTempC.coerceIn(10.0, 50.0)
        val safeDaily = dailyEnergyCycles.coerceIn(0.1, 3.0)
        val capMah = designCapacityMah.coerceIn(500, 25_000)

        val customYears = computeYearsTo80(safeMin, safeMax, safeTemp, safeDaily)
        val baselineYears = computeYearsTo80(0, 100, safeTemp, safeDaily)
        val multiplier = if (baselineYears > 0.05) (customYears / baselineYears).coerceIn(0.4, 5.0) else 1.0

        val totalCycles = (customYears * 365.25 * safeDaily).roundToInt().coerceIn(50, 8000)
        val packKwh = (capMah / 1000.0 * NOMINAL_CELL_VOLTAGE) / 1000.0
        // Average capacity over 100% -> 80% life is ~90% of nominal
        val lifetimeKwh = totalCycles * packKwh * 0.90

        return LifespanSimulationResult(
            minSocPercent = safeMin,
            maxSocPercent = safeMax,
            avgTempC = safeTemp,
            dailyEnergyCycles = safeDaily,
            totalEquivalentCyclesTo80 = totalCycles,
            yearsTo80Health = customYears,
            baselineYearsFull0To100 = baselineYears,
            lifespanMultiplierVsFull = multiplier,
            lifetimeEnergyDeliveredKwh = lifetimeKwh
        )
    }

    fun storageAdvice(storageTempC: Double = 20.0): StorageChargeAdvice {
        val safeT = storageTempC.coerceIn(5.0, 45.0)
        val monthlySelfDischarge = when {
            safeT <= 15.0 -> 1.5
            safeT <= 25.0 -> 2.5
            safeT <= 35.0 -> 4.5
            else -> 7.0
        }
        // Safe top-up before dropping from 50% down to ~25%
        val monthsBeforeTopUp = (25.0 / monthlySelfDischarge).roundToInt().coerceIn(2, 18)
        return StorageChargeAdvice(
            recommendedMinSoc = 45,
            recommendedMaxSoc = 55,
            recommendedMaxTempC = 20,
            estimatedMonthlySelfDischargePct = monthlySelfDischarge,
            estimatedMonthsBeforeTopUp = monthsBeforeTopUp
        )
    }

    private fun computeYearsTo80(
        minSoc: Int,
        maxSoc: Int,
        avgTempC: Double,
        dailyEnergyCycles: Double
    ): Double {
        val spanFraction = ((maxSoc - minSoc) / 100.0).coerceAtLeast(0.10)
        // Wear per unit of energy throughput (lower is dramatically better for 20-80% vs 0-100%)
        val wearPerSweep = BatteryHealthEstimator.estimateSessionWearCycles(minSoc, maxSoc)
        val wearPerFullEquivalentCycle = (wearPerSweep / spanFraction).coerceIn(0.22, 1.40)

        val arrhenius = CalendarAgingAnalyzer.arrheniusFactor(avgTempC)
        val cycleThermalFactor = arrhenius.pow(0.65).coerceIn(0.65, 3.0)

        // Annual cycle fade (% SoH/yr)
        val annualCycleFadePct = (dailyEnergyCycles * 365.25 * wearPerFullEquivalentCycle * cycleThermalFactor) /
            NOMINAL_FULL_CYCLES_AT_25C * 20.0

        // Annual calendar fade (% SoH/yr) at average SoC of this strategy
        val meanSoc = (minSoc + maxSoc) / 2.0
        val annualCalendarFadePct = 2.0 * arrhenius * CalendarAgingAnalyzer.socPotentialFactor(meanSoc)

        val totalAnnualFadePct = (annualCycleFadePct + annualCalendarFadePct).coerceAtLeast(1.2)
        return (20.0 / totalAnnualFadePct).coerceIn(0.4, 14.0)
    }
}

// =================================================================================================
// Feature #20: Smart Overnight Charging Window & Thermal-Safe Charger Planner
// =================================================================================================

data class SmartChargePlan(
    val startLevelPercent: Int,
    val targetLevelPercent: Int,
    val chargeDurationMinutes: Long,
    val idealPlugInMinuteOfDay: Int,     // 0..1439
    val wakeUpMinuteOfDay: Int,          // 0..1439
    val soakAvoidedMinutes: Long,        // minutes of 100%/high-SoC soak saved vs plugging in right now
    val recommendedCoolChargerWatts: Int,
    val needsImmediatePlugIn: Boolean
)

/**
 * Calculates the ideal delayed plug-in time before the user's alarm / wake-up time so the phone
 * finishes charging right before waking up — preventing hours of overnight high-voltage soak —
 * and recommends a thermal-safe wattage ceiling when there is plenty of overnight time.
 */
object SmartChargePlanner {

    private const val BUFFER_BEFORE_WAKE_MINUTES = 10L
    private const val MINUTES_PER_DAY = 24 * 60

    fun plan(
        currentLevelPercent: Int,
        targetLevelPercent: Int,
        currentMinuteOfDay: Int,
        wakeUpMinuteOfDay: Int,
        chargerWatts: Double,
        designCapacityMah: Int
    ): SmartChargePlan {
        val safeStart = currentLevelPercent.coerceIn(0, 99)
        val safeTarget = targetLevelPercent.coerceIn((safeStart + 1).coerceAtMost(100), 100)
        val safeNow = ((currentMinuteOfDay % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY
        val safeWake = ((wakeUpMinuteOfDay % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY

        val sim = BatteryRuntimeSimulator.simulateCharge(
            startLevelPercent = safeStart,
            targetLevelPercent = safeTarget,
            designCapacityMah = designCapacityMah,
            chargerWatts = chargerWatts.coerceIn(5.0, 120.0)
        )
        val chargeMin = sim.estimatedMinutes.coerceAtLeast(5L)

        // Minutes from now until wake-up (wraps over midnight)
        val minutesUntilWake = ((safeWake - safeNow + MINUTES_PER_DAY) % MINUTES_PER_DAY).let {
            if (it == 0) MINUTES_PER_DAY else it
        }.toLong()

        val totalLeadMin = chargeMin + BUFFER_BEFORE_WAKE_MINUTES
        val needsImmediate = minutesUntilWake <= totalLeadMin
        val soakAvoided = (minutesUntilWake - totalLeadMin).coerceAtLeast(0L)

        val idealPlugIn = if (needsImmediate) {
            safeNow
        } else {
            val raw = (safeWake - totalLeadMin.toInt()) % MINUTES_PER_DAY
            (raw + MINUTES_PER_DAY) % MINUTES_PER_DAY
        }

        // Pick the coolest charger wattage tier that still reaches targetLevelPercent before wake-up
        // (keeping cell temperature near ambient <32°C when overnight headroom permits).
        val coolTiers = listOf(10, 15, 20, 30, 45)
        val recommendedWatts = coolTiers.firstOrNull { watts ->
            val candidateMin = BatteryRuntimeSimulator.simulateCharge(
                startLevelPercent = safeStart,
                targetLevelPercent = safeTarget,
                designCapacityMah = designCapacityMah,
                chargerWatts = watts.toDouble()
            ).estimatedMinutes.coerceAtLeast(5L)
            (candidateMin + BUFFER_BEFORE_WAKE_MINUTES) <= minutesUntilWake
        } ?: chargerWatts.roundToInt().coerceIn(20, 65)

        return SmartChargePlan(
            startLevelPercent = safeStart,
            targetLevelPercent = safeTarget,
            chargeDurationMinutes = chargeMin,
            idealPlugInMinuteOfDay = idealPlugIn,
            wakeUpMinuteOfDay = safeWake,
            soakAvoidedMinutes = soakAvoided,
            recommendedCoolChargerWatts = recommendedWatts,
            needsImmediatePlugIn = needsImmediate
        )
    }

    fun formatMinuteOfDay(minuteOfDay: Int): String {
        val m = ((minuteOfDay % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY
        return String.format(java.util.Locale.US, "%02d:%02d", m / 60, m % 60)
    }
}
