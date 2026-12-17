package com.voltlog.battery.data.local

import androidx.room.TypeConverter
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.NetworkTransportType
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode

class BatteryTypeConverters {

    @TypeConverter
    fun fromSessionMode(value: SessionMode): String = value.name

    @TypeConverter
    fun toSessionMode(value: String): SessionMode =
        runCatching { SessionMode.valueOf(value) }.getOrDefault(SessionMode.DISCHARGING_ACTIVE)

    @TypeConverter
    fun fromPlugType(value: PlugType): String = value.name

    @TypeConverter
    fun toPlugType(value: String): PlugType =
        runCatching { PlugType.valueOf(value) }.getOrDefault(PlugType.NONE)

    @TypeConverter
    fun fromChargeStatus(value: BatteryChargeStatus): String = value.name

    @TypeConverter
    fun toChargeStatus(value: String): BatteryChargeStatus =
        runCatching { BatteryChargeStatus.valueOf(value) }.getOrDefault(BatteryChargeStatus.UNKNOWN)

    @TypeConverter
    fun fromHealthState(value: BatteryHealthState): String = value.name

    @TypeConverter
    fun toHealthState(value: String): BatteryHealthState =
        runCatching { BatteryHealthState.valueOf(value) }.getOrDefault(BatteryHealthState.UNKNOWN)

    @TypeConverter
    fun fromNetworkTransportType(value: NetworkTransportType): String = value.name

    @TypeConverter
    fun toNetworkTransportType(value: String): NetworkTransportType =
        runCatching { NetworkTransportType.valueOf(value) }.getOrDefault(NetworkTransportType.UNKNOWN)
}
