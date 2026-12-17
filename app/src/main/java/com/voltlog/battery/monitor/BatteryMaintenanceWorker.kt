package com.voltlog.battery.monitor

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.voltlog.battery.VoltLogApp
import java.util.concurrent.TimeUnit

/**
 * Periodic maintenance worker that prunes old samples per retention settings and captures
 * a passive fallback snapshot if the foreground service is not active.
 */
class BatteryMaintenanceWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? VoltLogApp ?: return Result.success()
        val repo = app.container.batteryRepository

        return runCatching {
            repo.pruneOldData()
            val settings = app.container.settingsRepository.getCurrentSettings()
            if (settings.monitoringEnabled && !repo.isServiceRunning.value) {
                repo.recordSample()
            }
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "voltlog_periodic_maintenance"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<BatteryMaintenanceWorker>(
                6,
                TimeUnit.HOURS
            ).build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
