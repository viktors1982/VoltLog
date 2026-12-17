package com.voltlog.battery.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChartScrubbingHelperTest {

    @Test
    fun findNearestTimestampIndex_handlesEmptySingleNonUniformAndOutOfBounds() {
        assertNull(findNearestTimestampIndex(emptyList(), 50f, 100f))
        assertNull(findNearestTimestampIndex(listOf(100L, 200L), 50f, 0f))
        assertEquals(0, findNearestTimestampIndex(listOf(100L), 50f, 100f))

        // Non-uniform timestamps: 0, 10, 90, 100
        val ts = listOf(1000L, 1010L, 1090L, 1100L)
        assertEquals(0, findNearestTimestampIndex(ts, -20f, 100f))
        assertEquals(0, findNearestTimestampIndex(ts, 2f, 100f))
        assertEquals(1, findNearestTimestampIndex(ts, 12f, 100f))
        assertEquals(2, findNearestTimestampIndex(ts, 88f, 100f))
        assertEquals(3, findNearestTimestampIndex(ts, 120f, 100f))

        // Identical timestamps fall back evenly by index
        val same = listOf(500L, 500L, 500L)
        assertEquals(0, findNearestTimestampIndex(same, 0f, 100f))
        assertEquals(1, findNearestTimestampIndex(same, 50f, 100f))
        assertEquals(2, findNearestTimestampIndex(same, 100f, 100f))
    }

    @Test
    fun findNearestLevelIndex_mapsChargingCurveLevelsAccurately() {
        assertNull(findNearestLevelIndex(emptyList(), 20f, 100f))
        assertEquals(0, findNearestLevelIndex(listOf(50), 20f, 100f))

        val levels = listOf(20, 40, 80, 100)
        assertEquals(0, findNearestLevelIndex(levels, 0f, 100f))
        assertEquals(1, findNearestLevelIndex(levels, 25f, 100f)) // level 40 is at 25% of 20..100
        assertEquals(2, findNearestLevelIndex(levels, 75f, 100f)) // level 80 is at 75% of 20..100
        assertEquals(3, findNearestLevelIndex(levels, 100f, 100f))
    }
}
