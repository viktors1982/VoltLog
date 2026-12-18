package com.voltlog.battery.monitor

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.File

data class DatabaseIntegrityStatus(
    val isHealthy: Boolean,
    val checkMessage: String,
    val databaseSizeBytes: Long
)

data class PrivacySecurityAuditReport(
    val zeroInternetPermissionVerified: Boolean,
    val cloudBackupDisabledVerified: Boolean,
    val usageAccessGranted: Boolean,
    val overlayPermissionGranted: Boolean,
    val adbBatteryStatsGranted: Boolean,
    val databaseIntegrityOk: Boolean,
    val databaseCheckMessage: String,
    val databaseSizeBytes: Long,
    val securityScore: Int // 0..100
)

/**
 * Self-verifying offline security & privacy auditor.
 * Programmatically inspects VoltLog's own package manifest permissions, backup flags,
 * opt-in special permissions, and SQLite database integrity (`PRAGMA quick_check`).
 */
object PrivacySecurityAuditor {

    private const val PERMISSION_INTERNET = "android.permission.INTERNET"
    private const val PERMISSION_BATTERY_STATS = "android.permission.BATTERY_STATS"

    fun audit(
        context: Context,
        dbIntegrity: DatabaseIntegrityStatus
    ): PrivacySecurityAuditReport {
        val pm = context.packageManager
        val pkgName = context.packageName

        val requestedPerms: Set<String> = runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    pkgName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkgName, PackageManager.GET_PERMISSIONS)
            }
            info.requestedPermissions?.toSet().orEmpty()
        }.getOrDefault(emptySet())

        val hasInternetManifest = PERMISSION_INTERNET in requestedPerms
        val hasInternetGranted = ContextCompat.checkSelfPermission(
            context,
            PERMISSION_INTERNET
        ) == PackageManager.PERMISSION_GRANTED
        val zeroInternetVerified = !hasInternetManifest && !hasInternetGranted

        val cloudBackupDisabled = runCatching {
            (context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) == 0
        }.getOrDefault(true)

        val usageGranted = runCatching {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps?.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    pkgName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps?.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    pkgName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)

        val overlayGranted = runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
        val batteryStatsGranted = ContextCompat.checkSelfPermission(
            context,
            PERMISSION_BATTERY_STATS
        ) == PackageManager.PERMISSION_GRANTED

        val score = computeSecurityScore(
            zeroInternetVerified = zeroInternetVerified,
            cloudBackupDisabled = cloudBackupDisabled,
            databaseIntegrityOk = dbIntegrity.isHealthy
        )

        return PrivacySecurityAuditReport(
            zeroInternetPermissionVerified = zeroInternetVerified,
            cloudBackupDisabledVerified = cloudBackupDisabled,
            usageAccessGranted = usageGranted,
            overlayPermissionGranted = overlayGranted,
            adbBatteryStatsGranted = batteryStatsGranted,
            databaseIntegrityOk = dbIntegrity.isHealthy,
            databaseCheckMessage = dbIntegrity.checkMessage,
            databaseSizeBytes = dbIntegrity.databaseSizeBytes,
            securityScore = score
        )
    }

    internal fun computeSecurityScore(
        zeroInternetVerified: Boolean,
        cloudBackupDisabled: Boolean,
        databaseIntegrityOk: Boolean
    ): Int {
        var score = 0
        if (zeroInternetVerified) score += 50
        if (cloudBackupDisabled) score += 20
        if (databaseIntegrityOk) score += 30
        return score.coerceIn(0, 100)
    }

    fun measureDatabaseSizeBytes(context: Context, dbName: String = "voltlog_battery.db"): Long {
        return runCatching {
            val base = context.getDatabasePath(dbName)
            val wal = File("${base.path}-wal")
            val shm = File("${base.path}-shm")
            listOf(base, wal, shm).filter { it.exists() }.sumOf { it.length() }
        }.getOrDefault(0L)
    }
}
