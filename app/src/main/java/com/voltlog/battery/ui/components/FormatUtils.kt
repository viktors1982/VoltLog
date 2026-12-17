package com.voltlog.battery.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.voltlog.battery.R
import com.voltlog.battery.data.model.AppThemeMode
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.NetworkTransportType
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.data.model.ThermalState
import com.voltlog.battery.domain.BenchmarkGrade
import com.voltlog.battery.domain.HealthConfidence
import com.voltlog.battery.domain.OvernightGrade
import com.voltlog.battery.ui.theme.DarkVoltLogSemanticColors
import com.voltlog.battery.ui.theme.VoltLogSemanticColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

object FormatUtils {

    private val shortTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val dateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm")
    private val detailTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val isoDateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    fun celsiusToFahrenheit(tempC: Double): Double = (tempC * 9.0 / 5.0) + 32.0

    fun celsiusDeltaToFahrenheit(deltaC: Double): Double = deltaC * 9.0 / 5.0

    fun formatSignedMa(ma: Double?, showPlus: Boolean = true): String {
        if (ma == null || !ma.isFinite()) return "—"
        val rounded = ma.roundToInt()
        val prefix = when {
            rounded > 0 && showPlus -> "+"
            else -> ""
        }
        return "$prefix$rounded mA"
    }

    fun formatAbsMa(ma: Double?): String {
        if (ma == null || !ma.isFinite()) return "—"
        return "${abs(ma).roundToInt()} mA"
    }

    fun formatSignedWatts(watts: Double?, showPlus: Boolean = true): String {
        if (watts == null || !watts.isFinite()) return "—"
        val clean = if (abs(watts) < 0.005) 0.0 else watts
        val prefix = if (clean > 0.0 && showPlus) "+" else ""
        return String.format(Locale.getDefault(), "%s%.2f W", prefix, clean)
    }

    fun formatAbsWatts(watts: Double?): String {
        if (watts == null || !watts.isFinite()) return "—"
        return String.format(Locale.getDefault(), "%.2f W", abs(watts))
    }

    fun formatVoltageV(voltageMv: Int): String {
        if (voltageMv <= 0) return "—"
        return String.format(Locale.getDefault(), "%.3f V", voltageMv / 1000.0)
    }

    fun formatTemp(
        tempC: Double?,
        unit: TemperatureUnit = TemperatureUnit.CELSIUS,
        locale: Locale = Locale.getDefault()
    ): String {
        if (tempC == null || !tempC.isFinite()) return "—"
        val converted = when (unit) {
            TemperatureUnit.CELSIUS -> tempC
            TemperatureUnit.FAHRENHEIT -> celsiusToFahrenheit(tempC)
        }
        val clean = if (abs(converted) < 0.05) 0.0 else converted
        val suffix = if (unit == TemperatureUnit.FAHRENHEIT) "°F" else "°C"
        return String.format(locale, "%.1f %s", clean, suffix)
    }

    fun formatTempCompact(
        tempC: Double?,
        unit: TemperatureUnit = TemperatureUnit.CELSIUS,
        locale: Locale = Locale.getDefault()
    ): String {
        if (tempC == null || !tempC.isFinite()) return "—"
        val converted = when (unit) {
            TemperatureUnit.CELSIUS -> tempC
            TemperatureUnit.FAHRENHEIT -> celsiusToFahrenheit(tempC)
        }
        val clean = if (abs(converted) < 0.05) 0.0 else converted
        val suffix = if (unit == TemperatureUnit.FAHRENHEIT) "°F" else "°C"
        return String.format(locale, "%.1f%s", clean, suffix)
    }

    fun formatTempThreshold(
        thresholdC: Int,
        unit: TemperatureUnit = TemperatureUnit.CELSIUS
    ): String {
        return when (unit) {
            TemperatureUnit.CELSIUS -> "$thresholdC °C"
            TemperatureUnit.FAHRENHEIT -> "${celsiusToFahrenheit(thresholdC.toDouble()).roundToInt()} °F"
        }
    }

    fun formatTempC(tempC: Double?): String = formatTemp(tempC, TemperatureUnit.CELSIUS)

    fun formatRatePctPerHour(rate: Double?): String {
        if (rate == null || !rate.isFinite()) return "—"
        val clean = if (abs(rate) < 0.005) 0.0 else rate
        val prefix = if (clean > 0.0) "+" else ""
        return String.format(Locale.getDefault(), "%s%.2f %%/h", prefix, clean)
    }

    fun formatPercent(pct: Double?): String {
        if (pct == null || !pct.isFinite()) return "—"
        val clean = if (abs(pct) < 0.5) 0.0 else pct
        return String.format(Locale.getDefault(), "%.0f%%", clean)
    }

    fun formatMah(mah: Double?, signed: Boolean = false): String {
        if (mah == null || !mah.isFinite()) return "—"
        val rounded = mah.roundToInt()
        val prefix = if (signed && rounded > 0) "+" else ""
        return "$prefix$rounded mAh"
    }

    fun formatDurationMs(durationMs: Long): String {
        if (durationMs <= 0L) return "0m"
        val totalSeconds = durationMs / 1000L
        val days = totalSeconds / 86_400L
        val hours = (totalSeconds % 86_400L) / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m"
            else -> "${seconds}s"
        }
    }

    fun formatEtaMinutes(minutes: Long?): String {
        if (minutes == null || minutes <= 0L) return "—"
        val d = minutes / (24L * 60L)
        val h = (minutes % (24L * 60L)) / 60L
        val m = minutes % 60L
        return when {
            d > 0L -> "${d}d ${h}h"
            h > 0L -> "${h}h ${m}m"
            else -> "${m}m"
        }
    }

    fun formatShortTime(epochMs: Long): String {
        return Instant.ofEpochMilli(epochMs)
            .atZone(ZoneId.systemDefault())
            .format(shortTimeFormatter)
    }

    fun formatDateTime(epochMs: Long): String {
        return Instant.ofEpochMilli(epochMs)
            .atZone(ZoneId.systemDefault())
            .format(dateTimeFormatter)
    }

    fun formatDetailTime(epochMs: Long): String {
        return Instant.ofEpochMilli(epochMs)
            .atZone(ZoneId.systemDefault())
            .format(detailTimeFormatter)
    }

    fun formatDateOnly(epochMs: Long): String {
        return Instant.ofEpochMilli(epochMs)
            .atZone(ZoneId.systemDefault())
            .format(isoDateFormatter)
    }

    fun formatSignedTempDelta(
        deltaC: Double,
        unit: TemperatureUnit = TemperatureUnit.CELSIUS,
        locale: Locale = Locale.getDefault()
    ): String {
        if (!deltaC.isFinite()) return "—"
        val converted = when (unit) {
            TemperatureUnit.CELSIUS -> deltaC
            TemperatureUnit.FAHRENHEIT -> celsiusDeltaToFahrenheit(deltaC)
        }
        val clean = if (abs(converted) < 0.05) 0.0 else converted
        val sign = if (clean > 0.0) "+" else ""
        val suffix = if (unit == TemperatureUnit.FAHRENHEIT) "°F" else "°C"
        return String.format(locale, "%s%.1f %s", sign, clean, suffix)
    }

    fun formatDeviceName(manufacturer: String?, model: String?): String {
        val mfr = manufacturer.orEmpty().trim()
        val mdl = model.orEmpty().trim()
        return when {
            mdl.isEmpty() -> mfr.ifEmpty { "Android Device" }
            mfr.isEmpty() -> mdl
            mdl.startsWith(mfr, ignoreCase = true) -> mdl
            else -> "$mfr $mdl"
        }
    }

    fun thermalColor(
        state: ThermalState,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (state) {
        ThermalState.NONE, ThermalState.LIGHT, ThermalState.UNKNOWN -> colors.charging
        ThermalState.MODERATE -> colors.tempAmber
        ThermalState.SEVERE -> colors.discharging
        ThermalState.CRITICAL, ThermalState.EMERGENCY, ThermalState.SHUTDOWN -> colors.tempHotRed
    }

    fun overnightGradeColor(
        grade: OvernightGrade,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (grade) {
        OvernightGrade.A_PLUS -> colors.charging
        OvernightGrade.A -> colors.full
        OvernightGrade.B -> colors.idle
        OvernightGrade.C -> colors.tempAmber
        OvernightGrade.D -> colors.tempHotRed
    }

    fun benchmarkGradeColor(
        grade: BenchmarkGrade,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (grade) {
        BenchmarkGrade.A_PLUS -> colors.charging
        BenchmarkGrade.A -> colors.full
        BenchmarkGrade.B -> colors.idle
        BenchmarkGrade.C -> colors.tempAmber
        BenchmarkGrade.D -> colors.tempHotRed
    }

    fun networkTypeColor(
        type: NetworkTransportType,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (type) {
        NetworkTransportType.WIFI -> colors.charging
        NetworkTransportType.MOBILE_5G -> colors.discharging
        NetworkTransportType.MOBILE_4G -> colors.idle
        NetworkTransportType.MOBILE_OTHER -> colors.tempAmber
        NetworkTransportType.OFFLINE -> colors.full
        NetworkTransportType.UNKNOWN -> colors.full
    }

    fun modeColor(
        mode: SessionMode,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (mode) {
        SessionMode.CHARGING -> colors.charging
        SessionMode.DISCHARGING_ACTIVE -> colors.discharging
        SessionMode.IDLE_SCREEN_OFF -> colors.idle
        SessionMode.FULL_PLUGGED -> colors.full
    }
}

@Composable
fun sessionModeLabel(mode: SessionMode): String = when (mode) {
    SessionMode.CHARGING -> stringResource(R.string.mode_charging)
    SessionMode.DISCHARGING_ACTIVE -> stringResource(R.string.mode_discharging)
    SessionMode.IDLE_SCREEN_OFF -> stringResource(R.string.mode_idle)
    SessionMode.FULL_PLUGGED -> stringResource(R.string.mode_full_plugged)
}

@Composable
fun plugTypeLabel(plugType: PlugType): String = when (plugType) {
    PlugType.NONE -> stringResource(R.string.plug_none)
    PlugType.AC -> stringResource(R.string.plug_ac)
    PlugType.USB -> stringResource(R.string.plug_usb)
    PlugType.WIRELESS -> stringResource(R.string.plug_wireless)
    PlugType.DOCK -> stringResource(R.string.plug_dock)
    PlugType.UNKNOWN -> stringResource(R.string.plug_unknown)
}

@Composable
fun healthStateLabel(health: BatteryHealthState): String = when (health) {
    BatteryHealthState.GOOD -> stringResource(R.string.health_good)
    BatteryHealthState.OVERHEAT -> stringResource(R.string.health_overheat)
    BatteryHealthState.DEAD -> stringResource(R.string.health_dead)
    BatteryHealthState.OVER_VOLTAGE -> stringResource(R.string.health_over_voltage)
    BatteryHealthState.COLD -> stringResource(R.string.health_cold)
    BatteryHealthState.UNKNOWN -> stringResource(R.string.health_unknown)
}

@Composable
fun detectedPolarityLabel(polarity: DetectedPolarity): String = when (polarity) {
    DetectedPolarity.STANDARD -> stringResource(R.string.sign_standard)
    DetectedPolarity.INVERTED -> stringResource(R.string.sign_inverted)
    DetectedPolarity.UNKNOWN -> stringResource(R.string.health_unknown)
}

@Composable
fun thermalStateLabel(state: ThermalState): String = when (state) {
    ThermalState.NONE, ThermalState.LIGHT, ThermalState.UNKNOWN -> stringResource(R.string.thermal_nominal)
    ThermalState.MODERATE -> stringResource(R.string.thermal_warm)
    ThermalState.SEVERE -> stringResource(R.string.thermal_throttling)
    ThermalState.CRITICAL, ThermalState.EMERGENCY, ThermalState.SHUTDOWN -> stringResource(R.string.thermal_critical)
}

@Composable
fun healthConfidenceLabel(confidence: HealthConfidence): String = when (confidence) {
    HealthConfidence.INSUFFICIENT -> stringResource(R.string.health_confidence_insufficient)
    HealthConfidence.LOW -> stringResource(R.string.health_confidence_low)
    HealthConfidence.MEDIUM -> stringResource(R.string.health_confidence_medium)
    HealthConfidence.HIGH -> stringResource(R.string.health_confidence_high)
}

@Composable
fun networkTypeLabel(type: NetworkTransportType): String = when (type) {
    NetworkTransportType.WIFI -> stringResource(R.string.network_wifi)
    NetworkTransportType.MOBILE_5G -> stringResource(R.string.network_5g)
    NetworkTransportType.MOBILE_4G -> stringResource(R.string.network_4g)
    NetworkTransportType.MOBILE_OTHER -> stringResource(R.string.network_other)
    NetworkTransportType.OFFLINE -> stringResource(R.string.network_offline)
    NetworkTransportType.UNKNOWN -> stringResource(R.string.network_unknown)
}

@Composable
fun themeModeLabel(mode: AppThemeMode): String = when (mode) {
    AppThemeMode.SYSTEM -> stringResource(R.string.theme_system)
    AppThemeMode.DARK -> stringResource(R.string.theme_dark)
    AppThemeMode.OLED_BLACK -> stringResource(R.string.theme_oled_black)
    AppThemeMode.LIGHT -> stringResource(R.string.theme_light)
}

@Composable
fun temperatureUnitLabel(unit: TemperatureUnit): String = when (unit) {
    TemperatureUnit.CELSIUS -> stringResource(R.string.temp_unit_celsius)
    TemperatureUnit.FAHRENHEIT -> stringResource(R.string.temp_unit_fahrenheit)
}
