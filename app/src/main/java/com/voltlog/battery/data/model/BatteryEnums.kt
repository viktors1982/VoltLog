package com.voltlog.battery.data.model

enum class SessionMode {
    CHARGING,
    DISCHARGING_ACTIVE,
    IDLE_SCREEN_OFF,
    FULL_PLUGGED
}

enum class PlugType {
    NONE,
    AC,
    USB,
    WIRELESS,
    DOCK,
    UNKNOWN
}

enum class BatteryChargeStatus {
    CHARGING,
    DISCHARGING,
    NOT_CHARGING,
    FULL,
    UNKNOWN
}

enum class BatteryHealthState {
    GOOD,
    OVERHEAT,
    DEAD,
    OVER_VOLTAGE,
    COLD,
    UNKNOWN
}

enum class CurrentSignMode {
    AUTO,
    STANDARD,
    INVERTED
}

enum class DetectedPolarity {
    UNKNOWN,
    STANDARD,
    INVERTED
}

enum class CurrentUnitMode {
    MICROAMPS,
    MILLIAMPS
}

enum class AnalyticsRange(val hours: Long) {
    HOURS_6(6L),
    HOURS_24(24L),
    DAYS_7(24L * 7L),
    DAYS_30(24L * 30L);

    val durationMs: Long get() = hours * 3_600_000L
}

enum class ThermalState(val severity: Int) {
    NONE(0),
    LIGHT(1),
    MODERATE(2),
    SEVERE(3),
    CRITICAL(4),
    EMERGENCY(5),
    SHUTDOWN(6),
    UNKNOWN(-1);

    val isThrottling: Boolean
        get() = severity >= SEVERE.severity

    val isElevated: Boolean
        get() = severity >= MODERATE.severity
}

enum class StatusIconMode {
    BATTERY,
    CURRENT_MA,
    POWER_W,
    TEMPERATURE_C
}

enum class NetworkTransportType {
    WIFI,
    MOBILE_5G,
    MOBILE_4G,
    MOBILE_OTHER,
    OFFLINE,
    UNKNOWN
}

enum class AppThemeMode {
    SYSTEM,
    DARK,
    OLED_BLACK,
    LIGHT
}

enum class TemperatureUnit {
    CELSIUS,
    FAHRENHEIT
}

enum class HudMetricMode {
    POWER_TEMP,
    CURRENT_VOLT,
    COMPACT_WATTS,
    FULL_TELEMETRY
}

enum class HudSizeMode {
    COMPACT,
    NORMAL,
    LARGE
}

enum class EnergyCurrency(val symbol: String, val code: String, val defaultPriceCentsPerKwh: Int) {
    EUR("€", "EUR", 22),
    USD("$", "USD", 16),
    GBP("£", "GBP", 25)
}

enum class SessionPresetTag(val storageKey: String) {
    NONE(""),
    GAMING("GAMING"),
    NAVIGATION("NAVIGATION"),
    CAMERA("CAMERA"),
    FAST_CHARGE("FAST_CHARGE"),
    OVERNIGHT("OVERNIGHT"),
    TRAVEL("TRAVEL"),
    WORK("WORK");

    companion object {
        fun fromStorageKey(key: String?): SessionPresetTag {
            if (key.isNullOrBlank()) return NONE
            return entries.firstOrNull { it.storageKey.equals(key.trim(), ignoreCase = true) } ?: NONE
        }
    }
}

enum class BatteryChargingPolicy {
    DEFAULT,
    ADAPTIVE_AC,
    ADAPTIVE_AON,
    ADAPTIVE_LONGLIFE,
    STATIC_CAP,
    UNKNOWN
}

enum class BatteryPartStatus {
    UNSUPPORTED,
    ORIGINAL,
    REPLACED,
    UNKNOWN
}

enum class AnalyticsCategory {
    OVERVIEW,
    SAFETY,
    HEALTH_LAB,
    DRAIN_SLEEP,
    CHARGING_HEAT
}

enum class OptimizationActionTarget {
    DISPLAY_SETTINGS,
    BATTERY_SETTINGS,
    NETWORK_SETTINGS,
    CHARGING_LIMIT,
    APP_STANDBY,
    CALCULATOR_LAB,
    SAFETY_TAB,
    NONE
}
