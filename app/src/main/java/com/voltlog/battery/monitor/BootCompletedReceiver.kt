package com.voltlog.battery.monitor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.voltlog.battery.VoltLogApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Safely restores periodic maintenance after reboot or app upgrade.
 *
 * On Android 15 (API 35) and newer, starting a `specialUse` foreground service directly from
 * BOOT_COMPLETED throws ForegroundServiceStartNotAllowedException. On API 35+, we instead log
 * a passive post-boot snapshot via WorkManager and avoid crashing.
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        BatteryMaintenanceWorker.schedule(context.applicationContext)

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? VoltLogApp ?: return@launch
                val settings = app.container.settingsRepository.getCurrentSettings()
                if (!settings.monitoringEnabled) return@launch

                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    runCatching { BatteryMonitorService.start(context.applicationContext) }
                } else {
                    // Android 15/16: avoid illegal FGS launch from BOOT_COMPLETED; log passive snapshot.
                    runCatching { app.container.batteryRepository.recordSample() }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
