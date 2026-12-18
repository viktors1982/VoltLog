package com.voltlog.battery.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.NetworkTransportType
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode

@Entity(
    tableName = "battery_samples",
    indices = [
        Index(value = ["timestampMs"]),
        Index(value = ["sessionId", "timestampMs"]),
        Index(value = ["mode"])
    ]
)
data class BatterySampleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val sessionId: Long,
    val timestampMs: Long,
    val elapsedRealtimeMs: Long,
    val uptimeMs: Long,
    val mode: SessionMode,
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
    val isScreenOn: Boolean,
    val isPowerSaveMode: Boolean,
    val cycleCount: Int?,
    val rawCurrentNow: Int?,
    @ColumnInfo(defaultValue = "UNKNOWN")
    val networkType: NetworkTransportType = NetworkTransportType.UNKNOWN,
    @ColumnInfo(defaultValue = "NULL")
    val brightnessPercent: Int? = null,
    @ColumnInfo(defaultValue = "NULL")
    val refreshRateHz: Int? = null,
    @ColumnInfo(defaultValue = "NULL")
    val energyCounterNwh: Long? = null
) {
    val temperatureC: Double
        get() = temperatureTenthsC / 10.0

    val powerW: Double?
        get() = powerMw?.div(1000.0)
}
