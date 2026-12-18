package com.voltlog.battery.data.prefs

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.voltlog.battery.data.model.AppThemeMode
import com.voltlog.battery.data.model.CurrentSignMode
import com.voltlog.battery.data.model.CurrentUnitMode
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.EnergyCurrency
import com.voltlog.battery.data.model.HudMetricMode
import com.voltlog.battery.data.model.HudSizeMode
import com.voltlog.battery.data.model.StatusIconMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.domain.AlertThresholds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.Locale

private val Context.voltLogDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "voltlog_settings"
)

data class VoltLogSettings(
    val signMode: CurrentSignMode = CurrentSignMode.AUTO,
    val detectedPolarity: DetectedPolarity = DetectedPolarity.UNKNOWN,
    val unitMode: CurrentUnitMode = CurrentUnitMode.MICROAMPS,
    val dualCellMode: Boolean = false,
    val designCapacityMah: Int = 5000,
    val samplingIntervalSeconds: Int = 5,
    val retentionDays: Int = 30,
    val monitoringEnabled: Boolean = false,
    val chargeAlarmEnabled: Boolean = false,
    val chargeTargetPercent: Int = 80,
    val lowBatteryAlarmEnabled: Boolean = false,
    val lowBatteryPercent: Int = 20,
    val highTempAlarmEnabled: Boolean = false,
    val highTempCelsius: Int = 40,
    val coldChargeWarningEnabled: Boolean = true,
    val thermalThrottleAlertEnabled: Boolean = true,
    val statusIconMode: StatusIconMode = StatusIconMode.BATTERY,
    val sotResetThresholdPercent: Int = 80,
    val sotManualResetTimestampMs: Long = 0L,
    val sotManualResetLevelPercent: Int = -1,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
    val onboardingCompleted: Boolean = false,
    val liveChargingUpdatesEnabled: Boolean = true,
    val floatingHudEnabled: Boolean = false,
    val floatingHudPassThrough: Boolean = false,
    val floatingHudPosX: Int = 24,
    val floatingHudPosY: Int = 140,
    val lastInterruptionTimestampMs: Long = 0L,
    val batteryOptBannerDismissed: Boolean = false,
    val firstLaunchTimestampMs: Long = 0L,
    val reviewPromptDismissed: Boolean = false,
    val quietHoursEnabled: Boolean = false,
    val quietHoursStartHour: Int = 23,
    val quietHoursEndHour: Int = 7,
    val quietHoursBypassCriticalTemp: Boolean = true,
    val fullChargeAlertEnabled: Boolean = false,
    val slowChargerAlertEnabled: Boolean = false,
    val electricityPriceCentsPerKwh: Int = 22,
    val energyCurrency: EnergyCurrency = EnergyCurrency.EUR,
    val longevityGoalPercent: Int = 80,
    val floatingHudMetricMode: HudMetricMode = HudMetricMode.POWER_TEMP,
    val floatingHudSizeMode: HudSizeMode = HudSizeMode.NORMAL,
    val lithiumPlatingAlertEnabled: Boolean = false,
    val trickleSoakAlertEnabled: Boolean = false,
    val rapidHeatingAlertEnabled: Boolean = false,
    val automationBroadcastsEnabled: Boolean = false,
    val unstableChargerAlertEnabled: Boolean = false,
    val usbSecurityAlertEnabled: Boolean = false,
    val deepDischargeAlertEnabled: Boolean = true,
    val dailyBudgetTargetHour: Int = 23,
    val redactDeviceInReports: Boolean = false
) {
    val electricityPricePerKwh: Double
        get() = electricityPriceCentsPerKwh / 100.0

    fun toAlertThresholds(): AlertThresholds = AlertThresholds(
        chargeAlarmEnabled = chargeAlarmEnabled,
        chargeTargetPercent = chargeTargetPercent,
        lowBatteryAlarmEnabled = lowBatteryAlarmEnabled,
        lowBatteryPercent = lowBatteryPercent,
        highTempAlarmEnabled = highTempAlarmEnabled,
        highTempCelsius = highTempCelsius,
        coldChargeWarningEnabled = coldChargeWarningEnabled,
        thermalThrottleAlertEnabled = thermalThrottleAlertEnabled,
        fullChargeAlertEnabled = fullChargeAlertEnabled,
        slowChargerAlertEnabled = slowChargerAlertEnabled,
        quietHoursEnabled = quietHoursEnabled,
        quietHoursStartHour = quietHoursStartHour,
        quietHoursEndHour = quietHoursEndHour,
        quietHoursBypassCriticalTemp = quietHoursBypassCriticalTemp,
        lithiumPlatingAlertEnabled = lithiumPlatingAlertEnabled,
        trickleSoakAlertEnabled = trickleSoakAlertEnabled,
        rapidHeatingAlertEnabled = rapidHeatingAlertEnabled,
        unstableChargerAlertEnabled = unstableChargerAlertEnabled,
        usbSecurityAlertEnabled = usbSecurityAlertEnabled,
        deepDischargeAlertEnabled = deepDischargeAlertEnabled,
        designCapacityMah = designCapacityMah
    )
}

class SettingsRepository(private val context: Context) {

    private val defaultCapacityMah: Int by lazy { detectDefaultDesignCapacityMah() }
    private val defaultDualCellMode: Boolean by lazy { detectDefaultDualCellMode() }
    private val defaultTempUnit: TemperatureUnit by lazy { detectDefaultTemperatureUnit() }

    val settingsFlow: Flow<VoltLogSettings> = context.voltLogDataStore.data.map { prefs ->
        val rawSotThreshold = prefs[KEY_SOT_RESET_THRESHOLD_PCT] ?: 80
        val safeSotThreshold = if (rawSotThreshold == 0) 0 else rawSotThreshold.coerceIn(50, 100)
        VoltLogSettings(
            signMode = prefs[KEY_SIGN_MODE]
                ?.let { runCatching { CurrentSignMode.valueOf(it) }.getOrNull() }
                ?: CurrentSignMode.AUTO,
            detectedPolarity = prefs[KEY_DETECTED_POLARITY]
                ?.let { runCatching { DetectedPolarity.valueOf(it) }.getOrNull() }
                ?: DetectedPolarity.UNKNOWN,
            unitMode = prefs[KEY_UNIT_MODE]
                ?.let { runCatching { CurrentUnitMode.valueOf(it) }.getOrNull() }
                ?: CurrentUnitMode.MICROAMPS,
            dualCellMode = prefs[KEY_DUAL_CELL_MODE] ?: defaultDualCellMode,
            designCapacityMah = prefs[KEY_DESIGN_CAPACITY_MAH] ?: defaultCapacityMah,
            samplingIntervalSeconds = (prefs[KEY_SAMPLING_INTERVAL_SEC] ?: 5).coerceIn(2, 60),
            retentionDays = (prefs[KEY_RETENTION_DAYS] ?: 30).coerceIn(7, 365),
            monitoringEnabled = prefs[KEY_MONITORING_ENABLED] ?: false,
            chargeAlarmEnabled = prefs[KEY_CHARGE_ALARM_ENABLED] ?: false,
            chargeTargetPercent = (prefs[KEY_CHARGE_TARGET_PCT] ?: 80).coerceIn(50, 100),
            lowBatteryAlarmEnabled = prefs[KEY_LOW_BATTERY_ALARM_ENABLED] ?: false,
            lowBatteryPercent = (prefs[KEY_LOW_BATTERY_PCT] ?: 20).coerceIn(5, 50),
            highTempAlarmEnabled = prefs[KEY_HIGH_TEMP_ALARM_ENABLED] ?: false,
            highTempCelsius = (prefs[KEY_HIGH_TEMP_CELSIUS] ?: 40).coerceIn(32, 55),
            coldChargeWarningEnabled = prefs[KEY_COLD_CHARGE_WARNING_ENABLED] ?: true,
            thermalThrottleAlertEnabled = prefs[KEY_THERMAL_THROTTLE_ALERT_ENABLED] ?: true,
            statusIconMode = prefs[KEY_STATUS_ICON_MODE]
                ?.let { runCatching { StatusIconMode.valueOf(it) }.getOrNull() }
                ?: StatusIconMode.BATTERY,
            sotResetThresholdPercent = safeSotThreshold,
            sotManualResetTimestampMs = (prefs[KEY_SOT_MANUAL_RESET_MS] ?: 0L).coerceAtLeast(0L),
            sotManualResetLevelPercent = (prefs[KEY_SOT_MANUAL_RESET_LEVEL] ?: -1).let {
                if (it in 0..100) it else -1
            },
            themeMode = prefs[KEY_THEME_MODE]
                ?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
                ?: AppThemeMode.SYSTEM,
            temperatureUnit = prefs[KEY_TEMPERATURE_UNIT]
                ?.let { runCatching { TemperatureUnit.valueOf(it) }.getOrNull() }
                ?: defaultTempUnit,
            onboardingCompleted = prefs[KEY_ONBOARDING_COMPLETED] ?: false,
            liveChargingUpdatesEnabled = prefs[KEY_LIVE_CHARGING_UPDATES_ENABLED] ?: true,
            floatingHudEnabled = prefs[KEY_FLOATING_HUD_ENABLED] ?: false,
            floatingHudPassThrough = prefs[KEY_FLOATING_HUD_PASS_THROUGH] ?: false,
            floatingHudPosX = prefs[KEY_FLOATING_HUD_POS_X] ?: 24,
            floatingHudPosY = prefs[KEY_FLOATING_HUD_POS_Y] ?: 140,
            lastInterruptionTimestampMs = (prefs[KEY_LAST_INTERRUPTION_MS] ?: 0L).coerceAtLeast(0L),
            batteryOptBannerDismissed = prefs[KEY_BATTERY_OPT_BANNER_DISMISSED] ?: false,
            firstLaunchTimestampMs = (prefs[KEY_FIRST_LAUNCH_MS] ?: 0L).coerceAtLeast(0L),
            reviewPromptDismissed = prefs[KEY_REVIEW_PROMPT_DISMISSED] ?: false,
            quietHoursEnabled = prefs[KEY_QUIET_HOURS_ENABLED] ?: false,
            quietHoursStartHour = (prefs[KEY_QUIET_HOURS_START_HOUR] ?: 23).coerceIn(0, 23),
            quietHoursEndHour = (prefs[KEY_QUIET_HOURS_END_HOUR] ?: 7).coerceIn(0, 23),
            quietHoursBypassCriticalTemp = prefs[KEY_QUIET_HOURS_BYPASS_CRITICAL] ?: true,
            fullChargeAlertEnabled = prefs[KEY_FULL_CHARGE_ALERT_ENABLED] ?: false,
            slowChargerAlertEnabled = prefs[KEY_SLOW_CHARGER_ALERT_ENABLED] ?: false,
            electricityPriceCentsPerKwh = (prefs[KEY_ELECTRICITY_PRICE_CENTS] ?: 22).coerceIn(1, 500),
            energyCurrency = prefs[KEY_ENERGY_CURRENCY]
                ?.let { runCatching { EnergyCurrency.valueOf(it) }.getOrNull() }
                ?: EnergyCurrency.EUR,
            longevityGoalPercent = (prefs[KEY_LONGEVITY_GOAL_PCT] ?: 80).coerceIn(70, 95),
            floatingHudMetricMode = prefs[KEY_FLOATING_HUD_METRIC_MODE]
                ?.let { runCatching { HudMetricMode.valueOf(it) }.getOrNull() }
                ?: HudMetricMode.POWER_TEMP,
            floatingHudSizeMode = prefs[KEY_FLOATING_HUD_SIZE_MODE]
                ?.let { runCatching { HudSizeMode.valueOf(it) }.getOrNull() }
                ?: HudSizeMode.NORMAL,
            lithiumPlatingAlertEnabled = prefs[KEY_LITHIUM_PLATING_ALERT_ENABLED] ?: false,
            trickleSoakAlertEnabled = prefs[KEY_TRICKLE_SOAK_ALERT_ENABLED] ?: false,
            rapidHeatingAlertEnabled = prefs[KEY_RAPID_HEATING_ALERT_ENABLED] ?: false,
            automationBroadcastsEnabled = prefs[KEY_AUTOMATION_BROADCASTS_ENABLED] ?: false,
            unstableChargerAlertEnabled = prefs[KEY_UNSTABLE_CHARGER_ALERT_ENABLED] ?: false,
            usbSecurityAlertEnabled = prefs[KEY_USB_SECURITY_ALERT_ENABLED] ?: false,
            deepDischargeAlertEnabled = prefs[KEY_DEEP_DISCHARGE_ALERT_ENABLED] ?: true,
            dailyBudgetTargetHour = (prefs[KEY_DAILY_BUDGET_TARGET_HOUR] ?: 23).coerceIn(18, 23),
            redactDeviceInReports = prefs[KEY_REDACT_DEVICE_IN_REPORTS] ?: false
        )
    }

    suspend fun getCurrentSettings(): VoltLogSettings = settingsFlow.first()

    suspend fun setSignMode(mode: CurrentSignMode) {
        context.voltLogDataStore.edit { it[KEY_SIGN_MODE] = mode.name }
    }

    suspend fun setDetectedPolarity(polarity: DetectedPolarity) {
        context.voltLogDataStore.edit { it[KEY_DETECTED_POLARITY] = polarity.name }
    }

    suspend fun resetDetectedPolarity() {
        setDetectedPolarity(DetectedPolarity.UNKNOWN)
    }

    suspend fun setUnitMode(mode: CurrentUnitMode) {
        context.voltLogDataStore.edit { it[KEY_UNIT_MODE] = mode.name }
    }

    suspend fun setDualCellMode(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_DUAL_CELL_MODE] = enabled }
    }

    suspend fun setDesignCapacityMah(capacityMah: Int) {
        val clamped = capacityMah.coerceIn(500, 25_000)
        context.voltLogDataStore.edit { it[KEY_DESIGN_CAPACITY_MAH] = clamped }
    }

    suspend fun setSamplingIntervalSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(2, 60)
        context.voltLogDataStore.edit { it[KEY_SAMPLING_INTERVAL_SEC] = clamped }
    }

    suspend fun setRetentionDays(days: Int) {
        val clamped = days.coerceIn(7, 365)
        context.voltLogDataStore.edit { it[KEY_RETENTION_DAYS] = clamped }
    }

    suspend fun setMonitoringEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_MONITORING_ENABLED] = enabled }
    }

    suspend fun setChargeAlarmEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_CHARGE_ALARM_ENABLED] = enabled }
    }

    suspend fun setChargeTargetPercent(percent: Int) {
        val clamped = percent.coerceIn(50, 100)
        context.voltLogDataStore.edit { it[KEY_CHARGE_TARGET_PCT] = clamped }
    }

    suspend fun setLowBatteryAlarmEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_LOW_BATTERY_ALARM_ENABLED] = enabled }
    }

    suspend fun setLowBatteryPercent(percent: Int) {
        val clamped = percent.coerceIn(5, 50)
        context.voltLogDataStore.edit { it[KEY_LOW_BATTERY_PCT] = clamped }
    }

    suspend fun setHighTempAlarmEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_HIGH_TEMP_ALARM_ENABLED] = enabled }
    }

    suspend fun setHighTempCelsius(tempC: Int) {
        val clamped = tempC.coerceIn(32, 55)
        context.voltLogDataStore.edit { it[KEY_HIGH_TEMP_CELSIUS] = clamped }
    }

    suspend fun setColdChargeWarningEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_COLD_CHARGE_WARNING_ENABLED] = enabled }
    }

    suspend fun setThermalThrottleAlertEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_THERMAL_THROTTLE_ALERT_ENABLED] = enabled }
    }

    suspend fun setStatusIconMode(mode: StatusIconMode) {
        context.voltLogDataStore.edit { it[KEY_STATUS_ICON_MODE] = mode.name }
    }

    suspend fun setSotResetThresholdPercent(percent: Int) {
        val clamped = if (percent <= 0) 0 else percent.coerceIn(50, 100)
        context.voltLogDataStore.edit { it[KEY_SOT_RESET_THRESHOLD_PCT] = clamped }
    }

    suspend fun setSotManualResetTimestampMs(timestampMs: Long, levelPercent: Int = -1) {
        context.voltLogDataStore.edit {
            it[KEY_SOT_MANUAL_RESET_MS] = timestampMs.coerceAtLeast(0L)
            it[KEY_SOT_MANUAL_RESET_LEVEL] = if (levelPercent in 0..100) levelPercent else -1
        }
    }

    fun getCachedThemeMode(): AppThemeMode {
        val raw = context.getSharedPreferences(THEME_CACHE_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CACHED_THEME_MODE, null)
        return raw?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
            ?: AppThemeMode.SYSTEM
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.getSharedPreferences(THEME_CACHE_PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_CACHED_THEME_MODE, mode.name)
        }
        context.voltLogDataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun setTemperatureUnit(unit: TemperatureUnit) {
        context.voltLogDataStore.edit { it[KEY_TEMPERATURE_UNIT] = unit.name }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.voltLogDataStore.edit { it[KEY_ONBOARDING_COMPLETED] = completed }
    }

    suspend fun setLiveChargingUpdatesEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_LIVE_CHARGING_UPDATES_ENABLED] = enabled }
    }

    suspend fun setFloatingHudEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_FLOATING_HUD_ENABLED] = enabled }
    }

    suspend fun setFloatingHudPassThrough(passThrough: Boolean) {
        context.voltLogDataStore.edit { it[KEY_FLOATING_HUD_PASS_THROUGH] = passThrough }
    }

    suspend fun setFloatingHudPosition(x: Int, y: Int) {
        context.voltLogDataStore.edit {
            it[KEY_FLOATING_HUD_POS_X] = x
            it[KEY_FLOATING_HUD_POS_Y] = y
        }
    }

    suspend fun setLastInterruptionTimestampMs(timestampMs: Long) {
        context.voltLogDataStore.edit { it[KEY_LAST_INTERRUPTION_MS] = timestampMs.coerceAtLeast(0L) }
    }

    suspend fun setBatteryOptBannerDismissed(dismissed: Boolean) {
        context.voltLogDataStore.edit { it[KEY_BATTERY_OPT_BANNER_DISMISSED] = dismissed }
    }

    suspend fun recordFirstLaunchIfNeeded(nowMs: Long = System.currentTimeMillis()) {
        context.voltLogDataStore.edit { prefs ->
            val existing = prefs[KEY_FIRST_LAUNCH_MS] ?: 0L
            if (existing <= 0L && nowMs > 0L) {
                prefs[KEY_FIRST_LAUNCH_MS] = nowMs
            }
        }
    }

    suspend fun setReviewPromptDismissed(dismissed: Boolean) {
        context.voltLogDataStore.edit { it[KEY_REVIEW_PROMPT_DISMISSED] = dismissed }
    }

    suspend fun setQuietHoursEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_QUIET_HOURS_ENABLED] = enabled }
    }

    suspend fun setQuietHoursStartHour(hour: Int) {
        context.voltLogDataStore.edit { it[KEY_QUIET_HOURS_START_HOUR] = hour.coerceIn(0, 23) }
    }

    suspend fun setQuietHoursEndHour(hour: Int) {
        context.voltLogDataStore.edit { it[KEY_QUIET_HOURS_END_HOUR] = hour.coerceIn(0, 23) }
    }

    suspend fun setQuietHoursBypassCriticalTemp(bypass: Boolean) {
        context.voltLogDataStore.edit { it[KEY_QUIET_HOURS_BYPASS_CRITICAL] = bypass }
    }

    suspend fun setFullChargeAlertEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_FULL_CHARGE_ALERT_ENABLED] = enabled }
    }

    suspend fun setSlowChargerAlertEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_SLOW_CHARGER_ALERT_ENABLED] = enabled }
    }

    suspend fun setElectricityPriceCentsPerKwh(cents: Int) {
        context.voltLogDataStore.edit { it[KEY_ELECTRICITY_PRICE_CENTS] = cents.coerceIn(1, 500) }
    }

    suspend fun setEnergyCurrency(currency: EnergyCurrency) {
        context.voltLogDataStore.edit { it[KEY_ENERGY_CURRENCY] = currency.name }
    }

    suspend fun setLongevityGoalPercent(percent: Int) {
        context.voltLogDataStore.edit { it[KEY_LONGEVITY_GOAL_PCT] = percent.coerceIn(70, 95) }
    }

    suspend fun setFloatingHudMetricMode(mode: HudMetricMode) {
        context.voltLogDataStore.edit { it[KEY_FLOATING_HUD_METRIC_MODE] = mode.name }
    }

    suspend fun setFloatingHudSizeMode(mode: HudSizeMode) {
        context.voltLogDataStore.edit { it[KEY_FLOATING_HUD_SIZE_MODE] = mode.name }
    }

    suspend fun setLithiumPlatingAlertEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_LITHIUM_PLATING_ALERT_ENABLED] = enabled }
    }

    suspend fun setTrickleSoakAlertEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_TRICKLE_SOAK_ALERT_ENABLED] = enabled }
    }

    suspend fun setRapidHeatingAlertEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_RAPID_HEATING_ALERT_ENABLED] = enabled }
    }

    suspend fun setAutomationBroadcastsEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_AUTOMATION_BROADCASTS_ENABLED] = enabled }
    }

    suspend fun setUnstableChargerAlertEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_UNSTABLE_CHARGER_ALERT_ENABLED] = enabled }
    }

    suspend fun setUsbSecurityAlertEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_USB_SECURITY_ALERT_ENABLED] = enabled }
    }

    suspend fun setDeepDischargeAlertEnabled(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_DEEP_DISCHARGE_ALERT_ENABLED] = enabled }
    }

    suspend fun setDailyBudgetTargetHour(hour: Int) {
        context.voltLogDataStore.edit { it[KEY_DAILY_BUDGET_TARGET_HOUR] = hour.coerceIn(18, 23) }
    }

    suspend fun setRedactDeviceInReports(enabled: Boolean) {
        context.voltLogDataStore.edit { it[KEY_REDACT_DEVICE_IN_REPORTS] = enabled }
    }

    companion object {
        private const val THEME_CACHE_PREFS = "voltlog_theme_cache"
        private const val KEY_CACHED_THEME_MODE = "theme_mode"

        private val KEY_SIGN_MODE = stringPreferencesKey("sign_mode")
        private val KEY_DETECTED_POLARITY = stringPreferencesKey("detected_polarity")
        private val KEY_UNIT_MODE = stringPreferencesKey("unit_mode")
        private val KEY_DUAL_CELL_MODE = booleanPreferencesKey("dual_cell_mode")
        private val KEY_DESIGN_CAPACITY_MAH = intPreferencesKey("design_capacity_mah")
        private val KEY_SAMPLING_INTERVAL_SEC = intPreferencesKey("sampling_interval_sec")
        private val KEY_RETENTION_DAYS = intPreferencesKey("retention_days")
        private val KEY_MONITORING_ENABLED = booleanPreferencesKey("monitoring_enabled")
        private val KEY_CHARGE_ALARM_ENABLED = booleanPreferencesKey("charge_alarm_enabled")
        private val KEY_CHARGE_TARGET_PCT = intPreferencesKey("charge_target_percent")
        private val KEY_LOW_BATTERY_ALARM_ENABLED = booleanPreferencesKey("low_battery_alarm_enabled")
        private val KEY_LOW_BATTERY_PCT = intPreferencesKey("low_battery_percent")
        private val KEY_HIGH_TEMP_ALARM_ENABLED = booleanPreferencesKey("high_temp_alarm_enabled")
        private val KEY_HIGH_TEMP_CELSIUS = intPreferencesKey("high_temp_celsius")
        private val KEY_COLD_CHARGE_WARNING_ENABLED = booleanPreferencesKey("cold_charge_warning_enabled")
        private val KEY_THERMAL_THROTTLE_ALERT_ENABLED = booleanPreferencesKey("thermal_throttle_alert_enabled")
        private val KEY_STATUS_ICON_MODE = stringPreferencesKey("status_icon_mode")
        private val KEY_SOT_RESET_THRESHOLD_PCT = intPreferencesKey("sot_reset_threshold_percent")
        private val KEY_SOT_MANUAL_RESET_MS = longPreferencesKey("sot_manual_reset_ms")
        private val KEY_SOT_MANUAL_RESET_LEVEL = intPreferencesKey("sot_manual_reset_level")
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_TEMPERATURE_UNIT = stringPreferencesKey("temperature_unit")
        private val KEY_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        private val KEY_LIVE_CHARGING_UPDATES_ENABLED = booleanPreferencesKey("live_charging_updates_enabled")
        private val KEY_FLOATING_HUD_ENABLED = booleanPreferencesKey("floating_hud_enabled")
        private val KEY_FLOATING_HUD_PASS_THROUGH = booleanPreferencesKey("floating_hud_pass_through")
        private val KEY_FLOATING_HUD_POS_X = intPreferencesKey("floating_hud_pos_x")
        private val KEY_FLOATING_HUD_POS_Y = intPreferencesKey("floating_hud_pos_y")
        private val KEY_LAST_INTERRUPTION_MS = longPreferencesKey("last_interruption_ms")
        private val KEY_BATTERY_OPT_BANNER_DISMISSED = booleanPreferencesKey("battery_opt_banner_dismissed")
        private val KEY_FIRST_LAUNCH_MS = longPreferencesKey("first_launch_ms")
        private val KEY_REVIEW_PROMPT_DISMISSED = booleanPreferencesKey("review_prompt_dismissed")
        private val KEY_QUIET_HOURS_ENABLED = booleanPreferencesKey("quiet_hours_enabled")
        private val KEY_QUIET_HOURS_START_HOUR = intPreferencesKey("quiet_hours_start_hour")
        private val KEY_QUIET_HOURS_END_HOUR = intPreferencesKey("quiet_hours_end_hour")
        private val KEY_QUIET_HOURS_BYPASS_CRITICAL = booleanPreferencesKey("quiet_hours_bypass_critical")
        private val KEY_FULL_CHARGE_ALERT_ENABLED = booleanPreferencesKey("full_charge_alert_enabled")
        private val KEY_SLOW_CHARGER_ALERT_ENABLED = booleanPreferencesKey("slow_charger_alert_enabled")
        private val KEY_ELECTRICITY_PRICE_CENTS = intPreferencesKey("electricity_price_cents")
        private val KEY_ENERGY_CURRENCY = stringPreferencesKey("energy_currency")
        private val KEY_LONGEVITY_GOAL_PCT = intPreferencesKey("longevity_goal_percent")
        private val KEY_FLOATING_HUD_METRIC_MODE = stringPreferencesKey("floating_hud_metric_mode")
        private val KEY_FLOATING_HUD_SIZE_MODE = stringPreferencesKey("floating_hud_size_mode")
        private val KEY_LITHIUM_PLATING_ALERT_ENABLED = booleanPreferencesKey("lithium_plating_alert_enabled")
        private val KEY_TRICKLE_SOAK_ALERT_ENABLED = booleanPreferencesKey("trickle_soak_alert_enabled")
        private val KEY_RAPID_HEATING_ALERT_ENABLED = booleanPreferencesKey("rapid_heating_alert_enabled")
        private val KEY_AUTOMATION_BROADCASTS_ENABLED = booleanPreferencesKey("automation_broadcasts_enabled")
        private val KEY_UNSTABLE_CHARGER_ALERT_ENABLED = booleanPreferencesKey("unstable_charger_alert_enabled")
        private val KEY_USB_SECURITY_ALERT_ENABLED = booleanPreferencesKey("usb_security_alert_enabled")
        private val KEY_DEEP_DISCHARGE_ALERT_ENABLED = booleanPreferencesKey("deep_discharge_alert_enabled")
        private val KEY_DAILY_BUDGET_TARGET_HOUR = intPreferencesKey("daily_budget_target_hour")
        private val KEY_REDACT_DEVICE_IN_REPORTS = booleanPreferencesKey("redact_device_in_reports")

        private val FAHRENHEIT_COUNTRIES = setOf("US", "BS", "BZ", "KY", "PW")

        internal fun detectDefaultTemperatureUnit(locale: Locale = Locale.getDefault()): TemperatureUnit {
            return if (locale.country.uppercase(Locale.ROOT) in FAHRENHEIT_COUNTRIES) {
                TemperatureUnit.FAHRENHEIT
            } else {
                TemperatureUnit.CELSIUS
            }
        }

        /**
         * Auto-detects well-known 2S dual-cell series battery models whose Android fuel gauge
         * reports half current and half Coulomb counter. Users can always override in Settings.
         */
        internal fun detectDefaultDualCellMode(
            manufacturer: String = Build.MANUFACTURER.orEmpty(),
            model: String = Build.MODEL.orEmpty()
        ): Boolean {
            val mfr = manufacturer.trim().lowercase(Locale.ROOT)
            val mdl = model.trim().lowercase(Locale.ROOT)
            if (mfr.contains("google") || mdl.contains("pixel") || mfr.contains("samsung")) {
                return false
            }

            if (mfr.contains("oneplus") || mdl.contains("oneplus")) {
                if (mdl.contains("nord n") || mdl.contains("ce 2 lite") || mdl.contains("ce 3 lite")) {
                    return false
                }
                val dualCellOnePlusNames = listOf(
                    "8t", "oneplus 9", "oneplus 10", "oneplus 11", "oneplus 12", "oneplus 13",
                    "oneplus open", "oneplus ace",
                    "nord 2t", "nord 3", "nord 4", "nord ce4", "nord ce 4"
                )
                val dualCellOnePlusHardwarePrefixes = listOf(
                    "kb200", "le211", "le212", "mt211", "ne221",
                    "cph241", "cph244", "cph245", "cph255", "cph257", "cph258", "cph261", "cph265",
                    "pjd110", "pjz110", "phb110", "pje110"
                )
                return dualCellOnePlusNames.any { mdl.contains(it) } ||
                    dualCellOnePlusHardwarePrefixes.any { mdl.startsWith(it) || mdl.contains(" $it") }
            }

            if (mfr.contains("oppo") || mdl.contains("oppo")) {
                val dualCellOppoTokens = listOf(
                    "find x3", "find x5", "find x6", "find x7", "find x8",
                    "find n2", "find n3", "reno8 pro", "reno 8 pro",
                    "reno9 pro", "reno 9 pro", "reno10 pro", "reno 10 pro",
                    "reno11 pro", "reno 11 pro", "reno12 pro", "reno 12 pro"
                )
                return dualCellOppoTokens.any { mdl.contains(it) }
            }

            if (mfr.contains("realme") || mdl.contains("realme")) {
                val dualCellRealmeTokens = listOf("gt", "rmx330", "rmx331", "rmx370", "rmx385")
                return dualCellRealmeTokens.any { mdl.contains(it) }
            }

            if (mfr.contains("asus") || mdl.contains("rog phone")) {
                return mdl.contains("rog phone") ||
                    mdl.contains("ai2201") ||
                    mdl.contains("ai2205") ||
                    mdl.contains("ai2401")
            }

            if (mfr.contains("xiaomi") || mfr.contains("redmi") || mfr.contains("poco")) {
                val dualCellXiaomiTokens = listOf(
                    "12 pro", "12t pro", "13 pro", "13 ultra", "13t pro",
                    "14 pro", "14 ultra", "14t pro", "15 pro", "15 ultra",
                    "f4 gt", "f5 pro", "f6 pro", "k60", "k70"
                )
                return dualCellXiaomiTokens.any { mdl.contains(it) }
            }

            return false
        }

        /**
         * Resolves nominal battery design capacity (mAh) for popular Android devices without
         * calling restricted non-SDK `PowerProfile` reflection. Users can fine-tune in Settings.
         */
        internal fun detectDefaultDesignCapacityMah(
            manufacturer: String = Build.MANUFACTURER.orEmpty(),
            model: String = Build.MODEL.orEmpty()
        ): Int {
            val mfr = manufacturer.trim().lowercase(Locale.ROOT)
            val mdl = model.trim().lowercase(Locale.ROOT)

            // Google Pixel lineup
            if (mfr.contains("google") || mdl.contains("pixel")) {
                return when {
                    mdl.contains("pixel 10 pro xl") -> 5200
                    mdl.contains("pixel 10 pro fold") -> 5015
                    mdl.contains("pixel 10 pro") -> 4870
                    mdl.contains("pixel 10") -> 4970
                    mdl.contains("pixel 9 pro xl") -> 5060
                    mdl.contains("pixel 9 pro fold") -> 4650
                    mdl.contains("pixel 9 pro") -> 4700
                    mdl.contains("pixel 9a") -> 5100
                    mdl.contains("pixel 9") -> 4700
                    mdl.contains("pixel 8 pro") -> 5050
                    mdl.contains("pixel 8a") -> 4492
                    mdl.contains("pixel 8") -> 4575
                    mdl.contains("pixel 7 pro") -> 5000
                    mdl.contains("pixel 7a") -> 4385
                    mdl.contains("pixel 7") -> 4355
                    mdl.contains("pixel 6 pro") -> 5003
                    mdl.contains("pixel 6a") -> 4410
                    mdl.contains("pixel 6") -> 4614
                    else -> 5000
                }
            }

            // Samsung Galaxy flagship & mid-range model codes
            if (mfr.contains("samsung") || mdl.startsWith("sm-")) {
                return when {
                    mdl.startsWith("sm-s721") || mdl.contains("s24 fe") -> 4700
                    mdl.startsWith("sm-s711") || mdl.contains("s23 fe") -> 4500
                    mdl.startsWith("sm-s938") || mdl.contains("s25 ultra") -> 5000
                    mdl.startsWith("sm-s936") || mdl.contains("s25+") -> 4900
                    mdl.startsWith("sm-s931") || mdl.contains("s25") -> 4000
                    mdl.startsWith("sm-s928") || mdl.contains("s24 ultra") -> 5000
                    mdl.startsWith("sm-s926") || mdl.contains("s24+") -> 4900
                    mdl.startsWith("sm-s921") || mdl.contains("s24") -> 4000
                    mdl.startsWith("sm-s918") || mdl.contains("s23 ultra") -> 5000
                    mdl.startsWith("sm-s916") || mdl.contains("s23+") -> 4700
                    mdl.startsWith("sm-s911") || mdl.contains("s23") -> 3900
                    mdl.startsWith("sm-s908") || mdl.contains("s22 ultra") -> 5000
                    mdl.startsWith("sm-s906") || mdl.contains("s22+") -> 4500
                    mdl.startsWith("sm-s901") || mdl.contains("s22") -> 3700
                    mdl.startsWith("sm-f956") || mdl.startsWith("sm-f946") -> 4400
                    mdl.startsWith("sm-f741") -> 4000
                    mdl.startsWith("sm-f731") -> 3700
                    else -> 5000
                }
            }

            // OnePlus flagships
            if (mfr.contains("oneplus") || mdl.contains("oneplus")) {
                return when {
                    mdl.contains("oneplus 13") || mdl.startsWith("cph265") || mdl.startsWith("pjz110") -> 6000
                    mdl.contains("oneplus 12") || mdl.startsWith("cph258") || mdl.startsWith("cph257") || mdl.startsWith("pjd110") -> 5400
                    mdl.contains("oneplus 11") || mdl.startsWith("cph244") || mdl.startsWith("cph245") -> 5000
                    mdl.contains("oneplus open") || mdl.startsWith("cph255") -> 4805
                    mdl.contains("nord 4") -> 5500
                    else -> 5000
                }
            }

            // Xiaomi / Redmi / POCO (require explicit product tokens to avoid misclassifying
            // Redmi Note / Redmi 13C or numeric hardware codes like 23113RKC6G)
            if (mfr.contains("xiaomi") || mfr.contains("redmi") || mfr.contains("poco")) {
                return when {
                    mdl.contains("redmi note 14") -> 5500
                    mdl.contains("redmi note 13 pro") -> 5100
                    mdl.contains("redmi note 13") -> 5000
                    mdl.contains("xiaomi 15 ultra") -> 5410
                    mdl.contains("xiaomi 15 pro") -> 6100
                    mdl.contains("xiaomi 15") -> 5240
                    mdl.contains("xiaomi 14 ultra") -> 5000
                    mdl.contains("xiaomi 14 pro") -> 4880
                    mdl.contains("xiaomi 14") -> 4610
                    mdl.contains("xiaomi 13 ultra") -> 5000
                    mdl.contains("xiaomi 13 pro") -> 4820
                    mdl.contains("xiaomi 13") -> 4500
                    else -> 5000
                }
            }

            // ASUS ROG Phone & Zenfone
            if (mfr.contains("asus") || mdl.contains("rog phone")) {
                return when {
                    mdl.contains("rog phone 9") -> 5800
                    mdl.contains("rog phone 8") || mdl.contains("ai2401") -> 5500
                    mdl.contains("rog phone 7") || mdl.contains("rog phone 6") -> 6000
                    mdl.contains("zenfone 10") || mdl.contains("zenfone 9") -> 4300
                    else -> 5000
                }
            }

            // Nothing Phone
            if (mfr.contains("nothing")) {
                return when {
                    mdl.contains("a065") || mdl.contains("phone (2)") -> 4700
                    mdl.contains("a063") || mdl.contains("phone (1)") -> 4500
                    else -> 5000
                }
            }

            return 5000
        }
    }
}
