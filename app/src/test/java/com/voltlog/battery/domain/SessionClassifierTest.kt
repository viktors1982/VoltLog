package com.voltlog.battery.domain

import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.DetectedPolarity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionClassifierTest {

    @Test
    fun determineMode_classifiesPixel80PercentLimitBypassAsFullPlugged() {
        // Pixel Android 15/16 Charge Limit to 80%: plugged AC, status NOT_CHARGING
        val mode = SessionClassifier.determineMode(
            chargeStatus = BatteryChargeStatus.NOT_CHARGING,
            plugType = PlugType.AC,
            isScreenOn = true
        )
        assertEquals(SessionMode.FULL_PLUGGED, mode)

        assertEquals(
            SessionMode.CHARGING,
            SessionClassifier.determineMode(BatteryChargeStatus.CHARGING, PlugType.WIRELESS, false)
        )
        assertEquals(
            SessionMode.DISCHARGING_ACTIVE,
            SessionClassifier.determineMode(BatteryChargeStatus.DISCHARGING, PlugType.NONE, true)
        )
        assertEquals(
            SessionMode.IDLE_SCREEN_OFF,
            SessionClassifier.determineMode(BatteryChargeStatus.DISCHARGING, PlugType.NONE, false)
        )
    }

    @Test
    fun chargerTypeSwitch_startsNewSession() {
        val wirelessReading = sampleReading(
            ts = 1_000_000L,
            elapsed = 100_000L,
            uptime = 100_000L,
            mode = SessionMode.CHARGING,
            plugType = PlugType.WIRELESS,
            currentMa = 2500.0
        )
        val session = SessionClassifier.createNewSession(wirelessReading)

        val acReading = sampleReading(
            ts = 1_010_000L,
            elapsed = 110_000L,
            uptime = 110_000L,
            mode = SessionMode.CHARGING,
            plugType = PlugType.AC,
            currentMa = 6800.0
        )
        assertTrue(SessionClassifier.shouldStartNewSession(session, acReading))
    }

    @Test
    fun rebootDiscontinuity_startsNewSession_andClosesOldSessionWithoutNegativeDuration() {
        val preReboot = sampleReading(
            ts = 1_700_000_000_000L,
            elapsed = 5_000_000L,
            uptime = 2_000_000L,
            mode = SessionMode.IDLE_SCREEN_OFF,
            plugType = PlugType.NONE,
            level = 80,
            currentMa = -25.0
        )
        val activeSession = SessionClassifier.createNewSession(preReboot)

        // Device rebooted: elapsedRealtime and uptime reset to small numbers
        val postReboot = sampleReading(
            ts = 1_700_000_300_000L,
            elapsed = 45_000L,
            uptime = 45_000L,
            mode = SessionMode.IDLE_SCREEN_OFF,
            plugType = PlugType.NONE,
            level = 79,
            currentMa = -30.0
        )

        assertTrue(SessionClassifier.shouldStartNewSession(activeSession, postReboot))

        val closed = SessionClassifier.closeSession(activeSession, postReboot)
        assertFalse(closed.isActive)
        // Must preserve pre-reboot clocks instead of mixing post-reboot reset clocks
        assertEquals(5_000_000L, closed.endElapsedRealtimeMs)
        assertEquals(80, closed.endLevel)
    }

    @Test
    fun closeSession_updatesIdleEndBoundaryWithoutContaminatingAvgCurrent() {
        val screenOff = sampleReading(
            ts = 1_000_000L,
            elapsed = 1_000_000L,
            uptime = 500_000L,
            mode = SessionMode.IDLE_SCREEN_OFF,
            plugType = PlugType.NONE,
            level = 85,
            chargeUah = 4_420_000L,
            currentMa = -20.0
        )
        val idleSession = SessionClassifier.createNewSession(screenOff)

        // 2 hours later, user turns screen ON (sudden -900 mA screen-on spike)
        val screenOn = sampleReading(
            ts = 1_000_000L + 7_200_000L,
            elapsed = 1_000_000L + 7_200_000L,
            uptime = 500_000L + 300_000L,
            mode = SessionMode.DISCHARGING_ACTIVE,
            plugType = PlugType.NONE,
            level = 84,
            chargeUah = 4_370_000L,
            currentMa = -900.0
        )

        val closed = SessionClassifier.closeSession(idleSession, screenOn)
        assertFalse(closed.isActive)
        assertEquals(84, closed.endLevel)
        assertEquals(4_370_000L, closed.endChargeCounterUah)
        assertEquals(1_000_000L + 7_200_000L, closed.endElapsedRealtimeMs)
        assertEquals(500_000L + 300_000L, closed.endUptimeMs)
        // Average current in idle session must NOT be contaminated by the -900 mA screen-on spike
        assertEquals(-20.0, closed.avgCurrentMa, 0.01)
    }

    @Test
    fun updateSessionWithReading_accumulatesRunningAveragesAndPeaks() {
        val r1 = sampleReading(
            ts = 10_000L,
            elapsed = 10_000L,
            uptime = 10_000L,
            mode = SessionMode.CHARGING,
            plugType = PlugType.AC,
            level = 30,
            currentMa = 4000.0,
            voltageMv = 4200,
            tempTenths = 320
        )
        val r2 = sampleReading(
            ts = 20_000L,
            elapsed = 20_000L,
            uptime = 20_000L,
            mode = SessionMode.CHARGING,
            plugType = PlugType.AC,
            level = 31,
            currentMa = 6000.0,
            voltageMv = 4400,
            tempTenths = 360
        )

        val s1 = SessionClassifier.createNewSession(r1)
        val s2 = SessionClassifier.updateSessionWithReading(s1, r2)

        assertEquals(2, s2.sampleCount)
        assertEquals(5000.0, s2.avgCurrentMa, 0.01)
        assertEquals(6000.0, s2.peakAbsCurrentMa, 0.01)
        assertEquals(26.4, s2.peakAbsPowerW, 0.05)
        assertEquals(34.0, s2.avgTempC, 0.01)
        assertEquals(36.0, s2.maxTempC, 0.01)
        assertEquals(4200, s2.minVoltageMv)
        assertEquals(4400, s2.maxVoltageMv)
        assertEquals(2, s2.powerSampleCount)
    }

    @Test
    fun updateSessionWithReading_tracksPowerSampleCountIndependentlyWhenVoltageMissing() {
        val missingVoltage = sampleReading(
            ts = 10_000L,
            elapsed = 10_000L,
            uptime = 10_000L,
            mode = SessionMode.CHARGING,
            plugType = PlugType.AC,
            currentMa = 2000.0,
            voltageMv = 0
        ).copy(powerMw = null)

        val validVoltage = sampleReading(
            ts = 20_000L,
            elapsed = 20_000L,
            uptime = 20_000L,
            mode = SessionMode.CHARGING,
            plugType = PlugType.AC,
            currentMa = 2000.0,
            voltageMv = 4000
        )

        val s1 = SessionClassifier.createNewSession(missingVoltage)
        assertEquals(1, s1.currentSampleCount)
        assertEquals(0, s1.powerSampleCount)

        val s2 = SessionClassifier.updateSessionWithReading(s1, validVoltage)
        assertEquals(2, s2.currentSampleCount)
        assertEquals(1, s2.powerSampleCount)
        assertEquals(2000.0, s2.avgCurrentMa, 0.01)
        // Must average only the 1 valid power sample (8.0 W), not divide by currentSampleCount (2)
        assertEquals(8.0, s2.avgPowerW, 0.01)
        assertEquals(4000, s2.minVoltageMv)
        assertEquals(4000, s2.maxVoltageMv)
    }

    private fun sampleReading(
        ts: Long,
        elapsed: Long,
        uptime: Long,
        mode: SessionMode,
        plugType: PlugType,
        level: Int = 50,
        chargeUah: Long? = 2_600_000L,
        currentMa: Double? = -400.0,
        voltageMv: Int = 4000,
        tempTenths: Int = 300
    ): LiveBatteryReading {
        return LiveBatteryReading(
            timestampMs = ts,
            elapsedRealtimeMs = elapsed,
            uptimeMs = uptime,
            levelPercent = level,
            currentNowMa = currentMa,
            currentAvgMa = currentMa,
            powerMw = currentMa?.times(voltageMv / 1000.0),
            voltageMv = voltageMv,
            temperatureTenthsC = tempTenths,
            chargeCounterUah = chargeUah,
            plugType = plugType,
            chargeStatus = when (mode) {
                SessionMode.CHARGING -> BatteryChargeStatus.CHARGING
                SessionMode.FULL_PLUGGED -> BatteryChargeStatus.FULL
                else -> BatteryChargeStatus.DISCHARGING
            },
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = mode == SessionMode.DISCHARGING_ACTIVE,
            isPowerSaveMode = false,
            cycleCount = 12,
            mode = mode,
            rawCurrentNow = currentMa?.times(1000)?.toInt(),
            rawCurrentAvg = currentMa?.times(1000)?.toInt(),
            detectedPolarity = DetectedPolarity.INVERTED
        )
    }
}
