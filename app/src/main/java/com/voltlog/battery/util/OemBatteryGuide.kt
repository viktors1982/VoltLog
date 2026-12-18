package com.voltlog.battery.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.net.toUri
import com.voltlog.battery.BuildConfig
import com.voltlog.battery.R
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.prefs.VoltLogSettings
import com.voltlog.battery.ui.components.FormatUtils
import java.util.Locale

enum class OemVendor {
    GOOGLE_PIXEL,
    SAMSUNG,
    XIAOMI,
    ONEPLUS_OPPO_REALME,
    ASUS,
    GENERIC
}

/**
 * Provides OEM-tailored instructions for setting VoltLog to Unrestricted battery mode (strictly
 * via Play-Policy-safe App Info / System Settings intents, without REQUEST_IGNORE_BATTERY_OPTIMIZATIONS),
 * plus Play Store rating, feedback, and diagnostics helpers.
 */
object OemBatteryGuide {

    const val PLAY_STORE_PACKAGE = "com.voltlog.battery"
    const val PRIVACY_POLICY_URL = "https://github.com/viktors1982/VoltLog/blob/main/PRIVACY.md"
    const val FEEDBACK_ISSUES_URL = "https://github.com/viktors1982/VoltLog/issues"

    fun detectVendor(manufacturer: String = Build.MANUFACTURER.orEmpty()): OemVendor {
        val mfr = manufacturer.trim().lowercase(Locale.ROOT)
        return when {
            mfr.contains("google") -> OemVendor.GOOGLE_PIXEL
            mfr.contains("samsung") -> OemVendor.SAMSUNG
            mfr.contains("xiaomi") || mfr.contains("redmi") || mfr.contains("poco") -> OemVendor.XIAOMI
            mfr.contains("oneplus") || mfr.contains("oppo") || mfr.contains("realme") -> OemVendor.ONEPLUS_OPPO_REALME
            mfr.contains("asus") -> OemVendor.ASUS
            else -> OemVendor.GENERIC
        }
    }

    @StringRes
    fun guidanceStringRes(vendor: OemVendor = detectVendor()): Int = when (vendor) {
        OemVendor.GOOGLE_PIXEL -> R.string.oem_battery_tip_pixel
        OemVendor.SAMSUNG -> R.string.oem_battery_tip_samsung
        OemVendor.XIAOMI -> R.string.oem_battery_tip_xiaomi
        OemVendor.ONEPLUS_OPPO_REALME -> R.string.oem_battery_tip_oneplus
        OemVendor.ASUS -> R.string.oem_battery_tip_asus
        OemVendor.GENERIC -> R.string.oem_battery_tip_generic
    }

    fun openAppBatterySettings(context: Context) {
        val appDetailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(appDetailsIntent)
        }.onFailure {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        }
    }

    fun openAppNotificationSettings(context: Context, channelId: String? = null): Boolean {
        if (!channelId.isNullOrBlank()) {
            val channelIntent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(channelIntent) }.isSuccess) {
                return true
            }
        }
        val appNotifIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(appNotifIntent) }.isSuccess) {
            return true
        }
        openAppBatterySettings(context)
        return false
    }

    fun openPlayStoreListing(context: Context): Boolean {
        val marketIntent = Intent(
            Intent.ACTION_VIEW,
            "market://details?id=$PLAY_STORE_PACKAGE".toUri()
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val openedMarket = runCatching { context.startActivity(marketIntent) }.isSuccess
        if (openedMarket) return true

        val webIntent = Intent(
            Intent.ACTION_VIEW,
            "https://play.google.com/store/apps/details?id=$PLAY_STORE_PACKAGE".toUri()
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(webIntent) }.isSuccess
    }

    fun openExternalUrl(context: Context, url: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    fun openDisplaySettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_DISPLAY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    fun openBatterySaverSettings(context: Context): Boolean {
        val batteryIntent = Intent(Intent.ACTION_POWER_USAGE_SUMMARY).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(batteryIntent) }.isSuccess) return true
        val saverIntent = Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(saverIntent) }.isSuccess
    }

    fun openNetworkSettings(context: Context): Boolean {
        val mobileIntent = Intent(Settings.ACTION_DATA_ROAMING_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(mobileIntent) }.isSuccess) return true
        val wirelessIntent = Intent(Settings.ACTION_WIRELESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(wirelessIntent) }.isSuccess
    }

    fun buildDiagnosticsSummary(
        settings: VoltLogSettings,
        reading: LiveBatteryReading?,
        sampleCount: Int,
        sessionCount: Int,
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        model: String = Build.MODEL.orEmpty(),
        androidRelease: String = Build.VERSION.RELEASE.orEmpty(),
        sdkInt: Int = Build.VERSION.SDK_INT,
        versionName: String = BuildConfig.VERSION_NAME,
        versionCode: Int = BuildConfig.VERSION_CODE
    ): String {
        val device = FormatUtils.formatDeviceName(manufacturer, model)
        val liveLine = if (reading != null) {
            val tempC = String.format(Locale.US, "%.1f C", reading.temperatureC)
            "${reading.levelPercent}% | ${reading.voltageMv} mV | $tempC | ${reading.mode.name}"
        } else {
            "N/A"
        }
        return buildString {
            appendLine("VoltLog Diagnostics Report")
            appendLine("App: v$versionName ($versionCode)")
            appendLine("Device: $device")
            appendLine("Android: $androidRelease (API $sdkInt)")
            appendLine("Sign Mode: ${settings.signMode.name} (Detected: ${settings.detectedPolarity.name})")
            appendLine("Unit Scale: ${settings.unitMode.name} | Dual-Cell x2: ${settings.dualCellMode}")
            appendLine("Design Capacity: ${settings.designCapacityMah} mAh | Temp Unit: ${settings.temperatureUnit.name}")
            appendLine("Raw CURRENT_NOW: ${reading?.rawCurrentNow ?: "N/A"}")
            appendLine("Raw CHARGE_COUNTER: ${reading?.rawChargeCounterUah ?: reading?.chargeCounterUah ?: "N/A"} uAh")
            appendLine("Live: $liveLine")
            append("Database: $sampleCount samples / $sessionCount sessions")
        }
    }
}
