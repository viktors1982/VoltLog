package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.SessionMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

data class DailyBatteryStat(
    val date: LocalDate,
    val screenOnMs: Long,
    val idleMs: Long,
    val chargingMs: Long,
    val chargeAddedPercent: Int,
    val dischargeUsedPercent: Int,
    val peakTempC: Double?
) {
    val hasActivity: Boolean
        get() = screenOnMs > 0L || idleMs > 0L || chargingMs > 0L
}

data class WeeklyBatteryBreakdown(
    val days: List<DailyBatteryStat>, // oldest -> newest (size == dayCount)
    val avgScreenOnMs: Long,
    val totalScreenOnMs: Long,
    val totalChargeAddedPercent: Int,
    val activeDayCount: Int,
    val highestSotDay: DailyBatteryStat?
)

/**
 * Splits logged battery sessions across local calendar days (handling sessions spanning midnight)
 * to produce a clean 7-day Screen-On Time, charging, and peak-temperature breakdown.
 */
object DailyBatteryStatsCalculator {

    fun compute(
        sessions: List<BatterySessionEntity>,
        dayCount: Int = 7,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): WeeklyBatteryBreakdown {
        val safeDays = dayCount.coerceIn(1, 30)
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val dates = (0 until safeDays).map { offset -> today.minusDays((safeDays - 1 - offset).toLong()) }

        val stats = dates.map { date ->
            val dayStartMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
            val dayEndMs = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()

            var screenOnMs = 0L
            var idleMs = 0L
            var chargingMs = 0L
            var chargeAddedPct = 0.0
            var dischargeUsedPct = 0.0
            var peakTemp: Double? = null

            for (session in sessions) {
                val sStart = session.startTimeMs
                val sEnd = max(session.endTimeMs, sStart)
                if (sEnd <= dayStartMs || sStart >= dayEndMs) continue

                val span = sEnd - sStart
                val overlapStart = max(sStart, dayStartMs)
                val overlapEnd = min(sEnd, dayEndMs)
                val overlapMs = (overlapEnd - overlapStart).coerceAtLeast(0L)
                if (overlapMs <= 0L && span > 0L) continue

                val ratio = if (span > 0L) {
                    (overlapMs.toDouble() / span.toDouble()).coerceIn(0.0, 1.0)
                } else {
                    1.0
                }

                val elapsedDelta = session.endElapsedRealtimeMs - session.startElapsedRealtimeMs
                val effectiveDuration = if (elapsedDelta > 0L && session.endUptimeMs >= session.startUptimeMs) {
                    (elapsedDelta * ratio).roundToLong()
                } else {
                    overlapMs
                }

                val levelDelta = session.endLevel - session.startLevel
                when (session.mode) {
                    SessionMode.DISCHARGING_ACTIVE -> {
                        screenOnMs += effectiveDuration
                        if (levelDelta < 0) dischargeUsedPct += (-levelDelta) * ratio
                    }
                    SessionMode.IDLE_SCREEN_OFF -> {
                        idleMs += effectiveDuration
                        if (levelDelta < 0) dischargeUsedPct += (-levelDelta) * ratio
                    }
                    SessionMode.CHARGING -> {
                        chargingMs += effectiveDuration
                        if (levelDelta > 0) chargeAddedPct += levelDelta * ratio
                    }
                    SessionMode.FULL_PLUGGED -> Unit
                }

                if (session.maxTempC > -40.0 && session.maxTempC.isFinite()) {
                    peakTemp = max(peakTemp ?: Double.NEGATIVE_INFINITY, session.maxTempC)
                }
            }

            DailyBatteryStat(
                date = date,
                screenOnMs = screenOnMs,
                idleMs = idleMs,
                chargingMs = chargingMs,
                chargeAddedPercent = chargeAddedPct.roundToLong().toInt().coerceAtLeast(0),
                dischargeUsedPercent = dischargeUsedPct.roundToLong().toInt().coerceAtLeast(0),
                peakTempC = peakTemp?.takeIf { it.isFinite() }
            )
        }

        val activeDays = stats.filter { it.hasActivity }
        val totalSot = stats.sumOf { it.screenOnMs }
        val avgSot = if (activeDays.isNotEmpty()) totalSot / activeDays.size else 0L
        val highestSot = activeDays.maxByOrNull { it.screenOnMs }?.takeIf { it.screenOnMs > 0L }

        return WeeklyBatteryBreakdown(
            days = stats,
            avgScreenOnMs = avgSot,
            totalScreenOnMs = totalSot,
            totalChargeAddedPercent = stats.sumOf { it.chargeAddedPercent },
            activeDayCount = activeDays.size,
            highestSotDay = highestSot
        )
    }
}
