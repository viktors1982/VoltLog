package com.voltlog.battery.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.voltlog.battery.R
import com.voltlog.battery.data.model.AnalyticsCategory
import com.voltlog.battery.data.model.AppThemeMode
import com.voltlog.battery.data.model.BatteryChargingPolicy
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.BatteryPartStatus
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.EnergyCurrency
import com.voltlog.battery.data.model.HudMetricMode
import com.voltlog.battery.data.model.HudSizeMode
import com.voltlog.battery.data.model.NetworkTransportType
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.SessionPresetTag
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.data.model.ThermalState
import com.voltlog.battery.domain.BatteryLifecycleStage
import com.voltlog.battery.domain.BenchmarkGrade
import com.voltlog.battery.domain.CalendarAgingRisk
import com.voltlog.battery.domain.ChargeQualityGrade
import com.voltlog.battery.domain.ChargerSafetyGrade
import com.voltlog.battery.domain.ChargingSpeedTier
import com.voltlog.battery.domain.DailyBudgetStatus
import com.voltlog.battery.domain.FuelGaugeHealth
import com.voltlog.battery.domain.HealthConfidence
import com.voltlog.battery.domain.OvernightGrade
import com.voltlog.battery.domain.ResistanceCondition
import com.voltlog.battery.domain.SafetyRiskLevel
import com.voltlog.battery.domain.ShutdownRiskLevel
import com.voltlog.battery.domain.SoakRiskGrade
import com.voltlog.battery.domain.SwellingRiskLevel
import com.voltlog.battery.domain.WeeklyTrendVerdict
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

    fun formatSignedWatts(
        watts: Double?,
        showPlus: Boolean = true,
        locale: Locale = Locale.getDefault()
    ): String {
        if (watts == null || !watts.isFinite()) return "—"
        val clean = if (abs(watts) < 0.005) 0.0 else watts
        val prefix = if (clean > 0.0 && showPlus) "+" else ""
        return String.format(locale, "%s%.2f W", prefix, clean)
    }

    fun formatAbsWatts(
        watts: Double?,
        locale: Locale = Locale.getDefault()
    ): String {
        if (watts == null || !watts.isFinite()) return "—"
        return String.format(locale, "%.2f W", abs(watts))
    }

    fun formatVoltageV(
        voltageMv: Int,
        locale: Locale = Locale.getDefault()
    ): String {
        if (voltageMv <= 0) return "—"
        return String.format(locale, "%.3f V", voltageMv / 1000.0)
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

    fun formatRatePctPerHour(
        rate: Double?,
        locale: Locale = Locale.getDefault()
    ): String {
        if (rate == null || !rate.isFinite()) return "—"
        val clean = if (abs(rate) < 0.005) 0.0 else rate
        val prefix = if (clean > 0.0) "+" else ""
        return String.format(locale, "%s%.2f %%/h", prefix, clean)
    }

    fun formatPercent(
        pct: Double?,
        locale: Locale = Locale.getDefault()
    ): String {
        if (pct == null || !pct.isFinite()) return "—"
        val clean = if (abs(pct) < 0.5) 0.0 else pct
        return String.format(locale, "%.0f%%", clean)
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

    fun formatTempSlopePerMin(
        slopeCPerMin: Double,
        unit: TemperatureUnit = TemperatureUnit.CELSIUS,
        locale: Locale = Locale.getDefault()
    ): String {
        if (!slopeCPerMin.isFinite()) return "—"
        val converted = when (unit) {
            TemperatureUnit.CELSIUS -> slopeCPerMin
            TemperatureUnit.FAHRENHEIT -> celsiusDeltaToFahrenheit(slopeCPerMin)
        }
        val clean = if (abs(converted) < 0.05) 0.0 else converted
        val sign = if (clean > 0.0) "+" else ""
        val suffix = if (unit == TemperatureUnit.FAHRENHEIT) "°F/m" else "°C/m"
        return String.format(locale, "%s%.1f%s", sign, clean, suffix)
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

    fun formatCurrency(
        amount: Double?,
        currency: EnergyCurrency,
        locale: Locale = Locale.getDefault()
    ): String {
        if (amount == null || !amount.isFinite()) return "—"
        val clean = if (abs(amount) < 0.005) 0.0 else amount
        val sign = if (clean < 0.0) "-" else ""
        return String.format(locale, "%s%s%.2f", sign, currency.symbol, abs(clean))
    }

    fun formatCo2Grams(
        grams: Double?,
        locale: Locale = Locale.getDefault()
    ): String {
        if (grams == null || !grams.isFinite()) return "—"
        val clean = grams.coerceAtLeast(0.0)
        return if (clean >= 1000.0) {
            String.format(locale, "%.2f kg CO₂", clean / 1000.0)
        } else {
            val rounded = if (clean < 0.5) 0.0 else clean
            String.format(locale, "%.0f g CO₂", rounded)
        }
    }

    fun chargingTierColor(
        tier: ChargingSpeedTier,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (tier) {
        ChargingSpeedTier.ULTRA_FAST_PD, ChargingSpeedTier.FAST_PD, ChargingSpeedTier.FAST_WIRELESS_QI2 -> colors.charging
        ChargingSpeedTier.STANDARD_AC, ChargingSpeedTier.STANDARD_WIRELESS -> colors.full
        ChargingSpeedTier.CV_TAPER, ChargingSpeedTier.TRICKLE_HOLD -> colors.idle
        ChargingSpeedTier.USB_SLOW -> colors.tempAmber
        ChargingSpeedTier.SLOW_CABLE_WARNING -> colors.tempHotRed
    }

    fun resistanceConditionColor(
        condition: ResistanceCondition,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (condition) {
        ResistanceCondition.HEALTHY -> colors.charging
        ResistanceCondition.NORMAL -> colors.full
        ResistanceCondition.AGED -> colors.tempAmber
        ResistanceCondition.DEGRADED -> colors.tempHotRed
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

    fun chargeQualityGradeColor(
        grade: ChargeQualityGrade,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (grade) {
        ChargeQualityGrade.A_PLUS -> colors.charging
        ChargeQualityGrade.A -> colors.full
        ChargeQualityGrade.B -> colors.idle
        ChargeQualityGrade.C -> colors.tempAmber
        ChargeQualityGrade.D -> colors.tempHotRed
    }

    fun soakGradeColor(
        grade: SoakRiskGrade,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (grade) {
        SoakRiskGrade.A_PLUS -> colors.charging
        SoakRiskGrade.A -> colors.full
        SoakRiskGrade.B -> colors.idle
        SoakRiskGrade.C -> colors.tempAmber
        SoakRiskGrade.D -> colors.tempHotRed
    }

    fun calendarRiskColor(
        risk: CalendarAgingRisk,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (risk) {
        CalendarAgingRisk.OPTIMAL -> colors.charging
        CalendarAgingRisk.MODERATE -> colors.full
        CalendarAgingRisk.ELEVATED -> colors.tempAmber
        CalendarAgingRisk.HIGH -> colors.tempHotRed
    }

    fun lifecycleStageColor(
        stage: BatteryLifecycleStage,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (stage) {
        BatteryLifecycleStage.FRESH -> colors.charging
        BatteryLifecycleStage.STEADY_DECLINE -> colors.full
        BatteryLifecycleStage.APPROACHING_KNEE -> colors.tempAmber
        BatteryLifecycleStage.PAST_KNEE -> colors.tempHotRed
    }

    fun fuelGaugeColor(
        health: FuelGaugeHealth,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (health) {
        FuelGaugeHealth.CALIBRATED -> colors.charging
        FuelGaugeHealth.MINOR_DRIFT -> colors.tempAmber
        FuelGaugeHealth.RECALIBRATION_RECOMMENDED -> colors.tempHotRed
    }

    fun formatWh(wh: Double?, locale: Locale = Locale.getDefault()): String {
        if (wh == null || !wh.isFinite()) return "—"
        return String.format(locale, "%.1f Wh", wh)
    }

    fun formatBytesCompact(bytes: Long, locale: Locale = Locale.getDefault()): String {
        if (bytes <= 0L) return "0 KB"
        return when {
            bytes >= 1_048_576L -> String.format(locale, "%.2f MB", bytes / 1_048_576.0)
            else -> String.format(locale, "%.0f KB", (bytes / 1024.0).coerceAtLeast(1.0))
        }
    }

    fun safetyRiskColor(
        risk: SafetyRiskLevel,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (risk) {
        SafetyRiskLevel.SAFE -> colors.charging
        SafetyRiskLevel.ADVISORY -> colors.full
        SafetyRiskLevel.ELEVATED -> colors.tempAmber
        SafetyRiskLevel.CRITICAL -> colors.tempHotRed
    }

    fun chargerSafetyGradeColor(
        grade: ChargerSafetyGrade,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (grade) {
        ChargerSafetyGrade.A -> colors.charging
        ChargerSafetyGrade.B -> colors.full
        ChargerSafetyGrade.C -> colors.tempAmber
        ChargerSafetyGrade.D, ChargerSafetyGrade.F -> colors.tempHotRed
    }

    fun swellingRiskColor(
        risk: SwellingRiskLevel,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (risk) {
        SwellingRiskLevel.NONE -> colors.charging
        SwellingRiskLevel.MONITOR -> colors.full
        SwellingRiskLevel.HIGH_INSPECT -> colors.tempAmber
        SwellingRiskLevel.CRITICAL_STOP_USING -> colors.tempHotRed
    }

    fun weeklyTrendColor(
        verdict: WeeklyTrendVerdict,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (verdict) {
        WeeklyTrendVerdict.IMPROVING -> colors.charging
        WeeklyTrendVerdict.STABLE, WeeklyTrendVerdict.INSUFFICIENT_DATA -> colors.full
        WeeklyTrendVerdict.REGRESSING -> colors.tempHotRed
    }

    fun budgetStatusColor(
        status: DailyBudgetStatus,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (status) {
        DailyBudgetStatus.CHARGING -> colors.full
        DailyBudgetStatus.ON_TRACK -> colors.charging
        DailyBudgetStatus.TIGHT -> colors.tempAmber
        DailyBudgetStatus.OVER_BUDGET -> colors.tempHotRed
    }

    fun shutdownRiskColor(
        risk: ShutdownRiskLevel,
        colors: VoltLogSemanticColors = DarkVoltLogSemanticColors
    ): Color = when (risk) {
        ShutdownRiskLevel.SAFE -> colors.charging
        ShutdownRiskLevel.CAUTION -> colors.tempAmber
        ShutdownRiskLevel.HIGH_SHUTDOWN_RISK -> colors.tempHotRed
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

@Composable
fun chargingTierLabel(tier: ChargingSpeedTier): String = when (tier) {
    ChargingSpeedTier.ULTRA_FAST_PD -> stringResource(R.string.charge_tier_ultra_fast_pd)
    ChargingSpeedTier.FAST_PD -> stringResource(R.string.charge_tier_fast_pd)
    ChargingSpeedTier.STANDARD_AC -> stringResource(R.string.charge_tier_standard_ac)
    ChargingSpeedTier.FAST_WIRELESS_QI2 -> stringResource(R.string.charge_tier_fast_wireless)
    ChargingSpeedTier.STANDARD_WIRELESS -> stringResource(R.string.charge_tier_standard_wireless)
    ChargingSpeedTier.USB_SLOW -> stringResource(R.string.charge_tier_usb_slow)
    ChargingSpeedTier.CV_TAPER -> stringResource(R.string.charge_tier_cv_taper)
    ChargingSpeedTier.TRICKLE_HOLD -> stringResource(R.string.charge_tier_trickle_hold)
    ChargingSpeedTier.SLOW_CABLE_WARNING -> stringResource(R.string.charge_tier_slow_cable_warning)
}

@Composable
fun resistanceConditionLabel(condition: ResistanceCondition): String = when (condition) {
    ResistanceCondition.HEALTHY -> stringResource(R.string.resistance_healthy)
    ResistanceCondition.NORMAL -> stringResource(R.string.resistance_normal)
    ResistanceCondition.AGED -> stringResource(R.string.resistance_aged)
    ResistanceCondition.DEGRADED -> stringResource(R.string.resistance_degraded)
}

@Composable
fun sessionTagLabel(tag: SessionPresetTag): String = when (tag) {
    SessionPresetTag.NONE -> stringResource(R.string.tag_none)
    SessionPresetTag.GAMING -> stringResource(R.string.tag_gaming)
    SessionPresetTag.NAVIGATION -> stringResource(R.string.tag_navigation)
    SessionPresetTag.CAMERA -> stringResource(R.string.tag_camera)
    SessionPresetTag.FAST_CHARGE -> stringResource(R.string.tag_fast_charge)
    SessionPresetTag.OVERNIGHT -> stringResource(R.string.tag_overnight)
    SessionPresetTag.TRAVEL -> stringResource(R.string.tag_travel)
    SessionPresetTag.WORK -> stringResource(R.string.tag_work)
}

@Composable
fun hudMetricModeLabel(mode: HudMetricMode): String = when (mode) {
    HudMetricMode.POWER_TEMP -> stringResource(R.string.hud_mode_power_temp)
    HudMetricMode.CURRENT_VOLT -> stringResource(R.string.hud_mode_current_volt)
    HudMetricMode.COMPACT_WATTS -> stringResource(R.string.hud_mode_compact_watts)
    HudMetricMode.FULL_TELEMETRY -> stringResource(R.string.hud_mode_full)
}

@Composable
fun hudSizeModeLabel(mode: HudSizeMode): String = when (mode) {
    HudSizeMode.COMPACT -> stringResource(R.string.hud_size_compact)
    HudSizeMode.NORMAL -> stringResource(R.string.hud_size_normal)
    HudSizeMode.LARGE -> stringResource(R.string.hud_size_large)
}

@Composable
fun chargingPolicyLabel(policy: BatteryChargingPolicy): String = when (policy) {
    BatteryChargingPolicy.DEFAULT -> stringResource(R.string.policy_default)
    BatteryChargingPolicy.ADAPTIVE_AC -> stringResource(R.string.policy_adaptive_ac)
    BatteryChargingPolicy.ADAPTIVE_AON -> stringResource(R.string.policy_adaptive_aon)
    BatteryChargingPolicy.ADAPTIVE_LONGLIFE -> stringResource(R.string.policy_adaptive_longlife)
    BatteryChargingPolicy.STATIC_CAP -> stringResource(R.string.policy_static_cap)
    BatteryChargingPolicy.UNKNOWN -> stringResource(R.string.health_unknown)
}

@Composable
fun partStatusLabel(status: BatteryPartStatus): String = when (status) {
    BatteryPartStatus.ORIGINAL -> stringResource(R.string.part_original)
    BatteryPartStatus.REPLACED -> stringResource(R.string.part_replaced)
    BatteryPartStatus.UNSUPPORTED -> stringResource(R.string.part_unsupported)
    BatteryPartStatus.UNKNOWN -> stringResource(R.string.health_unknown)
}

@Composable
fun analyticsCategoryLabel(category: AnalyticsCategory): String = when (category) {
    AnalyticsCategory.OVERVIEW -> stringResource(R.string.analytics_cat_overview)
    AnalyticsCategory.SAFETY -> stringResource(R.string.analytics_cat_safety)
    AnalyticsCategory.HEALTH_LAB -> stringResource(R.string.analytics_cat_health_lab)
    AnalyticsCategory.DRAIN_SLEEP -> stringResource(R.string.analytics_cat_drain_sleep)
    AnalyticsCategory.CHARGING_HEAT -> stringResource(R.string.analytics_cat_charging_heat)
}
