package com.voltlog.battery.ui.components

import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.EnergyCurrency
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.StatusIconMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.monitor.DynamicStatusIconRenderer
import com.voltlog.battery.monitor.FloatingHudOverlay
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class TemperatureUnitFormatTest {

    @Test
    fun celsiusAndFahrenheitConversions_handleStandardAndSubzeroValues() {
        assertEquals(32.0, FormatUtils.celsiusToFahrenheit(0.0), 0.001)
        assertEquals(104.0, FormatUtils.celsiusToFahrenheit(40.0), 0.001)
        assertEquals(14.0, FormatUtils.celsiusToFahrenheit(-10.0), 0.001)
        assertEquals(41.0, FormatUtils.celsiusToFahrenheit(5.0), 0.001)

        // Temperature deltas scale by 1.8x without adding 32
        assertEquals(0.0, FormatUtils.celsiusDeltaToFahrenheit(0.0), 0.001)
        assertEquals(3.6, FormatUtils.celsiusDeltaToFahrenheit(2.0), 0.001)
        assertEquals(-1.8, FormatUtils.celsiusDeltaToFahrenheit(-1.0), 0.001)
    }

    @Test
    fun formatTempAndDelta_handleEdgeInputsAndBothUnits() {
        assertEquals("—", FormatUtils.formatTemp(null, TemperatureUnit.CELSIUS, Locale.US))
        assertEquals("—", FormatUtils.formatTemp(Double.NaN, TemperatureUnit.FAHRENHEIT, Locale.US))
        assertEquals("—", FormatUtils.formatTemp(Double.POSITIVE_INFINITY, TemperatureUnit.CELSIUS, Locale.US))

        assertEquals("0.0 °C", FormatUtils.formatTemp(-0.01, TemperatureUnit.CELSIUS, Locale.US))
        assertEquals("35.0 °C", FormatUtils.formatTemp(35.0, TemperatureUnit.CELSIUS, Locale.US))
        assertEquals("95.0 °F", FormatUtils.formatTemp(35.0, TemperatureUnit.FAHRENHEIT, Locale.US))

        assertEquals("35.0°C", FormatUtils.formatTempCompact(35.0, TemperatureUnit.CELSIUS, Locale.US))
        assertEquals("95.0°F", FormatUtils.formatTempCompact(35.0, TemperatureUnit.FAHRENHEIT, Locale.US))

        assertEquals("40 °C", FormatUtils.formatTempThreshold(40, TemperatureUnit.CELSIUS))
        assertEquals("104 °F", FormatUtils.formatTempThreshold(40, TemperatureUnit.FAHRENHEIT))
        assertEquals("5 °C", FormatUtils.formatTempThreshold(5, TemperatureUnit.CELSIUS))
        assertEquals("41 °F", FormatUtils.formatTempThreshold(5, TemperatureUnit.FAHRENHEIT))

        assertEquals("+2.0 °C", FormatUtils.formatSignedTempDelta(2.0, TemperatureUnit.CELSIUS, Locale.US))
        assertEquals("+3.6 °F", FormatUtils.formatSignedTempDelta(2.0, TemperatureUnit.FAHRENHEIT, Locale.US))
        assertEquals("-1.8 °F", FormatUtils.formatSignedTempDelta(-1.0, TemperatureUnit.FAHRENHEIT, Locale.US))
        assertEquals("0.0 °F", FormatUtils.formatSignedTempDelta(-0.01, TemperatureUnit.FAHRENHEIT, Locale.US))
        assertEquals("—", FormatUtils.formatSignedTempDelta(Double.NaN, TemperatureUnit.FAHRENHEIT, Locale.US))
    }

    @Test
    fun detectDefaultTemperatureUnit_mapsLocaleCountriesProperly() {
        assertEquals(TemperatureUnit.FAHRENHEIT, SettingsRepository.detectDefaultTemperatureUnit(Locale.US))
        assertEquals(TemperatureUnit.FAHRENHEIT, SettingsRepository.detectDefaultTemperatureUnit(Locale.forLanguageTag("en-BS")))
        assertEquals(TemperatureUnit.CELSIUS, SettingsRepository.detectDefaultTemperatureUnit(Locale.forLanguageTag("lv-LV")))
        assertEquals(TemperatureUnit.CELSIUS, SettingsRepository.detectDefaultTemperatureUnit(Locale.UK))
        assertEquals(TemperatureUnit.CELSIUS, SettingsRepository.detectDefaultTemperatureUnit(Locale.GERMANY))
    }

    @Test
    fun statusBarIconAndFloatingHud_respectTemperatureUnit() {
        val reading = LiveBatteryReading(
            timestampMs = 1_750_000_000_000L,
            elapsedRealtimeMs = 10_000L,
            uptimeMs = 10_000L,
            levelPercent = 72,
            currentNowMa = -1200.0,
            currentAvgMa = -1100.0,
            powerMw = -4800.0,
            voltageMv = 4000,
            temperatureTenthsC = 350, // 35.0°C = 95.0°F
            chargeCounterUah = 3_600_000L,
            plugType = PlugType.NONE,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 15,
            mode = SessionMode.DISCHARGING_ACTIVE,
            rawCurrentNow = 1_200_000,
            rawCurrentAvg = 1_100_000,
            detectedPolarity = DetectedPolarity.INVERTED
        )

        assertEquals(
            "35°" to "C",
            DynamicStatusIconRenderer.formatIconLines(reading, StatusIconMode.TEMPERATURE_C, TemperatureUnit.CELSIUS)
        )
        assertEquals(
            "95°" to "F",
            DynamicStatusIconRenderer.formatIconLines(reading, StatusIconMode.TEMPERATURE_C, TemperatureUnit.FAHRENHEIT)
        )

        assertEquals(
            "-4.8W • 35.0°C • 72%",
            FloatingHudOverlay.formatHudText(reading, TemperatureUnit.CELSIUS)
        )
        assertEquals(
            "-4.8W • 95.0°F • 72%",
            FloatingHudOverlay.formatHudText(reading, TemperatureUnit.FAHRENHEIT)
        )
    }

    @Test
    fun formatDecimalHelpers_respectExplicitLocaleAndClampNegativeZero() {
        val lvLocale = Locale.forLanguageTag("lv-LV")

        assertEquals("+12.50 W", FormatUtils.formatSignedWatts(12.5, locale = Locale.US))
        assertEquals("+12,50 W", FormatUtils.formatSignedWatts(12.5, locale = lvLocale))
        assertEquals("0.00 W", FormatUtils.formatSignedWatts(-0.001, locale = Locale.US))
        assertEquals("4.25 W", FormatUtils.formatAbsWatts(-4.25, locale = Locale.US))
        assertEquals("4,25 W", FormatUtils.formatAbsWatts(-4.25, locale = lvLocale))
        assertEquals("4.125 V", FormatUtils.formatVoltageV(4125, locale = Locale.US))
        assertEquals("4,125 V", FormatUtils.formatVoltageV(4125, locale = lvLocale))
        assertEquals("-8.50 %/h", FormatUtils.formatRatePctPerHour(-8.5, locale = Locale.US))
        assertEquals("-8,50 %/h", FormatUtils.formatRatePctPerHour(-8.5, locale = lvLocale))
        assertEquals("0.00 %/h", FormatUtils.formatRatePctPerHour(-0.001, locale = Locale.US))
        assertEquals("95%", FormatUtils.formatPercent(95.0, locale = Locale.US))
        assertEquals("0%", FormatUtils.formatPercent(-0.1, locale = lvLocale))

        assertEquals("€0.00", FormatUtils.formatCurrency(-0.001, EnergyCurrency.EUR, Locale.US))
        assertEquals("€0,00", FormatUtils.formatCurrency(-0.001, EnergyCurrency.EUR, lvLocale))
        assertEquals("-€1.25", FormatUtils.formatCurrency(-1.25, EnergyCurrency.EUR, Locale.US))
        assertEquals("$2.40", FormatUtils.formatCurrency(2.4, EnergyCurrency.USD, Locale.US))
        assertEquals("€2,40", FormatUtils.formatCurrency(2.4, EnergyCurrency.EUR, lvLocale))

        assertEquals("0 g CO₂", FormatUtils.formatCo2Grams(-0.1, Locale.US))
        assertEquals("250 g CO₂", FormatUtils.formatCo2Grams(250.0, Locale.US))
        assertEquals("1.25 kg CO₂", FormatUtils.formatCo2Grams(1250.0, Locale.US))
        assertEquals("1,25 kg CO₂", FormatUtils.formatCo2Grams(1250.0, lvLocale))
    }
}
