package com.voltlog.battery.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.voltlog.battery.data.model.PlugType

@Entity(
    tableName = "charger_benchmarks",
    indices = [
        Index(value = ["timestampMs"])
    ]
)
data class ChargerBenchmarkEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val label: String,
    val plugType: PlugType,
    val timestampMs: Long,
    val durationSec: Int,
    val startLevelPercent: Int,
    val endLevelPercent: Int,
    val avgCurrentMa: Double,
    val peakCurrentMa: Double,
    val avgPowerW: Double,
    val peakPowerW: Double,
    val minVoltageMv: Int,
    val maxVoltageMv: Int,
    val startTempC: Double,
    val endTempC: Double,
    val tempDeltaC: Double,
    val stabilityPercent: Double,
    val sampleCount: Int
)
