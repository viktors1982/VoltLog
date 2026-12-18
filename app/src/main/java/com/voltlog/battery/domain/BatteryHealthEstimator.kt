package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.pow

enum class HealthConfidence {
    INSUFFICIENT,
    LOW,
    MEDIUM,
    HIGH
}

data class HealthTrendPoint(
    val timestampMs: Long,
    val estimatedCapacityMah: Double,
    val healthPercent: Double?,
    val levelDelta: Int
)

data class BatteryHealthReport(
    val measuredFullCapacityMah: Double?,
    val healthPercent: Double?,
    val qualifyingSessionCount: Int,
    val totalPercentMeasured: Int,
    val confidence: HealthConfidence,
    val estimatedWearCycles30d: Double,
    val trendPoints: List<HealthTrendPoint>,
    val excludedSessionCount: Int = 0
)

/**
 * Multi-session battery health and chemical wear estimator.
 *
 * Uses completed charging sessions with >= 15% level gain and valid hardware Coulomb counter
 * deltas to estimate true full-charge capacity (mAh) weighted by percentage span, and computes
 * non-linear Li-ion voltage-stress wear cycles over the last 30 days.
 */
object BatteryHealthEstimator {

    const val MIN_LEVEL_DELTA_PERCENT = 15
    private const val THIRTY_DAYS_MS = 30L * 24L * 3_600_000L
    private const val MIN_VALID_CAPACITY_MAH = 500.0
    private const val MAX_VALID_CAPACITY_MAH = 25_000.0
    private const val MIN_RATIO_TO_DESIGN = 0.40
    private const val MAX_RATIO_TO_DESIGN = 1.35

    fun estimate(
        sessions: List<BatterySessionEntity>,
        designCapacityMah: Int,
        nowMs: Long = System.currentTimeMillis()
    ): BatteryHealthReport {
        val cutoff30d = nowMs - THIRTY_DAYS_MS

        var wearCycles30d = 0.0
        var totalChargeDeltaMah = 0.0
        var totalLevelDelta = 0
        var excludedCount = 0
        val trendPoints = mutableListOf<HealthTrendPoint>()

        val chronological = sessions.sortedBy { it.endTimeMs }

        for (session in chronological) {
            if (session.mode != SessionMode.CHARGING) continue

            if (session.endTimeMs >= cutoff30d && session.endLevel > session.startLevel) {
                wearCycles30d += estimateSessionWearCycles(session.startLevel, session.endLevel)
            }

            if (session.isActive) continue
            if (session.excludeFromHealth) {
                excludedCount++
                continue
            }

            val levelDelta = session.endLevel - session.startLevel
            if (levelDelta < MIN_LEVEL_DELTA_PERCENT) continue

            val startUah = session.startChargeCounterUah
            val endUah = session.endChargeCounterUah
            if (startUah == null || endUah == null || startUah <= 0L || endUah <= startUah) continue

            val chargeDeltaMah = (endUah - startUah) / 1000.0
            val impliedFullMah = chargeDeltaMah / (levelDelta / 100.0)
            if (!isPlausibleCapacity(impliedFullMah, designCapacityMah)) continue

            totalChargeDeltaMah += chargeDeltaMah
            totalLevelDelta += levelDelta

            val pointHealth = if (designCapacityMah > 0) {
                (impliedFullMah / designCapacityMah * 100.0).coerceIn(0.0, 120.0)
            } else {
                null
            }
            trendPoints.add(
                HealthTrendPoint(
                    timestampMs = session.endTimeMs,
                    estimatedCapacityMah = impliedFullMah,
                    healthPercent = pointHealth,
                    levelDelta = levelDelta
                )
            )
        }

        val count = trendPoints.size
        val measuredFullMah = if (count > 0 && totalLevelDelta > 0) {
            totalChargeDeltaMah / (totalLevelDelta / 100.0)
        } else {
            null
        }
        val healthPct = if (measuredFullMah != null && designCapacityMah > 0) {
            (measuredFullMah / designCapacityMah * 100.0).coerceIn(0.0, 120.0)
        } else {
            null
        }
        val confidence = when {
            count == 0 -> HealthConfidence.INSUFFICIENT
            count < 3 -> HealthConfidence.LOW
            count < 10 -> HealthConfidence.MEDIUM
            else -> HealthConfidence.HIGH
        }

        return BatteryHealthReport(
            measuredFullCapacityMah = measuredFullMah,
            healthPercent = healthPct,
            qualifyingSessionCount = count,
            totalPercentMeasured = totalLevelDelta,
            confidence = confidence,
            estimatedWearCycles30d = wearCycles30d,
            trendPoints = trendPoints,
            excludedSessionCount = excludedCount
        )
    }

    /**
     * Estimates equivalent Li-ion chemical wear cycles accrued while charging from
     * [startLevel] to [endLevel]. High-voltage charging above 80% SoC induces steep
     * cathode stress:
     *  - 20% -> 80%  ~= 0.20 wear cycles
     *  - 20% -> 100% ~= 0.85 wear cycles
     *  - 0%  -> 100%  = 1.00 wear cycle
     */
    fun estimateSessionWearCycles(startLevel: Int, endLevel: Int): Double {
        val start = startLevel.coerceIn(0, 100)
        val end = endLevel.coerceIn(0, 100)
        if (end <= start) return 0.0
        return (cumulativeWearAt(end) - cumulativeWearAt(start)).coerceAtLeast(0.0)
    }

    private fun cumulativeWearAt(level: Int): Double {
        val p = level.coerceIn(0, 100).toDouble()
        return when {
            p <= 0.0 -> 0.0
            p <= 20.0 -> 0.15 * (p / 20.0)
            p <= 80.0 -> 0.15 + 0.20 * ((p - 20.0) / 60.0).pow(1.25)
            else -> 0.35 + 0.65 * ((p - 80.0) / 20.0).pow(1.6)
        }
    }

    private fun isPlausibleCapacity(impliedFullMah: Double, designCapacityMah: Int): Boolean {
        if (!impliedFullMah.isFinite()) return false
        if (impliedFullMah !in MIN_VALID_CAPACITY_MAH..MAX_VALID_CAPACITY_MAH) return false
        if (designCapacityMah > 0) {
            val minExpected = designCapacityMah * MIN_RATIO_TO_DESIGN
            val maxExpected = designCapacityMah * MAX_RATIO_TO_DESIGN
            if (impliedFullMah < minExpected || impliedFullMah > maxExpected) return false
        }
        return true
    }
}
