package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

// =================================================================================================
// Feature #1: Electrochemical Calendar Aging & SEI Growth Index (Arrhenius + High-SoC Synergy)
// =================================================================================================

enum class CalendarAgingRisk {
    OPTIMAL,    // <= 1.35x baseline
    MODERATE,   // 1.35x .. 2.2x
    ELEVATED,   // 2.2x .. 3.5x
    HIGH        // > 3.5x (prolonged >=85% SoC + heat)
}

data class CalendarAgingReport(
    val totalDurationMs: Long,
    val highSocDurationMs: Long,       // >= 85% SoC
    val hotHighSocDurationMs: Long,    // >= 85% SoC AND >= 35 °C (synergistic SEI accelerator)
    val meanSocPercent: Double?,
    val meanArrheniusFactor: Double,   // relative to 25 °C (1.0x)
    val seiStressMultiplier: Double,   // combined Arrhenius * SoC thermodynamic factor (1.0x..8.0x)
    val estimatedAnnualFadePct: Double,// calendar capacity fade %/yr under observed conditions
    val risk: CalendarAgingRisk,
    val sampleCount: Int
) {
    val highSocPercent: Double
        get() = if (totalDurationMs > 0L) (highSocDurationMs * 100.0 / totalDurationMs).coerceIn(0.0, 100.0) else 0.0
}

/**
 * Quantifies calendar aging (Solid Electrolyte Interphase / SEI layer growth & Loss of Lithium
 * Inventory) using the Arrhenius kinetic relationship coupled with anode-potential SoC stress:
 *   k_SEI(T, SoC) = exp((Ea / R) * (1/T_ref - 1/T)) * f(SoC)
 * Reference baseline: 25 °C (298.15 K) and 50% SoC (~2.0% nominal calendar fade per year).
 */
object CalendarAgingAnalyzer {

    private const val GAS_CONSTANT_J = 8.314462618
    private const val ACTIVATION_ENERGY_J = 35_000.0 // ~35 kJ/mol typical Li-ion SEI growth
    private const val REF_TEMP_K = 298.15            // 25.0 °C
    private const val BASE_ANNUAL_FADE_PCT = 2.0     // ~2%/yr at 25°C, 50% SoC
    private const val MAX_INTERVAL_MS = 300_000L     // cap interval at 5 min to avoid skew

    fun arrheniusFactor(tempC: Double): Double {
        val safeC = tempC.coerceIn(-10.0, 65.0)
        val tK = safeC + 273.15
        val exponent = (ACTIVATION_ENERGY_J / GAS_CONSTANT_J) * ((1.0 / REF_TEMP_K) - (1.0 / tK))
        return exp(exponent).coerceIn(0.2, 6.0)
    }

    /**
     * Thermodynamic anode-potential driving force relative to 50% SoC (1.0x):
     * Low-to-mid SoC (20–60%) stays gentle (~0.75–1.05x); high SoC (85–100%) drives steep
     * graphite lithiation overpotential (1.9x–3.2x).
     */
    fun socPotentialFactor(socPercent: Double): Double {
        val p = socPercent.coerceIn(0.0, 100.0)
        return when {
            p <= 50.0 -> 0.70 + 0.30 * (p / 50.0)
            p <= 80.0 -> 1.00 + 0.65 * ((p - 50.0) / 30.0).pow(1.25)
            else -> 1.65 + 1.55 * ((p - 80.0) / 20.0).pow(1.5)
        }
    }

    fun analyze(samples: List<BatterySampleEntity>): CalendarAgingReport {
        val valid = samples
            .filter { it.levelPercent in 0..100 && it.temperatureTenthsC in -300..900 }
            .sortedWith(compareBy<BatterySampleEntity> { it.timestampMs }.thenBy { it.id })

        if (valid.isEmpty()) {
            return CalendarAgingReport(
                totalDurationMs = 0L,
                highSocDurationMs = 0L,
                hotHighSocDurationMs = 0L,
                meanSocPercent = null,
                meanArrheniusFactor = 1.0,
                seiStressMultiplier = 1.0,
                estimatedAnnualFadePct = BASE_ANNUAL_FADE_PCT,
                risk = CalendarAgingRisk.OPTIMAL,
                sampleCount = 0
            )
        }

        if (valid.size == 1) {
            val s = valid[0]
            val arr = arrheniusFactor(s.temperatureC)
            val mult = (arr * socPotentialFactor(s.levelPercent.toDouble())).coerceIn(0.25, 8.0)
            return CalendarAgingReport(
                totalDurationMs = 0L,
                highSocDurationMs = 0L,
                hotHighSocDurationMs = 0L,
                meanSocPercent = s.levelPercent.toDouble(),
                meanArrheniusFactor = arr,
                seiStressMultiplier = mult,
                estimatedAnnualFadePct = (BASE_ANNUAL_FADE_PCT * mult).coerceIn(0.5, 25.0),
                risk = classifyRisk(mult),
                sampleCount = 1
            )
        }

        var totalMs = 0L
        var highSocMs = 0L
        var hotHighSocMs = 0L
        var weightedSoc = 0.0
        var weightedArr = 0.0
        var weightedSei = 0.0

        for (i in 0 until valid.lastIndex) {
            val a = valid[i]
            val b = valid[i + 1]
            val rawDt = b.timestampMs - a.timestampMs
            if (rawDt <= 0L) continue
            val dt = rawDt.coerceAtMost(MAX_INTERVAL_MS)

            val midSoc = (a.levelPercent + b.levelPercent) / 2.0
            val midTemp = (a.temperatureC + b.temperatureC) / 2.0
            val arr = arrheniusFactor(midTemp)
            val sei = (arr * socPotentialFactor(midSoc)).coerceIn(0.25, 8.0)

            totalMs += dt
            weightedSoc += midSoc * dt
            weightedArr += arr * dt
            weightedSei += sei * dt

            if (midSoc >= 85.0) {
                highSocMs += dt
                if (midTemp >= 35.0) {
                    hotHighSocMs += dt
                }
            }
        }

        val meanSoc = if (totalMs > 0L) weightedSoc / totalMs else valid.map { it.levelPercent.toDouble() }.average()
        val meanArr = if (totalMs > 0L) weightedArr / totalMs else arrheniusFactor(valid.map { it.temperatureC }.average())
        val meanSei = if (totalMs > 0L) weightedSei / totalMs else (meanArr * socPotentialFactor(meanSoc)).coerceIn(0.25, 8.0)
        val annualFade = (BASE_ANNUAL_FADE_PCT * meanSei).coerceIn(0.5, 25.0)

        return CalendarAgingReport(
            totalDurationMs = totalMs,
            highSocDurationMs = highSocMs,
            hotHighSocDurationMs = hotHighSocMs,
            meanSocPercent = meanSoc,
            meanArrheniusFactor = meanArr,
            seiStressMultiplier = meanSei,
            estimatedAnnualFadePct = annualFade,
            risk = classifyRisk(meanSei),
            sampleCount = valid.size
        )
    }

    private fun classifyRisk(multiplier: Double): CalendarAgingRisk = when {
        multiplier <= 1.35 -> CalendarAgingRisk.OPTIMAL
        multiplier <= 2.20 -> CalendarAgingRisk.MODERATE
        multiplier <= 3.50 -> CalendarAgingRisk.ELEVATED
        else -> CalendarAgingRisk.HIGH
    }
}

// =================================================================================================
// Feature #2: Live C-Rate & Lithium Plating Risk Monitor
// =================================================================================================

enum class CRateTier {
    IDLE,       // < 0.05 C
    GENTLE,     // 0.05 .. < 0.50 C
    MODERATE,   // 0.50 .. < 1.00 C
    FAST,       // 1.00 .. < 1.50 C
    EXTREME     // >= 1.50 C
}

enum class LithiumPlatingRisk {
    NONE,
    LOW,
    ELEVATED,
    CRITICAL
}

data class CRatePlatingStatus(
    val cRate: Double,
    val isCharging: Boolean,
    val tier: CRateTier,
    val platingRisk: LithiumPlatingRisk,
    val recommendedMaxChargeCRate: Double
)

/**
 * Evaluates instantaneous electrical C-rate (I / C_nominal) and temperature-coupled metallic
 * lithium plating risk during charging (cold anode kinetics + high charge current).
 */
object CRateAndPlatingAnalyzer {

    fun analyze(
        reading: LiveBatteryReading?,
        designCapacityMah: Int
    ): CRatePlatingStatus? {
        if (reading == null) return null
        val currentMa = reading.currentNowMa?.takeIf { it.isFinite() } ?: return null
        val cap = designCapacityMah.coerceAtLeast(500).toDouble()
        val cRate = (abs(currentMa) / cap).coerceIn(0.0, 10.0)
        val isCharging = reading.mode == SessionMode.CHARGING &&
            reading.plugType != PlugType.NONE &&
            currentMa > 20.0

        val tier = when {
            cRate < 0.05 -> CRateTier.IDLE
            cRate < 0.50 -> CRateTier.GENTLE
            cRate < 1.00 -> CRateTier.MODERATE
            cRate < 1.50 -> CRateTier.FAST
            else -> CRateTier.EXTREME
        }

        val tempC = reading.temperatureC
        val safeMaxChargeC = recommendedMaxChargeCRateForTemp(tempC)
        val platingRisk = if (!isCharging) {
            LithiumPlatingRisk.NONE
        } else {
            when {
                tempC <= 5.0 -> LithiumPlatingRisk.CRITICAL
                tempC <= 10.0 && cRate >= 0.45 -> LithiumPlatingRisk.CRITICAL
                tempC <= 10.0 && cRate >= 0.25 -> LithiumPlatingRisk.ELEVATED
                tempC <= 15.0 && cRate >= 0.70 -> LithiumPlatingRisk.ELEVATED
                tempC <= 15.0 && cRate >= 0.45 -> LithiumPlatingRisk.LOW
                tempC <= 20.0 && cRate >= 1.25 -> LithiumPlatingRisk.LOW
                reading.levelPercent >= 85 && cRate >= 0.80 -> LithiumPlatingRisk.LOW
                else -> LithiumPlatingRisk.NONE
            }
        }

        return CRatePlatingStatus(
            cRate = cRate,
            isCharging = isCharging,
            tier = tier,
            platingRisk = platingRisk,
            recommendedMaxChargeCRate = safeMaxChargeC
        )
    }

    fun recommendedMaxChargeCRateForTemp(tempC: Double): Double = when {
        tempC <= 5.0 -> 0.05
        tempC <= 10.0 -> 0.25
        tempC <= 15.0 -> 0.50
        tempC <= 20.0 -> 0.80
        tempC <= 38.0 -> 1.00
        tempC <= 42.0 -> 0.60
        else -> 0.25
    }
}

// =================================================================================================
// Feature #3: Battery "Knee Point" & Remaining Useful Life (RUL) Forecaster
// =================================================================================================

enum class BatteryLifecycleStage {
    FRESH,              // SoH >= 94%, low cycles, healthy resistance
    STEADY_DECLINE,     // Linear aging regime (85%..94% SoH)
    APPROACHING_KNEE,   // SoH 80%..85% OR elevated resistance/cycle count approaching knee
    PAST_KNEE           // SoH < 80% or severely degraded resistance (>= 350 mOhm)
}

data class BatteryRulForecast(
    val currentHealthPercent: Double,
    val stage: BatteryLifecycleStage,
    val degradationPctPer100Cycles: Double,
    val estimatedRemainingCyclesTo80: Int,
    val estimatedMonthsTo80: Int?,
    val estimatedMonthsTo70Eol: Int?,
    val hasEmpiricalSlope: Boolean,
    val resistancePenaltyApplied: Boolean
)

/**
 * Forecasts Battery Remaining Useful Life (RUL) and identifies whether the Li-ion cell is
 * operating in its healthy linear plateau or approaching the non-linear degradation "knee point"
 * (~80–85% SoH or elevated internal impedance).
 */
object BatteryRulForecaster {

    private const val DEFAULT_FADE_PER_100_CYCLES = 2.0 // 20% fade over 1000 standard cycles
    private const val THIRTY_DAYS_MS = 30.0 * 24.0 * 3_600_000.0

    fun forecast(
        healthReport: BatteryHealthReport?,
        hardwareCycleCount: Int? = null,
        hardwareSohPercent: Int? = null,
        internalResistance: InternalResistanceEstimate? = null,
        longevityReport: LongevityCoachReport? = null
    ): BatteryRulForecast? {
        val currentHealth = hardwareSohPercent?.toDouble()?.takeIf { it in 40.0..105.0 }
            ?: healthReport?.healthPercent?.takeIf { it.isFinite() && it in 40.0..115.0 }
            ?: return null

        val clampedHealth = currentHealth.coerceIn(40.0, 100.0)
        val trendPoints = healthReport?.trendPoints.orEmpty()

        // Try empirical slope from multi-session trend points spanning >= 7 days
        var empiricalFadePerMonth: Double? = null
        if (trendPoints.size >= 4) {
            val first = trendPoints.first()
            val last = trendPoints.last()
            val spanMonths = (last.timestampMs - first.timestampMs) / THIRTY_DAYS_MS
            val firstPct = first.healthPercent
            val lastPct = last.healthPercent
            if (spanMonths >= 0.25 && firstPct != null && lastPct != null) {
                val rawMonthlyFade = (firstPct - lastPct) / spanMonths
                if (rawMonthlyFade in 0.05..4.0) {
                    empiricalFadePerMonth = rawMonthlyFade
                }
            }
        }

        // Compute fade per 100 cycles using Bayesian shrinkage toward the 2.0%/100-cycle Li-ion prior
        // so early factory capacity variance at low cycle counts never exaggerates degradation speed.
        val fadePer100CyclesFromCycles = if (hardwareCycleCount != null && hardwareCycleCount >= 40 && clampedHealth < 99.5) {
            val observedHundreds = hardwareCycleCount / 100.0
            val priorHundreds = 1.5
            val observedFade = (100.0 - clampedHealth).coerceAtLeast(0.0)
            val blendedRate = (observedFade + priorHundreds * DEFAULT_FADE_PER_100_CYCLES) /
                (observedHundreds + priorHundreds)
            blendedRate.coerceIn(0.8, 6.5)
        } else {
            null
        }

        val resistanceAged = internalResistance != null &&
            (internalResistance.condition == ResistanceCondition.AGED ||
                internalResistance.condition == ResistanceCondition.DEGRADED)
        val resistanceMultiplier = when (internalResistance?.condition) {
            ResistanceCondition.DEGRADED -> 1.45
            ResistanceCondition.AGED -> 1.20
            else -> 1.0
        }

        val fadePer100Cycles = ((fadePer100CyclesFromCycles ?: DEFAULT_FADE_PER_100_CYCLES) * resistanceMultiplier)
            .coerceIn(0.8, 8.0)

        val stage = when {
            clampedHealth < 80.0 || internalResistance?.condition == ResistanceCondition.DEGRADED ->
                BatteryLifecycleStage.PAST_KNEE
            clampedHealth <= 85.0 ||
                (hardwareCycleCount != null && hardwareCycleCount >= 750) ||
                internalResistance?.condition == ResistanceCondition.AGED ->
                BatteryLifecycleStage.APPROACHING_KNEE
            clampedHealth >= 94.0 && (hardwareCycleCount == null || hardwareCycleCount < 250) ->
                BatteryLifecycleStage.FRESH
            else -> BatteryLifecycleStage.STEADY_DECLINE
        }

        val remainingTo80Pct = (clampedHealth - 80.0).coerceAtLeast(0.0)
        val remainingCyclesTo80 = if (remainingTo80Pct <= 0.0) {
            0
        } else {
            ((remainingTo80Pct / fadePer100Cycles) * 100.0).roundToInt().coerceIn(0, 2500)
        }

        // Convert cycles/fade into months using observed monthly wear or empirical slope
        val monthlyWearCycles = longevityReport?.wearCyclesActual30d?.takeIf { it >= 1.0 }
            ?: healthReport?.estimatedWearCycles30d?.takeIf { it >= 1.0 }

        val monthlyFadePct = when {
            empiricalFadePerMonth != null -> empiricalFadePerMonth * resistanceMultiplier
            monthlyWearCycles != null -> (monthlyWearCycles / 100.0) * fadePer100Cycles
            else -> null
        }

        val monthsTo80 = if (monthlyFadePct != null && monthlyFadePct > 0.02) {
            if (remainingTo80Pct <= 0.0) 0
            else (remainingTo80Pct / monthlyFadePct).roundToInt().coerceIn(0, 120)
        } else {
            null
        }

        // Post-knee acceleration (below 80% SoH, cells typically degrade ~1.6x faster toward 70% EOL)
        val monthsTo70 = if (monthlyFadePct != null && monthlyFadePct > 0.02) {
            val remainingTo70Pct = (clampedHealth - 70.0).coerceAtLeast(0.0)
            if (remainingTo70Pct <= 0.0) {
                0
            } else {
                val above80Part = remainingTo80Pct / monthlyFadePct
                val below80Pct = (minOf(clampedHealth, 80.0) - 70.0).coerceAtLeast(0.0)
                val below80Part = below80Pct / (monthlyFadePct * 1.6)
                (above80Part + below80Part).roundToInt().coerceIn(0, 150)
            }
        } else {
            null
        }

        return BatteryRulForecast(
            currentHealthPercent = clampedHealth,
            stage = stage,
            degradationPctPer100Cycles = fadePer100Cycles,
            estimatedRemainingCyclesTo80 = remainingCyclesTo80,
            estimatedMonthsTo80 = monthsTo80,
            estimatedMonthsTo70Eol = monthsTo70,
            hasEmpiricalSlope = empiricalFadePerMonth != null || fadePer100CyclesFromCycles != null,
            resistancePenaltyApplied = resistanceAged
        )
    }
}

// =================================================================================================
// Feature #4: Depth of Discharge (DoD) & Optimal SoC Window Histogram (BU-808)
// =================================================================================================

data class SocWindowReport(
    val totalDurationMs: Long,
    val deepLowPct: Double,      // 0..14%
    val lowPct: Double,          // 15..19%
    val optimalPct: Double,      // 20..80% (sweet spot)
    val highPct: Double,         // 81..89%
    val peakVoltagePct: Double,  // 90..100%
    val avgDepthOfDischargePct: Double?,
    val deepDischargeCount: Int, // completed discharge sessions dropping <= 15%
    val cycleLifeMultiplier: Double, // BU-808 estimated cycle multiplier vs 0-100% cycling
    val sampleCount: Int
)

/**
 * Analyzes State-of-Charge (SoC) zone occupancy and Depth of Discharge (DoD) habits against
 * Battery University BU-808 longevity guidelines (keeping the cell inside 20–80% multiplies
 * lifetime equivalent cycles by ~2x–3x vs full 0–100% cycling).
 */
object SocWindowAnalyzer {

    private const val MAX_INTERVAL_MS = 300_000L

    fun analyze(
        samples: List<BatterySampleEntity>,
        sessions: List<BatterySessionEntity>
    ): SocWindowReport {
        val valid = samples
            .filter { it.levelPercent in 0..100 }
            .sortedWith(compareBy<BatterySampleEntity> { it.timestampMs }.thenBy { it.id })

        var totalMs = 0L
        var deepLowMs = 0L
        var lowMs = 0L
        var optimalMs = 0L
        var highMs = 0L
        var peakMs = 0L

        if (valid.size == 1) {
            totalMs = 1L
            when (valid[0].levelPercent) {
                in 0..14 -> deepLowMs = 1L
                in 15..19 -> lowMs = 1L
                in 20..80 -> optimalMs = 1L
                in 81..89 -> highMs = 1L
                else -> peakMs = 1L
            }
        } else {
            for (i in 0 until valid.lastIndex) {
                val a = valid[i]
                val b = valid[i + 1]
                val rawDt = b.timestampMs - a.timestampMs
                if (rawDt <= 0L) continue
                val dt = rawDt.coerceAtMost(MAX_INTERVAL_MS)
                val midLevel = ((a.levelPercent + b.levelPercent) / 2.0).roundToInt()
                totalMs += dt
                when (midLevel) {
                    in 0..14 -> deepLowMs += dt
                    in 15..19 -> lowMs += dt
                    in 20..80 -> optimalMs += dt
                    in 81..89 -> highMs += dt
                    else -> peakMs += dt
                }
            }
        }

        // Compute Depth of Discharge from completed charging sessions (measures how deep user ran before recharging)
        // and completed discharge sessions.
        val meaningfulCharges = sessions.filter {
            it.mode == SessionMode.CHARGING && !it.isActive && (it.endLevel - it.startLevel) >= 10
        }
        val avgDod = if (meaningfulCharges.isNotEmpty()) {
            meaningfulCharges.map { (it.endLevel - it.startLevel).toDouble() }.average().coerceIn(5.0, 100.0)
        } else {
            val discharges = sessions.filter {
                (it.mode == SessionMode.DISCHARGING_ACTIVE || it.mode == SessionMode.IDLE_SCREEN_OFF) &&
                    (it.startLevel - it.endLevel) >= 5
            }
            discharges.takeIf { it.isNotEmpty() }?.map { (it.startLevel - it.endLevel).toDouble() }?.average()
        }

        val deepDischargeCount = sessions.count {
            (it.mode == SessionMode.DISCHARGING_ACTIVE || it.mode == SessionMode.IDLE_SCREEN_OFF) &&
                it.endLevel <= 15 &&
                it.startLevel > it.endLevel
        }

        val optPct = pct(optimalMs, totalMs)
        val peakPct = pct(peakMs, totalMs)
        val deepPct = pct(deepLowMs, totalMs)

        // BU-808 grounded multiplier: 100% DoD & heavy 90-100% dwell -> ~1.0x;
        // 20-80% optimal window with shallow DoD -> up to ~3.0x cycle life.
        val dodFactor = if (avgDod != null) {
            (100.0 / avgDod.coerceIn(25.0, 100.0)).pow(0.55)
        } else {
            1.0
        }
        val windowBonus = 0.75 + (optPct / 100.0) * 1.15 - (peakPct / 100.0) * 0.35 - (deepPct / 100.0) * 0.25
        val multiplier = (dodFactor * windowBonus).coerceIn(0.85, 3.20)

        return SocWindowReport(
            totalDurationMs = if (valid.size <= 1) 0L else totalMs,
            deepLowPct = deepPct,
            lowPct = pct(lowMs, totalMs),
            optimalPct = optPct,
            highPct = pct(highMs, totalMs),
            peakVoltagePct = peakPct,
            avgDepthOfDischargePct = avgDod,
            deepDischargeCount = deepDischargeCount,
            cycleLifeMultiplier = multiplier,
            sampleCount = valid.size
        )
    }

    private fun pct(part: Long, total: Long): Double =
        if (total > 0L) (part * 100.0 / total).coerceIn(0.0, 100.0) else 0.0
}
