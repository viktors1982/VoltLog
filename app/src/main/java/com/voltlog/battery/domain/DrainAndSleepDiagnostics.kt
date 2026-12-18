package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.SessionMode
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

// =================================================================================================
// Feature #13: 24-Hour Circadian Drain & Heat Pattern Heatmap
// =================================================================================================

data class HourlyDrainBucket(
    val hourOfDay: Int,           // 0..23
    val activeDurationMs: Long,
    val avgDrainCurrentMa: Double?,
    val avgTempC: Double?,
    val sampleCount: Int
)

data class HourlyDrainHeatmap(
    val buckets: List<HourlyDrainBucket>, // always 24 entries (0..23)
    val peakDrainHour: Int?,
    val peakHeatHour: Int?,
    val coolestHour: Int?,
    val totalSamples: Int
)

/**
 * Aggregates battery samples into a 24-hour circadian profile so users can pinpoint exact hours
 * of the day with heavy drain (e.g., 5G commute) or elevated temperatures.
 */
object HourlyDrainHeatmapAnalyzer {

    private const val MAX_INTERVAL_MS = 120_000L

    fun analyze(
        samples: List<BatterySampleEntity>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): HourlyDrainHeatmap {
        val activeMs = LongArray(24)
        val drainMaWeighted = DoubleArray(24)
        val drainWeight = DoubleArray(24)
        val drainSampleCounts = IntArray(24)
        val tempSum = DoubleArray(24)
        val tempCount = IntArray(24)
        val sampleCounts = IntArray(24)

        val valid = samples
            .filter { it.timestampMs > 0L && it.temperatureTenthsC in -300..900 }
            .sortedWith(compareBy<BatterySampleEntity> { it.timestampMs }.thenBy { it.id })

        for (i in valid.indices) {
            val s = valid[i]
            val hour = Instant.ofEpochMilli(s.timestampMs).atZone(zoneId).hour.coerceIn(0, 23)
            sampleCounts[hour] += 1
            tempSum[hour] += s.temperatureC
            tempCount[hour] += 1

            val dt = if (i < valid.lastIndex) {
                (valid[i + 1].timestampMs - s.timestampMs).coerceIn(1_000L, MAX_INTERVAL_MS)
            } else {
                5_000L
            }

            if (s.mode == SessionMode.DISCHARGING_ACTIVE && s.currentNowMa != null && s.currentNowMa.isFinite() && s.currentNowMa < 0.0) {
                activeMs[hour] += dt
                drainMaWeighted[hour] += abs(s.currentNowMa) * dt
                drainWeight[hour] += dt.toDouble()
                drainSampleCounts[hour] += 1
            }
        }

        val buckets = (0 until 24).map { h ->
            HourlyDrainBucket(
                hourOfDay = h,
                activeDurationMs = activeMs[h],
                avgDrainCurrentMa = if (drainWeight[h] > 0.0) drainMaWeighted[h] / drainWeight[h] else null,
                avgTempC = if (tempCount[h] > 0) tempSum[h] / tempCount[h] else null,
                sampleCount = sampleCounts[h]
            )
        }

        val peakDrain = buckets.filter { it.avgDrainCurrentMa != null && drainSampleCounts[it.hourOfDay] >= 2 }
            .maxByOrNull { it.avgDrainCurrentMa!! }?.hourOfDay
        val peakHeat = buckets.filter { it.avgTempC != null && tempCount[it.hourOfDay] >= 2 }
            .maxByOrNull { it.avgTempC!! }?.hourOfDay
        val coolest = buckets.filter { it.avgTempC != null && tempCount[it.hourOfDay] >= 2 }
            .minByOrNull { it.avgTempC!! }?.hourOfDay

        return HourlyDrainHeatmap(
            buckets = buckets,
            peakDrainHour = peakDrain,
            peakHeatHour = peakHeat,
            coolestHour = coolest,
            totalSamples = valid.size
        )
    }
}

// =================================================================================================
// Feature #14: Screen Brightness & Refresh Rate (60Hz vs 90/120Hz) Power Impact Profiler
// =================================================================================================

enum class BrightnessTier {
    LOW,    // 0..35%
    MEDIUM, // 36..70%
    HIGH    // 71..100%
}

data class DisplayBucketStat(
    val labelKey: String,
    val avgCurrentMa: Double,
    val avgPowerW: Double?,
    val durationMs: Long,
    val sampleCount: Int
)

data class DisplayPowerReport(
    val brightnessStats: Map<BrightnessTier, DisplayBucketStat>,
    val standardRefreshStat: DisplayBucketStat?, // <= 65 Hz (60Hz / LTPO low)
    val highRefreshStat: DisplayBucketStat?,     // > 65 Hz (90Hz / 120Hz+)
    val highVsLowBrightnessPenaltyPct: Double?,  // how much more % power High brightness draws vs Low
    val highRefreshPenaltyPct: Double?,          // how much more % power 90/120Hz draws vs 60Hz
    val estimatedExtraSotMinutesFromLowerDisplay: Int?,
    val totalMeasuredSamples: Int
)

/**
 * Correlates active screen-on battery draw with zero-permission system brightness (0..100%) and
 * display refresh rate (Hz) to prove the exact mA/W cost of outdoor brightness & 120Hz Smooth Display.
 */
object DisplayPowerAnalyzer {

    private const val MAX_INTERVAL_MS = 60_000L
    private const val MIN_SAMPLES_PER_BUCKET = 3

    fun classifyBrightness(percent: Int): BrightnessTier = when {
        percent <= 35 -> BrightnessTier.LOW
        percent <= 70 -> BrightnessTier.MEDIUM
        else -> BrightnessTier.HIGH
    }

    fun analyze(
        samples: List<BatterySampleEntity>,
        designCapacityMah: Int
    ): DisplayPowerReport {
        val active = samples
            .filter {
                it.mode == SessionMode.DISCHARGING_ACTIVE &&
                    it.isScreenOn &&
                    it.currentNowMa != null &&
                    it.currentNowMa.isFinite() &&
                    it.currentNowMa < -20.0 &&
                    (it.brightnessPercent != null || it.refreshRateHz != null)
            }
            .sortedWith(compareBy<BatterySampleEntity> { it.timestampMs }.thenBy { it.id })

        if (active.isEmpty()) {
            return DisplayPowerReport(
                brightnessStats = emptyMap(),
                standardRefreshStat = null,
                highRefreshStat = null,
                highVsLowBrightnessPenaltyPct = null,
                highRefreshPenaltyPct = null,
                estimatedExtraSotMinutesFromLowerDisplay = null,
                totalMeasuredSamples = 0
            )
        }

        class Accum {
            var durMs = 0L
            var weightedMa = 0.0
            var weightedW = 0.0
            var wDurMs = 0L
            var count = 0
            fun add(dt: Long, absMa: Double, absW: Double?) {
                durMs += dt
                weightedMa += absMa * dt
                if (absW != null && absW.isFinite() && absW > 0.0) {
                    weightedW += absW * dt
                    wDurMs += dt
                }
                count += 1
            }
            fun toStat(key: String): DisplayBucketStat? {
                if (count < MIN_SAMPLES_PER_BUCKET || durMs <= 0L) return null
                return DisplayBucketStat(
                    labelKey = key,
                    avgCurrentMa = weightedMa / durMs,
                    avgPowerW = if (wDurMs > 0L) weightedW / wDurMs else null,
                    durationMs = durMs,
                    sampleCount = count
                )
            }
        }

        val brightnessAccums = BrightnessTier.entries.associateWith { Accum() }
        val stdHzAccum = Accum()
        val highHzAccum = Accum()

        for (i in active.indices) {
            val s = active[i]
            val dt = if (i < active.lastIndex) {
                (active[i + 1].timestampMs - s.timestampMs).coerceIn(1_000L, MAX_INTERVAL_MS)
            } else {
                5_000L
            }
            val absMa = abs(s.currentNowMa!!)
            val absW = s.powerW?.let { abs(it) }

            s.brightnessPercent?.takeIf { it in 0..100 }?.let { bPct ->
                brightnessAccums.getValue(classifyBrightness(bPct)).add(dt, absMa, absW)
            }
            s.refreshRateHz?.takeIf { it in 10..480 }?.let { hz ->
                if (hz <= 65) stdHzAccum.add(dt, absMa, absW) else highHzAccum.add(dt, absMa, absW)
            }
        }

        val brightnessStats = brightnessAccums.mapNotNull { (tier, acc) ->
            acc.toStat(tier.name)?.let { tier to it }
        }.toMap()
        val stdStat = stdHzAccum.toStat("60Hz")
        val highStat = highHzAccum.toStat("120Hz")

        val lowB = brightnessStats[BrightnessTier.LOW]
        val highB = brightnessStats[BrightnessTier.HIGH]
        val brightnessPenalty = if (lowB != null && highB != null && lowB.avgCurrentMa >= 50.0) {
            ((highB.avgCurrentMa - lowB.avgCurrentMa) / lowB.avgCurrentMa) * 100.0
        } else {
            null
        }

        val refreshPenalty = if (stdStat != null && highStat != null && stdStat.avgCurrentMa >= 50.0) {
            ((highStat.avgCurrentMa - stdStat.avgCurrentMa) / stdStat.avgCurrentMa) * 100.0
        } else {
            null
        }

        // Estimate extra SoT minutes per full battery cycle if dropping from High -> Medium/Low brightness or 120Hz -> 60Hz
        val cap = designCapacityMah.coerceAtLeast(1000).toDouble()
        val extraFromBrightness = if (lowB != null && highB != null && highB.avgCurrentMa > lowB.avgCurrentMa + 40.0) {
            val hoursHigh = cap / highB.avgCurrentMa
            val hoursLow = cap / lowB.avgCurrentMa
            ((hoursLow - hoursHigh) * 60.0).roundToInt().coerceIn(0, 600)
        } else null
        val extraFromHz = if (stdStat != null && highStat != null && highStat.avgCurrentMa > stdStat.avgCurrentMa + 30.0) {
            val hoursHigh = cap / highStat.avgCurrentMa
            val hoursStd = cap / stdStat.avgCurrentMa
            ((hoursStd - hoursHigh) * 60.0).roundToInt().coerceIn(0, 480)
        } else null

        return DisplayPowerReport(
            brightnessStats = brightnessStats,
            standardRefreshStat = stdStat,
            highRefreshStat = highStat,
            highVsLowBrightnessPenaltyPct = brightnessPenalty,
            highRefreshPenaltyPct = refreshPenalty,
            estimatedExtraSotMinutesFromLowerDisplay = maxOf(extraFromBrightness ?: 0, extraFromHz ?: 0)
                .takeIf { it > 0 },
            totalMeasuredSamples = active.size
        )
    }
}

// =================================================================================================
// Feature #15: Android Doze & Deep Sleep Efficiency Analyzer + 7-Night Overnight Trend
// =================================================================================================

enum class SleepDrainTrend {
    IMPROVING,
    STABLE,
    WORSENING
}

data class DozeEfficiencyReport(
    val overnightHistory: List<OvernightScorecard>, // up to 7 most recent qualifying nights, oldest -> newest
    val avgOvernightDrainPctPerHour: Double?,
    val avgDeepSleepPercent: Double?,
    val totalAwakeWhileScreenOffMinutes: Int,
    val dozeEfficiencyScore: Int,                   // 0..100
    val trend: SleepDrainTrend,
    val idleSessionCount: Int
)

/**
 * Evaluates multi-night overnight standby & Android Doze efficiency across recent idle sessions
 * (without root or wake-lock polling!), tracking awake-while-screen-off minutes and 7-night trend.
 */
object DozeEfficiencyAnalyzer {

    private const val MIN_IDLE_DURATION_MS = 20L * 60_000L

    fun analyze(
        idleSessions: List<BatterySessionEntity>,
        designCapacityMah: Int
    ): DozeEfficiencyReport {
        val completedIdle = idleSessions
            .filter { it.mode == SessionMode.IDLE_SCREEN_OFF && !it.isActive }
            .sortedByDescending { it.endTimeMs }

        val overnightHistory = completedIdle
            .mapNotNull { session ->
                val metrics = BatteryAnalyticsEngine.computeSessionMetrics(session, designCapacityMah)
                if (metrics.durationMs >= OvernightStandbyEvaluator.MIN_OVERNIGHT_DURATION_MS) {
                    OvernightStandbyEvaluator.scoreSession(session, metrics, designCapacityMah)
                } else {
                    null
                }
            }
            .take(7)
            .reversed() // chronological oldest -> newest for trend sparkline

        var totalIdleMs = 0L
        var totalAwakeMs = 0L
        var deepSleepWeighted = 0.0
        var deepSleepDur = 0L
        var validCount = 0

        for (s in completedIdle.take(20)) {
            val metrics = BatteryAnalyticsEngine.computeSessionMetrics(s, designCapacityMah)
            if (metrics.durationMs < MIN_IDLE_DURATION_MS) continue
            validCount += 1
            totalIdleMs += metrics.durationMs
            val awake = metrics.awakeDurationMs
            val dsPct = metrics.deepSleepPercent
            if (awake != null) totalAwakeMs += awake
            if (dsPct != null) {
                deepSleepWeighted += dsPct * metrics.durationMs
                deepSleepDur += metrics.durationMs
            }
        }

        val avgDeepSleep = if (deepSleepDur > 0L) deepSleepWeighted / deepSleepDur else null
        val avgOvernightDrain = overnightHistory.takeIf { it.isNotEmpty() }
            ?.map { it.drainPercentPerHour }
            ?.average()

        val score = when {
            avgOvernightDrain != null && avgDeepSleep != null -> {
                val drainScore = (100.0 - (avgOvernightDrain * 25.0)).coerceIn(0.0, 100.0)
                val sleepScore = avgDeepSleep.coerceIn(0.0, 100.0)
                (drainScore * 0.55 + sleepScore * 0.45).roundToInt().coerceIn(0, 100)
            }
            avgDeepSleep != null -> avgDeepSleep.roundToInt().coerceIn(0, 100)
            avgOvernightDrain != null -> (100.0 - avgOvernightDrain * 25.0).roundToInt().coerceIn(0, 100)
            else -> 0
        }

        val trend = if (overnightHistory.size >= 4) {
            val mid = overnightHistory.size / 2
            val olderAvg = overnightHistory.subList(0, mid).map { it.drainPercentPerHour }.average()
            val newerAvg = overnightHistory.subList(mid, overnightHistory.size).map { it.drainPercentPerHour }.average()
            when {
                newerAvg <= olderAvg - 0.25 -> SleepDrainTrend.IMPROVING
                newerAvg >= olderAvg + 0.25 -> SleepDrainTrend.WORSENING
                else -> SleepDrainTrend.STABLE
            }
        } else {
            SleepDrainTrend.STABLE
        }

        return DozeEfficiencyReport(
            overnightHistory = overnightHistory,
            avgOvernightDrainPctPerHour = avgOvernightDrain,
            avgDeepSleepPercent = avgDeepSleep,
            totalAwakeWhileScreenOffMinutes = (totalAwakeMs / 60_000L).toInt(),
            dozeEfficiencyScore = score,
            trend = trend,
            idleSessionCount = validCount
        )
    }
}

// =================================================================================================
// Feature #16: Battery Saver Mode Real-World ROI Measurer (Power Save ON vs OFF)
// =================================================================================================

data class PowerSaveRoiReport(
    val normalAvgCurrentMa: Double?,
    val powerSaveAvgCurrentMa: Double?,
    val normalDurationMs: Long,
    val powerSaveDurationMs: Long,
    val powerSavedPercent: Double?,        // positive = Power Save reduces drain by X%
    val extraSotMinutesPerCharge: Int?,
    val hasComparisonData: Boolean
)

/**
 * Measures real-world Android Battery Saver effectiveness by comparing time-weighted active
 * discharge current when `isPowerSaveMode == true` versus `isPowerSaveMode == false`.
 */
object PowerSaveRoiAnalyzer {

    private const val MAX_INTERVAL_MS = 60_000L
    private const val MIN_BUCKET_SAMPLES = 3

    fun analyze(
        samples: List<BatterySampleEntity>,
        designCapacityMah: Int
    ): PowerSaveRoiReport {
        val active = samples
            .filter {
                it.mode == SessionMode.DISCHARGING_ACTIVE &&
                    it.isScreenOn &&
                    it.currentNowMa != null &&
                    it.currentNowMa.isFinite() &&
                    it.currentNowMa < -20.0
            }
            .sortedWith(compareBy<BatterySampleEntity> { it.timestampMs }.thenBy { it.id })

        var normalDur = 0L
        var normalMaSum = 0.0
        var normalCount = 0

        var saveDur = 0L
        var saveMaSum = 0.0
        var saveCount = 0

        for (i in active.indices) {
            val s = active[i]
            val dt = if (i < active.lastIndex) {
                (active[i + 1].timestampMs - s.timestampMs).coerceIn(1_000L, MAX_INTERVAL_MS)
            } else {
                5_000L
            }
            val absMa = abs(s.currentNowMa!!)
            if (s.isPowerSaveMode) {
                saveDur += dt
                saveMaSum += absMa * dt
                saveCount += 1
            } else {
                normalDur += dt
                normalMaSum += absMa * dt
                normalCount += 1
            }
        }

        val normalAvg = if (normalCount >= MIN_BUCKET_SAMPLES && normalDur > 0L) normalMaSum / normalDur else null
        val saveAvg = if (saveCount >= MIN_BUCKET_SAMPLES && saveDur > 0L) saveMaSum / saveDur else null

        val savedPct = if (normalAvg != null && saveAvg != null && normalAvg >= 50.0) {
            ((normalAvg - saveAvg) / normalAvg) * 100.0
        } else {
            null
        }

        val extraSotMin = if (normalAvg != null && saveAvg != null && saveAvg < normalAvg && saveAvg >= 50.0) {
            val cap = designCapacityMah.coerceAtLeast(1000).toDouble()
            val normalHours = cap / normalAvg
            val saveHours = cap / saveAvg
            ((saveHours - normalHours) * 60.0).roundToInt().coerceIn(0, 600)
        } else {
            null
        }

        return PowerSaveRoiReport(
            normalAvgCurrentMa = normalAvg,
            powerSaveAvgCurrentMa = saveAvg,
            normalDurationMs = normalDur,
            powerSaveDurationMs = saveDur,
            powerSavedPercent = savedPct,
            extraSotMinutesPerCharge = extraSotMin,
            hasComparisonData = normalAvg != null && saveAvg != null
        )
    }
}

// =================================================================================================
// Feature #17: Live Thermal Velocity (°C/min) & Power Spike Detector
// =================================================================================================

enum class ThermalVelocityTrend {
    COOLING,
    STABLE,
    WARMING,
    HEATING_FAST
}

data class LiveThermalAndSpikeStatus(
    val tempSlopeCPerMin: Double,
    val trend: ThermalVelocityTrend,
    val isPowerSpike: Boolean,
    val spikeRatioVsBaseline: Double?
)

/**
 * Inspects the live rolling telemetry buffer to measure thermal rise/cooling velocity (°C/min)
 * and catch sudden rogue discharge current spikes ("thermal loop" early detection).
 */
object PowerSpikeDetector {

    private const val MIN_TIME_SPAN_MS = 15_000L
    private const val THERMAL_SLOPE_WINDOW_MS = 180_000L
    private const val SPIKE_MIN_CURRENT_MA = 1200.0
    private const val SPIKE_RATIO_THRESHOLD = 1.80

    fun analyze(liveBuffer: List<LiveBatteryReading>): LiveThermalAndSpikeStatus? {
        if (liveBuffer.size < 3) return null
        val latest = liveBuffer.last()
        val sameMode = liveBuffer.takeLastWhile { it.mode == latest.mode && it.plugType == latest.plugType }
        if (sameMode.size < 3) return null

        // Anchor thermal slope to the recent 3-minute window so long background buffers don't
        // dilute a sudden rapid heating spike.
        val windowStartMs = latest.elapsedRealtimeMs - THERMAL_SLOPE_WINDOW_MS
        val recentAnchor = sameMode.firstOrNull {
            it.elapsedRealtimeMs >= windowStartMs &&
                (latest.elapsedRealtimeMs - it.elapsedRealtimeMs) >= MIN_TIME_SPAN_MS
        } ?: sameMode.first()
        val spanMs = latest.elapsedRealtimeMs - recentAnchor.elapsedRealtimeMs
        val slopeCPerMin = if (spanMs >= MIN_TIME_SPAN_MS) {
            ((latest.temperatureC - recentAnchor.temperatureC) / (spanMs / 60_000.0)).coerceIn(-5.0, 5.0)
        } else {
            0.0
        }

        val trend = when {
            slopeCPerMin >= 0.70 -> ThermalVelocityTrend.HEATING_FAST
            slopeCPerMin >= 0.25 -> ThermalVelocityTrend.WARMING
            slopeCPerMin <= -0.25 -> ThermalVelocityTrend.COOLING
            else -> ThermalVelocityTrend.STABLE
        }

        // Detect discharge current spikes relative to rolling median of prior readings
        var isSpike = false
        var ratio: Double? = null
        if (latest.mode == SessionMode.DISCHARGING_ACTIVE && sameMode.size >= 6) {
            val latestAbs = latest.currentNowMa?.takeIf { it.isFinite() && it < 0.0 }?.let { abs(it) }
            val baselineReadings = sameMode.dropLast(1)
                .mapNotNull { it.currentNowMa?.takeIf { c -> c.isFinite() && c < 0.0 }?.let { c -> abs(c) } }
                .sorted()
            if (latestAbs != null && baselineReadings.size >= 4) {
                val median = baselineReadings[baselineReadings.size / 2]
                if (median >= 150.0) {
                    val r = latestAbs / median
                    ratio = r
                    if (latestAbs >= SPIKE_MIN_CURRENT_MA && r >= SPIKE_RATIO_THRESHOLD) {
                        isSpike = true
                    }
                }
            }
        }

        return LiveThermalAndSpikeStatus(
            tempSlopeCPerMin = slopeCPerMin,
            trend = trend,
            isPowerSpike = isSpike,
            spikeRatioVsBaseline = ratio
        )
    }
}
