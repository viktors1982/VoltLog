package com.voltlog.battery.monitor

import android.content.Context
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

    fun readBrightnessPercent(): Int? {
        val raw = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrNull() ?: return null
        return normalizeBrightnessToPercent(raw)
    }

    fun readRefreshRateHz(): Int? {
        val rate = runCatching {
            val display = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
            display?.refreshRate
        }.getOrNull() ?: return null
        if (!rate.isFinite() || rate < 1f || rate > 480f) return null
        return rate.roundToInt()
    }

    companion object {
        /**
         * Normalizes Android's system brightness integer to 0..100%.
         * Most Android devices (including Pixel) use 0..255; a few OEMs expose 0..1023, 0..2047, or 0..4095.
         */
        internal fun normalizeBrightnessToPercent(rawBrightness: Int): Int? {
            if (rawBrightness < 0) return null
            val scaleMax = when {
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
