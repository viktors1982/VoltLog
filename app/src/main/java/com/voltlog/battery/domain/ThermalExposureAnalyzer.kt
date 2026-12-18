package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.roundToInt

enum class ThermalZone {
    COOL,       // < 30.0 °C
    OPTIMAL,    // 30.0 .. < 35.0 °C
    WARM,       // 35.0 .. < 40.0 °C
    HOT         // >= 40.0 °C
}

data class ThermalExposureReport(
    val totalDurationMs: Long,
    val coolDurationMs: Long,
    val optimalDurationMs: Long,
    val warmDurationMs: Long,
    val hotDurationMs: Long,
    val hotChargingDurationMs: Long,
    val hotActiveDurationMs: Long,
    val weightedAvgTempC: Double?,
    val peakTempC: Double?,
    val minTempC: Double?,
    val safetyScore: Int, // 0..100 (100 = cool/optimal, lower = heavy >=35C/40C stress)
    val sampleCount: Int
) {
    val coolPercent: Double get() = pctOf(coolDurationMs)
    val optimalPercent: Double get() = pctOf(optimalDurationMs)
    val warmPercent: Double get() = pctOf(warmDurationMs)
    val hotPercent: Double get() = pctOf(hotDurationMs)

    val hasElevatedHeat: Boolean get() = hotDurationMs > 0L || warmPercent >= 25.0

    private fun pctOf(partMs: Long): Double {
        if (totalDurationMs <= 0L) return 0.0
        return (partMs * 100.0 / totalDurationMs).coerceIn(0.0, 100.0)
    }
}

/**
 * Computes time-weighted thermal zone exposure (<30°C, 30-35°C, 35-40°C, >=40°C) and an
 * Arrhenius-inspired Battery Thermal Safety Score (0-100) from chronological samples.
 * Gaps longer than [MAX_INTERVAL_MS] (e.g., screen-off deep sleep pauses) are capped so
 * idle sleep gaps never distort active thermal exposure.
 */
object ThermalExposureAnalyzer {

    const val COOL_UPPER_C = 30.0
    const val OPTIMAL_UPPER_C = 35.0
    const val WARM_UPPER_C = 40.0
    private const val MAX_INTERVAL_MS = 120_000L

    fun classifyZone(tempC: Double): ThermalZone = when {
        tempC < COOL_UPPER_C -> ThermalZone.COOL
        tempC < OPTIMAL_UPPER_C -> ThermalZone.OPTIMAL
        tempC < WARM_UPPER_C -> ThermalZone.WARM
        else -> ThermalZone.HOT
    }

    fun analyze(samples: List<BatterySampleEntity>): ThermalExposureReport {
        val valid = samples
            .filter { it.temperatureTenthsC in -400..1000 }
            .sortedWith(compareBy<BatterySampleEntity> { it.timestampMs }.thenBy { it.id })

        if (valid.isEmpty()) {
            return ThermalExposureReport(
                totalDurationMs = 0L,
                coolDurationMs = 0L,
                optimalDurationMs = 0L,
                warmDurationMs = 0L,
                hotDurationMs = 0L,
                hotChargingDurationMs = 0L,
                hotActiveDurationMs = 0L,
                weightedAvgTempC = null,
                peakTempC = null,
                minTempC = null,
                safetyScore = 100,
                sampleCount = 0
            )
        }

        if (valid.size == 1) {
            val temp = valid[0].temperatureC
            val zone = classifyZone(temp)
            return ThermalExposureReport(
                totalDurationMs = 0L,
                coolDurationMs = 0L,
                optimalDurationMs = 0L,
                warmDurationMs = 0L,
                hotDurationMs = 0L,
                hotChargingDurationMs = 0L,
                hotActiveDurationMs = 0L,
                weightedAvgTempC = temp,
                peakTempC = temp,
                minTempC = temp,
                safetyScore = scoreForSingleZone(zone),
                sampleCount = 1
            )
        }

        var coolMs = 0L
        var optimalMs = 0L
        var warmMs = 0L
        var hotMs = 0L
        var hotChargingMs = 0L
        var hotActiveMs = 0L
        var weightedTempSum = 0.0
        var totalMs = 0L
        var minTemp = Double.POSITIVE_INFINITY
        var maxTemp = Double.NEGATIVE_INFINITY

        for (s in valid) {
            val t = s.temperatureC
            if (t < minTemp) minTemp = t
            if (t > maxTemp) maxTemp = t
        }

        for (i in 0 until valid.lastIndex) {
            val cur = valid[i]
            val next = valid[i + 1]
            val rawDelta = next.timestampMs - cur.timestampMs
            if (rawDelta <= 0L) continue
            val dt = rawDelta.coerceAtMost(MAX_INTERVAL_MS)
            val midTemp = (cur.temperatureC + next.temperatureC) / 2.0

            totalMs += dt
            weightedTempSum += midTemp * dt

            when (classifyZone(midTemp)) {
                ThermalZone.COOL -> coolMs += dt
                ThermalZone.OPTIMAL -> optimalMs += dt
                ThermalZone.WARM -> warmMs += dt
                ThermalZone.HOT -> {
                    hotMs += dt
                    if (cur.mode == SessionMode.CHARGING || cur.mode == SessionMode.FULL_PLUGGED) {
                        hotChargingMs += dt
                    } else if (cur.mode == SessionMode.DISCHARGING_ACTIVE) {
                        hotActiveMs += dt
                    }
                }
            }
        }

        val weightedAvg = if (totalMs > 0L) {
            weightedTempSum / totalMs
        } else {
            valid.map { it.temperatureC }.average()
        }

        val peakPenalty = when {
            maxTemp >= 45.0 -> 15.0
            maxTemp >= 42.0 -> 8.0
            maxTemp >= 40.0 -> 4.0
            else -> 0.0
        }
        val safetyScore = if (totalMs > 0L) {
            val warmFrac = warmMs.toDouble() / totalMs
            val hotFrac = hotMs.toDouble() / totalMs
            val rawScore = 100.0 - (warmFrac * 35.0) - (hotFrac * 85.0) - peakPenalty
            rawScore.roundToInt().coerceIn(0, 100)
        } else {
            (scoreForSingleZone(classifyZone(weightedAvg)) - peakPenalty).roundToInt().coerceIn(0, 100)
        }

        return ThermalExposureReport(
            totalDurationMs = totalMs,
            coolDurationMs = coolMs,
            optimalDurationMs = optimalMs,
            warmDurationMs = warmMs,
            hotDurationMs = hotMs,
            hotChargingDurationMs = hotChargingMs,
            hotActiveDurationMs = hotActiveMs,
            weightedAvgTempC = weightedAvg,
            peakTempC = maxTemp.takeIf { it.isFinite() },
            minTempC = minTemp.takeIf { it.isFinite() },
            safetyScore = safetyScore,
            sampleCount = valid.size
        )
    }

    private fun scoreForSingleZone(zone: ThermalZone): Int = when (zone) {
        ThermalZone.COOL -> 100
        ThermalZone.OPTIMAL -> 95
        ThermalZone.WARM -> 72
        ThermalZone.HOT -> 40
    }
}
