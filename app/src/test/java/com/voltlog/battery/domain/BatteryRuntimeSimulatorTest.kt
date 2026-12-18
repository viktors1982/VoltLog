package com.voltlog.battery.domain

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryRuntimeSimulatorTest {

    @Test
    fun simulateDischarge_computesConsistentRuntimeAnd20PercentThreshold() {
        val result = BatteryRuntimeSimulator.simulateDischarge(
            startLevelPercent = 80,
            designCapacityMah = 5200,
            drawWatts = 2.5,
            healthPercent = 100.0
        )
        // 5.2 Ah * 3.88 V = 20.176 Wh -> 80% = 16.14 Wh -> / 2.5 W = 6.456 h (~387 min)
        assertTrue(result.minutesToEmpty in 375L..400L)
        assertTrue(result.minutesTo20Percent!! in 280L..305L)
        assertTrue(result.minutesTo20Percent!! < result.minutesToEmpty)
        assertTrue(result.ratePercentPerHour in 11.5..13.5)

        val lowStart = BatteryRuntimeSimulator.simulateDischarge(
            startLevelPercent = 15,
            designCapacityMah = 5200,
            drawWatts = 2.5
        )
        assertNull(lowStart.minutesTo20Percent)
    }

    @Test
    fun simulateCharge_modelsCvTaperAbove80Percent() {
        val to80 = BatteryRuntimeSimulator.simulateCharge(
            startLevelPercent = 20,
            targetLevelPercent = 80,
            designCapacityMah = 5200,
            chargerWatts = 30.0
        )
        val to100 = BatteryRuntimeSimulator.simulateCharge(
            startLevelPercent = 20,
            targetLevelPercent = 100,
            designCapacityMah = 5200,
            chargerWatts = 30.0
        )
        assertTrue(to80.cvTaperMinutes == 0L)
        assertTrue(to80.ccMinutes > 0L)
        assertTrue(to100.cvTaperMinutes > 15L)
        // Adding the final 20% takes much longer per percent than 20->80%
        assertTrue(to100.estimatedMinutes > to80.estimatedMinutes + 15L)
    }

    @Test
    fun simulateDischargeAndCharge_handleNonFiniteInputsWithoutThrowing() {
        val dischargeNan = BatteryRuntimeSimulator.simulateDischarge(
            startLevelPercent = 80,
            designCapacityMah = 5200,
            drawWatts = Double.NaN,
            healthPercent = Double.NaN
        )
        assertTrue(dischargeNan.minutesToEmpty > 0L)
        assertTrue(dischargeNan.ratePercentPerHour.isFinite())
        assertTrue(dischargeNan.drawCurrentMa.isFinite())

        val chargeNan = BatteryRuntimeSimulator.simulateCharge(
            startLevelPercent = 20,
            targetLevelPercent = 90,
            designCapacityMah = 5200,
            chargerWatts = Double.NaN,
            healthPercent = Double.POSITIVE_INFINITY
        )
        assertTrue(chargeNan.estimatedMinutes > 0L)
        assertTrue(chargeNan.energyAddedWh.isFinite())
    }
}
