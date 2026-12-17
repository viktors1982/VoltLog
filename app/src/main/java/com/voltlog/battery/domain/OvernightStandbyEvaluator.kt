package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.abs

enum class OvernightGrade(val badge: String) {
    A_PLUS("A+"),
    A("A"),
    B("B"),
    C("C"),
    D("D")
}

data class OvernightScorecard(
    val session: BatterySessionEntity,
    val metrics: SessionComputedMetrics,
    val grade: OvernightGrade,
    val drainPercentPerHour: Double,
    val deepSleepPercent: Double?,
    val avgCurrentMa: Double?,
    val totalLostMah: Double?,
    val hasWakelockWarning: Boolean
)

/**
 * Evaluates long screen-off standby sessions (>= 3h) into an intuitive overnight scorecard
 * grading idle drain rate (%/h) and Android Deep Sleep efficiency (%).
 */
object OvernightStandbyEvaluator {

    const val MIN_OVERNIGHT_DURATION_MS = 3L * 3_600_000L
    const val WAKELOCK_WARNING_DEEP_SLEEP_PCT = 75.0

    fun findLatestScorecard(
        sessions: List<BatterySessionEntity>,
        designCapacityMah: Int
    ): OvernightScorecard? {
        val candidate = sessions
            .asSequence()
            .filter { it.mode == SessionMode.IDLE_SCREEN_OFF && !it.isActive }
            .sortedByDescending { it.endTimeMs }
            .map { session ->
                session to BatteryAnalyticsEngine.computeSessionMetrics(session, designCapacityMah)
            }
            .firstOrNull { (_, metrics) -> metrics.durationMs >= MIN_OVERNIGHT_DURATION_MS }
            ?: return null

        return scoreSession(candidate.first, candidate.second, designCapacityMah)
    }

    fun scoreSession(
        session: BatterySessionEntity,
        metrics: SessionComputedMetrics,
        designCapacityMah: Int
    ): OvernightScorecard {
        val drainPctPerHour = metrics.ratePercentPerHour
            ?.let { nonNegativeZero(-it) }
            ?: 0.0
        val deepSleepPct = metrics.deepSleepPercent

        val grade = computeGrade(drainPctPerHour, deepSleepPct)
        val hasWakelockWarning = deepSleepPct != null && deepSleepPct < WAKELOCK_WARNING_DEEP_SLEEP_PCT

        val lostMah = when {
            metrics.chargeDeltaMah != null && metrics.chargeDeltaMah <= 0.0 &&
                (metrics.levelDelta == 0 || metrics.chargeDeltaMah < 0.0) -> abs(metrics.chargeDeltaMah)
            designCapacityMah > 0 && metrics.levelDelta < 0 ->
                ((-metrics.levelDelta) / 100.0) * designCapacityMah
            metrics.chargeDeltaMah != null -> nonNegativeZero(-metrics.chargeDeltaMah)
            else -> null
        }

        return OvernightScorecard(
            session = session,
            metrics = metrics,
            grade = grade,
            drainPercentPerHour = drainPctPerHour,
            deepSleepPercent = deepSleepPct,
            avgCurrentMa = metrics.effectiveAvgCurrentMa,
            totalLostMah = lostMah,
            hasWakelockWarning = hasWakelockWarning
        )
    }

    fun computeGrade(drainPercentPerHour: Double, deepSleepPercent: Double?): OvernightGrade {
        val ds = deepSleepPercent
        return when {
            drainPercentPerHour < 0.5 && (ds == null || ds >= 90.0) -> OvernightGrade.A_PLUS
            drainPercentPerHour < 0.8 && (ds == null || ds >= 85.0) -> OvernightGrade.A
            drainPercentPerHour < 1.2 && (ds == null || ds >= 75.0) -> OvernightGrade.B
            drainPercentPerHour <= 1.5 && (ds == null || ds >= 60.0) -> OvernightGrade.C
            else -> OvernightGrade.D
        }
    }

    private fun nonNegativeZero(value: Double): Double =
        if (!value.isFinite() || value <= 0.0) 0.0 else value
}
