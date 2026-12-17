package com.voltlog.battery.domain

import com.voltlog.battery.data.local.ChargerBenchmarkEntity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import kotlin.math.abs
import kotlin.math.sqrt

enum class BenchmarkGrade(val badge: String) {
    A_PLUS("A+"),
    A("A"),
    B("B"),
    C("C"),
    D("D")
}

enum class BenchmarkWinner {
    A,
    B,
    TIE
}

data class BenchmarkComparison(
    val benchmarkA: ChargerBenchmarkEntity,
    val benchmarkB: ChargerBenchmarkEntity,
    val gradeA: BenchmarkGrade,
    val gradeB: BenchmarkGrade,
    val avgPowerDeltaW: Double,
    val avgPowerDeltaPercent: Double?,
    val peakPowerDeltaW: Double,
    val avgCurrentDeltaMa: Double,
    val stabilityDeltaPercent: Double,
    val tempDeltaDiffC: Double,
    val winner: BenchmarkWinner,
    val winnerPowerAdvantagePercent: Double?
)

/**
 * Pure domain calculator that summarizes a sequence of live charging readings collected during
 * a charger / USB-C cable benchmark run into a persisted [ChargerBenchmarkEntity], assigns a
 * quality grade (`A+`–`D`), and computes head-to-head A vs B comparisons.
 */
object ChargerBenchmarkEngine {

    const val DEFAULT_DURATION_SECONDS = 60
    const val MIN_EARLY_SAVE_SECONDS = 10

    fun summarize(
        label: String,
        samples: List<LiveBatteryReading>,
        durationSec: Int
    ): ChargerBenchmarkEntity? {
        if (samples.isEmpty()) return null

        val cleanLabel = label.trim().ifEmpty { "Charger Test" }
        val first = samples.first()
        val last = samples.last()

        val finiteCurrents = samples.mapNotNull { it.currentNowMa?.takeIf(Double::isFinite) }
        val positiveCurrents = finiteCurrents.filter { it > 0.0 }
        val effectiveCurrents = if (positiveCurrents.isNotEmpty()) positiveCurrents else finiteCurrents

        val avgCurrentMa = if (effectiveCurrents.isNotEmpty()) effectiveCurrents.average() else 0.0
        val peakCurrentMa = effectiveCurrents.maxOrNull() ?: 0.0

        val finitePowers = samples.mapNotNull { it.powerW?.takeIf(Double::isFinite) }
        val positivePowers = finitePowers.filter { it > 0.0 }
        val effectivePowers = if (positivePowers.isNotEmpty()) positivePowers else finitePowers

        val avgPowerW = if (effectivePowers.isNotEmpty()) effectivePowers.average() else 0.0
        val peakPowerW = effectivePowers.maxOrNull() ?: 0.0

        val validVoltages = samples.map { it.voltageMv }.filter { it > 0 }
        val minVoltageMv = validVoltages.minOrNull() ?: 0
        val maxVoltageMv = validVoltages.maxOrNull() ?: 0

        val startTempC = first.temperatureC
        val endTempC = last.temperatureC
        val tempDeltaC = endTempC - startTempC

        val stabilityPercent = computeStabilityPercent(positiveCurrents)

        val dominantPlugType = samples
            .map { it.plugType }
            .filter { it != PlugType.NONE }
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key ?: last.plugType

        return ChargerBenchmarkEntity(
            label = cleanLabel,
            plugType = dominantPlugType,
            timestampMs = last.timestampMs,
            durationSec = durationSec.coerceAtLeast(1),
            startLevelPercent = first.levelPercent,
            endLevelPercent = last.levelPercent,
            avgCurrentMa = avgCurrentMa,
            peakCurrentMa = peakCurrentMa,
            avgPowerW = avgPowerW,
            peakPowerW = peakPowerW,
            minVoltageMv = minVoltageMv,
            maxVoltageMv = maxVoltageMv,
            startTempC = startTempC,
            endTempC = endTempC,
            tempDeltaC = tempDeltaC,
            stabilityPercent = stabilityPercent,
            sampleCount = samples.size
        )
    }

    /**
     * Stability score based on the coefficient of variation (1 - stddev / mean) * 100%
     * over positive charging current samples.
     */
    fun computeStabilityPercent(positiveCurrents: List<Double>): Double {
        if (positiveCurrents.isEmpty()) return 0.0
        if (positiveCurrents.size == 1) return 100.0
        val mean = positiveCurrents.average()
        if (!mean.isFinite() || mean <= 0.0) return 0.0
        val variance = positiveCurrents.sumOf { value ->
            val diff = value - mean
            diff * diff
        } / positiveCurrents.size
        val stddev = sqrt(variance)
        val cv = stddev / mean
        return ((1.0 - cv) * 100.0).coerceIn(0.0, 100.0)
    }

    /**
     * Grades a charger / cable benchmark from `A+` to `D` based on delivered power (normalized for
     * plug type), current stability (%), and thermal rise.
     */
    fun computeGrade(benchmark: ChargerBenchmarkEntity): BenchmarkGrade {
        val avgPower = benchmark.avgPowerW.takeIf(Double::isFinite) ?: 0.0
        val stability = benchmark.stabilityPercent.takeIf(Double::isFinite)?.coerceIn(0.0, 100.0) ?: 0.0

        if (avgPower < 2.0 || stability < 40.0) {
            return BenchmarkGrade.D
        }

        val score = computeCompositeScore(benchmark)
        val rawGrade = when {
            score >= 88.0 -> BenchmarkGrade.A_PLUS
            score >= 76.0 -> BenchmarkGrade.A
            score >= 62.0 -> BenchmarkGrade.B
            score >= 45.0 -> BenchmarkGrade.C
            else -> BenchmarkGrade.D
        }

        // Unstable cables (< 60% stability) cannot earn above C even if burst wattage was high.
        return if (stability < 60.0 && rawGrade.ordinal < BenchmarkGrade.C.ordinal) {
            BenchmarkGrade.C
        } else {
            rawGrade
        }
    }

    /**
     * Head-to-head comparison between two saved charger/cable benchmarks (`a` vs `b`).
     * Positive deltas favor [a] except [tempDeltaDiffC] where negative values mean [a] ran cooler.
     */
    fun compare(
        a: ChargerBenchmarkEntity,
        b: ChargerBenchmarkEntity
    ): BenchmarkComparison {
        val gradeA = computeGrade(a)
        val gradeB = computeGrade(b)
        val scoreA = computeCompositeScore(a)
        val scoreB = computeCompositeScore(b)

        val avgPowerDeltaW = a.avgPowerW - b.avgPowerW
        val avgPowerDeltaPercent = if (b.avgPowerW > 0.1 && a.avgPowerW.isFinite() && b.avgPowerW.isFinite()) {
            ((a.avgPowerW - b.avgPowerW) / b.avgPowerW) * 100.0
        } else {
            null
        }
        val peakPowerDeltaW = a.peakPowerW - b.peakPowerW
        val avgCurrentDeltaMa = a.avgCurrentMa - b.avgCurrentMa
        val stabilityDeltaPercent = a.stabilityPercent - b.stabilityPercent
        val tempDeltaDiffC = a.tempDeltaC - b.tempDeltaC

        val maxPower = maxOf(a.avgPowerW, b.avgPowerW, 0.1)
        val relativePowerGap = abs(avgPowerDeltaW) / maxPower

        val winner = when {
            abs(avgPowerDeltaW) >= 0.5 && relativePowerGap >= 0.05 -> {
                if (avgPowerDeltaW > 0.0) BenchmarkWinner.A else BenchmarkWinner.B
            }
            abs(scoreA - scoreB) >= 2.0 -> {
                if (scoreA > scoreB) BenchmarkWinner.A else BenchmarkWinner.B
            }
            else -> BenchmarkWinner.TIE
        }

        val winnerPowerAdvantagePercent = when (winner) {
            BenchmarkWinner.A -> if (b.avgPowerW > 0.1) ((a.avgPowerW - b.avgPowerW) / b.avgPowerW) * 100.0 else null
            BenchmarkWinner.B -> if (a.avgPowerW > 0.1) ((b.avgPowerW - a.avgPowerW) / a.avgPowerW) * 100.0 else null
            BenchmarkWinner.TIE -> 0.0
        }

        return BenchmarkComparison(
            benchmarkA = a,
            benchmarkB = b,
            gradeA = gradeA,
            gradeB = gradeB,
            avgPowerDeltaW = avgPowerDeltaW,
            avgPowerDeltaPercent = avgPowerDeltaPercent,
            peakPowerDeltaW = peakPowerDeltaW,
            avgCurrentDeltaMa = avgCurrentDeltaMa,
            stabilityDeltaPercent = stabilityDeltaPercent,
            tempDeltaDiffC = tempDeltaDiffC,
            winner = winner,
            winnerPowerAdvantagePercent = winnerPowerAdvantagePercent
        )
    }

    internal fun computeCompositeScore(benchmark: ChargerBenchmarkEntity): Double {
        val avgPower = benchmark.avgPowerW.takeIf(Double::isFinite)?.coerceAtLeast(0.0) ?: 0.0
        val stability = benchmark.stabilityPercent.takeIf(Double::isFinite)?.coerceIn(0.0, 100.0) ?: 0.0
        val tempDelta = benchmark.tempDeltaC.takeIf(Double::isFinite) ?: 0.0
        val endTemp = benchmark.endTempC.takeIf(Double::isFinite) ?: 30.0

        val powerScore = when (benchmark.plugType) {
            PlugType.WIRELESS -> when {
                avgPower >= 12.0 -> 45.0
                avgPower >= 9.0 -> 38.0
                avgPower >= 6.0 -> 28.0
                avgPower >= 3.0 -> 16.0
                else -> 6.0
            }
            PlugType.USB -> when {
                avgPower >= 10.0 -> 45.0
                avgPower >= 7.0 -> 36.0
                avgPower >= 4.5 -> 26.0
                avgPower >= 2.0 -> 16.0
                else -> 6.0
            }
            else -> when {
                avgPower >= 25.0 -> 45.0
                avgPower >= 18.0 -> 40.0
                avgPower >= 12.0 -> 32.0
                avgPower >= 7.5 -> 22.0
                avgPower >= 4.0 -> 12.0
                else -> 4.0
            }
        }

        val stabilityScore = (stability / 100.0) * 35.0

        val risePenalty = (tempDelta - 1.5).coerceAtLeast(0.0) * 3.0
        val highTempPenalty = (endTemp - 39.0).coerceAtLeast(0.0) * 2.5
        val thermalScore = (20.0 - risePenalty - highTempPenalty).coerceIn(0.0, 20.0)

        return (powerScore + stabilityScore + thermalScore).coerceIn(0.0, 100.0)
    }
}
