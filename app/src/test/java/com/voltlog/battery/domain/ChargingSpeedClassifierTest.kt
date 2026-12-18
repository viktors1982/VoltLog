package com.voltlog.battery.domain

import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.ThermalState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargingSpeedClassifierTest {

    @Test
    fun classifiesWiredWirelessTaperTrickleAndSlowCableAccurately() {
        assertNull(ChargingSpeedClassifier.classify(null))
        assertNull(
            ChargingSpeedClassifier.classify(
                sample(plug = PlugType.NONE, mode = SessionMode.DISCHARGING_ACTIVE, powerMw = -2000.0)
            )
        )

        val ultraFast = ChargingSpeedClassifier.classify(
            sample(plug = PlugType.AC, level = 35, powerMw = 32_500.0)
        )!!
        assertEquals(ChargingSpeedTier.ULTRA_FAST_PD, ultraFast.tier)
        assertFalse(ultraFast.isCableBottleneckSuspected)

        val fastPd = ChargingSpeedClassifier.classify(
            sample(plug = PlugType.AC, level = 50, powerMw = 19_000.0)
        )!!
        assertEquals(ChargingSpeedTier.FAST_PD, fastPd.tier)

        val qi2 = ChargingSpeedClassifier.classify(
            sample(plug = PlugType.WIRELESS, level = 40, powerMw = 14_000.0)
        )!!
        assertEquals(ChargingSpeedTier.FAST_WIRELESS_QI2, qi2.tier)

        val stdWireless = ChargingSpeedClassifier.classify(
            sample(plug = PlugType.WIRELESS, level = 40, powerMw = 6_500.0)
        )!!
        assertEquals(ChargingSpeedTier.STANDARD_WIRELESS, stdWireless.tier)

        val cvTaper = ChargingSpeedClassifier.classify(
            sample(plug = PlugType.AC, level = 88, powerMw = 7_500.0)
        )!!
        assertEquals(ChargingSpeedTier.CV_TAPER, cvTaper.tier)
        assertFalse(cvTaper.isCableBottleneckSuspected)

        val trickle = ChargingSpeedClassifier.classify(
            sample(plug = PlugType.AC, mode = SessionMode.FULL_PLUGGED, status = BatteryChargeStatus.FULL, level = 100, powerMw = 300.0)
        )!!
        assertEquals(ChargingSpeedTier.TRICKLE_HOLD, trickle.tier)

        // Slow AC below 75% at cool temp -> flags bottleneck
        val slowCable = ChargingSpeedClassifier.classify(
            sample(plug = PlugType.AC, level = 40, powerMw = 3_200.0, tempTenths = 310)
        )!!
        assertEquals(ChargingSpeedTier.SLOW_CABLE_WARNING, slowCable.tier)
        assertTrue(slowCable.isCableBottleneckSuspected)

        // Slow AC below 75% while thermally throttled must NOT blame the cable
        val throttledSlow = ChargingSpeedClassifier.classify(
            sample(plug = PlugType.AC, level = 40, powerMw = 3_200.0, tempTenths = 425, thermal = ThermalState.SEVERE)
        )!!
        assertFalse(throttledSlow.isCableBottleneckSuspected)
        assertEquals(ChargingSpeedTier.USB_SLOW, throttledSlow.tier)

        // Missing power sensor during active charging must return null, NOT fake TRICKLE_HOLD
        assertNull(
            ChargingSpeedClassifier.classify(
                sample(plug = PlugType.AC, level = 45, powerMw = null)
            )
        )

        // Missing power sensor when FULL_PLUGGED still reports TRICKLE_HOLD
        val fullWithoutPower = ChargingSpeedClassifier.classify(
            sample(plug = PlugType.AC, mode = SessionMode.FULL_PLUGGED, status = BatteryChargeStatus.FULL, level = 100, powerMw = null)
        )!!
        assertEquals(ChargingSpeedTier.TRICKLE_HOLD, fullWithoutPower.tier)
    }

    private fun sample(
        plug: PlugType = PlugType.AC,
        mode: SessionMode = SessionMode.CHARGING,
        status: BatteryChargeStatus = BatteryChargeStatus.CHARGING,
        level: Int = 50,
        powerMw: Double? = 18_000.0,
        tempTenths: Int = 330,
        thermal: ThermalState = ThermalState.NONE
    ) = LiveBatteryReading(
        timestampMs = 1_750_000_000_000L,
        elapsedRealtimeMs = 10_000L,
        uptimeMs = 10_000L,
        levelPercent = level,
        currentNowMa = powerMw?.div(4.2),
        currentAvgMa = powerMw?.div(4.2),
        powerMw = powerMw,
        voltageMv = 4200,
        temperatureTenthsC = tempTenths,
        chargeCounterUah = 2_600_000L,
        plugType = plug,
        chargeStatus = status,
        health = BatteryHealthState.GOOD,
        technology = "Li-ion",
        isScreenOn = true,
        isPowerSaveMode = false,
        cycleCount = 10,
        mode = mode,
        rawCurrentNow = 0,
        rawCurrentAvg = 0,
        detectedPolarity = DetectedPolarity.STANDARD,
        thermalState = thermal
    )
}
