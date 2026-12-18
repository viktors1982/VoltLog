package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.roundToInt

data class LongevityCoachReport(
    val goalCapPercent: Int,
    val currentHealthyStreak: Int,
    val bestHealthyStreak: Int,
    val compliantSessionsCount: Int,
    val totalEvaluatedSessions: Int,
    val compliancePercent: Int,
    val wearCyclesActual30d: Double,
    val wearCyclesIf100Percent30d: Double,
    val wearCyclesSaved30d: Double,
    val projectedMonthsTo80Health: Int?
)

/**
 * Coaches the user toward longer Li-ion lifespan by tracking consecutive charging sessions
 * stopped near their longevity goal (e.g. 80% + 2% tolerance), computing chemical wear saved
 * versus always charging to 100%, and projecting time until 80% battery health.
 */
object BatteryLongevityCoach {

    private const val TOLERANCE_PCT = 2
    private const val MIN_MEANINGFUL_GAIN_PCT = 10
    private const val MIN_SESSIONS_FOR_PROJECTION = 3
    private const val DAY_MS = 24.0 * 3_600_000.0
    private const val THIRTY_DAYS_MS = 30L * 24L * 3_600_000L
    // Modern smartphone Li-ion cells are typically rated for ~1000 full equivalent wear cycles to 80% SoH.
    private const val RATED_WEAR_CYCLES_TO_80_SOH = 1000.0

    fun evaluate(
        chargingSessions: List<BatterySessionEntity>,
        goalCapPercent: Int = 80,
        measuredHealthPercent: Double? = null,
        nowMs: Long = System.currentTimeMillis()
    ): LongevityCoachReport {
        val safeGoal = goalCapPercent.coerceIn(70, 95)
        val cutoff30d = nowMs - THIRTY_DAYS_MS

        val completed = chargingSessions
            .filter {
                it.mode == SessionMode.CHARGING &&
                    !it.isActive &&
                    (it.endLevel - it.startLevel) >= MIN_MEANINGFUL_GAIN_PCT
            }
            .sortedBy { it.endTimeMs }

        var currentStreak = 0
        var bestStreak = 0
        var compliantCount = 0

        for (session in completed) {
            val isHealthy = session.endLevel <= (safeGoal + TOLERANCE_PCT)
            if (isHealthy) {
                compliantCount += 1
                currentStreak += 1
                if (currentStreak > bestStreak) bestStreak = currentStreak
            } else {
                currentStreak = 0
            }
        }

        val totalEvaluated = completed.size
        val compliancePct = if (totalEvaluated > 0) {
            ((compliantCount * 100.0) / totalEvaluated).roundToInt().coerceIn(0, 100)
        } else {
            0
        }

        // Compute 30-day actual wear vs counterfactual if the user had topped off to 100% each session
        val last30d = chargingSessions.filter {
            it.mode == SessionMode.CHARGING &&
                it.endTimeMs >= cutoff30d &&
                it.endLevel > it.startLevel
        }
        var actualWear = 0.0
        var fullChargeWear = 0.0
        for (s in last30d) {
            val actual = BatteryHealthEstimator.estimateSessionWearCycles(s.startLevel, s.endLevel)
            actualWear += actual
            val gain = s.endLevel - s.startLevel
            // Counterfactual: same energy gain, but finishing at 100% (e.g., (100 - gain)% -> 100%)
            val topOffStart = (100 - gain).coerceIn(0, 99)
            val topOff = BatteryHealthEstimator.estimateSessionWearCycles(topOffStart, 100)
            fullChargeWear += maxOf(actual, topOff)
        }
        val savedWear = (fullChargeWear - actualWear).coerceAtLeast(0.0)

        // Project months remaining until 80% SoH by normalizing observed wear to a 30-day rate
        // so brand-new users with only a few days of logs do not get inflated multi-decade estimates.
        val projectedMonths = if (last30d.size >= MIN_SESSIONS_FOR_PROJECTION && actualWear >= 0.5) {
            val earliestStartMs = last30d.minOf { it.startTimeMs }
            val observedSpanDays = ((nowMs - earliestStartMs) / DAY_MS).coerceIn(1.0, 30.0)
            val monthlyWearRate = actualWear * (30.0 / observedSpanDays)
            val currentHealth = (measuredHealthPercent ?: 100.0).coerceIn(50.0, 100.0)
            val remainingHealthFraction = ((currentHealth - 80.0) / 20.0).coerceIn(0.0, 1.0)
            val remainingCycles = RATED_WEAR_CYCLES_TO_80_SOH * remainingHealthFraction
            if (monthlyWearRate > 0.0) {
                (remainingCycles / monthlyWearRate).roundToInt().coerceIn(0, 180)
            } else {
                null
            }
        } else {
            null
        }

        return LongevityCoachReport(
            goalCapPercent = safeGoal,
            currentHealthyStreak = currentStreak,
            bestHealthyStreak = bestStreak,
            compliantSessionsCount = compliantCount,
            totalEvaluatedSessions = totalEvaluated,
            compliancePercent = compliancePct,
            wearCyclesActual30d = actualWear,
            wearCyclesIf100Percent30d = fullChargeWear,
            wearCyclesSaved30d = savedWear,
            projectedMonthsTo80Health = projectedMonths
        )
    }
}
