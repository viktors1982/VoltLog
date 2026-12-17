package com.voltlog.battery.domain

import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.CurrentSignMode
import com.voltlog.battery.data.model.CurrentUnitMode
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.prefs.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DualCellNormalizationTest {

    @Test
    fun dualCellStandardSingleCellVoltageHal_doublesCurrentCounterAndPower() {
        // OnePlus / OPPO / Realme 2S dual-cell HAL reports ~4.35V single-cell equivalent and half current
        val charge = BatterySignNormalizer.normalize(
            rawCurrentNow = 4_000_000, // 4000 mA per cell -> 8000 mA total equivalent
            rawCurrentAvg = 3_800_000,
            chargeStatus = BatteryChargeStatus.CHARGING,
            plugType = PlugType.AC,
            voltageMvRaw = 4350,
            signMode = CurrentSignMode.STANDARD,
            persistedPolarity = DetectedPolarity.STANDARD,
            unitMode = CurrentUnitMode.MICROAMPS,
            dualCellMode = true
        )

        assertEquals(8000.0, charge.currentNowMa!!, 0.01)
        assertEquals(7600.0, charge.currentAvgMa!!, 0.01)
        // Power = 8000 mA * 4.35 V = 34,800 mW (34.8 W)
        assertEquals(34_800.0, charge.powerMw!!, 0.1)

        // Coulomb counter: 2,200,000 uAh reported per cell -> 4,400,000 uAh (4400 mAh)
        assertEquals(
            4_400_000L,
            BatterySignNormalizer.normalizeChargeCounterUah(2_200_000, dualCellMode = true)
        )
        assertEquals(
            2_200_000L,
            BatterySignNormalizer.normalizeChargeCounterUah(2_200_000, dualCellMode = false)
        )
    }

    @Test
    fun dualCellFull2sPackVoltageHal_doublesCurrentWithoutDoubleCountingPower() {
        // Rare 2S HAL reporting full series pack voltage (8.4V = 8400 mV)
        val charge = BatterySignNormalizer.normalize(
            rawCurrentNow = 3_000_000, // 3000 mA series current
            rawCurrentAvg = 3_000_000,
            chargeStatus = BatteryChargeStatus.CHARGING,
            plugType = PlugType.AC,
            voltageMvRaw = 8400,
            signMode = CurrentSignMode.STANDARD,
            persistedPolarity = DetectedPolarity.STANDARD,
            unitMode = CurrentUnitMode.MICROAMPS,
            dualCellMode = true
        )

        // Equivalent single-cell current is doubled to match marketed capacity mAh
        assertEquals(6000.0, charge.currentNowMa!!, 0.01)
        // True electrical power = 3.0 A * 8.4 V = 25.2 W (25,200 mW), NOT 50.4 W!
        assertEquals(25_200.0, charge.powerMw!!, 0.1)
    }

    @Test
    fun dualCellInvalidSentinels_remainNullSafely() {
        val invalid = BatterySignNormalizer.normalize(
            rawCurrentNow = Int.MIN_VALUE,
            rawCurrentAvg = Int.MAX_VALUE,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            plugType = PlugType.NONE,
            voltageMvRaw = 3900,
            signMode = CurrentSignMode.AUTO,
            persistedPolarity = DetectedPolarity.UNKNOWN,
            unitMode = CurrentUnitMode.MICROAMPS,
            dualCellMode = true
        )
        assertNull(invalid.currentNowMa)
        assertNull(invalid.currentAvgMa)
        assertNull(invalid.powerMw)

        assertNull(BatterySignNormalizer.normalizeChargeCounterUah(0, dualCellMode = true))
        assertNull(BatterySignNormalizer.normalizeChargeCounterUah(-100, dualCellMode = true))
        assertNull(BatterySignNormalizer.normalizeChargeCounterUah(Int.MAX_VALUE, dualCellMode = true))
    }

    @Test
    fun detectDefaultDualCellMode_identifiesKnownDualCellModelsAndExcludesPixelSamsungNothing() {
        assertTrue(SettingsRepository.detectDefaultDualCellMode("OnePlus", "OnePlus 13"))
        assertTrue(SettingsRepository.detectDefaultDualCellMode("OnePlus", "CPH2581"))
        assertTrue(SettingsRepository.detectDefaultDualCellMode("OnePlus", "LE2125"))
        assertTrue(SettingsRepository.detectDefaultDualCellMode("OnePlus", "KB2005"))
        assertTrue(SettingsRepository.detectDefaultDualCellMode("OPPO", "Find X7 Ultra"))
        assertTrue(SettingsRepository.detectDefaultDualCellMode("realme", "RMX3851"))
        assertTrue(SettingsRepository.detectDefaultDualCellMode("Xiaomi", "Xiaomi 14 Ultra"))
        assertTrue(SettingsRepository.detectDefaultDualCellMode("asus", "ROG Phone 8"))

        assertFalse(SettingsRepository.detectDefaultDualCellMode("Google", "Pixel 10 Pro XL"))
        assertFalse(SettingsRepository.detectDefaultDualCellMode("samsung", "SM-S938B"))
        assertFalse(SettingsRepository.detectDefaultDualCellMode("Nothing", "A065"))
        assertFalse(SettingsRepository.detectDefaultDualCellMode("OnePlus", "Nord N30"))
        // Single-cell OnePlus hardware model codes containing digits 9/10/11/12/13 must NOT false-trigger
        assertFalse(SettingsRepository.detectDefaultDualCellMode("OnePlus", "IN2013"))
        assertFalse(SettingsRepository.detectDefaultDualCellMode("OnePlus", "GM1917"))
        assertFalse(SettingsRepository.detectDefaultDualCellMode("OnePlus", "HD1905"))
        assertFalse(SettingsRepository.detectDefaultDualCellMode("OnePlus", "CPH2493"))
        assertFalse(SettingsRepository.detectDefaultDualCellMode("OnePlus", "DE2118"))
    }
}
