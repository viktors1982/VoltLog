package com.voltlog.battery.monitor

import android.content.Context
import android.content.Intent
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.domain.BatteryAlertEvent
import com.voltlog.battery.domain.BatteryAlertType
import com.voltlog.battery.domain.BypassChargingDetector
import com.voltlog.battery.domain.CRateAndPlatingAnalyzer
import java.util.Locale

/**
 * 100% offline local broadcast emitter for power-user automation tools (Tasker, MacroDroid,
 * Automate, Home Assistant Companion) — enables zero-INTERNET smart-plug cutoffs at 80% SoC,
 * thermal automation, and custom battery telemetry triggers.
 *
 * Only emits when explicitly enabled by the user in Settings.
 */
object AutomationBroadcastEmitter {

    const val ACTION_BATTERY_ALERT = "com.voltlog.battery.ACTION_BATTERY_ALERT"
    const val ACTION_CHARGE_TARGET = "com.voltlog.battery.ACTION_CHARGE_TARGET"
    const val ACTION_THERMAL_ALERT = "com.voltlog.battery.ACTION_THERMAL_ALERT"
    const val ACTION_SAFETY_ALERT = "com.voltlog.battery.ACTION_SAFETY_ALERT"
    const val ACTION_TELEMETRY_SNAPSHOT = "com.voltlog.battery.ACTION_TELEMETRY_SNAPSHOT"

    const val EXTRA_ALERT_TYPE = "alert_type"
    const val EXTRA_THRESHOLD = "threshold"
    const val EXTRA_LEVEL_PERCENT = "level_percent"
    const val EXTRA_TEMP_C = "temp_c"
    const val EXTRA_POWER_W = "power_w"
    const val EXTRA_CURRENT_MA = "current_ma"
    const val EXTRA_VOLTAGE_MV = "voltage_mv"
    const val EXTRA_PLUG_TYPE = "plug_type"
    const val EXTRA_MODE = "mode"
    const val EXTRA_C_RATE = "c_rate"
    const val EXTRA_IS_BYPASS = "is_bypass"
    const val EXTRA_IS_TEST = "is_test"

    fun buildAlertIntent(
        event: BatteryAlertEvent,
        designCapacityMah: Int
    ): Intent {
        val action = when (event.type) {
            BatteryAlertType.CHARGE_TARGET_REACHED,
            BatteryAlertType.FULL_CHARGE_COMPLETE -> ACTION_CHARGE_TARGET
            BatteryAlertType.HIGH_TEMPERATURE,
            BatteryAlertType.COLD_CHARGING,
            BatteryAlertType.THERMAL_THROTTLING,
            BatteryAlertType.LITHIUM_PLATING_RISK,
            BatteryAlertType.RAPID_HEATING -> ACTION_THERMAL_ALERT
            BatteryAlertType.UNSTABLE_CHARGER_SAFETY,
            BatteryAlertType.USB_DATA_PORT_SECURITY,
            BatteryAlertType.DEEP_DISCHARGE_VOLTAGE_GUARD -> ACTION_SAFETY_ALERT
            else -> ACTION_BATTERY_ALERT
        }
        return Intent(action).apply {
            putExtra(EXTRA_ALERT_TYPE, event.type.name)
            event.thresholdValue?.let { putExtra(EXTRA_THRESHOLD, it) }
            putTelemetryExtras(this, event.reading, designCapacityMah)
            putExtra(EXTRA_IS_TEST, false)
        }
    }

    fun buildSnapshotIntent(
        reading: LiveBatteryReading,
        designCapacityMah: Int,
        isTest: Boolean = false
    ): Intent {
        return Intent(ACTION_TELEMETRY_SNAPSHOT).apply {
            putTelemetryExtras(this, reading, designCapacityMah)
            putExtra(EXTRA_IS_TEST, isTest)
        }
    }

    fun emitAlert(
        context: Context,
        event: BatteryAlertEvent,
        designCapacityMah: Int
    ) {
        val specificIntent = buildAlertIntent(event, designCapacityMah)
        runCatching { context.sendBroadcast(specificIntent) }
        // Also emit the unified ACTION_BATTERY_ALERT so simple Tasker profiles only listen to 1 action.
        if (specificIntent.action != ACTION_BATTERY_ALERT) {
            val genericIntent = Intent(specificIntent).setAction(ACTION_BATTERY_ALERT)
            runCatching { context.sendBroadcast(genericIntent) }
        }
    }

    fun emitTestBroadcast(
        context: Context,
        reading: LiveBatteryReading?,
        designCapacityMah: Int
    ): Boolean {
        val intent = if (reading != null) {
            buildSnapshotIntent(reading, designCapacityMah, isTest = true)
        } else {
            Intent(ACTION_TELEMETRY_SNAPSHOT).apply {
                putExtra(EXTRA_LEVEL_PERCENT, 80)
                putExtra(EXTRA_TEMP_C, 31.5)
                putExtra(EXTRA_POWER_W, 0.0)
                putExtra(EXTRA_CURRENT_MA, 0.0)
                putExtra(EXTRA_VOLTAGE_MV, 4180)
                putExtra(EXTRA_PLUG_TYPE, "AC")
                putExtra(EXTRA_MODE, "FULL_PLUGGED")
                putExtra(EXTRA_C_RATE, 0.0)
                putExtra(EXTRA_IS_BYPASS, true)
                putExtra(EXTRA_IS_TEST, true)
            }
        }
        return runCatching { context.sendBroadcast(intent) }.isSuccess
    }

    fun formatIntentReference(): String = buildString {
        appendLine("VoltLog Offline Automation Broadcasts (Tasker / MacroDroid)")
        appendLine("Actions:")
        appendLine("  • $ACTION_CHARGE_TARGET (80% target / 100% full -> cut smart plug)")
        appendLine("  • $ACTION_THERMAL_ALERT (heat, cold, throttling, lithium plating, rapid heating)")
        appendLine("  • $ACTION_SAFETY_ALERT (unstable charger/cable, USB data-port security, deep-discharge voltage floor)")
        appendLine("  • $ACTION_BATTERY_ALERT (all alerts unified)")
        appendLine("  • $ACTION_TELEMETRY_SNAPSHOT (test / status snapshot)")
        appendLine("Extras:")
        appendLine("  $EXTRA_ALERT_TYPE (String), $EXTRA_LEVEL_PERCENT (Int), $EXTRA_TEMP_C (Double),")
        append("  $EXTRA_POWER_W (Double), $EXTRA_CURRENT_MA (Double), $EXTRA_VOLTAGE_MV (Int), $EXTRA_C_RATE (Double), $EXTRA_IS_BYPASS (Boolean)")
    }

    private fun putTelemetryExtras(
        intent: Intent,
        reading: LiveBatteryReading,
        designCapacityMah: Int
    ) {
        val cRate = CRateAndPlatingAnalyzer.analyze(reading, designCapacityMah)?.cRate ?: 0.0
        val bypass = BypassChargingDetector.detectLive(reading).isBypassActive
        intent.putExtra(EXTRA_LEVEL_PERCENT, reading.levelPercent)
        intent.putExtra(EXTRA_TEMP_C, String.format(Locale.US, "%.1f", reading.temperatureC).toDouble())
        intent.putExtra(EXTRA_POWER_W, reading.powerW ?: 0.0)
        intent.putExtra(EXTRA_CURRENT_MA, reading.currentNowMa ?: 0.0)
        intent.putExtra(EXTRA_VOLTAGE_MV, reading.voltageMv)
        intent.putExtra(EXTRA_PLUG_TYPE, reading.plugType.name)
        intent.putExtra(EXTRA_MODE, reading.mode.name)
        intent.putExtra(EXTRA_C_RATE, cRate)
        intent.putExtra(EXTRA_IS_BYPASS, bypass)
    }
}
