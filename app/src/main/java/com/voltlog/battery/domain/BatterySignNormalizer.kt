package com.voltlog.battery.domain

import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.CurrentSignMode
import com.voltlog.battery.data.model.CurrentUnitMode
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.PlugType
import kotlin.math.abs

data class NormalizedCurrentResult(
    val currentNowMa: Double?,
    val currentAvgMa: Double?,
    val voltageMv: Int,
    val powerMw: Double?,
    val updatedPolarity: DetectedPolarity
)

/**
 * Normalizes Android BatteryManager current readings across OEM hardware differences.
 *
 * Normalized sign convention throughout VoltLog:
 *  - Positive (+) = current / power entering the battery (Charging)
 *  - Negative (-) = current / power leaving the battery (Discharging)
 *
 * Many Google Pixel fuel gauges report inverted signs (negative while charging, positive while
 * discharging). Auto-detection uses physically unambiguous unplugged-discharging samples as ground
 * truth, with provisional calibration when first opened while charging.
 */
object BatterySignNormalizer {

    private const val CALIBRATION_THRESHOLD_UA = 20_000L // 20 mA noise floor
    private const val CALIBRATION_THRESHOLD_MA = 20L
    private const val DUAL_CELL_FULL_PACK_VOLTAGE_MV = 6_500

    fun isValidRawCurrent(raw: Int): Boolean {
        return raw != Int.MIN_VALUE && raw != Int.MAX_VALUE
    }

    fun normalizeChargeCounterUah(rawChargeCounter: Int, dualCellMode: Boolean = false): Long? {
        if (rawChargeCounter !in 1 until Int.MAX_VALUE) return null
        val base = rawChargeCounter.toLong()
        return if (dualCellMode) base * 2L else base
    }

    fun normalizeVoltageMv(rawVoltage: Int): Int {
        return when {
            rawVoltage <= 0 -> 0
            rawVoltage in 1..20 -> rawVoltage * 1000
            rawVoltage > 20_000 -> rawVoltage / 1000
            else -> rawVoltage
        }
    }

    fun normalize(
        rawCurrentNow: Int,
        rawCurrentAvg: Int,
        chargeStatus: BatteryChargeStatus,
        plugType: PlugType,
        voltageMvRaw: Int,
        signMode: CurrentSignMode,
        persistedPolarity: DetectedPolarity,
        unitMode: CurrentUnitMode,
        dualCellMode: Boolean = false
    ): NormalizedCurrentResult {
        val validNow = isValidRawCurrent(rawCurrentNow)
        val validAvg = isValidRawCurrent(rawCurrentAvg)

        val calibrationSignal = when {
            validNow && rawCurrentNow != 0 -> rawCurrentNow
            validAvg && rawCurrentAvg != 0 -> rawCurrentAvg
            else -> null
        }

        val updatedPolarity = detectPolarity(
            rawCurrentSignal = calibrationSignal,
            chargeStatus = chargeStatus,
            plugType = plugType,
            signMode = signMode,
            persistedPolarity = persistedPolarity,
            unitMode = unitMode
        )

        val effectivePolarity = when (signMode) {
            CurrentSignMode.STANDARD -> DetectedPolarity.STANDARD
            CurrentSignMode.INVERTED -> DetectedPolarity.INVERTED
            CurrentSignMode.AUTO -> updatedPolarity
        }

        val cellMultiplier = if (dualCellMode) 2.0 else 1.0

        val baseCurrentNowMa = if (validNow) {
            applyPolarityAndUnit(rawCurrentNow, effectivePolarity, chargeStatus, plugType, unitMode)
        } else {
            null
        }
        val currentNowMa = baseCurrentNowMa?.times(cellMultiplier)

        val baseCurrentAvgMa = if (validAvg) {
            applyPolarityAndUnit(rawCurrentAvg, effectivePolarity, chargeStatus, plugType, unitMode)
        } else {
            null
        }
        val currentAvgMa = baseCurrentAvgMa?.times(cellMultiplier)

        val voltageMv = normalizeVoltageMv(voltageMvRaw)
        // Standard 2S dual-cell OEM kernels report halved single-cell voltage (~3.8–4.4V), so
        // multiplying current by 2 yields true total pack power (2 * I_cell * V_cell).
        // If a kernel already reports true 2S pack voltage (>= 6.5V), use unmultiplied series current
        // (I_series * V_pack) so total power is never double-counted.
        val powerCurrentMa = if (dualCellMode && voltageMv >= DUAL_CELL_FULL_PACK_VOLTAGE_MV) {
            baseCurrentNowMa
        } else {
            currentNowMa
        }
        val powerMw = if (powerCurrentMa != null && voltageMv > 0) {
            powerCurrentMa * (voltageMv / 1000.0)
        } else {
            null
        }

        return NormalizedCurrentResult(
            currentNowMa = currentNowMa,
            currentAvgMa = currentAvgMa,
            voltageMv = voltageMv,
            powerMw = powerMw,
            updatedPolarity = updatedPolarity
        )
    }

    private fun detectPolarity(
        rawCurrentSignal: Int?,
        chargeStatus: BatteryChargeStatus,
        plugType: PlugType,
        signMode: CurrentSignMode,
        persistedPolarity: DetectedPolarity,
        unitMode: CurrentUnitMode
    ): DetectedPolarity {
        if (signMode != CurrentSignMode.AUTO || rawCurrentSignal == null || rawCurrentSignal == 0) {
            return persistedPolarity
        }

        val threshold = when (unitMode) {
            CurrentUnitMode.MICROAMPS -> CALIBRATION_THRESHOLD_UA
            CurrentUnitMode.MILLIAMPS -> CALIBRATION_THRESHOLD_MA
        }

        // Convert to Long before abs() to avoid Int.MIN_VALUE overflow.
        val magnitude = abs(rawCurrentSignal.toLong())
        if (magnitude < threshold) {
            return persistedPolarity
        }

        // Unplugged is physically unambiguous: without an external power source, current MUST
        // be leaving the battery (handles OEMs reporting either DISCHARGING or NOT_CHARGING).
        if (plugType == PlugType.NONE) {
            return if (rawCurrentSignal < 0) {
                DetectedPolarity.STANDARD
            } else {
                DetectedPolarity.INVERTED
            }
        }

        // Provisional calibration if app starts while plugged in and charging with no prior knowledge.
        if (persistedPolarity == DetectedPolarity.UNKNOWN &&
            chargeStatus == BatteryChargeStatus.CHARGING
        ) {
            return if (rawCurrentSignal > 0) {
                DetectedPolarity.STANDARD
            } else {
                DetectedPolarity.INVERTED
            }
        }

        return persistedPolarity
    }

    private fun applyPolarityAndUnit(
        raw: Int,
        effectivePolarity: DetectedPolarity,
        chargeStatus: BatteryChargeStatus,
        plugType: PlugType,
        unitMode: CurrentUnitMode
    ): Double {
        if (raw == 0) return 0.0

        val scale = when (unitMode) {
            CurrentUnitMode.MICROAMPS -> 1000.0
            CurrentUnitMode.MILLIAMPS -> 1.0
        }
        val rawMa = raw.toDouble() / scale

        return when (effectivePolarity) {
            DetectedPolarity.STANDARD -> rawMa
            DetectedPolarity.INVERTED -> -rawMa
            DetectedPolarity.UNKNOWN -> when {
                plugType == PlugType.NONE -> -abs(rawMa)
                chargeStatus == BatteryChargeStatus.DISCHARGING -> -abs(rawMa)
                chargeStatus == BatteryChargeStatus.CHARGING -> abs(rawMa)
                else -> rawMa
            }
        }
    }
}
