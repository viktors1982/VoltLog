package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.max

data class EnergyCostSummary(
    val totalBatteryWh: Double,
    val totalWallKwh: Double,
    val totalCost: Double,
    val projectedYearlyKwh: Double?,
    val projectedYearlyCost: Double?,
    val co2Grams: Double,
    val chargingSessionCount: Int,
    val spanDays: Double
)

/**
 * Estimates electrical energy delivered to the battery (Wh), wall-socket AC consumption (kWh)
 * accounting for wired (~85%) vs Qi wireless (~70%) conversion losses, electricity cost,
 * annualized projection, and CO2 footprint (EU/global average ~250 g CO2/kWh).
 */
object EnergyCostCalculator {

    private const val WIRED_EFFICIENCY = 0.85
    private const val WIRELESS_EFFICIENCY = 0.70
    private const val CO2_GRAMS_PER_KWH = 250.0
    private const val DEFAULT_NOMINAL_VOLTAGE_V = 3.88
    private const val DAY_MS = 24.0 * 3_600_000.0

    fun compute(
        sessions: List<BatterySessionEntity>,
        designCapacityMah: Int,
        pricePerKwh: Double,
        windowStartMs: Long? = null,
        windowEndMs: Long? = null,
        dataStartMs: Long? = null
    ): EnergyCostSummary {
        val safePrice = pricePerKwh.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val chargingSessions = sessions.filter { it.mode == SessionMode.CHARGING }

        var totalBatteryWh = 0.0
        var totalWallWh = 0.0
        var count = 0
        var earliestStart = Long.MAX_VALUE
        var latestEnd = Long.MIN_VALUE

        for (session in chargingSessions) {
            val sStart = session.startTimeMs
            val sEnd = max(session.endTimeMs, sStart)
            val overlapRatio = computeOverlapRatio(sStart, sEnd, windowStartMs, windowEndMs)
            if (overlapRatio <= 0.0) continue

            val wh = estimateSessionBatteryWh(session, designCapacityMah) * overlapRatio
            if (wh <= 0.0 || !wh.isFinite()) continue

            val efficiency = if (session.plugType == PlugType.WIRELESS) WIRELESS_EFFICIENCY else WIRED_EFFICIENCY
            totalBatteryWh += wh
            totalWallWh += (wh / efficiency)
            count += 1
            if (sStart < earliestStart) earliestStart = sStart
            if (sEnd > latestEnd) latestEnd = sEnd
        }

        val totalWallKwh = totalWallWh / 1000.0
        val totalCost = totalWallKwh * safePrice
        val co2Grams = totalWallKwh * CO2_GRAMS_PER_KWH

        val spanDays = when {
            windowStartMs != null && windowEndMs != null && windowEndMs > windowStartMs -> {
                val effectiveStart = if (dataStartMs != null && dataStartMs in windowStartMs until windowEndMs) {
                    dataStartMs
                } else {
                    windowStartMs
                }
                ((windowEndMs - effectiveStart) / DAY_MS).coerceAtLeast(1.0)
            }
            count > 0 && latestEnd > earliestStart ->
                ((latestEnd - earliestStart) / DAY_MS).coerceAtLeast(1.0)
            count > 0 -> 1.0
            else -> 0.0
        }

        val projectedYearlyKwh = if (count > 0 && spanDays >= 1.0) {
            (totalWallKwh / spanDays) * 365.0
        } else {
            null
        }
        val projectedYearlyCost = projectedYearlyKwh?.let { it * safePrice }

        return EnergyCostSummary(
            totalBatteryWh = totalBatteryWh,
            totalWallKwh = totalWallKwh,
            totalCost = totalCost,
            projectedYearlyKwh = projectedYearlyKwh,
            projectedYearlyCost = projectedYearlyCost,
            co2Grams = co2Grams,
            chargingSessionCount = count,
            spanDays = spanDays
        )
    }

    internal fun estimateSessionBatteryWh(
        session: BatterySessionEntity,
        designCapacityMah: Int
    ): Double {
        val metrics = BatteryAnalyticsEngine.computeSessionMetrics(session, designCapacityMah)
        val durationHours = metrics.durationMs / 3_600_000.0

        val avgVoltageV = when {
            session.minVoltageMv > 0 && session.maxVoltageMv > 0 ->
                ((session.minVoltageMv + session.maxVoltageMv) / 2.0) / 1000.0
            session.maxVoltageMv > 0 -> session.maxVoltageMv / 1000.0
            else -> DEFAULT_NOMINAL_VOLTAGE_V
        }

        // Prefer hardware Coulomb counter delta (mAh * V / 1000 = Wh) when positive
        val chargeMah = metrics.chargeDeltaMah
        if (chargeMah != null && chargeMah > 0.0) {
            return (chargeMah / 1000.0) * avgVoltageV
        }

        // Next prefer measured average power * duration
        val avgPowerW = metrics.effectiveAvgPowerW
        if (avgPowerW != null && avgPowerW > 0.0 && durationHours > 0.0) {
            return avgPowerW * durationHours
        }

        // Fallback: integer level gain * nominal design capacity * voltage
        val levelGain = (session.endLevel - session.startLevel).coerceAtLeast(0)
        if (levelGain > 0 && designCapacityMah > 0) {
            val estMah = (levelGain / 100.0) * designCapacityMah
            return (estMah / 1000.0) * avgVoltageV
        }

        return 0.0
    }

    private fun computeOverlapRatio(
        start: Long,
        end: Long,
        windowStartMs: Long?,
        windowEndMs: Long?
    ): Double {
        if (windowStartMs == null && windowEndMs == null) return 1.0
        val span = end - start
        val effStart = if (windowStartMs != null) max(start, windowStartMs) else start
        val effEnd = if (windowEndMs != null) kotlin.math.min(end, windowEndMs) else end
        if (span == 0L) {
            val after = windowStartMs == null || end >= windowStartMs
            val before = windowEndMs == null || start <= windowEndMs
            return if (after && before) 1.0 else 0.0
        }
        return ((effEnd - effStart).coerceAtLeast(0L).toDouble() / span.toDouble()).coerceIn(0.0, 1.0)
    }
}
