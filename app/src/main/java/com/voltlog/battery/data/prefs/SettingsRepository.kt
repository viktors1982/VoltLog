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
    val monitoringEnabled: Boolean = false
)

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
            monitoringEnabled = prefs[KEY_MONITORING_ENABLED] ?: false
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

    companion object {
        private val KEY_SIGN_MODE = stringPreferencesKey("sign_mode")
        private val KEY_DETECTED_POLARITY = stringPreferencesKey("detected_polarity")
        private val KEY_UNIT_MODE = stringPreferencesKey("unit_mode")
        private val KEY_DESIGN_CAPACITY_MAH = intPreferencesKey("design_capacity_mah")
        private val KEY_SAMPLING_INTERVAL_SEC = intPreferencesKey("sampling_interval_sec")
        private val KEY_RETENTION_DAYS = intPreferencesKey("retention_days")
        private val KEY_MONITORING_ENABLED = booleanPreferencesKey("monitoring_enabled")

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
