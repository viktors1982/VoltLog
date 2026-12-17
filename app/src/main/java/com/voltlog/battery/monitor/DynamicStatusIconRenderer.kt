package com.voltlog.battery.monitor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.StatusIconMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.ui.components.FormatUtils
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Renders lightweight monochrome status bar icons (e.g. live mA, W, or °C/°F) for the persistent
 * notification, caching the most recent bitmap so unchanged readings never reallocate.
 */
object DynamicStatusIconRenderer {

    private const val ICON_SIZE_PX = 96

    private val cacheLock = Any()
    private var lastCacheKey: String? = null
    private var lastCachedIcon: IconCompat? = null

    fun render(
        reading: LiveBatteryReading?,
        mode: StatusIconMode,
        temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS
    ): IconCompat? {
        if (mode == StatusIconMode.BATTERY || reading == null) return null
        val (topLine, bottomLine) = formatIconLines(reading, mode, temperatureUnit) ?: return null
        val key = "${mode.name}|$topLine|$bottomLine"

        synchronized(cacheLock) {
            if (key == lastCacheKey && lastCachedIcon != null) {
                return lastCachedIcon
            }
        }

        val bitmap = renderTwoLineBitmap(topLine, bottomLine)
        val icon = IconCompat.createWithBitmap(bitmap)

        synchronized(cacheLock) {
            lastCacheKey = key
            lastCachedIcon = icon
        }
        return icon
    }

    /**
     * Pure formatting helper kept internal for unit testing on the JVM.
     */
    internal fun formatIconLines(
        reading: LiveBatteryReading?,
        mode: StatusIconMode,
        temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS
    ): Pair<String, String>? {
        if (reading == null || mode == StatusIconMode.BATTERY) return null

        return when (mode) {
            StatusIconMode.BATTERY -> null

            StatusIconMode.CURRENT_MA -> {
                val ma = reading.currentNowMa?.takeIf(Double::isFinite) ?: return null
                val rounded = ma.roundToInt()
                if (abs(rounded) >= 1000) {
                    val amps = ma / 1000.0
                    val sign = if (amps > 0.05) "+" else ""
                    val top = String.format(Locale.US, "%s%.1f", sign, amps)
                    top to "A"
                } else {
                    val sign = if (rounded > 0) "+" else ""
                    "$sign$rounded" to "mA"
                }
            }

            StatusIconMode.POWER_W -> {
                val watts = reading.powerW?.takeIf(Double::isFinite) ?: return null
                val clean = if (abs(watts) < 0.05) 0.0 else watts
                val top = if (abs(clean) >= 10.0) {
                    String.format(Locale.US, "%.0f", clean)
                } else {
                    String.format(Locale.US, "%.1f", clean)
                }
                top to "W"
            }

            StatusIconMode.TEMPERATURE_C -> {
                val tempC = reading.temperatureC
                if (!tempC.isFinite()) return null
                when (temperatureUnit) {
                    TemperatureUnit.CELSIUS -> "${tempC.roundToInt()}°" to "C"
                    TemperatureUnit.FAHRENHEIT -> "${FormatUtils.celsiusToFahrenheit(tempC).roundToInt()}°" to "F"
                }
            }
        }
    }

    private fun renderTwoLineBitmap(topLine: String, bottomLine: String): Bitmap {
        val bitmap = createBitmap(ICON_SIZE_PX, ICON_SIZE_PX)
        val canvas = Canvas(bitmap)

        val topTextSize = when {
            topLine.length <= 3 -> 46f
            topLine.length == 4 -> 38f
            else -> 32f
        }
        val topPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = topTextSize
        }
        val maxTopWidth = ICON_SIZE_PX - 6f
        val measuredTopWidth = topPaint.measureText(topLine)
        if (measuredTopWidth > maxTopWidth && measuredTopWidth > 0f) {
            topPaint.textSize = (topPaint.textSize * (maxTopWidth / measuredTopWidth)).coerceAtLeast(18f)
        }

        val bottomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = 26f
        }

        val centerX = ICON_SIZE_PX / 2f
        val topBaseline = 50f - (topPaint.ascent() + topPaint.descent()) / 2f * 0.25f
        val bottomBaseline = 86f

        canvas.drawText(topLine, centerX, topBaseline, topPaint)
        canvas.drawText(bottomLine, centerX, bottomBaseline, bottomPaint)
        return bitmap
    }
}
