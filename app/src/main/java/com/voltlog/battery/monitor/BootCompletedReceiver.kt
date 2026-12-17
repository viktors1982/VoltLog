package com.voltlog.battery.monitor

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.voltlog.battery.MainActivity
import com.voltlog.battery.R
import com.voltlog.battery.VoltLogApp
import com.voltlog.battery.util.AppLocaleManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Safely restores periodic maintenance after reboot or app upgrade.
 *
 * On Android 15 (API 35) and newer, starting a `specialUse` foreground service directly from
 * BOOT_COMPLETED throws ForegroundServiceStartNotAllowedException. On API 35+, we record the
 * interruption timestamp, log a passive post-boot snapshot, and post a one-tap notification
 * inviting the user to resume continuous foreground logging.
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
                    // Android 15/16/17: avoid illegal FGS launch from BOOT_COMPLETED; log passive
                    // snapshot, record interruption for the in-app warning banner, and prompt resume.
                    runCatching {
                        app.container.settingsRepository.setLastInterruptionTimestampMs(
                            System.currentTimeMillis()
                        )
                    }
                    runCatching { app.container.batteryRepository.recordSample() }
                    postResumePromptNotification(context.applicationContext)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun postResumePromptNotification(appContext: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val localized = AppLocaleManager.wrapContext(appContext)
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        val channel = NotificationChannel(
            BatteryMonitorService.CHANNEL_ID,
            localized.getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = localized.getString(R.string.notif_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        nm.createNotificationChannel(channel)

        val openAppIntent = PendingIntent.getActivity(
            appContext,
            BatteryMonitorService.BOOT_INTERRUPTION_NOTIFICATION_ID,
            Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(appContext, BatteryMonitorService.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_battery_monitor)
            .setContentTitle(localized.getString(R.string.notif_boot_resume_title))
            .setContentText(localized.getString(R.string.notif_boot_resume_body))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)
            .build()

        runCatching {
            nm.notify(BatteryMonitorService.BOOT_INTERRUPTION_NOTIFICATION_ID, notif)
        }
    }
}
