package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.model.NetworkTransportType
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.abs

data class NetworkDrainBucket(
    val networkType: NetworkTransportType,
    val activeDurationMs: Long,
    val sampleCount: Int,
    val avgCurrentMa: Double,
    val avgPowerW: Double?,
    val estimatedRatePctPerHour: Double
)

data class NetworkDrainComparison(
    val buckets: List<NetworkDrainBucket>,
    val wifiBucket: NetworkDrainBucket?,
    val mobile5gBucket: NetworkDrainBucket?,
    val mobile4gBucket: NetworkDrainBucket?,
    val fiveGVsWifiDeltaPercent: Double?,
    val fiveGVsFourGDeltaPercent: Double?,
    val fourGVsWifiDeltaPercent: Double?
)

/**
 * Pure domain analyzer comparing active screen-on battery drain across Wi-Fi, 5G, 4G/LTE,
 * legacy cellular, and offline states using gap-safe time-weighted current/power averages.
 */
object NetworkDrainAnalyzer {

    const val DEFAULT_MIN_SAMPLES_PER_BUCKET = 5
    const val DEFAULT_MIN_DURATION_MS_PER_BUCKET = 60_000L
    private const val MAX_SAMPLE_GAP_MS = 120_000L
    private const val DEFAULT_FALLBACK_STEP_MS = 10_000L
    private const val MIN_BASELINE_CURRENT_MA = 5.0

    private val DISPLAY_ORDER = listOf(
        NetworkTransportType.WIFI,
        NetworkTransportType.MOBILE_5G,
        NetworkTransportType.MOBILE_4G,
        NetworkTransportType.MOBILE_OTHER,
        NetworkTransportType.OFFLINE
    )

    private class Accumulator {
        var durationMs: Long = 0L
        var sampleCount: Int = 0
        var weightedCurrentMaMs: Double = 0.0
        var weightedPowerWMs: Double = 0.0
        var powerDurationMs: Long = 0L
    }

    fun analyze(
        samples: List<BatterySampleEntity>,
        designCapacityMah: Int,
        minSamplesPerBucket: Int = DEFAULT_MIN_SAMPLES_PER_BUCKET,
        minDurationMsPerBucket: Long = DEFAULT_MIN_DURATION_MS_PER_BUCKET
    ): NetworkDrainComparison {
        if (samples.isEmpty()) {
            return emptyComparison()
        }

        val validSamples = samples
            .asSequence()
            .filter { s ->
                s.mode == SessionMode.DISCHARGING_ACTIVE &&
                    s.isScreenOn &&
                    s.networkType != NetworkTransportType.UNKNOWN &&
                    s.currentNowMa != null &&
                    s.currentNowMa.isFinite() &&
                    s.currentNowMa < 0.0
            }
            .sortedWith(compareBy<BatterySampleEntity> { it.timestampMs }.thenBy { it.id })
            .toList()

        if (validSamples.isEmpty()) {
            return emptyComparison()
        }

        val accumulators = mutableMapOf<NetworkTransportType, Accumulator>()
        var lastValidStepMs = DEFAULT_FALLBACK_STEP_MS

        for (i in validSamples.indices) {
            val current = validSamples[i]
            val next = validSamples.getOrNull(i + 1)

            val sliceMs = computeSliceDurationMs(
                current = current,
                next = next,
                lastValidStepMs = lastValidStepMs
            )
            if (next != null && next.sessionId == current.sessionId) {
                val rawDelta = next.timestampMs - current.timestampMs
                if (rawDelta in 1L..MAX_SAMPLE_GAP_MS) {
                    lastValidStepMs = rawDelta
                }
            }
            if (sliceMs <= 0L) continue

            val acc = accumulators.getOrPut(current.networkType) { Accumulator() }
            val currentMa = current.currentNowMa ?: continue
            acc.sampleCount += 1
            acc.durationMs += sliceMs
            acc.weightedCurrentMaMs += currentMa * sliceMs

            val powerW = current.powerW?.takeIf { it.isFinite() && it < 0.0 }
            if (powerW != null) {
                acc.weightedPowerWMs += powerW * sliceMs
                acc.powerDurationMs += sliceMs
            }
        }

        val buckets = DISPLAY_ORDER.mapNotNull { type ->
            val acc = accumulators[type] ?: return@mapNotNull null
            if (acc.sampleCount < minSamplesPerBucket || acc.durationMs < minDurationMsPerBucket) {
                return@mapNotNull null
            }
            val avgCurrentMa = acc.weightedCurrentMaMs / acc.durationMs.toDouble()
            val avgPowerW = if (acc.powerDurationMs > 0L) {
                acc.weightedPowerWMs / acc.powerDurationMs.toDouble()
            } else {
                null
            }
            val ratePctPerHour = if (designCapacityMah > 0) {
                (avgCurrentMa / designCapacityMah.toDouble()) * 100.0
            } else {
                0.0
            }
            NetworkDrainBucket(
                networkType = type,
                activeDurationMs = acc.durationMs,
                sampleCount = acc.sampleCount,
                avgCurrentMa = avgCurrentMa,
                avgPowerW = avgPowerW,
                estimatedRatePctPerHour = ratePctPerHour
            )
        }

        val byType = buckets.associateBy { it.networkType }
        val wifi = byType[NetworkTransportType.WIFI]
        val fiveG = byType[NetworkTransportType.MOBILE_5G]
        val fourG = byType[NetworkTransportType.MOBILE_4G]

        return NetworkDrainComparison(
            buckets = buckets,
            wifiBucket = wifi,
            mobile5gBucket = fiveG,
            mobile4gBucket = fourG,
            fiveGVsWifiDeltaPercent = computeRelativeDrainDiffPercent(fiveG, wifi),
            fiveGVsFourGDeltaPercent = computeRelativeDrainDiffPercent(fiveG, fourG),
            fourGVsWifiDeltaPercent = computeRelativeDrainDiffPercent(fourG, wifi)
        )
    }

    private fun computeSliceDurationMs(
        current: BatterySampleEntity,
        next: BatterySampleEntity?,
        lastValidStepMs: Long
    ): Long {
        if (next == null) {
            return lastValidStepMs.coerceIn(1_000L, MAX_SAMPLE_GAP_MS)
        }
        val rawDelta = next.timestampMs - current.timestampMs
        if (rawDelta <= 0L) {
            return 0L
        }
        return if (next.sessionId == current.sessionId && rawDelta <= MAX_SAMPLE_GAP_MS) {
            rawDelta
        } else {
            minOf(lastValidStepMs.coerceIn(1_000L, MAX_SAMPLE_GAP_MS), rawDelta)
        }
    }

    private fun computeRelativeDrainDiffPercent(
        target: NetworkDrainBucket?,
        baseline: NetworkDrainBucket?
    ): Double? {
        if (target == null || baseline == null) return null
        val baseMa = abs(baseline.avgCurrentMa)
        val targetMa = abs(target.avgCurrentMa)
        if (!baseMa.isFinite() || !targetMa.isFinite() || baseMa < MIN_BASELINE_CURRENT_MA) {
            return null
        }
        return ((targetMa - baseMa) / baseMa) * 100.0
    }

    private fun emptyComparison(): NetworkDrainComparison = NetworkDrainComparison(
        buckets = emptyList(),
        wifiBucket = null,
        mobile5gBucket = null,
        mobile4gBucket = null,
        fiveGVsWifiDeltaPercent = null,
        fiveGVsFourGDeltaPercent = null,
        fourGVsWifiDeltaPercent = null
    )
}
