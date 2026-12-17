package com.voltlog.battery.data.prefs

import android.content.Context
import android.os.Build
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
import com.voltlog.battery.data.model.StatusIconMode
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
    val onboardingCompleted: Boolean = false,
    val liveChargingUpdatesEnabled: Boolean = true,
    val floatingHudEnabled: Boolean = false,
    val floatingHudPassThrough: Boolean = false,
    val floatingHudPosX: Int = 24,
    val floatingHudPosY: Int = 140,
    val lastInterruptionTimestampMs: Long = 0L
) {
    fun toAlertThresholds(): AlertThresholds = AlertThresholds(
        chargeAlarmEnabled = chargeAlarmEnabled,
        chargeTargetPercent = chargeTargetPercent,
        lowBatteryAlarmEnabled = lowBatteryAlarmEnabled,
        lowBatteryPercent = lowBatteryPercent,
        highTempAlarmEnabled = highTempAlarmEnabled,
        highTempCelsius = highTempCelsius,
        coldChargeWarningEnabled = coldChargeWarningEnabled,
        thermalThrottleAlertEnabled = thermalThrottleAlertEnabled
    )
}

class SettingsRepository(private val context: Context) {

    private val defaultCapacityMah: Int by lazy { detectDefaultDesignCapacityMah(context) }
    private val defaultDualCellMode: Boolean by lazy { detectDefaultDualCellMode() }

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
            onboardingCompleted = prefs[KEY_ONBOARDING_COMPLETED] ?: false,
            liveChargingUpdatesEnabled = prefs[KEY_LIVE_CHARGING_UPDATES_ENABLED] ?: true,
            floatingHudEnabled = prefs[KEY_FLOATING_HUD_ENABLED] ?: false,
            floatingHudPassThrough = prefs[KEY_FLOATING_HUD_PASS_THROUGH] ?: false,
            floatingHudPosX = prefs[KEY_FLOATING_HUD_POS_X] ?: 24,
            floatingHudPosY = prefs[KEY_FLOATING_HUD_POS_Y] ?: 140,
            lastInterruptionTimestampMs = (prefs[KEY_LAST_INTERRUPTION_MS] ?: 0L).coerceAtLeast(0L)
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

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.voltLogDataStore.edit { it[KEY_THEME_MODE] = mode.name }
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

    companion object {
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
        private val KEY_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        private val KEY_LIVE_CHARGING_UPDATES_ENABLED = booleanPreferencesKey("live_charging_updates_enabled")
        private val KEY_FLOATING_HUD_ENABLED = booleanPreferencesKey("floating_hud_enabled")
        private val KEY_FLOATING_HUD_PASS_THROUGH = booleanPreferencesKey("floating_hud_pass_through")
        private val KEY_FLOATING_HUD_POS_X = intPreferencesKey("floating_hud_pos_x")
        private val KEY_FLOATING_HUD_POS_Y = intPreferencesKey("floating_hud_pos_y")
        private val KEY_LAST_INTERRUPTION_MS = longPreferencesKey("last_interruption_ms")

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
                // Match explicit marketing names (with word boundaries so bare digits never
                // false-match single-cell model codes like GM1917 / HD1905 / IN2013 / DE2118)
                // and verified 2S dual-cell hardware model prefixes.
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

        internal fun detectDefaultDesignCapacityMah(context: Context): Int {
            val model = Build.MODEL.orEmpty().lowercase(Locale.ROOT)
            val knownModelCapacity = when {
                model.contains("pixel 10 pro xl") -> 5200
                model.contains("pixel 10 pro") -> 4870
                model.contains("pixel 10") -> 4970
                model.contains("pixel 9 pro xl") -> 5060
                model.contains("pixel 9 pro") -> 4700
                model.contains("pixel 9") -> 4700
                model.contains("pixel 8 pro") -> 5050
                model.contains("pixel 8") -> 4575
                else -> null
            }
            if (knownModelCapacity != null) return knownModelCapacity

            val reflected = readPowerProfileCapacity(context)
            if (reflected != null && reflected in 1000..20_000) {
                return reflected
            }
            return 5000
        }

        private fun readPowerProfileCapacity(context: Context): Int? {
            return runCatching {
                val powerProfileClass = Class.forName("com.android.internal.os.PowerProfile")
                val ctor = powerProfileClass.getConstructor(Context::class.java)
                val profile = ctor.newInstance(context)
                val method = powerProfileClass.getMethod("getBatteryCapacity")
                val capacity = method.invoke(profile) as? Double
                capacity?.toInt()
            }.getOrNull()
        }
    }
}
