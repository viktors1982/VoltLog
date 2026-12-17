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
    val rawChargeCounterUah: Long? = null
) {
    val temperatureC: Double
        get() = temperatureTenthsC / 10.0

    val voltageV: Double
        get() = voltageMv / 1000.0

    val powerW: Double?
        get() = powerMw?.div(1000.0)

    val chargeRemainingMah: Double?
        get() = chargeCounterUah?.takeIf { it > 0L }?.div(1000.0)
}
