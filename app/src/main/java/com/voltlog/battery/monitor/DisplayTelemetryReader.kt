package com.voltlog.battery.monitor

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Resources
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.view.Display
import kotlin.math.roundToInt

/**
 * Zero-permission display telemetry reader.
 * Captures current screen brightness (normalized to 0..100%) and active display refresh rate (Hz)
 * so VoltLog can correlate real-world display power draw (e.g., 60Hz vs 120Hz, Low vs High brightness).
 */
class DisplayTelemetryReader(private val context: Context) {

    private val displayManager: DisplayManager? =
        context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

    private val configuredMaxBrightness: Int? by lazy {
        readSystemMaxBrightnessScale()
    }

    fun readBrightnessPercent(): Int? {
        val raw = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrNull() ?: return null
        return normalizeBrightnessToPercent(raw, configuredMaxBrightness)
    }

    fun readRefreshRateHz(): Int? {
        val rate = runCatching {
            val display = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
            display?.refreshRate
        }.getOrNull() ?: return null
        if (!rate.isFinite() || rate < 1f || rate > 480f) return null
        return rate.roundToInt()
    }

    @SuppressLint("DiscouragedApi")
    private fun readSystemMaxBrightnessScale(): Int? {
        return runCatching {
            val sysRes = Resources.getSystem()
            val resId = sysRes.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
            if (resId != 0) {
                sysRes.getInteger(resId).takeIf { it in 100..65_535 }
            } else {
                null
            }
        }.getOrNull()
    }

    companion object {
        /**
         * Normalizes Android's system brightness integer to 0..100%.
         * Uses Android's `config_screenBrightnessSettingMaximum` when available (preventing
         * non-monotonic jumps on 1023/2047/4095 OEM scales), falling back to standard ranges.
         */
        internal fun normalizeBrightnessToPercent(
            rawBrightness: Int,
            configuredMaxScale: Int? = null
        ): Int? {
            if (rawBrightness < 0) return null
            val scaleMax = when {
                configuredMaxScale != null && configuredMaxScale >= 100 && rawBrightness <= configuredMaxScale ->
                    configuredMaxScale.toDouble()
                rawBrightness <= 255 -> 255.0
                rawBrightness <= 1023 -> 1023.0
                rawBrightness <= 2047 -> 2047.0
                rawBrightness <= 4095 -> 4095.0
                else -> 65535.0
            }
            return ((rawBrightness / scaleMax) * 100.0).roundToInt().coerceIn(0, 100)
        }
    }
}
