package com.voltlog.battery.data.repository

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

class BatteryRepositoryOrderingTest {

    @Test
    fun appendLiveReadingIfNewer_rejectsOlderElapsedAndSameMsOlderTimestamp() {
        val r2 = makeReading(ts = 2_000L, elapsed = 2_000L, currentMa = -500.0)
        val r1Older = makeReading(ts = 1_500L, elapsed = 1_500L, currentMa = -400.0)

        val (latestAfterR2, bufAfterR2) = BatteryRepository.appendLiveReadingIfNewer(
            currentLatest = null,
            currentBuffer = emptyList(),
            candidate = r2
        )
        assertEquals(r2, latestAfterR2)
        assertEquals(listOf(r2), bufAfterR2)

        // Older elapsedRealtimeMs must not overwrite latest or invert buffer
        val (latestAfterOlder, bufAfterOlder) = BatteryRepository.appendLiveReadingIfNewer(
            currentLatest = latestAfterR2,
            currentBuffer = bufAfterR2,
            candidate = r1Older
        )
        assertEquals(r2, latestAfterOlder)
        assertEquals(listOf(r2), bufAfterOlder)

        // Equal elapsedRealtimeMs but older wall timestamp must also be rejected
        val rSameElapsedOlderTs = makeReading(ts = 1_999L, elapsed = 2_000L, currentMa = -450.0)
        assertTrue(BatteryRepository.isOlderReading(rSameElapsedOlderTs, r2))
        val (latestAfterTie, bufAfterTie) = BatteryRepository.appendLiveReadingIfNewer(
            currentLatest = latestAfterOlder,
            currentBuffer = bufAfterOlder,
            candidate = rSameElapsedOlderTs
        )
        assertEquals(r2, latestAfterTie)
        assertEquals(listOf(r2), bufAfterTie)
    }

    @Test
    fun appendLiveReadingIfNewer_acceptsNewerMonotonicReadingAcrossNtpWallClockStepBack() {
        val beforeNtp = makeReading(ts = 10_000L, elapsed = 5_000L, currentMa = -300.0)
        val afterNtp = makeReading(ts = 4_000L, elapsed = 6_500L, currentMa = -350.0)

        assertFalse(BatteryRepository.isOlderReading(afterNtp, beforeNtp))
        val (latest, buf) = BatteryRepository.appendLiveReadingIfNewer(
            currentLatest = beforeNtp,
            currentBuffer = listOf(beforeNtp),
            candidate = afterNtp
        )
        assertEquals(afterNtp, latest)
        assertEquals(listOf(beforeNtp, afterNtp), buf)
    }

    @Test
    fun appendLiveReadingIfNewer_respectsBufferCapacityCap() {
        var latest: LiveBatteryReading? = null
        var buffer = emptyList<LiveBatteryReading>()
        for (i in 1L..70L) {
            val reading = makeReading(ts = i * 1_000L, elapsed = i * 1_000L, currentMa = -i.toDouble())
            val updated = BatteryRepository.appendLiveReadingIfNewer(
                currentLatest = latest,
                currentBuffer = buffer,
                candidate = reading,
                maxSize = 60
            )
            latest = updated.first
            buffer = updated.second
        }
        assertEquals(60, buffer.size)
        assertEquals(11_000L, buffer.first().elapsedRealtimeMs)
        assertEquals(70_000L, buffer.last().elapsedRealtimeMs)
        assertEquals(buffer.last(), latest)
    }

    @Test
    fun computeBucketSize_boundsBucketCountForSmallAndLargeSpans() {
        val maxPoints = 360
        // Span smaller than maxPoints - 1 -> bucket size 1
        assertEquals(1L, BatteryRepository.computeBucketSize(span = 100L, maxPoints = maxPoints))
        // Span = 717 (previously truncated to 1 with floor division -> 718 buckets!) -> ceiling = 2 -> <= 359 buckets
        val bucket717 = BatteryRepository.computeBucketSize(span = 717L, maxPoints = maxPoints)
        assertEquals(2L, bucket717)
        assertTrue(717L / bucket717 <= (maxPoints - 1))

        // 30-day span in ms
        val thirtyDaysMs = 30L * 24L * 3_600_000L
        val bucket30d = BatteryRepository.computeBucketSize(span = thirtyDaysMs, maxPoints = maxPoints)
        assertTrue(thirtyDaysMs / bucket30d <= (maxPoints - 1))
        assertTrue(bucket30d > 0L)
    }

    private fun makeReading(
        ts: Long,
        elapsed: Long,
        currentMa: Double
    ): LiveBatteryReading {
        return LiveBatteryReading(
            timestampMs = ts,
            elapsedRealtimeMs = elapsed,
            uptimeMs = elapsed,
            levelPercent = 75,
            currentNowMa = currentMa,
            currentAvgMa = currentMa,
            powerMw = currentMa * 4.0,
            voltageMv = 4000,
            temperatureTenthsC = 300,
            chargeCounterUah = 3_900_000L,
            plugType = PlugType.NONE,
            chargeStatus = BatteryChargeStatus.DISCHARGING,
            health = BatteryHealthState.GOOD,
            technology = "Li-ion",
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 10,
            mode = SessionMode.DISCHARGING_ACTIVE,
            rawCurrentNow = 400_000,
            rawCurrentAvg = 400_000,
            detectedPolarity = DetectedPolarity.INVERTED
        )
    }
}
