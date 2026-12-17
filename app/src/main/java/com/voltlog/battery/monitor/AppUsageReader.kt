package com.voltlog.battery.monitor

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.voltlog.battery.domain.AppUsageEvent
import com.voltlog.battery.domain.AppUsageEventType
import java.util.concurrent.ConcurrentHashMap

/**
 * Reads opt-in Android UsageStatsManager foreground/background events when the user grants
 * Usage Access (`PACKAGE_USAGE_STATS`) and resolves human-readable application labels.
 */
class AppUsageReader(private val context: Context) {

    private val usageStatsManager: UsageStatsManager? =
        context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager

    private val labelCache = ConcurrentHashMap<String, String>()

    fun hasUsageAccess(): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            ?: return false
        val mode = when {
            Build.VERSION.SDK_INT >= 36 -> appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
                context.attributionTag
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                @Suppress("DEPRECATION")
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            else -> {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
        }
        return when (mode) {
            AppOpsManager.MODE_ALLOWED -> true
            AppOpsManager.MODE_DEFAULT -> ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.PACKAGE_USAGE_STATS
            ) == PackageManager.PERMISSION_GRANTED
            else -> false
        }
    }

    fun createUsageAccessSettingsIntent(): Intent {
        return Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun queryUsageEvents(startMs: Long, endMs: Long): List<AppUsageEvent> {
        if (!hasUsageAccess() || endMs <= startMs) return emptyList()
        val manager = usageStatsManager ?: return emptyList()

        // Look back slightly before window start to capture the app already in foreground.
        val queryStartMs = (startMs - LOOKBACK_MS).coerceAtLeast(0L)
        val usageEvents = runCatching {
            manager.queryEvents(queryStartMs, endMs)
        }.getOrNull() ?: return emptyList()

        val result = mutableListOf<AppUsageEvent>()
        val event = UsageEvents.Event()
        while (usageEvents.hasNextEvent()) {
            usageEvents.getNextEvent(event)
            val mappedType = mapEventType(event.eventType) ?: continue
            val pkg = event.packageName.orEmpty()
            if (mappedType != AppUsageEventType.SCREEN_OFF && pkg.isBlank()) continue
            result.add(
                AppUsageEvent(
                    packageName = pkg,
                    timestampMs = event.timeStamp,
                    type = mappedType,
                    className = event.className?.takeIf { it.isNotBlank() }
                )
            )
        }
        return result
    }

    fun resolveAppLabel(packageName: String): String {
        if (packageName.isBlank()) return packageName
        return labelCache.getOrPut(packageName) {
            runCatching {
                val pm = context.packageManager
                val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(packageName, 0)
                }
                pm.getApplicationLabel(appInfo).toString().takeIf { it.isNotBlank() }
            }.getOrNull() ?: fallbackNameFromPackage(packageName)
        }
    }

    private fun mapEventType(eventType: Int): AppUsageEventType? {
        return when (eventType) {
            EVENT_ACTIVITY_RESUMED -> AppUsageEventType.FOREGROUND
            EVENT_ACTIVITY_PAUSED,
            EVENT_ACTIVITY_STOPPED -> AppUsageEventType.BACKGROUND
            EVENT_SCREEN_NON_INTERACTIVE,
            EVENT_DEVICE_SHUTDOWN -> AppUsageEventType.SCREEN_OFF
            else -> null
        }
    }

    companion object {
        // Stable AOSP integer values across API 26..35:
        // 1 = MOVE_TO_FOREGROUND / ACTIVITY_RESUMED
        // 2 = MOVE_TO_BACKGROUND / ACTIVITY_PAUSED
        // 16 = SCREEN_NON_INTERACTIVE
        // 23 = ACTIVITY_STOPPED
        // 26 = DEVICE_SHUTDOWN
        private const val EVENT_ACTIVITY_RESUMED = 1
        private const val EVENT_ACTIVITY_PAUSED = 2
        private const val EVENT_SCREEN_NON_INTERACTIVE = 16
        private const val EVENT_ACTIVITY_STOPPED = 23
        private const val EVENT_DEVICE_SHUTDOWN = 26
        private const val LOOKBACK_MS = 2L * 3_600_000L

        internal fun fallbackNameFromPackage(packageName: String): String {
            val lastSegment = packageName.substringAfterLast('.').ifBlank { packageName }
            return lastSegment.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase() else ch.toString()
            }
        }
    }
}
