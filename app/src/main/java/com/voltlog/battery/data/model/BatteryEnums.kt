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
