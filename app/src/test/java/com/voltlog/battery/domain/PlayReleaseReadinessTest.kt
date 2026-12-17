package com.voltlog.battery.domain

import com.voltlog.battery.R
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.data.prefs.VoltLogSettings
import com.voltlog.battery.util.OemBatteryGuide
import com.voltlog.battery.util.OemVendor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayReleaseReadinessTest {

    @Test
    fun detectDefaultDesignCapacityMah_identifiesMajorGlobalDevicesWithoutReflection() {
        assertEquals(5200, SettingsRepository.detectDefaultDesignCapacityMah("Google", "Pixel 10 Pro XL"))
        assertEquals(4870, SettingsRepository.detectDefaultDesignCapacityMah("Google", "Pixel 10 Pro"))
        assertEquals(5060, SettingsRepository.detectDefaultDesignCapacityMah("Google", "Pixel 9 Pro XL"))
        assertEquals(5000, SettingsRepository.detectDefaultDesignCapacityMah("samsung", "SM-S938B"))
        assertEquals(4000, SettingsRepository.detectDefaultDesignCapacityMah("samsung", "SM-S921B"))
        assertEquals(6000, SettingsRepository.detectDefaultDesignCapacityMah("OnePlus", "OnePlus 13"))
        assertEquals(5400, SettingsRepository.detectDefaultDesignCapacityMah("OnePlus", "CPH2581"))
        assertEquals(5410, SettingsRepository.detectDefaultDesignCapacityMah("Xiaomi", "Xiaomi 15 Ultra"))
        assertEquals(4610, SettingsRepository.detectDefaultDesignCapacityMah("Xiaomi", "Xiaomi 14"))
        assertEquals(4500, SettingsRepository.detectDefaultDesignCapacityMah("Xiaomi", "Xiaomi 13"))
        // Regression: Redmi Note / Redmi 13C / numeric Xiaomi codes must NOT misclassify as Xiaomi 13/14
        assertEquals(5000, SettingsRepository.detectDefaultDesignCapacityMah("Xiaomi", "Redmi Note 13"))
        assertEquals(5100, SettingsRepository.detectDefaultDesignCapacityMah("Xiaomi", "Redmi Note 13 Pro"))
        assertEquals(5500, SettingsRepository.detectDefaultDesignCapacityMah("Xiaomi", "Redmi Note 14"))
        assertEquals(5000, SettingsRepository.detectDefaultDesignCapacityMah("Redmi", "Redmi 13C"))
        assertEquals(5000, SettingsRepository.detectDefaultDesignCapacityMah("Xiaomi", "23113RKC6G"))
        // Regression: Samsung FE models must NOT misclassify as base compact S24/S23
        assertEquals(4700, SettingsRepository.detectDefaultDesignCapacityMah("samsung", "SM-S721B"))
        assertEquals(4700, SettingsRepository.detectDefaultDesignCapacityMah("samsung", "Galaxy S24 FE"))
        assertEquals(4500, SettingsRepository.detectDefaultDesignCapacityMah("samsung", "SM-S711B"))
        assertEquals(4500, SettingsRepository.detectDefaultDesignCapacityMah("samsung", "Galaxy S23 FE"))
        assertEquals(5500, SettingsRepository.detectDefaultDesignCapacityMah("asus", "ROG Phone 8"))
        assertEquals(4700, SettingsRepository.detectDefaultDesignCapacityMah("Nothing", "A065"))
        // Unknown fallback
        assertEquals(5000, SettingsRepository.detectDefaultDesignCapacityMah("Acme", "Unknown Phone X"))
    }

    @Test
    fun oemBatteryGuide_classifiesVendorsAndMapsGuidanceStrings() {
        assertEquals(OemVendor.GOOGLE_PIXEL, OemBatteryGuide.detectVendor("Google"))
        assertEquals(OemVendor.SAMSUNG, OemBatteryGuide.detectVendor("samsung"))
        assertEquals(OemVendor.XIAOMI, OemBatteryGuide.detectVendor("Redmi"))
        assertEquals(OemVendor.XIAOMI, OemBatteryGuide.detectVendor("POCO"))
        assertEquals(OemVendor.ONEPLUS_OPPO_REALME, OemBatteryGuide.detectVendor("OnePlus"))
        assertEquals(OemVendor.ONEPLUS_OPPO_REALME, OemBatteryGuide.detectVendor("OPPO"))
        assertEquals(OemVendor.ONEPLUS_OPPO_REALME, OemBatteryGuide.detectVendor("realme"))
        assertEquals(OemVendor.ASUS, OemBatteryGuide.detectVendor("asus"))
        assertEquals(OemVendor.GENERIC, OemBatteryGuide.detectVendor("Fairphone"))

        assertEquals(R.string.oem_battery_tip_pixel, OemBatteryGuide.guidanceStringRes(OemVendor.GOOGLE_PIXEL))
        assertEquals(R.string.oem_battery_tip_samsung, OemBatteryGuide.guidanceStringRes(OemVendor.SAMSUNG))
        assertEquals(R.string.oem_battery_tip_xiaomi, OemBatteryGuide.guidanceStringRes(OemVendor.XIAOMI))
        assertEquals(R.string.oem_battery_tip_oneplus, OemBatteryGuide.guidanceStringRes(OemVendor.ONEPLUS_OPPO_REALME))
        assertEquals(R.string.oem_battery_tip_asus, OemBatteryGuide.guidanceStringRes(OemVendor.ASUS))
        assertEquals(R.string.oem_battery_tip_generic, OemBatteryGuide.guidanceStringRes(OemVendor.GENERIC))
    }

    @Test
    fun buildDiagnosticsSummary_formatsCleanAnonymizedReport() {
        val summary = OemBatteryGuide.buildDiagnosticsSummary(
            settings = VoltLogSettings(
                designCapacityMah = 5200,
                dualCellMode = false,
                temperatureUnit = TemperatureUnit.FAHRENHEIT
            ),
            reading = null,
            sampleCount = 420,
            sessionCount = 12,
            manufacturer = "Google",
            model = "Pixel 10 Pro XL",
            androidRelease = "17",
            sdkInt = 36,
            versionName = "2.1.0",
            versionCode = 4
        )
        assertTrue(summary.contains("v2.1.0 (4)"))
        assertTrue(summary.contains("Google Pixel 10 Pro XL"))
        assertTrue(summary.contains("5200 mAh"))
        assertTrue(summary.contains("FAHRENHEIT"))
        assertTrue(summary.contains("Live: N/A"))
        assertFalse(summary.contains("-1%"))
        assertTrue(summary.contains("420 samples / 12 sessions"))

        val reading = LiveBatteryReading(
            timestampMs = 1_750_000_000_000L,
            elapsedRealtimeMs = 10_000L,
            uptimeMs = 10_000L,
            levelPercent = 78,
            currentNowMa = 2450.0,
            currentAvgMa = 2300.0,
            powerMw = 10_290.0,
            voltageMv = 4200,
            temperatureTenthsC = 324,
            chargeCounterUah = 4_050_000L,
            plugType = PlugType.AC,
            chargeStatus = BatteryChargeStatus.CHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 12,
            mode = SessionMode.CHARGING,
            rawCurrentNow = -2_450_000,
            rawCurrentAvg = -2_300_000,
            detectedPolarity = DetectedPolarity.INVERTED
        )
        val liveSummary = OemBatteryGuide.buildDiagnosticsSummary(
            settings = VoltLogSettings(designCapacityMah = 5200),
            reading = reading,
            sampleCount = 10,
            sessionCount = 1,
            manufacturer = "Google",
            model = "Pixel 10 Pro XL",
            androidRelease = "17",
            sdkInt = 36,
            versionName = "2.1.0",
            versionCode = 4
        )
        assertTrue(liveSummary.contains("Live: 78% | 4200 mV | 32.4 C | CHARGING"))
    }

    @Test
    fun reviewPromptPolicy_gatesStrictlyOnOnboardingAgeAndDeliveredValue() {
        val t0 = 1_750_000_000_000L
        val after24h = t0 + 24L * 3_600_000L
        val after48h = t0 + ReviewPromptPolicy.MIN_INSTALL_AGE_MS

        // Too early (24h)
        assertFalse(
            ReviewPromptPolicy.shouldShow(
                onboardingCompleted = true,
                alreadyDismissed = false,
                firstLaunchTimestampMs = t0,
                nowMs = after24h,
                completedSessionCount = 10,
                savedBenchmarkCount = 3
            )
        )
        // Not onboarded
        assertFalse(
            ReviewPromptPolicy.shouldShow(
                onboardingCompleted = false,
                alreadyDismissed = false,
                firstLaunchTimestampMs = t0,
                nowMs = after48h,
                completedSessionCount = 10,
                savedBenchmarkCount = 3
            )
        )
        // Already dismissed
        assertFalse(
            ReviewPromptPolicy.shouldShow(
                onboardingCompleted = true,
                alreadyDismissed = true,
                firstLaunchTimestampMs = t0,
                nowMs = after48h,
                completedSessionCount = 10,
                savedBenchmarkCount = 3
            )
        )
        // Enough age, not enough usage yet
        assertFalse(
            ReviewPromptPolicy.shouldShow(
                onboardingCompleted = true,
                alreadyDismissed = false,
                firstLaunchTimestampMs = t0,
                nowMs = after48h,
                completedSessionCount = 2,
                savedBenchmarkCount = 0
            )
        )
        // Clock jump backwards or uninitialized timestamp
        assertFalse(
            ReviewPromptPolicy.shouldShow(
                onboardingCompleted = true,
                alreadyDismissed = false,
                firstLaunchTimestampMs = 0L,
                nowMs = after48h,
                completedSessionCount = 5,
                savedBenchmarkCount = 1
            )
        )
        assertFalse(
            ReviewPromptPolicy.shouldShow(
                onboardingCompleted = true,
                alreadyDismissed = false,
                firstLaunchTimestampMs = after48h,
                nowMs = t0,
                completedSessionCount = 5,
                savedBenchmarkCount = 1
            )
        )
        // Eligible via >= 3 completed sessions
        assertTrue(
            ReviewPromptPolicy.shouldShow(
                onboardingCompleted = true,
                alreadyDismissed = false,
                firstLaunchTimestampMs = t0,
                nowMs = after48h,
                completedSessionCount = 3,
                savedBenchmarkCount = 0
            )
        )
        // Eligible via >= 1 saved charger benchmark
        assertTrue(
            ReviewPromptPolicy.shouldShow(
                onboardingCompleted = true,
                alreadyDismissed = false,
                firstLaunchTimestampMs = t0,
                nowMs = after48h,
                completedSessionCount = 0,
                savedBenchmarkCount = 1
            )
        )
    }
}
