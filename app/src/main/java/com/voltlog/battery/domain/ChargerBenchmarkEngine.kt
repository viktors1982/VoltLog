package com.voltlog.battery.domain

import com.voltlog.battery.data.local.ChargerBenchmarkEntity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import kotlin.math.sqrt

/**
 * Pure domain calculator that summarizes a sequence of live charging readings collected during
 * a charger / USB-C cable benchmark run into a persisted [ChargerBenchmarkEntity].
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
}
