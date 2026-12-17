package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.max
import kotlin.math.min

enum class AppUsageEventType {
    FOREGROUND,
    BACKGROUND,
    SCREEN_OFF
}

data class AppUsageEvent(
    val packageName: String,
    val timestampMs: Long,
    val type: AppUsageEventType,
    val className: String? = null
)

data class ForegroundInterval(
    val packageName: String,
    val startMs: Long,
    val endMs: Long
)

data class AppDrainStat(
    val packageName: String,
    val foregroundDurationMs: Long,
    val avgDrainMa: Double,
    val estimatedDrainMah: Double,
    val estimatedPercentDrain: Double,
    val sampleCount: Int
)

/**
 * Pure domain correlator that joins Android UsageEvents foreground windows with recorded
 * discharging battery samples to attribute real measured mA / mAh drain to individual apps.
 */
object AppDrainCorrelator {

    private const val MIN_INTERVAL_MS = 1_000L
    private const val MAX_SAMPLE_SLICE_MS = 120_000L // Never extrapolate across >2 min gaps
    private const val DEFAULT_SINGLE_SAMPLE_SLICE_MS = 5_000L
    private const val MIN_REPORTED_DURATION_MS = 5_000L
    private const val MIN_REPORTED_MAH = 0.1

    private class Accumulator(
        var durationMs: Long = 0L,
        var drainMah: Double = 0.0,
        var weightedSignedCurrentSum: Double = 0.0,
        var sampleCount: Int = 0
    )

    fun buildForegroundIntervals(
        events: List<AppUsageEvent>,
        windowStartMs: Long,
        windowEndMs: Long
    ): List<ForegroundInterval> {
        if (events.isEmpty() || windowEndMs <= windowStartMs) return emptyList()

        val sorted = events.sortedBy { it.timestampMs }
        val intervals = mutableListOf<ForegroundInterval>()

        var activePackage: String? = null
        var activeClassName: String? = null
        var activeStartMs = 0L

        fun closeActive(endMs: Long) {
            val pkg = activePackage ?: return
            val clippedStart = max(activeStartMs, windowStartMs)
            val clippedEnd = min(endMs, windowEndMs)
            if (clippedEnd - clippedStart >= MIN_INTERVAL_MS) {
                intervals.add(
                    ForegroundInterval(
                        packageName = pkg,
                        startMs = clippedStart,
                        endMs = clippedEnd
                    )
                )
            }
            activePackage = null
            activeClassName = null
        }

        for (event in sorted) {
            val ts = event.timestampMs
            when (event.type) {
                AppUsageEventType.FOREGROUND -> {
                    if (event.packageName.isBlank()) continue
                    if (activePackage != null && activePackage != event.packageName) {
                        closeActive(ts)
                    }
                    if (activePackage == null) {
                        activePackage = event.packageName
                        activeStartMs = ts
                    }
                    activeClassName = event.className?.takeIf { it.isNotBlank() }
                }

                AppUsageEventType.BACKGROUND -> {
                    if (activePackage == event.packageName) {
                        val eventClass = event.className?.takeIf { it.isNotBlank() }
                        val matchesActiveComponent = eventClass == null ||
                            activeClassName == null ||
                            activeClassName == eventClass
                        if (matchesActiveComponent) {
                            closeActive(ts)
                        }
                    }
                }

                AppUsageEventType.SCREEN_OFF -> {
                    closeActive(ts)
                }
            }
        }

        if (activePackage != null) {
            closeActive(windowEndMs)
        }

        return intervals
    }

    fun correlate(
        events: List<AppUsageEvent>,
        samples: List<BatterySampleEntity>,
        designCapacityMah: Int,
        windowStartMs: Long,
        windowEndMs: Long
    ): List<AppDrainStat> {
        if (events.isEmpty() || samples.isEmpty() || windowEndMs <= windowStartMs) {
            return emptyList()
        }

        val intervals = buildForegroundIntervals(events, windowStartMs, windowEndMs)
        if (intervals.isEmpty()) return emptyList()

        val activeDischarging = samples
            .asSequence()
            .filter { sample ->
                sample.mode == SessionMode.DISCHARGING_ACTIVE &&
                    sample.isScreenOn &&
                    sample.currentNowMa != null &&
                    sample.currentNowMa.isFinite() &&
                    sample.currentNowMa < 0.0 &&
                    sample.timestampMs in windowStartMs..windowEndMs
            }
            .sortedWith(compareBy<BatterySampleEntity> { it.timestampMs }.thenBy { it.id })
            .toList()

        if (activeDischarging.isEmpty()) return emptyList()

        val statsByPackage = mutableMapOf<String, Accumulator>()
        var intervalIdx = 0
        var lastValidStepMs = DEFAULT_SINGLE_SAMPLE_SLICE_MS

        for (i in activeDischarging.indices) {
            val sample = activeDischarging[i]
            val signedCurrentMa = sample.currentNowMa ?: continue
            val drainMa = -signedCurrentMa

            val sliceStart = sample.timestampMs
            val sliceDurationMs = if (i < activeDischarging.lastIndex) {
                val next = activeDischarging[i + 1]
                val dt = next.timestampMs - sliceStart
                when {
                    next.sessionId == sample.sessionId && dt == 0L -> 0L
                    next.sessionId == sample.sessionId && dt in 1L..MAX_SAMPLE_SLICE_MS -> {
                        lastValidStepMs = dt
                        dt
                    }
                    else -> lastValidStepMs.coerceAtMost(MAX_SAMPLE_SLICE_MS)
                }
            } else {
                lastValidStepMs.coerceAtMost(MAX_SAMPLE_SLICE_MS)
            }
            if (sliceDurationMs <= 0L) continue
            val nextSampleBound = if (i < activeDischarging.lastIndex) {
                activeDischarging[i + 1].timestampMs
            } else {
                windowEndMs
            }
            val sliceEnd = min(sliceStart + sliceDurationMs, min(nextSampleBound, windowEndMs))
            if (sliceEnd <= sliceStart) continue

            while (intervalIdx < intervals.size && intervals[intervalIdx].endMs <= sliceStart) {
                intervalIdx++
            }

            var scanIdx = intervalIdx
            while (scanIdx < intervals.size && intervals[scanIdx].startMs < sliceEnd) {
                val interval = intervals[scanIdx]
                val overlapStart = max(sliceStart, interval.startMs)
                val overlapEnd = min(sliceEnd, interval.endMs)
                val overlapMs = overlapEnd - overlapStart
                if (overlapMs > 0L) {
                    val acc = statsByPackage.getOrPut(interval.packageName) { Accumulator() }
                    acc.durationMs += overlapMs
                    acc.drainMah += drainMa * (overlapMs / 3_600_000.0)
                    acc.weightedSignedCurrentSum += signedCurrentMa * overlapMs
                    acc.sampleCount += 1
                }
                scanIdx++
            }
        }

        return statsByPackage.entries
            .asSequence()
            .filter { (_, acc) ->
                acc.durationMs >= MIN_REPORTED_DURATION_MS && acc.drainMah >= MIN_REPORTED_MAH
            }
            .map { (pkg, acc) ->
                val avgSignedMa = acc.weightedSignedCurrentSum / acc.durationMs.toDouble()
                val pctDrain = if (designCapacityMah > 0) {
                    (acc.drainMah / designCapacityMah.toDouble()) * 100.0
                } else {
                    0.0
                }
                AppDrainStat(
                    packageName = pkg,
                    foregroundDurationMs = acc.durationMs,
                    avgDrainMa = avgSignedMa,
                    estimatedDrainMah = acc.drainMah,
                    estimatedPercentDrain = pctDrain,
                    sampleCount = acc.sampleCount
                )
            }
            .sortedByDescending { it.estimatedDrainMah }
            .toList()
    }
}
