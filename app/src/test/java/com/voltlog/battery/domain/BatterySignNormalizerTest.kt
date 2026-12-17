package com.voltlog.battery.domain

import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.CurrentSignMode
import com.voltlog.battery.data.model.CurrentUnitMode
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.PlugType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatterySignNormalizerTest {

    @Test
    fun pixelInvertedConvention_autoDetectsOnUnpluggedDischarge_andNormalizesFastCharging() {
        // Pixel fuel gauge reports positive microamps while discharging
        val discharge = BatterySignNormalizer.normalize(
            rawCurrentNow = 450_000,
            rawCurrentAvg = 420_000,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            plugType = PlugType.NONE,
            voltageMvRaw = 3900,
            signMode = CurrentSignMode.AUTO,
            persistedPolarity = DetectedPolarity.UNKNOWN,
            unitMode = CurrentUnitMode.MICROAMPS
        )

        assertEquals(DetectedPolarity.INVERTED, discharge.updatedPolarity)
        assertEquals(-450.0, discharge.currentNowMa!!, 0.01)
        assertEquals(-420.0, discharge.currentAvgMa!!, 0.01)
        assertEquals(-1755.0, discharge.powerMw!!, 0.1)

        // Subsequent Pixel 10 Pro XL 45W PPS charging reports negative microamps
        val charge = BatterySignNormalizer.normalize(
            rawCurrentNow = -6_500_000,
            rawCurrentAvg = -6_200_000,
            chargeStatus = BatteryChargeStatus.CHARGING,
            plugType = PlugType.AC,
            voltageMvRaw = 4400,
            signMode = CurrentSignMode.AUTO,
            persistedPolarity = discharge.updatedPolarity,
            unitMode = CurrentUnitMode.MICROAMPS
        )

        assertEquals(DetectedPolarity.INVERTED, charge.updatedPolarity)
        assertEquals(6500.0, charge.currentNowMa!!, 0.01)
        assertEquals(6200.0, charge.currentAvgMa!!, 0.01)
        assertEquals(28_600.0, charge.powerMw!!, 0.1)
    }

    @Test
    fun standardAndroidConvention_autoDetectsOnUnpluggedDischarge() {
        val discharge = BatterySignNormalizer.normalize(
            rawCurrentNow = -500_000,
            rawCurrentAvg = -480_000,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            plugType = PlugType.NONE,
            voltageMvRaw = 3850,
            signMode = CurrentSignMode.AUTO,
            persistedPolarity = DetectedPolarity.UNKNOWN,
            unitMode = CurrentUnitMode.MICROAMPS
        )

        assertEquals(DetectedPolarity.STANDARD, discharge.updatedPolarity)
        assertEquals(-500.0, discharge.currentNowMa!!, 0.01)
        assertEquals(-1925.0, discharge.powerMw!!, 0.1)
    }

    @Test
    fun provisionalChargingPolarity_isOverriddenByAuthoritativeUnpluggedDischarge() {
        // Suppose app starts on a weak USB port while gaming (net drain, but Android says CHARGING)
        // Standard device reports negative current during net drain -> provisional guess wrongly picks INVERTED
        val weakUsbGuess = BatterySignNormalizer.normalize(
            rawCurrentNow = -300_000,
            rawCurrentAvg = -300_000,
            chargeStatus = BatteryChargeStatus.CHARGING,
            plugType = PlugType.USB,
            voltageMvRaw = 3900,
            signMode = CurrentSignMode.AUTO,
            persistedPolarity = DetectedPolarity.UNKNOWN,
            unitMode = CurrentUnitMode.MICROAMPS
        )
        assertEquals(DetectedPolarity.INVERTED, weakUsbGuess.updatedPolarity)

        // Once unplugged, unambiguous discharging sample (-600_000) corrects polarity to STANDARD
        val corrected = BatterySignNormalizer.normalize(
            rawCurrentNow = -600_000,
            rawCurrentAvg = -600_000,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            plugType = PlugType.NONE,
            voltageMvRaw = 3900,
            signMode = CurrentSignMode.AUTO,
            persistedPolarity = weakUsbGuess.updatedPolarity,
            unitMode = CurrentUnitMode.MICROAMPS
        )
        assertEquals(DetectedPolarity.STANDARD, corrected.updatedPolarity)
        assertEquals(-600.0, corrected.currentNowMa!!, 0.01)
    }

    @Test
    fun intMinValueAndMaxValueSentinels_returnNullWithoutOverflow() {
        val result = BatterySignNormalizer.normalize(
            rawCurrentNow = Int.MIN_VALUE,
            rawCurrentAvg = Int.MAX_VALUE,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            plugType = PlugType.NONE,
            voltageMvRaw = 4000,
            signMode = CurrentSignMode.AUTO,
            persistedPolarity = DetectedPolarity.UNKNOWN,
            unitMode = CurrentUnitMode.MICROAMPS
        )

        assertNull(result.currentNowMa)
        assertNull(result.currentAvgMa)
        assertNull(result.powerMw)
        assertEquals(DetectedPolarity.UNKNOWN, result.updatedPolarity)
    }

    @Test
    fun zeroAndSubThresholdCurrents_doNotFlipPolarity() {
        val zero = BatterySignNormalizer.normalize(
            rawCurrentNow = 0,
            rawCurrentAvg = 0,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            plugType = PlugType.NONE,
            voltageMvRaw = 4000,
            signMode = CurrentSignMode.AUTO,
            persistedPolarity = DetectedPolarity.STANDARD,
            unitMode = CurrentUnitMode.MICROAMPS
        )
        assertEquals(0.0, zero.currentNowMa!!, 0.001)
        assertEquals(DetectedPolarity.STANDARD, zero.updatedPolarity)

        val tinyNoise = BatterySignNormalizer.normalize(
            rawCurrentNow = 10_000, // 10 mA < 20 mA threshold
            rawCurrentAvg = 10_000,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            plugType = PlugType.NONE,
            voltageMvRaw = 4000,
            signMode = CurrentSignMode.AUTO,
            persistedPolarity = DetectedPolarity.STANDARD,
            unitMode = CurrentUnitMode.MICROAMPS
        )
        assertEquals(DetectedPolarity.STANDARD, tinyNoise.updatedPolarity)
    }

    @Test
    fun manualOverrideAndMilliampUnitMode_workAsExpected() {
        val result = BatterySignNormalizer.normalize(
            rawCurrentNow = 480,
            rawCurrentAvg = 450,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            plugType = PlugType.NONE,
            voltageMvRaw = 3800,
            signMode = CurrentSignMode.INVERTED,
            persistedPolarity = DetectedPolarity.STANDARD,
            unitMode = CurrentUnitMode.MILLIAMPS
        )

        assertEquals(-480.0, result.currentNowMa!!, 0.01)
        assertEquals(-450.0, result.currentAvgMa!!, 0.01)
        assertEquals(DetectedPolarity.STANDARD, result.updatedPolarity)
    }

    @Test
    fun voltageNormalization_handlesVoltsMillivoltsMicrovoltsAndInvalidZero() {
        assertEquals(4000, BatterySignNormalizer.normalizeVoltageMv(4))
        assertEquals(4250, BatterySignNormalizer.normalizeVoltageMv(4250))
        assertEquals(4250, BatterySignNormalizer.normalizeVoltageMv(4_250_000))
        assertEquals(0, BatterySignNormalizer.normalizeVoltageMv(0))
        assertEquals(0, BatterySignNormalizer.normalizeVoltageMv(-100))
    }

    @Test
    fun unpluggedNotChargingStatus_stillAutoDetectsPolarityAndNeverShowsPositiveCharge() {
        val result = BatterySignNormalizer.normalize(
            rawCurrentNow = 350_000, // Positive while unplugged -> inverted OEM gauge
            rawCurrentAvg = 320_000,
            chargeStatus = BatteryChargeStatus.NOT_CHARGING,
            plugType = PlugType.NONE,
            voltageMvRaw = 3900,
            signMode = CurrentSignMode.AUTO,
            persistedPolarity = DetectedPolarity.UNKNOWN,
            unitMode = CurrentUnitMode.MICROAMPS
        )

        assertEquals(DetectedPolarity.INVERTED, result.updatedPolarity)
        assertEquals(-350.0, result.currentNowMa!!, 0.01)
        assertEquals(-320.0, result.currentAvgMa!!, 0.01)

        // Sub-threshold unplugged NOT_CHARGING with UNKNOWN polarity must still be <= 0
        val subThreshold = BatterySignNormalizer.normalize(
            rawCurrentNow = 10_000,
            rawCurrentAvg = 10_000,
            chargeStatus = BatteryChargeStatus.NOT_CHARGING,
            plugType = PlugType.NONE,
            voltageMvRaw = 3900,
            signMode = CurrentSignMode.AUTO,
            persistedPolarity = DetectedPolarity.UNKNOWN,
            unitMode = CurrentUnitMode.MICROAMPS
        )
        assertEquals(DetectedPolarity.UNKNOWN, subThreshold.updatedPolarity)
        assertEquals(-10.0, subThreshold.currentNowMa!!, 0.01)
    }

    @Test
    fun missingCurrentNow_fallsBackToCurrentAverageForPolarityAutoDetection() {
        val result = BatterySignNormalizer.normalize(
            rawCurrentNow = Int.MIN_VALUE,
            rawCurrentAvg = 400_000,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            plugType = PlugType.NONE,
            voltageMvRaw = 3850,
            signMode = CurrentSignMode.AUTO,
            persistedPolarity = DetectedPolarity.UNKNOWN,
            unitMode = CurrentUnitMode.MICROAMPS
        )

        assertEquals(DetectedPolarity.INVERTED, result.updatedPolarity)
        assertNull(result.currentNowMa)
        assertEquals(-400.0, result.currentAvgMa!!, 0.01)
    }
}
