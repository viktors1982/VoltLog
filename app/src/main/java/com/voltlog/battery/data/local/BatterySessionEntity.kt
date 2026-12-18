package com.voltlog.battery.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode

@Entity(
    tableName = "battery_sessions",
    indices = [
        Index(value = ["startTimeMs"]),
        Index(value = ["endTimeMs"]),
        Index(value = ["mode"]),
        Index(value = ["isActive"])
    ]
)
data class BatterySessionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val mode: SessionMode,
    val plugType: PlugType,
    val isActive: Boolean,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val startElapsedRealtimeMs: Long,
    val endElapsedRealtimeMs: Long,
    val startUptimeMs: Long,
    val endUptimeMs: Long,
    val startLevel: Int,
    val endLevel: Int,
    val startChargeCounterUah: Long?,
    val endChargeCounterUah: Long?,
    val avgCurrentMa: Double,
    val peakAbsCurrentMa: Double,
    val avgPowerW: Double,
    val peakAbsPowerW: Double,
    val avgTempC: Double,
    val maxTempC: Double,
    val minVoltageMv: Int,
    val maxVoltageMv: Int,
    val sampleCount: Int,
    val currentSampleCount: Int,
    val powerSampleCount: Int = 0,
    @ColumnInfo(defaultValue = "")
    val note: String = "",
    @ColumnInfo(defaultValue = "")
    val tag: String = "",
    @ColumnInfo(defaultValue = "0")
    val excludeFromHealth: Boolean = false
)
