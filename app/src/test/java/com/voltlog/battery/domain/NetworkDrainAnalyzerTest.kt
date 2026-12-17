package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.NetworkTransportType
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.monitor.NetworkTypeMonitor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkDrainAnalyzerTest {

    @Test
    fun analyze_computesTimeWeightedWifiVs5gVs4gComparisonAccurately() {
        val base = 1_750_000_000_000L
        val samples = mutableListOf<BatterySampleEntity>()
        var id = 1L

        // Wi-Fi: 12 samples at 10s cadence (120s total) drawing -400 mA
        for (i in 0 until 12) {
            samples.add(
                makeSample(
                    id = id++,
                    sessionId = 1L,
                    ts = base + i * 10_000L,
                    currentMa = -400.0,
                    networkType = NetworkTransportType.WIFI
                )
            )
        }

        // 5G: 12 samples at 10s cadence (120s total) drawing -500 mA (+25% more than Wi-Fi)
        for (i in 0 until 12) {
            samples.add(
                makeSample(
                    id = id++,
                    sessionId = 2L,
                    ts = base + 300_000L + i * 10_000L,
                    currentMa = -500.0,
                    networkType = NetworkTransportType.MOBILE_5G
                )
            )
        }

        // 4G: 12 samples at 10s cadence (120s total) drawing -440 mA (+10% more than Wi-Fi)
        for (i in 0 until 12) {
            samples.add(
                makeSample(
                    id = id++,
                    sessionId = 3L,
                    ts = base + 600_000L + i * 10_000L,
                    currentMa = -440.0,
                    networkType = NetworkTransportType.MOBILE_4G
                )
            )
        }

        val result = NetworkDrainAnalyzer.analyze(samples, designCapacityMah = 5000)

        assertEquals(3, result.buckets.size)
        assertEquals(NetworkTransportType.WIFI, result.buckets[0].networkType)
        assertEquals(NetworkTransportType.MOBILE_5G, result.buckets[1].networkType)
        assertEquals(NetworkTransportType.MOBILE_4G, result.buckets[2].networkType)

        assertNotNull(result.wifiBucket)
        assertNotNull(result.mobile5gBucket)
        assertNotNull(result.mobile4gBucket)

        assertEquals(-400.0, result.wifiBucket!!.avgCurrentMa, 0.5)
        assertEquals(-8.0, result.wifiBucket!!.estimatedRatePctPerHour, 0.05)
        assertEquals(-500.0, result.mobile5gBucket!!.avgCurrentMa, 0.5)
        assertEquals(-440.0, result.mobile4gBucket!!.avgCurrentMa, 0.5)

        assertEquals(25.0, result.fiveGVsWifiDeltaPercent!!, 0.5)
        assertEquals(10.0, result.fourGVsWifiDeltaPercent!!, 0.5)
        // (500 - 440) / 440 = +13.64%
        assertEquals(13.64, result.fiveGVsFourGDeltaPercent!!, 0.5)
    }

    @Test
    fun analyze_filtersOutBelowThresholdBuckets_andIgnoresChargingOrUnknownSamples() {
        val base = 1_750_000_000_000L
        val samples = mutableListOf<BatterySampleEntity>()
        var id = 1L

        // Valid Wi-Fi bucket (10 samples, 100s)
        for (i in 0 until 10) {
            samples.add(
                makeSample(id = id++, sessionId = 1L, ts = base + i * 10_000L, currentMa = -350.0, networkType = NetworkTransportType.WIFI)
            )
        }
        // Only 3 samples on 5G (< default min 5 samples) -> must be excluded
        for (i in 0 until 3) {
            samples.add(
                makeSample(id = id++, sessionId = 2L, ts = base + 200_000L + i * 10_000L, currentMa = -800.0, networkType = NetworkTransportType.MOBILE_5G)
            )
        }
        // Charging samples on 5G -> must be completely ignored
        for (i in 0 until 15) {
            samples.add(
                makeSample(
                    id = id++,
                    sessionId = 3L,
                    ts = base + 400_000L + i * 10_000L,
                    currentMa = 3500.0,
                    networkType = NetworkTransportType.MOBILE_5G,
                    mode = SessionMode.CHARGING
                )
            )
        }
        // UNKNOWN samples -> must be ignored
        for (i in 0 until 10) {
            samples.add(
                makeSample(id = id++, sessionId = 4L, ts = base + 700_000L + i * 10_000L, currentMa = -450.0, networkType = NetworkTransportType.UNKNOWN)
            )
        }

        val result = NetworkDrainAnalyzer.analyze(samples, designCapacityMah = 5000)
        assertEquals(1, result.buckets.size)
        assertEquals(NetworkTransportType.WIFI, result.buckets[0].networkType)
        assertNull(result.mobile5gBucket)
        assertNull(result.fiveGVsWifiDeltaPercent)
    }

    @Test
    fun analyze_capsWeightAcrossLargeTimeGaps() {
        val base = 1_750_000_000_000L
        val samples = listOf(
            makeSample(1L, 1L, base, -400.0, NetworkTransportType.WIFI),
            makeSample(2L, 1L, base + 10_000L, -400.0, NetworkTransportType.WIFI),
            // 30-minute gap inside same session: sample 2 must NOT get 30 minutes of weight!
            makeSample(3L, 1L, base + 1_810_000L, -400.0, NetworkTransportType.WIFI),
            makeSample(4L, 1L, base + 1_820_000L, -400.0, NetworkTransportType.WIFI),
            makeSample(5L, 1L, base + 1_830_000L, -400.0, NetworkTransportType.WIFI)
        )

        val result = NetworkDrainAnalyzer.analyze(
            samples = samples,
            designCapacityMah = 5000,
            minSamplesPerBucket = 5,
            minDurationMsPerBucket = 30_000L
        )

        assertEquals(1, result.buckets.size)
        // 5 slices of 10s each = 50s total (NOT 30+ minutes)
        assertTrue(result.buckets[0].activeDurationMs <= 60_000L)
    }

    @Test
    fun networkTypeMonitor_mapsDisplayInfoTo5g4gAndOtherCorrectly() {
        assertEquals(
            NetworkTransportType.MOBILE_5G,
            NetworkTypeMonitor.mapDisplayInfo(NetworkTypeMonitor.NETWORK_TYPE_NR, 0)
        )
        assertEquals(
            NetworkTransportType.MOBILE_5G,
            NetworkTypeMonitor.mapDisplayInfo(NetworkTypeMonitor.NETWORK_TYPE_LTE, NetworkTypeMonitor.OVERRIDE_NR_NSA)
        )
        assertEquals(
            NetworkTransportType.MOBILE_5G,
            NetworkTypeMonitor.mapDisplayInfo(NetworkTypeMonitor.NETWORK_TYPE_LTE, NetworkTypeMonitor.OVERRIDE_NR_ADVANCED)
        )
        assertEquals(
            NetworkTransportType.MOBILE_4G,
            NetworkTypeMonitor.mapDisplayInfo(NetworkTypeMonitor.NETWORK_TYPE_LTE, NetworkTypeMonitor.OVERRIDE_LTE_CA)
        )
        assertEquals(
            NetworkTransportType.MOBILE_4G,
            NetworkTypeMonitor.mapDisplayInfo(NetworkTypeMonitor.NETWORK_TYPE_LTE, 0)
        )
        assertEquals(
            NetworkTransportType.MOBILE_OTHER,
            NetworkTypeMonitor.mapDisplayInfo(8 /* HSDPA */, 0)
        )
    }

    private fun makeSample(
        id: Long,
        sessionId: Long,
        ts: Long,
        currentMa: Double,
        networkType: NetworkTransportType,
        mode: SessionMode = SessionMode.DISCHARGING_ACTIVE
    ): BatterySampleEntity {
        return BatterySampleEntity(
            id = id,
            sessionId = sessionId,
            timestampMs = ts,
            elapsedRealtimeMs = ts,
            uptimeMs = ts,
            mode = mode,
            levelPercent = 70,
            currentNowMa = currentMa,
            currentAvgMa = currentMa,
            powerMw = currentMa * 4.0,
            voltageMv = 4000,
            temperatureTenthsC = 320,
            chargeCounterUah = 3_500_000L,
            plugType = if (mode == SessionMode.CHARGING) PlugType.AC else PlugType.NONE,
            chargeStatus = if (mode == SessionMode.CHARGING) BatteryChargeStatus.CHARGING else BatteryChargeStatus.DISCHARGING,
            health = BatteryHealthState.GOOD,
            isScreenOn = true,
            isPowerSaveMode = false,
            cycleCount = 10,
            rawCurrentNow = (-currentMa * 1000).toInt(),
            networkType = networkType
        )
    }
}
