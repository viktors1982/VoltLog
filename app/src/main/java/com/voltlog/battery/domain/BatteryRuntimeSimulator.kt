package com.voltlog.battery.domain

import kotlin.math.max
import kotlin.math.roundToLong

data class DischargeSimulationResult(
    val startLevelPercent: Int,
    val drawWatts: Double,
    val drawCurrentMa: Double,
    val minutesTo20Percent: Long?,
    val minutesToEmpty: Long,
    val ratePercentPerHour: Double
)

data class ChargeSimulationResult(
    val startLevelPercent: Int,
    val targetLevelPercent: Int,
    val chargerWatts: Double,
    val estimatedMinutes: Long,
    val ccMinutes: Long,
    val cvTaperMinutes: Long,
    val energyAddedWh: Double
)

/**
 * Interactive "What-If" battery runtime & charge duration simulator.
 * Models constant-current (CC) up to 80% SoC and constant-voltage (CV) taper above 80%
 * (1.45x effective slowdown between 80-90% and 2.3x slowdown between 90-100%) to match
 * real-world smartphone Li-ion USB-PD charging physics.
 */
object BatteryRuntimeSimulator {

    private const val NOMINAL_VOLTAGE_V = 3.88
    private const val MAX_SIM_MINUTES = 14L * 24L * 60L // 14 days cap

    fun simulateDischarge(
        startLevelPercent: Int,
        designCapacityMah: Int,
        drawWatts: Double,
        healthPercent: Double = 100.0
    ): DischargeSimulationResult {
        val level = startLevelPercent.coerceIn(1, 100)
        val safeCap = designCapacityMah.coerceIn(500, 25_000)
        val safeHealth = (healthPercent.takeIf { it.isFinite() } ?: 100.0).coerceIn(50.0, 110.0) / 100.0
        val safeWatts = (drawWatts.takeIf { it.isFinite() } ?: 2.5).coerceIn(0.05, 30.0)

        val effectiveWh = (safeCap * safeHealth / 1000.0) * NOMINAL_VOLTAGE_V
        val remainingWh = effectiveWh * (level / 100.0)
        val hoursToEmpty = remainingWh / safeWatts
        val minutesToEmpty = (hoursToEmpty * 60.0).roundToLong().coerceIn(1L, MAX_SIM_MINUTES)

        val minutesTo20 = if (level > 20) {
            val whAbove20 = effectiveWh * ((level - 20) / 100.0)
            ((whAbove20 / safeWatts) * 60.0).roundToLong().coerceIn(1L, MAX_SIM_MINUTES)
        } else {
            null
        }

        val drawMa = (safeWatts / NOMINAL_VOLTAGE_V) * 1000.0
        val ratePctPerHour = (safeWatts / effectiveWh) * 100.0

        return DischargeSimulationResult(
            startLevelPercent = level,
            drawWatts = safeWatts,
            drawCurrentMa = drawMa,
            minutesTo20Percent = minutesTo20,
            minutesToEmpty = minutesToEmpty,
            ratePercentPerHour = ratePctPerHour
        )
    }

    fun simulateCharge(
        startLevelPercent: Int,
        targetLevelPercent: Int,
        designCapacityMah: Int,
        chargerWatts: Double,
        healthPercent: Double = 100.0
    ): ChargeSimulationResult {
        val start = startLevelPercent.coerceIn(0, 99)
        val target = targetLevelPercent.coerceIn(start + 1, 100)
        val safeCap = designCapacityMah.coerceIn(500, 25_000)
        val safeHealth = (healthPercent.takeIf { it.isFinite() } ?: 100.0).coerceIn(50.0, 110.0) / 100.0
        val safeWatts = (chargerWatts.takeIf { it.isFinite() } ?: 15.0).coerceIn(1.0, 120.0)

        val effectiveWh = (safeCap * safeHealth / 1000.0) * NOMINAL_VOLTAGE_V
        val ccEnd = target.coerceAtMost(80)
        val ccPct = (ccEnd - start).coerceAtLeast(0)
        val cvMidStart = max(start, 80)
        val cvMidEnd = target.coerceAtMost(90)
        val cvMidPct = (cvMidEnd - cvMidStart).coerceAtLeast(0)
        val cvTopStart = max(start, 90)
        val cvTopPct = (target - cvTopStart).coerceAtLeast(0)

        val ccWh = effectiveWh * (ccPct / 100.0)
        val cvMidWh = effectiveWh * (cvMidPct / 100.0)
        val cvTopWh = effectiveWh * (cvTopPct / 100.0)

        val ccHours = ccWh / safeWatts
        // Above 80%, power tapers linearly/exponentially; model realistic smartphone CV curve:
        val cvMidWatts = safeWatts.coerceAtMost(18.0) / 1.45
        val cvTopWatts = safeWatts.coerceAtMost(10.0) / 2.2
        val cvHours = (cvMidWh / max(cvMidWatts, 1.0)) + (cvTopWh / max(cvTopWatts, 0.8))

        val ccMin = (ccHours * 60.0).roundToLong().coerceAtLeast(0L)
        val cvMin = (cvHours * 60.0).roundToLong().coerceAtLeast(0L)
        val totalMin = (ccMin + cvMin).coerceIn(1L, MAX_SIM_MINUTES)

        return ChargeSimulationResult(
            startLevelPercent = start,
            targetLevelPercent = target,
            chargerWatts = safeWatts,
            estimatedMinutes = totalMin,
            ccMinutes = ccMin,
            cvTaperMinutes = cvMin,
            energyAddedWh = ccWh + cvMidWh + cvTopWh
        )
    }
}
