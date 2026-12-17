package com.voltlog.battery.data.prefs

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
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
    val statusIconMode: StatusIconMode = StatusIconMode.BATTERY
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

    val settingsFlow: Flow<VoltLogSettings> = context.voltLogDataStore.data.map { prefs ->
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
                ?: StatusIconMode.BATTERY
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

    companion object {
        private val KEY_SIGN_MODE = stringPreferencesKey("sign_mode")
        private val KEY_DETECTED_POLARITY = stringPreferencesKey("detected_polarity")
        private val KEY_UNIT_MODE = stringPreferencesKey("unit_mode")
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
