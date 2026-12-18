package com.voltlog.battery.data.model

data class LiveBatteryReading(
    val timestampMs: Long,
    val elapsedRealtimeMs: Long,
    val uptimeMs: Long,
    val levelPercent: Int,
    val currentNowMa: Double?,
    val currentAvgMa: Double?,
    val powerMw: Double?,
    val voltageMv: Int,
    val temperatureTenthsC: Int,
    val chargeCounterUah: Long?,
    val plugType: PlugType,
    val chargeStatus: BatteryChargeStatus,
    val health: BatteryHealthState,
    val technology: String,
    val isScreenOn: Boolean,
    val isPowerSaveMode: Boolean,
    val cycleCount: Int?,
    val mode: SessionMode,
    val rawCurrentNow: Int?,
    val rawCurrentAvg: Int?,
    val detectedPolarity: DetectedPolarity,
    val thermalState: ThermalState = ThermalState.NONE,
    val thermalHeadroom: Float? = null,
    val networkType: NetworkTransportType = NetworkTransportType.UNKNOWN,
    val rawChargeCounterUah: Long? = null,
    val brightnessPercent: Int? = null,
    val refreshRateHz: Int? = null,
    val energyCounterNwh: Long? = null,
    val maxChargingCurrentUa: Int? = null,
    val maxChargingVoltageUv: Int? = null,
    val osChargeTimeRemainingMs: Long? = null,
    val isDeviceIdleMode: Boolean = false,
    val isDeviceLightIdleMode: Boolean = false,
    val usbConnectedHostOrDeviceCount: Int = 0,
    val externalHidInputCount: Int = 0
) {
    val temperatureC: Double
        get() = temperatureTenthsC / 10.0

    val voltageV: Double
        get() = voltageMv / 1000.0

    val powerW: Double?
        get() = powerMw?.div(1000.0)

    val chargeRemainingMah: Double?
        get() = chargeCounterUah?.takeIf { it > 0L }?.div(1000.0)

    val negotiatedMaxPowerW: Double?
        get() {
            val ua = maxChargingCurrentUa?.takeIf { it > 0 } ?: return null
            val uv = maxChargingVoltageUv?.takeIf { it > 0 } ?: return null
            val watts = (ua / 1_000_000.0) * (uv / 1_000_000.0)
            return watts.takeIf { it.isFinite() && it in 0.5..300.0 }
        }

    val remainingEnergyWh: Double?
        get() {
            val fromHal = energyCounterNwh?.takeIf { it > 0L }?.div(1_000_000_000.0)
            if (fromHal != null && fromHal.isFinite() && fromHal in 0.1..150.0) {
                return fromHal
            }
            val mah = chargeRemainingMah ?: return null
            val v = if (voltageMv in 2500..5200) voltageMv / 1000.0 else 3.85
            return (mah / 1000.0) * v
        }
}
