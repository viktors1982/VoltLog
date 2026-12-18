package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import kotlin.math.abs

enum class ResistanceCondition {
    HEALTHY,    // < 120 mOhm
    NORMAL,     // 120 .. < 220 mOhm
    AGED,       // 220 .. < 350 mOhm
    DEGRADED    // >= 350 mOhm
}

data class InternalResistanceEstimate(
    val medianMilliohms: Double,
    val voltageSagPerAmpMv: Double,
    val pairCount: Int,
    val condition: ResistanceCondition
)

/**
 * Estimates Li-ion cell internal resistance (mΩ) using Ohm's Law across short-interval
 * load/charge transitions:
 *   R = ΔV / ΔI  (where voltage rises with positive ΔI on charging and sags with negative ΔI on load)
 *
 * Uses strict physical filters:
 *  - Adjacent sample gap <= 60s (eliminates OCV drift as SoC changes)
 *  - Same battery percentage (eliminates SoC open-circuit voltage shifts)
 *  - |ΔI| >= 300 mA (ensures signal-to-noise ratio above ADC quantization)
 *  - Physically consistent sign (ΔV * ΔI > 0)
 *  - Plausible cell resistance range: 15 mΩ .. 900 mΩ, aggregated via median for outlier immunity
 */
object InternalResistanceEstimator {

    private const val MAX_PAIR_GAP_MS = 60_000L
    private const val MIN_CURRENT_DELTA_MA = 300.0
    private const val MIN_VALID_MOHM = 15.0
    private const val MAX_VALID_MOHM = 900.0
    private const val MIN_PAIRS_REQUIRED = 3

    fun estimate(samples: List<BatterySampleEntity>): InternalResistanceEstimate? {
        if (samples.size < 2) return null

        val sorted = samples
            .filter { it.voltageMv in 2500..5200 && it.currentNowMa != null && it.currentNowMa.isFinite() }
            .sortedWith(compareBy<BatterySampleEntity> { it.timestampMs }.thenBy { it.id })

        if (sorted.size < 2) return null

        val estimates = mutableListOf<Double>()

        for (i in 0 until sorted.lastIndex) {
            val a = sorted[i]
            val b = sorted[i + 1]
            val dt = b.timestampMs - a.timestampMs
            if (dt !in 1L..MAX_PAIR_GAP_MS) continue
            if (a.levelPercent != b.levelPercent) continue

            val curA = a.currentNowMa ?: continue
            val curB = b.currentNowMa ?: continue
            val deltaI = curB - curA // mA (positive = more charging / less discharging)
            if (abs(deltaI) < MIN_CURRENT_DELTA_MA) continue

            val deltaV = (b.voltageMv - a.voltageMv).toDouble() // mV
            // Physically: V_terminal = V_ocv + I_signed * R_internal -> ΔV and ΔI must share sign
            if (deltaV * deltaI <= 0.0) continue

            val rOhms = deltaV / deltaI // mV / mA == Ohms
            val rMilliohms = rOhms * 1000.0
            if (rMilliohms in MIN_VALID_MOHM..MAX_VALID_MOHM) {
                estimates.add(rMilliohms)
            }
        }

        if (estimates.size < MIN_PAIRS_REQUIRED) return null

        estimates.sort()
        val median = if (estimates.size % 2 == 1) {
            estimates[estimates.size / 2]
        } else {
            (estimates[estimates.size / 2 - 1] + estimates[estimates.size / 2]) / 2.0
        }

        val condition = when {
            median < 120.0 -> ResistanceCondition.HEALTHY
            median < 220.0 -> ResistanceCondition.NORMAL
            median < 350.0 -> ResistanceCondition.AGED
            else -> ResistanceCondition.DEGRADED
        }

        return InternalResistanceEstimate(
            medianMilliohms = median,
            voltageSagPerAmpMv = median, // 1A * R(mΩ) = R mV sag
            pairCount = estimates.size,
            condition = condition
        )
    }
}
