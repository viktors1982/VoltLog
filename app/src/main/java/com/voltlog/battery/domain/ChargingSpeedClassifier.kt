package com.voltlog.battery.domain

import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode

enum class ChargingSpeedTier {
    ULTRA_FAST_PD,      // >= 27W AC/USB-PD PPS
    FAST_PD,            // >= 15W AC/USB-PD
    STANDARD_AC,        // >= 8W AC
    FAST_WIRELESS_QI2,  // >= 10W Wireless
    STANDARD_WIRELESS,  // < 10W Wireless
    USB_SLOW,           // USB host port or < 8W below 80%
    CV_TAPER,           // >= 80% SoC intentional voltage taper
    TRICKLE_HOLD,       // Full / Bypass / maintenance < 1.5W
    SLOW_CABLE_WARNING  // AC plugged, < 75% SoC, actively charging < 5W
}

data class ChargingClassification(
    val tier: ChargingSpeedTier,
    val powerWatts: Double,
    val isCableBottleneckSuspected: Boolean,
    val estimatedEfficiencyPercent: Int
)

/**
 * Classifies live charging behavior into power tiers (USB-PD PPS, Fast, Qi2 Wireless, CV Taper,
 * Trickle/Bypass) and detects likely faulty cables / weak adapters when AC charging underperforms
 * at low-to-mid state of charge.
 */
object ChargingSpeedClassifier {

    private const val ULTRA_FAST_W = 27.0
    private const val FAST_PD_W = 15.0
    private const val STANDARD_AC_W = 8.0
    private const val FAST_WIRELESS_W = 10.0
    private const val SLOW_AC_WARNING_W = 5.0
    private const val TRICKLE_W = 1.5

    fun classify(reading: LiveBatteryReading?): ChargingClassification? {
        if (reading == null) return null
        if (reading.plugType == PlugType.NONE) return null
        if (reading.mode != SessionMode.CHARGING && reading.mode != SessionMode.FULL_PLUGGED) {
            return null
        }

        val level = reading.levelPercent.coerceIn(0, 100)
        val measuredPowerW = reading.powerW?.takeIf { it.isFinite() }?.coerceAtLeast(0.0)

        if (reading.mode == SessionMode.FULL_PLUGGED ||
            reading.chargeStatus == BatteryChargeStatus.FULL ||
            reading.chargeStatus == BatteryChargeStatus.NOT_CHARGING ||
            (level >= 98 && measuredPowerW != null && measuredPowerW < TRICKLE_W)
        ) {
            return ChargingClassification(
                tier = ChargingSpeedTier.TRICKLE_HOLD,
                powerWatts = measuredPowerW ?: 0.0,
                isCableBottleneckSuspected = false,
                estimatedEfficiencyPercent = if (reading.plugType == PlugType.WIRELESS) 72 else 88
            )
        }

        val powerW = measuredPowerW ?: return null

        if (reading.plugType == PlugType.WIRELESS) {
            val tier = when {
                level >= 82 && powerW < 6.0 -> ChargingSpeedTier.CV_TAPER
                powerW >= FAST_WIRELESS_W -> ChargingSpeedTier.FAST_WIRELESS_QI2
                else -> ChargingSpeedTier.STANDARD_WIRELESS
            }
            return ChargingClassification(
                tier = tier,
                powerWatts = powerW,
                isCableBottleneckSuspected = false,
                estimatedEfficiencyPercent = 72
            )
        }

        if (reading.plugType == PlugType.USB) {
            val tier = when {
                level >= 82 && powerW < 4.5 -> ChargingSpeedTier.CV_TAPER
                powerW >= FAST_PD_W -> ChargingSpeedTier.FAST_PD
                powerW >= STANDARD_AC_W -> ChargingSpeedTier.STANDARD_AC
                else -> ChargingSpeedTier.USB_SLOW
            }
            return ChargingClassification(
                tier = tier,
                powerWatts = powerW,
                isCableBottleneckSuspected = false,
                estimatedEfficiencyPercent = 85
            )
        }

        // AC / USB-PD / Dock / Unknown wired charger
        if (level >= 80 && powerW < FAST_PD_W) {
            return ChargingClassification(
                tier = if (powerW < TRICKLE_W) ChargingSpeedTier.TRICKLE_HOLD else ChargingSpeedTier.CV_TAPER,
                powerWatts = powerW,
                isCableBottleneckSuspected = false,
                estimatedEfficiencyPercent = 87
            )
        }

        val isWarmThrottled = reading.temperatureC >= 40.0 || reading.thermalState.isThrottling
        val bottleneck = reading.plugType == PlugType.AC &&
            level < 75 &&
            powerW in 0.2..SLOW_AC_WARNING_W &&
            !isWarmThrottled

        val tier = when {
            bottleneck -> ChargingSpeedTier.SLOW_CABLE_WARNING
            powerW >= ULTRA_FAST_W -> ChargingSpeedTier.ULTRA_FAST_PD
            powerW >= FAST_PD_W -> ChargingSpeedTier.FAST_PD
            powerW >= STANDARD_AC_W -> ChargingSpeedTier.STANDARD_AC
            powerW < TRICKLE_W -> ChargingSpeedTier.TRICKLE_HOLD
            else -> ChargingSpeedTier.USB_SLOW
        }

        return ChargingClassification(
            tier = tier,
            powerWatts = powerW,
            isCableBottleneckSuspected = bottleneck,
            estimatedEfficiencyPercent = when (tier) {
                ChargingSpeedTier.ULTRA_FAST_PD -> 89
                ChargingSpeedTier.FAST_PD -> 88
                else -> 85
            }
        )
    }
}
