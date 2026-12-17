package com.voltlog.battery.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.voltlog.battery.R
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.ui.theme.ChargingGreen
import com.voltlog.battery.ui.theme.DischargingCoral
import com.voltlog.battery.ui.theme.FullTeal
import com.voltlog.battery.ui.theme.IdleIndigo
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

object FormatUtils {

    private val shortTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val dateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm")
    private val detailTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun formatSignedMa(ma: Double?, showPlus: Boolean = true): String {
        if (ma == null || !ma.isFinite()) return "—"
        val rounded = ma.roundToInt()
        val prefix = when {
            rounded > 0 && showPlus -> "+"
            else -> ""
        }
        return "$prefix$rounded mA"
    }

    fun formatAbsMa(ma: Double?): String {
        if (ma == null || !ma.isFinite()) return "—"
        return "${abs(ma).roundToInt()} mA"
    }

    fun formatSignedWatts(watts: Double?, showPlus: Boolean = true): String {
        if (watts == null || !watts.isFinite()) return "—"
        val clean = if (abs(watts) < 0.005) 0.0 else watts
        val prefix = if (clean > 0.0 && showPlus) "+" else ""
        return String.format(Locale.getDefault(), "%s%.2f W", prefix, clean)
    }

    fun formatAbsWatts(watts: Double?): String {
        if (watts == null || !watts.isFinite()) return "—"
        return String.format(Locale.getDefault(), "%.2f W", abs(watts))
    }

    fun formatVoltageV(voltageMv: Int): String {
        if (voltageMv <= 0) return "—"
        return String.format(Locale.getDefault(), "%.3f V", voltageMv / 1000.0)
    }

    fun formatTempC(tempC: Double?): String {
        if (tempC == null || !tempC.isFinite()) return "—"
        return String.format(Locale.getDefault(), "%.1f °C", tempC)
    }

    fun formatRatePctPerHour(rate: Double?): String {
        if (rate == null || !rate.isFinite()) return "—"
        val clean = if (abs(rate) < 0.005) 0.0 else rate
        val prefix = if (clean > 0.0) "+" else ""
        return String.format(Locale.getDefault(), "%s%.2f %%/h", prefix, clean)
    }

    fun formatPercent(pct: Double?): String {
        if (pct == null || !pct.isFinite()) return "—"
        return String.format(Locale.getDefault(), "%.0f%%", pct)
    }

    fun formatMah(mah: Double?, signed: Boolean = false): String {
        if (mah == null || !mah.isFinite()) return "—"
        val rounded = mah.roundToInt()
        val prefix = if (signed && rounded > 0) "+" else ""
        return "$prefix$rounded mAh"
    }

    fun formatDurationMs(durationMs: Long): String {
        if (durationMs <= 0L) return "0m"
        val totalSeconds = durationMs / 1000L
        val days = totalSeconds / 86_400L
        val hours = (totalSeconds % 86_400L) / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m"
            else -> "${seconds}s"
        }
    }

    fun formatEtaMinutes(minutes: Long?): String {
        if (minutes == null || minutes <= 0L) return "—"
        val d = minutes / (24L * 60L)
        val h = (minutes % (24L * 60L)) / 60L
        val m = minutes % 60L
        return when {
            d > 0L -> "${d}d ${h}h"
            h > 0L -> "${h}h ${m}m"
            else -> "${m}m"
        }
    }

    fun formatShortTime(epochMs: Long): String {
        return Instant.ofEpochMilli(epochMs)
            .atZone(ZoneId.systemDefault())
            .format(shortTimeFormatter)
    }

    fun formatDateTime(epochMs: Long): String {
        return Instant.ofEpochMilli(epochMs)
            .atZone(ZoneId.systemDefault())
            .format(dateTimeFormatter)
    }

    fun formatDetailTime(epochMs: Long): String {
        return Instant.ofEpochMilli(epochMs)
            .atZone(ZoneId.systemDefault())
            .format(detailTimeFormatter)
    }

    fun modeColor(mode: SessionMode): Color = when (mode) {
        SessionMode.CHARGING -> ChargingGreen
        SessionMode.DISCHARGING_ACTIVE -> DischargingCoral
        SessionMode.IDLE_SCREEN_OFF -> IdleIndigo
        SessionMode.FULL_PLUGGED -> FullTeal
    }
}

@Composable
fun sessionModeLabel(mode: SessionMode): String = when (mode) {
    SessionMode.CHARGING -> stringResource(R.string.mode_charging)
    SessionMode.DISCHARGING_ACTIVE -> stringResource(R.string.mode_discharging)
    SessionMode.IDLE_SCREEN_OFF -> stringResource(R.string.mode_idle)
    SessionMode.FULL_PLUGGED -> stringResource(R.string.mode_full_plugged)
}

@Composable
fun plugTypeLabel(plugType: PlugType): String = when (plugType) {
    PlugType.NONE -> stringResource(R.string.plug_none)
    PlugType.AC -> stringResource(R.string.plug_ac)
    PlugType.USB -> stringResource(R.string.plug_usb)
    PlugType.WIRELESS -> stringResource(R.string.plug_wireless)
    PlugType.DOCK -> stringResource(R.string.plug_dock)
    PlugType.UNKNOWN -> stringResource(R.string.plug_unknown)
}

@Composable
fun healthStateLabel(health: BatteryHealthState): String = when (health) {
    BatteryHealthState.GOOD -> stringResource(R.string.health_good)
    BatteryHealthState.OVERHEAT -> stringResource(R.string.health_overheat)
    BatteryHealthState.DEAD -> stringResource(R.string.health_dead)
    BatteryHealthState.OVER_VOLTAGE -> stringResource(R.string.health_over_voltage)
    BatteryHealthState.COLD -> stringResource(R.string.health_cold)
    BatteryHealthState.UNKNOWN -> stringResource(R.string.health_unknown)
}

@Composable
fun detectedPolarityLabel(polarity: DetectedPolarity): String = when (polarity) {
    DetectedPolarity.STANDARD -> stringResource(R.string.sign_standard)
    DetectedPolarity.INVERTED -> stringResource(R.string.sign_inverted)
    DetectedPolarity.UNKNOWN -> stringResource(R.string.health_unknown)
}
