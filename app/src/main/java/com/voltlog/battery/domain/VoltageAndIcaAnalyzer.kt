package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.abs
import kotlin.math.roundToInt

// =================================================================================================
// Feature #5: Voltage-vs-SoC Open-Circuit Curve & Fuel Gauge Drift Diagnostics
// =================================================================================================

enum class FuelGaugeHealth {
    CALIBRATED,
    MINOR_DRIFT,
    RECALIBRATION_RECOMMENDED
}

data class VoltageSocBin(
    val socBucketCenter: Int,        // 5, 15, 25 ... 95
    val avgDischargeMv: Int?,
    val avgChargeMv: Int?,
    val estimatedOcvMv: Int,         // IR-compensated open-circuit voltage estimate
    val sampleCount: Int
)

data class VoltageProfileReport(
    val bins: List<VoltageSocBin>,
    val minObservedMv: Int?,
    val maxObservedMv: Int?,
    val highVoltageCeilingStress: Boolean, // peak >= 4380 mV
    val lowVoltageKneeSag: Boolean,        // < 3550 mV while SoC >= 15%
    val suddenPercentJumpCount: Int,       // |Δ%| >= 4% within <= 60s
    val nonMonotonicBinCount: Int,
    val fuelGaugeHealth: FuelGaugeHealth,
    val sampleCount: Int
)

/**
 * Builds an IR-compensated Voltage-vs-SoC profile and performs authentic hardware fuel-gauge
 * sanity diagnostics (debunking placebo "battery calibration" apps by checking real voltage
 * monotonicity, sudden percentage step jumps, low-SoC sag, and upper voltage ceiling stress).
 */
object VoltageProfileAnalyzer {

    private const val HIGH_VOLTAGE_CEILING_MV = 4380
    private const val LOW_VOLTAGE_SAG_MV = 3550
    private const val SUDDEN_JUMP_MIN_DELTA_PCT = 4
    private const val SUDDEN_CHARGE_JUMP_MIN_DELTA_PCT = 8
    private const val SUDDEN_JUMP_MAX_GAP_MS = 60_000L

    fun analyze(
        samples: List<BatterySampleEntity>,
        internalResistanceMilliohms: Double? = null
    ): VoltageProfileReport {
        val valid = samples
            .filter { it.voltageMv in 2600..5100 && it.levelPercent in 0..100 }
            .sortedWith(compareBy<BatterySampleEntity> { it.timestampMs }.thenBy { it.id })

        if (valid.isEmpty()) {
            return VoltageProfileReport(
                bins = emptyList(),
                minObservedMv = null,
                maxObservedMv = null,
                highVoltageCeilingStress = false,
                lowVoltageKneeSag = false,
                suddenPercentJumpCount = 0,
                nonMonotonicBinCount = 0,
                fuelGaugeHealth = FuelGaugeHealth.CALIBRATED,
                sampleCount = 0
            )
        }

        val rOhms = (internalResistanceMilliohms ?: 120.0).coerceIn(20.0, 500.0) / 1000.0

        // Group into 10% SoC buckets (0..9 -> 5, 10..19 -> 15, ..., 90..100 -> 95)
        val bucketMap = LinkedHashMap<Int, MutableList<BatterySampleEntity>>()
        for (s in valid) {
            val bucketIdx = (s.levelPercent / 10).coerceIn(0, 9)
            val center = bucketIdx * 10 + 5
            bucketMap.getOrPut(center) { mutableListOf() }.add(s)
        }

        val bins = bucketMap.entries
            .sortedBy { it.key }
            .map { (center, list) ->
                val chargeV = list.filter { it.mode == SessionMode.CHARGING }.map { it.voltageMv }
                val disV = list.filter { it.mode == SessionMode.DISCHARGING_ACTIVE || it.mode == SessionMode.IDLE_SCREEN_OFF }
                    .map { it.voltageMv }
                // IR-compensated OCV: V_ocv = V_terminal - I_signed * R_internal
                val ocvValues = list.map { sample ->
                    val iMa = sample.currentNowMa?.takeIf { it.isFinite() } ?: 0.0
                    (sample.voltageMv - (iMa * rOhms)).coerceIn(2600.0, 4800.0)
                }
                VoltageSocBin(
                    socBucketCenter = center,
                    avgDischargeMv = disV.takeIf { it.isNotEmpty() }?.average()?.roundToInt(),
                    avgChargeMv = chargeV.takeIf { it.isNotEmpty() }?.average()?.roundToInt(),
                    estimatedOcvMv = ocvValues.average().roundToInt(),
                    sampleCount = list.size
                )
            }

        var minMv = Int.MAX_VALUE
        var maxMv = Int.MIN_VALUE
        var lowSagDetected = false
        for (s in valid) {
            if (s.voltageMv < minMv) minMv = s.voltageMv
            if (s.voltageMv > maxMv) maxMv = s.voltageMv
            if (s.levelPercent >= 15 && s.voltageMv < LOW_VOLTAGE_SAG_MV) {
                lowSagDetected = true
            }
        }

        // Detect sudden percentage jumps (fuel gauge drift / sudden shutdown risk).
        // Ignore normal fast-charging upward steps (< 8%/min) so 65W-100W chargers aren't false positives.
        var suddenJumps = 0
        for (i in 0 until valid.lastIndex) {
            val a = valid[i]
            val b = valid[i + 1]
            val dt = b.timestampMs - a.timestampMs
            if (dt in 1L..SUDDEN_JUMP_MAX_GAP_MS && a.sessionId == b.sessionId) {
                val signedDelta = b.levelPercent - a.levelPercent
                val isChargingPair = a.mode == SessionMode.CHARGING && b.mode == SessionMode.CHARGING
                val isAbnormalJump = if (isChargingPair) {
                    signedDelta <= -SUDDEN_JUMP_MIN_DELTA_PCT || signedDelta >= SUDDEN_CHARGE_JUMP_MIN_DELTA_PCT
                } else {
                    abs(signedDelta) >= SUDDEN_JUMP_MIN_DELTA_PCT
                }
                if (isAbnormalJump) {
                    suddenJumps += 1
                }
            }
        }

        // Check monotonicity of estimated OCV across ascending SoC bins
        var nonMonotonic = 0
        for (i in 0 until bins.lastIndex) {
            // Allow 25mV measurement noise tolerance before flagging an inversion
            if (bins[i + 1].estimatedOcvMv + 25 < bins[i].estimatedOcvMv) {
                nonMonotonic += 1
            }
        }

        val health = when {
            suddenJumps >= 3 || (suddenJumps >= 1 && lowSagDetected) || nonMonotonic >= 2 ->
                FuelGaugeHealth.RECALIBRATION_RECOMMENDED
            suddenJumps >= 1 || lowSagDetected || nonMonotonic >= 1 ->
                FuelGaugeHealth.MINOR_DRIFT
            else -> FuelGaugeHealth.CALIBRATED
        }

        return VoltageProfileReport(
            bins = bins,
            minObservedMv = minMv.takeIf { it != Int.MAX_VALUE },
            maxObservedMv = maxMv.takeIf { it != Int.MIN_VALUE },
            highVoltageCeilingStress = maxMv >= HIGH_VOLTAGE_CEILING_MV,
            lowVoltageKneeSag = lowSagDetected,
            suddenPercentJumpCount = suddenJumps,
            nonMonotonicBinCount = nonMonotonic,
            fuelGaugeHealth = health,
            sampleCount = valid.size
        )
    }
}

// =================================================================================================
// Feature #6: Incremental Capacity (dQ/dV) Peak & Coulombic Balance Analysis
// =================================================================================================

data class DqDvPoint(
    val voltageMv: Int,
    val dqDvMahPerV: Double
)

data class IncrementalCapacityReport(
    val points: List<DqDvPoint>,
    val peakVoltageMv: Int?,
    val peakDqDvMahPerV: Double?,
    val coulombicBalancePercent: Double?, // Q_discharged / Q_charged adjusted ratio (typically 95..102%)
    val totalChargedMah: Double,
    val totalDischargedMah: Double
)

/**
 * Extracts Incremental Capacity (dQ/dV, in mAh/V) staging signatures from charging samples and
 * evaluates multi-session Coulombic charge-in vs discharge-out balance.
 */
object IncrementalCapacityAnalyzer {

    private const val VOLTAGE_STEP_MV = 40
    private const val MIN_VOLTAGE_SPAN_MV = 80
    private const val MIN_ANCHOR_DV_MV = 20
    private const val MAX_ANCHOR_DV_MV = 250
    private const val RESET_DROP_MV = 35

    fun analyze(
        chargingSamples: List<BatterySampleEntity>,
        sessions: List<BatterySessionEntity> = emptyList()
    ): IncrementalCapacityReport {
        val validCharge = chargingSamples
            .filter {
                it.mode == SessionMode.CHARGING &&
                    it.voltageMv in 3200..4700 &&
                    it.chargeCounterUah != null &&
                    it.chargeCounterUah > 0L
            }
            .sortedWith(compareBy<BatterySampleEntity> { it.timestampMs }.thenBy { it.id })

        val dqDvPoints = computeDqDvCurve(validCharge)
        val peak = dqDvPoints.maxByOrNull { it.dqDvMahPerV }

        // Multi-session Coulombic balance from valid Coulomb counter deltas
        var totalInMah = 0.0
        var totalOutMah = 0.0
        var netChargePctGain = 0
        var netDischargePctLoss = 0

        for (s in sessions) {
            val startUah = s.startChargeCounterUah ?: continue
            val endUah = s.endChargeCounterUah ?: continue
            if (startUah <= 0L || endUah <= 0L) continue
            val deltaMah = (endUah - startUah) / 1000.0
            when {
                s.mode == SessionMode.CHARGING && deltaMah > 20.0 && s.endLevel > s.startLevel -> {
                    totalInMah += deltaMah
                    netChargePctGain += (s.endLevel - s.startLevel)
                }
                (s.mode == SessionMode.DISCHARGING_ACTIVE || s.mode == SessionMode.IDLE_SCREEN_OFF) &&
                    deltaMah < -20.0 && s.startLevel > s.endLevel -> {
                    totalOutMah += abs(deltaMah)
                    netDischargePctLoss += (s.startLevel - s.endLevel)
                }
            }
        }

        // Normalize per-1% mAh extracted vs per-1% mAh put in so partial windows stay physically accurate
        val balancePct = if (totalInMah >= 300.0 && totalOutMah >= 300.0 && netChargePctGain >= 15 && netDischargePctLoss >= 15) {
            val mahPerPctIn = totalInMah / netChargePctGain
            val mahPerPctOut = totalOutMah / netDischargePctLoss
            ((mahPerPctOut / mahPerPctIn) * 100.0).coerceIn(70.0, 115.0)
        } else {
            null
        }

        return IncrementalCapacityReport(
            points = dqDvPoints,
            peakVoltageMv = peak?.voltageMv,
            peakDqDvMahPerV = peak?.dqDvMahPerV,
            coulombicBalancePercent = balancePct,
            totalChargedMah = totalInMah,
            totalDischargedMah = totalOutMah
        )
    }

    private fun computeDqDvCurve(samples: List<BatterySampleEntity>): List<DqDvPoint> {
        if (samples.size < 4) return emptyList()
        val minV = samples.minOf { it.voltageMv }
        val maxV = samples.maxOf { it.voltageMv }
        if (maxV - minV < MIN_VOLTAGE_SPAN_MV) return emptyList()

        // Anchor-stepped ΔQ/ΔV integration per session so high-frequency (2–5 s) telemetry
        // with 0–2 mV/sample rises and ±2 mV ADC noise preserves full ΔQ across flat staging plateaus.
        val binDeltaQ = LinkedHashMap<Int, Double>()
        val binDeltaV = LinkedHashMap<Int, Double>()

        val bySession = samples.groupBy { it.sessionId }
        for ((_, sessionSamples) in bySession) {
            if (sessionSamples.size < 2) continue
            var anchor = sessionSamples[0]
            for (i in 1 until sessionSamples.size) {
                val curr = sessionSamples[i]
                val dvMv = curr.voltageMv - anchor.voltageMv
                if (dvMv <= -RESET_DROP_MV) {
                    // Significant voltage dip (e.g. heavy load / thermal pause) — re-anchor cleanly
                    anchor = curr
                    continue
                }
                if (dvMv < MIN_ANCHOR_DV_MV) {
                    continue
                }
                if (dvMv > MAX_ANCHOR_DV_MV) {
                    // Large discontinuity gap — skip pair and advance anchor
                    anchor = curr
                    continue
                }
                val qA = anchor.chargeCounterUah
                val qB = curr.chargeCounterUah
                if (qA != null && qB != null) {
                    val dqMah = (qB - qA) / 1000.0
                    if (dqMah > 0.0 && dqMah <= 2500.0) {
                        val midV = (anchor.voltageMv + curr.voltageMv) / 2
                        val binCenter = ((midV / VOLTAGE_STEP_MV) * VOLTAGE_STEP_MV) + (VOLTAGE_STEP_MV / 2)
                        binDeltaQ[binCenter] = (binDeltaQ[binCenter] ?: 0.0) + dqMah
                        binDeltaV[binCenter] = (binDeltaV[binCenter] ?: 0.0) + (dvMv / 1000.0)
                    }
                }
                anchor = curr
            }
        }

        return binDeltaQ.keys
            .sorted()
            .mapNotNull { binV ->
                val dq = binDeltaQ[binV] ?: return@mapNotNull null
                val dvVolts = binDeltaV[binV] ?: return@mapNotNull null
                if (dvVolts < 0.01) return@mapNotNull null
                val ratio = (dq / dvVolts).coerceIn(0.0, 50_000.0)
                DqDvPoint(voltageMv = binV, dqDvMahPerV = ratio)
            }
    }
}
