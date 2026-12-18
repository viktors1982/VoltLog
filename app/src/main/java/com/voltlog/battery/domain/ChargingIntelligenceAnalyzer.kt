package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.abs
import kotlin.math.roundToInt

// =================================================================================================
// Feature #7: Wired vs Wireless (Qi/Qi2) vs USB Charging Efficiency & Thermal Penalty Comparator
// =================================================================================================

data class ChargingSourceStat(
    val plugType: PlugType,
    val sessionCount: Int,
    val totalDurationMs: Long,
    val totalLevelGained: Int,
    val avgPowerW: Double,
    val peakPowerW: Double,
    val avgTempC: Double,
    val maxTempC: Double,
    val thermalEfficiencyWPerC: Double? // Watts delivered per °C above 25°C ambient baseline
)

data class ChargingSourceComparison(
    val stats: List<ChargingSourceStat>,
    val wirelessTempPenaltyC: Double?,   // Wireless avgTempC - Wired AC avgTempC (positive = wireless hotter)
    val wiredSpeedAdvantageRatio: Double? // Wired AC avgPowerW / Wireless avgPowerW
)

/**
 * Compares Wired AC (USB-PD/PPS), Wireless (Qi/Qi2), USB, and Dock charging efficiency & thermal
 * cost so users see the exact heat penalty and speed trade-off of each charging method.
 */
object ChargingSourceComparator {

    fun compare(sessions: List<BatterySessionEntity>): ChargingSourceComparison {
        val charging = sessions.filter {
            it.mode == SessionMode.CHARGING &&
                it.plugType != PlugType.NONE &&
                (it.endTimeMs - it.startTimeMs) >= 60_000L
        }
        if (charging.isEmpty()) {
            return ChargingSourceComparison(emptyList(), null, null)
        }

        val grouped = charging.groupBy { it.plugType }
        val stats = grouped.mapNotNull { (plug, list) ->
            var totalDurMs = 0L
            var totalGain = 0
            var weightedPower = 0.0
            var powerDurMs = 0L
            var weightedTemp = 0.0
            var peakW = 0.0
            var maxT = Double.NEGATIVE_INFINITY

            for (s in list) {
                val dur = (s.endTimeMs - s.startTimeMs).coerceAtLeast(1L)
                totalDurMs += dur
                totalGain += (s.endLevel - s.startLevel).coerceAtLeast(0)
                weightedTemp += s.avgTempC * dur
                if (s.maxTempC > maxT) maxT = s.maxTempC
                if (s.powerSampleCount > 0 && s.avgPowerW.isFinite() && s.avgPowerW > 0.0) {
                    weightedPower += s.avgPowerW * dur
                    powerDurMs += dur
                    if (s.peakAbsPowerW > peakW) peakW = s.peakAbsPowerW
                }
            }
            if (totalDurMs <= 0L) return@mapNotNull null
            val avgP = if (powerDurMs > 0L) weightedPower / powerDurMs else 0.0
            val avgT = weightedTemp / totalDurMs
            val tempAboveAmbient = (avgT - 25.0).coerceAtLeast(1.0)
            val efficiency = if (avgP > 0.2) avgP / tempAboveAmbient else null

            ChargingSourceStat(
                plugType = plug,
                sessionCount = list.size,
                totalDurationMs = totalDurMs,
                totalLevelGained = totalGain,
                avgPowerW = avgP,
                peakPowerW = peakW,
                avgTempC = avgT,
                maxTempC = if (maxT.isFinite()) maxT else avgT,
                thermalEfficiencyWPerC = efficiency
            )
        }.sortedByDescending { it.avgPowerW }

        val ac = stats.firstOrNull { it.plugType == PlugType.AC }
        val wireless = stats.firstOrNull { it.plugType == PlugType.WIRELESS }

        val tempPenalty = if (ac != null && wireless != null) {
            wireless.avgTempC - ac.avgTempC
        } else {
            null
        }
        val speedRatio = if (ac != null && wireless != null && wireless.avgPowerW >= 0.5 && ac.avgPowerW >= 0.5) {
            ac.avgPowerW / wireless.avgPowerW
        } else {
            null
        }

        return ChargingSourceComparison(
            stats = stats,
            wirelessTempPenaltyC = tempPenalty,
            wiredSpeedAdvantageRatio = speedRatio
        )
    }
}

// =================================================================================================
// Feature #8: 100% Trickle Soak & Overnight Saturation Detector
// =================================================================================================

enum class SoakRiskGrade(val badge: String) {
    A_PLUS("A+"),
    A("A"),
    B("B"),
    C("C"),
    D("D")
}

data class TrickleSoakReport(
    val totalSoakDurationMs: Long,       // Plugged at >= 98% (FULL_PLUGGED)
    val longestSingleSoakMs: Long,
    val highTempSoakDurationMs: Long,    // Plugged at >= 98% AND >= 35 °C
    val soakEventCount: Int,             // distinct events >= 15 min
    val overnightSoakCount: Int,         // events >= 2 hours
    val bypassHoldDurationMs: Long,      // FULL_PLUGGED held at <= 85% (Pixel 80% Limit / Bypass!)
    val grade: SoakRiskGrade
)

/**
 * Audits time spent "soaking" at 98–100% on the charger (a top cause of high-voltage SEI growth,
 * especially on warm wireless pads overnight) vs healthy 80% Bypass Hold time.
 */
object TrickleSoakAnalyzer {

    private const val MIN_SOAK_EVENT_MS = 15L * 60_000L
    private const val OVERNIGHT_SOAK_MS = 2L * 3_600_000L

    fun analyze(sessions: List<BatterySessionEntity>): TrickleSoakReport {
        var totalSoakMs = 0L
        var longestSoakMs = 0L
        var hotSoakMs = 0L
        var soakEvents = 0
        var overnightSoaks = 0
        var bypassHoldMs = 0L

        for (s in sessions) {
            if (s.mode != SessionMode.FULL_PLUGGED) continue
            val durMs = (s.endTimeMs - s.startTimeMs).coerceAtLeast(0L)
            if (durMs <= 0L) continue

            // Distinguish healthy 80%/85% charge-limit bypass hold from 100% peak-voltage soak!
            if (s.endLevel <= 85 && s.startLevel <= 85) {
                bypassHoldMs += durMs
                continue
            }

            if (s.endLevel >= 98 || s.startLevel >= 98) {
                totalSoakMs += durMs
                if (durMs > longestSoakMs) longestSoakMs = durMs
                if (s.avgTempC >= 35.0 || s.maxTempC >= 38.0) {
                    hotSoakMs += durMs
                }
                if (durMs >= MIN_SOAK_EVENT_MS) {
                    soakEvents += 1
                }
                if (durMs >= OVERNIGHT_SOAK_MS) {
                    overnightSoaks += 1
                }
            }
        }

        val totalHours = totalSoakMs / 3_600_000.0
        val hotMinutes = hotSoakMs / 60_000.0
        val grade = when {
            totalHours < 0.25 && hotMinutes < 5.0 -> SoakRiskGrade.A_PLUS
            totalHours < 1.5 && hotMinutes < 15.0 -> SoakRiskGrade.A
            totalHours < 4.0 && hotMinutes < 45.0 -> SoakRiskGrade.B
            totalHours < 10.0 -> SoakRiskGrade.C
            else -> SoakRiskGrade.D
        }

        return TrickleSoakReport(
            totalSoakDurationMs = totalSoakMs,
            longestSingleSoakMs = longestSoakMs,
            highTempSoakDurationMs = hotSoakMs,
            soakEventCount = soakEvents,
            overnightSoakCount = overnightSoaks,
            bypassHoldDurationMs = bypassHoldMs,
            grade = grade
        )
    }
}

// =================================================================================================
// Feature #9: Bypass Charging & Direct-Power Session Detector
// =================================================================================================

enum class BypassPowerMode {
    INACTIVE,
    LIMIT_80_BYPASS,   // Plugged, NOT_CHARGING/FULL, near 78..85%, |I| <= 100 mA
    THERMAL_PAUSE,     // Plugged, NOT_CHARGING, warm >= 39 °C, |I| <= 100 mA
    FULL_FLOAT_HOLD    // Plugged, FULL/NOT_CHARGING at >= 98%, |I| <= 80 mA
}

data class BypassPowerStatus(
    val mode: BypassPowerMode,
    val isBypassActive: Boolean,
    val cellCurrentMa: Double?
)

/**
 * Detects real-time hardware Bypass / Direct-Power operation (such as Google Pixel 80% Charge
 * Limit bypass, Samsung Pause USB PD, or gaming direct-power modes) where external AC power runs
 * the device mainboard directly with near-zero net current entering or leaving the battery cell.
 */
object BypassChargingDetector {

    private const val BYPASS_CURRENT_LIMIT_MA = 100.0
    private const val FLOAT_CURRENT_LIMIT_MA = 80.0

    fun detectLive(reading: LiveBatteryReading?): BypassPowerStatus {
        if (reading == null || reading.plugType == PlugType.NONE) {
            return BypassPowerStatus(BypassPowerMode.INACTIVE, false, reading?.currentNowMa)
        }
        val currentMa = reading.currentNowMa?.takeIf { it.isFinite() }
        val absCurrent = currentMa?.let { abs(it) }
        val isHoldStatus = reading.mode == SessionMode.FULL_PLUGGED ||
            reading.chargeStatus == BatteryChargeStatus.NOT_CHARGING ||
            reading.chargeStatus == BatteryChargeStatus.FULL

        if (!isHoldStatus) {
            return BypassPowerStatus(BypassPowerMode.INACTIVE, false, currentMa)
        }

        val mode = when {
            reading.levelPercent in 70..88 && (absCurrent == null || absCurrent <= BYPASS_CURRENT_LIMIT_MA) ->
                BypassPowerMode.LIMIT_80_BYPASS
            reading.temperatureC >= 39.0 && reading.levelPercent < 98 &&
                (absCurrent == null || absCurrent <= BYPASS_CURRENT_LIMIT_MA) ->
                BypassPowerMode.THERMAL_PAUSE
            reading.levelPercent >= 98 && (absCurrent == null || absCurrent <= FLOAT_CURRENT_LIMIT_MA) ->
                BypassPowerMode.FULL_FLOAT_HOLD
            else -> BypassPowerMode.INACTIVE
        }

        return BypassPowerStatus(
            mode = mode,
            isBypassActive = mode == BypassPowerMode.LIMIT_80_BYPASS || mode == BypassPowerMode.THERMAL_PAUSE,
            cellCurrentMa = currentMa
        )
    }
}

// =================================================================================================
// Feature #10: Per-Session Charging Quality Score (0–100, A+–D) & CC/CV Phase Breakdown
// =================================================================================================

enum class ChargeQualityGrade(val badge: String) {
    A_PLUS("A+"),
    A("A"),
    B("B"),
    C("C"),
    D("D")
}

data class ChargingSessionScore(
    val score: Int,                  // 0..100
    val grade: ChargeQualityGrade,
    val thermalScore: Int,           // 0..40
    val socCeilingScore: Int,        // 0..30
    val cRateScore: Int,             // 0..20
    val stabilityScore: Int,         // 0..10
    val ccPhaseDurationMs: Long,
    val cvTaperDurationMs: Long,
    val energyAddedWh: Double?,
    val peakCRate: Double?
)

/**
 * Evaluates every charging session on a 0–100 longevity & efficiency scale (A+ to D) across four
 * electrochemical pillars: Thermal Safety (40 pts), SoC Ceiling (30 pts), C-Rate Gentleness (20 pts),
 * and Power Stability (10 pts), plus exact CC (<80%) vs CV (>=80%) phase durations.
 */
object ChargingSessionScorer {

    fun score(
        session: BatterySessionEntity,
        designCapacityMah: Int,
        samples: List<BatterySampleEntity> = emptyList()
    ): ChargingSessionScore? {
        if (session.mode != SessionMode.CHARGING) return null
        val durationMs = (session.endTimeMs - session.startTimeMs).coerceAtLeast(0L)
        if (durationMs < 60_000L && session.endLevel <= session.startLevel) return null

        // 1. Thermal pillar (40 pts)
        val thermalScore = when {
            session.maxTempC < 34.0 && session.avgTempC < 31.5 -> 40
            session.maxTempC < 37.0 && session.avgTempC < 34.0 -> 35
            session.maxTempC < 40.0 -> 28
            session.maxTempC < 42.5 -> 18
            session.maxTempC < 45.0 -> 10
            else -> 4
        }

        // 2. SoC ceiling pillar (30 pts)
        val socScore = when {
            session.endLevel in 60..82 -> 30
            session.endLevel in 83..87 -> 24
            session.endLevel in 88..94 -> 18
            session.endLevel < 60 -> 26 // short top-up is chemically gentle
            else -> 10 // topped off to 95-100%
        }

        // 3. C-rate gentleness pillar (20 pts)
        val cap = designCapacityMah.coerceAtLeast(500).toDouble()
        val peakC = session.peakAbsCurrentMa.takeIf { session.currentSampleCount > 0 && it > 0.0 }?.div(cap)
        val avgC = abs(session.avgCurrentMa).takeIf { session.currentSampleCount > 0 && it > 0.0 }?.div(cap)
        val effectiveC = avgC ?: peakC ?: 0.5
        val cRateScore = when {
            effectiveC <= 0.60 -> 20
            effectiveC <= 0.90 -> 17
            effectiveC <= 1.25 -> 13
            effectiveC <= 1.75 -> 9
            else -> 5
        }

        // 4. Power stability pillar (10 pts)
        val stabilityScore = when {
            session.powerSampleCount <= 0 || session.peakAbsPowerW <= 0.5 -> 7
            else -> {
                val ratio = (abs(session.avgPowerW) / session.peakAbsPowerW).coerceIn(0.0, 1.0)
                when {
                    ratio >= 0.72 -> 10
                    ratio >= 0.55 -> 8
                    ratio >= 0.40 -> 6
                    else -> 4
                }
            }
        }

        val total = (thermalScore + socScore + cRateScore + stabilityScore).coerceIn(0, 100)
        val grade = when {
            total >= 90 -> ChargeQualityGrade.A_PLUS
            total >= 80 -> ChargeQualityGrade.A
            total >= 68 -> ChargeQualityGrade.B
            total >= 54 -> ChargeQualityGrade.C
            else -> ChargeQualityGrade.D
        }

        // CC vs CV phase durations from samples if provided, otherwise proportional estimate
        val (ccMs, cvMs) = computeCcCvSplit(session, samples, durationMs)

        // Energy added in Wh
        val energyWh = when {
            session.startChargeCounterUah != null && session.endChargeCounterUah != null &&
                session.endChargeCounterUah > session.startChargeCounterUah -> {
                val deltaAh = (session.endChargeCounterUah - session.startChargeCounterUah) / 1_000_000.0
                val midV = ((session.minVoltageMv + session.maxVoltageMv) / 2000.0).coerceIn(3.5, 4.5)
                deltaAh * midV
            }
            session.powerSampleCount > 0 && session.avgPowerW > 0.1 -> {
                session.avgPowerW * (durationMs / 3_600_000.0)
            }
            else -> null
        }

        return ChargingSessionScore(
            score = total,
            grade = grade,
            thermalScore = thermalScore,
            socCeilingScore = socScore,
            cRateScore = cRateScore,
            stabilityScore = stabilityScore,
            ccPhaseDurationMs = ccMs,
            cvTaperDurationMs = cvMs,
            energyAddedWh = energyWh,
            peakCRate = peakC
        )
    }

    private fun computeCcCvSplit(
        session: BatterySessionEntity,
        samples: List<BatterySampleEntity>,
        totalDurationMs: Long
    ): Pair<Long, Long> {
        val sorted = samples
            .filter { s ->
                if (session.id > 0L) {
                    s.sessionId == session.id
                } else {
                    s.timestampMs in session.startTimeMs..session.endTimeMs &&
                        s.mode == SessionMode.CHARGING
                }
            }
            .sortedWith(compareBy<BatterySampleEntity> { it.timestampMs }.thenBy { it.id })
        if (sorted.size >= 2) {
            var cc = 0L
            var cv = 0L
            for (i in 0 until sorted.lastIndex) {
                val a = sorted[i]
                val b = sorted[i + 1]
                val dt = (b.timestampMs - a.timestampMs).coerceAtLeast(0L)
                if (dt == 0L) continue
                val midLevel = (a.levelPercent + b.levelPercent) / 2.0
                if (midLevel < 80.0) cc += dt else cv += dt
            }
            val measuredTotal = cc + cv
            if (measuredTotal > 0L) {
                if (totalDurationMs > 0L && measuredTotal != totalDurationMs) {
                    val ccMs = ((cc.toDouble() / measuredTotal.toDouble()) * totalDurationMs).toLong()
                        .coerceIn(0L, totalDurationMs)
                    return ccMs to (totalDurationMs - ccMs)
                }
                return cc to cv
            }
        }
        val below80 = (minOf(session.endLevel, 80) - minOf(session.startLevel, 80)).coerceAtLeast(0)
        val above80 = (maxOf(session.endLevel, 80) - maxOf(session.startLevel, 80)).coerceAtLeast(0)
        // CV phase runs ~1.8x slower per % than CC phase
        val weightedTotal = below80 + above80 * 1.8
        if (weightedTotal <= 0.0) {
            return if (session.startLevel >= 80) 0L to totalDurationMs else totalDurationMs to 0L
        }
        val ccFrac = (below80 / weightedTotal).coerceIn(0.0, 1.0)
        val ccMs = (totalDurationMs * ccFrac).toLong()
        return ccMs to (totalDurationMs - ccMs)
    }
}
