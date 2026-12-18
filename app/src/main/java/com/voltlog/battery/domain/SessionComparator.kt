package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.SessionMode
import java.util.Locale
import kotlin.math.abs

data class SessionComparisonVerdict(
    val sessionA: BatterySessionEntity,
    val sessionB: BatterySessionEntity,
    val metricsA: SessionComputedMetrics,
    val metricsB: SessionComputedMetrics,
    val durationDeltaMs: Long,            // B - A
    val rateDeltaPctPerHour: Double?,     // B - A
    val avgCurrentDeltaMa: Double?,       // B - A
    val avgPowerDeltaW: Double?,          // B - A
    val maxTempDeltaC: Double,            // B - A
    val deepSleepDeltaPct: Double?,       // B - A
    val sameMode: Boolean
)

/**
 * Filters sessions by search query / preset tag and compares any 2 sessions side-by-side
 * (e.g., comparing two charging sessions on different chargers or two overnight standby tests).
 */
object SessionComparator {

    fun filterSessions(
        sessions: List<BatterySessionEntity>,
        modeFilter: SessionMode? = null,
        tagFilter: String? = null,
        query: String = ""
    ): List<BatterySessionEntity> {
        val cleanQuery = query.trim().lowercase(Locale.ROOT)
        val cleanTag = tagFilter?.trim().orEmpty()
        return sessions.filter { s ->
            val modeOk = modeFilter == null || s.mode == modeFilter
            val tagOk = cleanTag.isEmpty() || s.tag.equals(cleanTag, ignoreCase = true)
            val queryOk = cleanQuery.isEmpty() ||
                s.note.lowercase(Locale.ROOT).contains(cleanQuery) ||
                s.tag.lowercase(Locale.ROOT).contains(cleanQuery) ||
                s.plugType.name.lowercase(Locale.ROOT).contains(cleanQuery) ||
                s.mode.name.lowercase(Locale.ROOT).contains(cleanQuery) ||
                "${s.startLevel}%".contains(cleanQuery) ||
                "${s.endLevel}%".contains(cleanQuery)
            modeOk && tagOk && queryOk
        }
    }

    fun compare(
        sessionA: BatterySessionEntity,
        sessionB: BatterySessionEntity,
        designCapacityMah: Int
    ): SessionComparisonVerdict {
        val mA = BatteryAnalyticsEngine.computeSessionMetrics(sessionA, designCapacityMah)
        val mB = BatteryAnalyticsEngine.computeSessionMetrics(sessionB, designCapacityMah)

        val rateDelta = if (mA.ratePercentPerHour != null && mB.ratePercentPerHour != null) {
            mB.ratePercentPerHour - mA.ratePercentPerHour
        } else {
            null
        }
        val currDelta = if (mA.effectiveAvgCurrentMa != null && mB.effectiveAvgCurrentMa != null) {
            abs(mB.effectiveAvgCurrentMa) - abs(mA.effectiveAvgCurrentMa)
        } else {
            null
        }
        val powerDelta = if (mA.effectiveAvgPowerW != null && mB.effectiveAvgPowerW != null) {
            abs(mB.effectiveAvgPowerW) - abs(mA.effectiveAvgPowerW)
        } else {
            null
        }
        val dsDelta = if (mA.deepSleepPercent != null && mB.deepSleepPercent != null) {
            mB.deepSleepPercent - mA.deepSleepPercent
        } else {
            null
        }

        return SessionComparisonVerdict(
            sessionA = sessionA,
            sessionB = sessionB,
            metricsA = mA,
            metricsB = mB,
            durationDeltaMs = mB.durationMs - mA.durationMs,
            rateDeltaPctPerHour = rateDelta,
            avgCurrentDeltaMa = currDelta,
            avgPowerDeltaW = powerDelta,
            maxTempDeltaC = sessionB.maxTempC - sessionA.maxTempC,
            deepSleepDeltaPct = dsDelta,
            sameMode = sessionA.mode == sessionB.mode
        )
    }
}
