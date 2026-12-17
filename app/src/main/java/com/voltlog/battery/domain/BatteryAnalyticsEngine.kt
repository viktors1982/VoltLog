package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

data class SessionComputedMetrics(
    val durationMs: Long,
    val awakeDurationMs: Long?,
    val deepSleepDurationMs: Long?,
    val deepSleepPercent: Double?,
    val levelDelta: Int,
    val chargeDeltaMah: Double?,
    val ratePercentPerHour: Double?,
    val effectiveAvgCurrentMa: Double?,
    val effectiveAvgPowerW: Double?
)

data class ModeAggregateSummary(
    val mode: SessionMode,
    val sessionCount: Int,
    val totalDurationMs: Long,
    val weightedRatePercentPerHour: Double?,
    val weightedAvgCurrentMa: Double?,
    val peakAbsCurrentMa: Double?,
    val weightedAvgPowerW: Double?,
    val peakAbsPowerW: Double?,
    val maxTempC: Double?,
    val deepSleepPercent: Double?,
    val totalChargeDeltaMah: Double?
)

data class BatteryAnalyticsSummary(
    val discharge: ModeAggregateSummary,
    val idle: ModeAggregateSummary,
    val charging: ModeAggregateSummary,
    val fullPluggedDurationMs: Long,
    val totalDurationMs: Long
)

data class BatteryEtaEstimate(
    val minutesToFull: Long?,
    val minutesTo80: Long?,
    val minutesToEmpty: Long?
)

object BatteryAnalyticsEngine {

    const val MIN_DURATION_FOR_RATE_MS = 60_000L // 1 minute minimum to avoid extrapolation noise
    private const val MAX_REASONABLE_ETA_MINUTES = 10L * 24L * 60L // 10 days cap
    private const val CC_CV_TAPER_FACTOR_ABOVE_80 = 1.25

    fun computeSessionMetrics(
        session: BatterySessionEntity,
        designCapacityMah: Int
    ): SessionComputedMetrics {
        val elapsedDelta = session.endElapsedRealtimeMs - session.startElapsedRealtimeMs
        val wallDelta = (session.endTimeMs - session.startTimeMs).coerceAtLeast(0L)
        val monotonicValid = elapsedDelta >= 0L && session.endUptimeMs >= session.startUptimeMs
        val durationMs = if (monotonicValid) elapsedDelta else wallDelta

        val awakeDurationMs = if (monotonicValid) {
            (session.endUptimeMs - session.startUptimeMs).coerceIn(0L, durationMs)
        } else {
            null
        }
        val deepSleepDurationMs = awakeDurationMs?.let { (durationMs - it).coerceAtLeast(0L) }
        val deepSleepPercent = if (durationMs > 0L && deepSleepDurationMs != null) {
            (deepSleepDurationMs * 100.0 / durationMs).coerceIn(0.0, 100.0)
        } else {
            null
        }

        val levelDelta = session.endLevel - session.startLevel
        val chargeDeltaMah = if (
            session.startChargeCounterUah != null &&
            session.endChargeCounterUah != null &&
            session.startChargeCounterUah > 0L &&
            session.endChargeCounterUah > 0L
        ) {
            (session.endChargeCounterUah - session.startChargeCounterUah) / 1000.0
        } else {
            null
        }

        val durationHours = durationMs / 3_600_000.0

        val ratePercentPerHour = if (durationMs >= MIN_DURATION_FOR_RATE_MS && durationHours > 0.0) {
            val pctDelta = effectivePercentDelta(levelDelta, chargeDeltaMah, designCapacityMah)
            pctDelta / durationHours
        } else {
            null
        }

        // For Idle Screen-Off sessions, polling is intentionally paused to preserve Deep Sleep;
        // derive the true average idle current from the hardware coulomb counter (when consistent
        // with levelDelta) or integer % delta instead of falling back to the screen-off spike.
        val effectiveAvgCurrentMa = when {
            session.mode == SessionMode.IDLE_SCREEN_OFF -> {
                when {
                    isCoulombDeltaConsistent(levelDelta, chargeDeltaMah) &&
                        durationMs >= MIN_DURATION_FOR_RATE_MS -> {
                        chargeDeltaMah!! / durationHours
                    }
                    designCapacityMah > 0 &&
                        durationMs >= MIN_DURATION_FOR_RATE_MS &&
                        levelDelta != 0 -> {
                        ((levelDelta / 100.0) * designCapacityMah) / durationHours
                    }
                    else -> null
                }
            }
            session.currentSampleCount > 0 -> session.avgCurrentMa
            isCoulombDeltaConsistent(levelDelta, chargeDeltaMah) &&
                durationMs >= MIN_DURATION_FOR_RATE_MS -> {
                chargeDeltaMah!! / durationHours
            }
            designCapacityMah > 0 &&
                durationMs >= MIN_DURATION_FOR_RATE_MS &&
                levelDelta != 0 -> {
                ((levelDelta / 100.0) * designCapacityMah) / durationHours
            }
            else -> null
        }

        val midVoltageV = when {
            session.minVoltageMv > 0 && session.maxVoltageMv > 0 ->
                ((session.minVoltageMv + session.maxVoltageMv) / 2.0) / 1000.0
            session.maxVoltageMv > 0 -> session.maxVoltageMv / 1000.0
            else -> 3.85
        }

        val effectiveAvgPowerW = when {
            session.mode == SessionMode.IDLE_SCREEN_OFF -> {
                effectiveAvgCurrentMa?.let { (it / 1000.0) * midVoltageV }
            }
            session.powerSampleCount > 0 -> session.avgPowerW
            session.currentSampleCount > 0 && session.avgPowerW != 0.0 -> session.avgPowerW
            effectiveAvgCurrentMa != null -> (effectiveAvgCurrentMa / 1000.0) * midVoltageV
            else -> null
        }

        return SessionComputedMetrics(
            durationMs = durationMs,
            awakeDurationMs = awakeDurationMs,
            deepSleepDurationMs = deepSleepDurationMs,
            deepSleepPercent = deepSleepPercent,
            levelDelta = levelDelta,
            chargeDeltaMah = chargeDeltaMah,
            ratePercentPerHour = ratePercentPerHour,
            effectiveAvgCurrentMa = effectiveAvgCurrentMa,
            effectiveAvgPowerW = effectiveAvgPowerW
        )
    }

    fun summarizeSessions(
        sessions: List<BatterySessionEntity>,
        designCapacityMah: Int,
        windowStartMs: Long? = null,
        windowEndMs: Long? = null
    ): BatteryAnalyticsSummary {
        val byMode = sessions.groupBy { it.mode }

        val discharge = aggregateMode(
            mode = SessionMode.DISCHARGING_ACTIVE,
            sessions = byMode[SessionMode.DISCHARGING_ACTIVE].orEmpty(),
            designCapacityMah = designCapacityMah,
            windowStartMs = windowStartMs,
            windowEndMs = windowEndMs
        )
        val idle = aggregateMode(
            mode = SessionMode.IDLE_SCREEN_OFF,
            sessions = byMode[SessionMode.IDLE_SCREEN_OFF].orEmpty(),
            designCapacityMah = designCapacityMah,
            windowStartMs = windowStartMs,
            windowEndMs = windowEndMs
        )
        val charging = aggregateMode(
            mode = SessionMode.CHARGING,
            sessions = byMode[SessionMode.CHARGING].orEmpty(),
            designCapacityMah = designCapacityMah,
            windowStartMs = windowStartMs,
            windowEndMs = windowEndMs
        )

        val fullPluggedDurationMs = byMode[SessionMode.FULL_PLUGGED].orEmpty().sumOf { session ->
            val ratio = computeWindowOverlapRatio(session, windowStartMs, windowEndMs)
            if (ratio <= 0.0) 0L
            else (computeSessionMetrics(session, designCapacityMah).durationMs * ratio).roundToLong()
        }

        val totalDurationMs = discharge.totalDurationMs +
            idle.totalDurationMs +
            charging.totalDurationMs +
            fullPluggedDurationMs

        return BatteryAnalyticsSummary(
            discharge = discharge,
            idle = idle,
            charging = charging,
            fullPluggedDurationMs = fullPluggedDurationMs,
            totalDurationMs = totalDurationMs
        )
    }

    private fun aggregateMode(
        mode: SessionMode,
        sessions: List<BatterySessionEntity>,
        designCapacityMah: Int,
        windowStartMs: Long?,
        windowEndMs: Long?
    ): ModeAggregateSummary {
        if (sessions.isEmpty()) {
            return ModeAggregateSummary(
                mode = mode,
                sessionCount = 0,
                totalDurationMs = 0L,
                weightedRatePercentPerHour = null,
                weightedAvgCurrentMa = null,
                peakAbsCurrentMa = null,
                weightedAvgPowerW = null,
                peakAbsPowerW = null,
                maxTempC = null,
                deepSleepPercent = null,
                totalChargeDeltaMah = null
            )
        }

        var includedSessions = 0
        var totalDurationMs = 0L
        var totalDeepSleepMs = 0L
        var deepSleepEligibleMs = 0L

        var rateDurationMs = 0L
        var weightedPercentDelta = 0.0

        var currentWeightMs = 0L
        var weightedCurrentSum = 0.0
        var powerWeightMs = 0L
        var weightedPowerSum = 0.0

        var totalChargeDelta = 0.0
        var hasAnyChargeDelta = false

        var peakCurrent: Double? = null
        var peakPower: Double? = null
        var maxTemp: Double? = null

        val includedSessionList = ArrayList<BatterySessionEntity>(sessions.size)

        for (session in sessions) {
            val overlapRatio = computeWindowOverlapRatio(session, windowStartMs, windowEndMs)
            if (overlapRatio <= 0.0) continue

            includedSessions += 1
            includedSessionList.add(session)

            val metrics = computeSessionMetrics(session, designCapacityMah)
            val clippedDurationMs = (metrics.durationMs * overlapRatio).roundToLong()
            totalDurationMs += clippedDurationMs

            if (metrics.deepSleepDurationMs != null && clippedDurationMs > 0L) {
                totalDeepSleepMs += (metrics.deepSleepDurationMs * overlapRatio).roundToLong()
                deepSleepEligibleMs += clippedDurationMs
            }

            if (metrics.chargeDeltaMah != null) {
                totalChargeDelta += metrics.chargeDeltaMah * overlapRatio
                hasAnyChargeDelta = true
            }

            if (clippedDurationMs > 0L) {
                val pctContribution = effectivePercentDelta(
                    levelDelta = metrics.levelDelta,
                    chargeDeltaMah = metrics.chargeDeltaMah,
                    designCapacityMah = designCapacityMah
                ) * overlapRatio
                weightedPercentDelta += pctContribution
                rateDurationMs += clippedDurationMs

                if (metrics.effectiveAvgCurrentMa != null) {
                    weightedCurrentSum += metrics.effectiveAvgCurrentMa * clippedDurationMs
                    currentWeightMs += clippedDurationMs
                }
                if (metrics.effectiveAvgPowerW != null) {
                    weightedPowerSum += metrics.effectiveAvgPowerW * clippedDurationMs
                    powerWeightMs += clippedDurationMs
                }
            }

            if (mode != SessionMode.IDLE_SCREEN_OFF) {
                if (session.currentSampleCount > 0 && session.peakAbsCurrentMa > 0.0) {
                    peakCurrent = max(peakCurrent ?: 0.0, session.peakAbsCurrentMa)
                }
                if (session.powerSampleCount > 0 && session.peakAbsPowerW > 0.0) {
                    peakPower = max(peakPower ?: 0.0, session.peakAbsPowerW)
                }
            }
            if (session.maxTempC > -50.0) {
                maxTemp = max(maxTemp ?: Double.NEGATIVE_INFINITY, session.maxTempC)
            }
        }

        if (includedSessions == 0) {
            return ModeAggregateSummary(
                mode = mode,
                sessionCount = 0,
                totalDurationMs = 0L,
                weightedRatePercentPerHour = null,
                weightedAvgCurrentMa = null,
                peakAbsCurrentMa = null,
                weightedAvgPowerW = null,
                peakAbsPowerW = null,
                maxTempC = null,
                deepSleepPercent = null,
                totalChargeDeltaMah = null
            )
        }

        val weightedRate = if (rateDurationMs >= MIN_DURATION_FOR_RATE_MS) {
            weightedPercentDelta / (rateDurationMs / 3_600_000.0)
        } else {
            null
        }

        val weightedCurrent = if (currentWeightMs > 0L) {
            weightedCurrentSum / currentWeightMs
        } else if (mode != SessionMode.IDLE_SCREEN_OFF) {
            // Fall back to sample-weighted average for brand-new active/charging sessions (< 1s)
            val totalCurrSamples = includedSessionList.sumOf { it.currentSampleCount }
            if (totalCurrSamples > 0) {
                includedSessionList.sumOf { it.avgCurrentMa * it.currentSampleCount } / totalCurrSamples
            } else {
                null
            }
        } else {
            null
        }

        val weightedPower = if (powerWeightMs > 0L) {
            weightedPowerSum / powerWeightMs
        } else if (mode != SessionMode.IDLE_SCREEN_OFF) {
            var totalPowerSamples = 0
            var weightedPowerSampleSum = 0.0
            for (session in includedSessionList) {
                val count = when {
                    session.powerSampleCount > 0 -> session.powerSampleCount
                    session.currentSampleCount > 0 && session.avgPowerW != 0.0 -> session.currentSampleCount
                    else -> 0
                }
                if (count > 0) {
                    totalPowerSamples += count
                    weightedPowerSampleSum += session.avgPowerW * count
                }
            }
            if (totalPowerSamples > 0) {
                weightedPowerSampleSum / totalPowerSamples
            } else {
                null
            }
        } else {
            null
        }

        val deepSleepPct = if (deepSleepEligibleMs > 0L) {
            (totalDeepSleepMs * 100.0 / deepSleepEligibleMs).coerceIn(0.0, 100.0)
        } else {
            null
        }

        return ModeAggregateSummary(
            mode = mode,
            sessionCount = includedSessions,
            totalDurationMs = totalDurationMs,
            weightedRatePercentPerHour = weightedRate,
            weightedAvgCurrentMa = weightedCurrent,
            peakAbsCurrentMa = peakCurrent,
            weightedAvgPowerW = weightedPower,
            peakAbsPowerW = peakPower,
            maxTempC = maxTemp?.takeIf { it.isFinite() },
            deepSleepPercent = deepSleepPct,
            totalChargeDeltaMah = if (hasAnyChargeDelta) totalChargeDelta else null
        )
    }

    /**
     * Returns true when the hardware Coulomb counter delta is trustworthy relative to the
     * observed integer battery level delta (non-zero with matching sign whenever level moved).
     */
    private fun isCoulombDeltaConsistent(
        levelDelta: Int,
        chargeDeltaMah: Double?
    ): Boolean {
        if (chargeDeltaMah == null) return false
        return when {
            levelDelta == 0 -> true
            levelDelta < 0 -> chargeDeltaMah < 0.0
            else -> chargeDeltaMah > 0.0
        }
    }

    /**
     * Uses sub-percent hardware Coulomb counter delta when integer % did not move (0%)
     * or moved by 1% and the Coulomb counter moved in a consistent non-zero direction.
     * Guards against stale/unupdated charge counters masking a real 1% drop.
     */
    private fun effectivePercentDelta(
        levelDelta: Int,
        chargeDeltaMah: Double?,
        designCapacityMah: Int
    ): Double {
        if (chargeDeltaMah != null && designCapacityMah > 0) {
            val useCoulomb = when {
                levelDelta == 0 -> true
                abs(levelDelta) == 1 -> isCoulombDeltaConsistent(levelDelta, chargeDeltaMah)
                else -> false
            }
            if (useCoulomb) {
                return (chargeDeltaMah / designCapacityMah) * 100.0
            }
        }
        return levelDelta.toDouble()
    }

    private fun computeWindowOverlapRatio(
        session: BatterySessionEntity,
        windowStartMs: Long?,
        windowEndMs: Long?
    ): Double {
        if (windowStartMs == null && windowEndMs == null) return 1.0
        val start = session.startTimeMs
        val end = max(session.endTimeMs, start)
        val span = end - start
        val effStart = if (windowStartMs != null) max(start, windowStartMs) else start
        val effEnd = if (windowEndMs != null) min(end, windowEndMs) else end
        if (span == 0L) {
            val afterStart = windowStartMs == null || end >= windowStartMs
            val beforeEnd = windowEndMs == null || start <= windowEndMs
            return if (afterStart && beforeEnd) 1.0 else 0.0
        }
        val overlap = (effEnd - effStart).coerceAtLeast(0L)
        return (overlap.toDouble() / span.toDouble()).coerceIn(0.0, 1.0)
    }

    fun estimateFullCapacityMah(chargeCounterUah: Long?, levelPercent: Int): Double? {
        if (chargeCounterUah == null || chargeCounterUah <= 0L) return null
        if (levelPercent !in 15..100) return null
        val estimated = (chargeCounterUah / 1000.0) / (levelPercent / 100.0)
        return estimated.takeIf { it in 500.0..25_000.0 }
    }

    fun estimateLiveRatePercentPerHour(
        levelPercent: Int,
        chargeCounterUah: Long?,
        designCapacityMah: Int,
        signedCurrentMa: Double?
    ): Double? {
        if (signedCurrentMa == null || !signedCurrentMa.isFinite() || designCapacityMah <= 0) {
            return null
        }
        val capacityMah = estimateFullCapacityMah(chargeCounterUah, levelPercent)
            ?: designCapacityMah.toDouble()
        if (capacityMah <= 0.0) return null
        return (signedCurrentMa / capacityMah) * 100.0
    }

    fun estimateEta(
        levelPercent: Int,
        chargeCounterUah: Long?,
        designCapacityMah: Int,
        signedAvgCurrentMa: Double?,
        mode: SessionMode
    ): BatteryEtaEstimate {
        if (signedAvgCurrentMa == null || !signedAvgCurrentMa.isFinite() || designCapacityMah <= 0) {
            return BatteryEtaEstimate(null, null, null)
        }

        val capacityMah = estimateFullCapacityMah(chargeCounterUah, levelPercent)
            ?: designCapacityMah.toDouble()
        val currentMah = chargeCounterUah?.takeIf { it > 0L }?.div(1000.0)
            ?: (capacityMah * (levelPercent.coerceIn(0, 100) / 100.0))

        return when (mode) {
            SessionMode.CHARGING -> {
                if (signedAvgCurrentMa < 50.0) {
                    BatteryEtaEstimate(null, null, null)
                } else {
                    val target80Mah = capacityMah * 0.80
                    val minutesTo80 = if (levelPercent < 80 && target80Mah > currentMah) {
                        (((target80Mah - currentMah) / signedAvgCurrentMa) * 60.0)
                            .roundToLong()
                            .coerceIn(1L, MAX_REASONABLE_ETA_MINUTES)
                    } else {
                        null
                    }

                    val minutesToFull = if (levelPercent < 100 && capacityMah > currentMah) {
                        val below80Mah = (target80Mah - currentMah).coerceAtLeast(0.0)
                        val above80Mah = (capacityMah - max(currentMah, target80Mah)).coerceAtLeast(0.0)
                        val effectiveMah = below80Mah + (above80Mah * CC_CV_TAPER_FACTOR_ABOVE_80)
                        ((effectiveMah / signedAvgCurrentMa) * 60.0)
                            .roundToLong()
                            .coerceIn(1L, MAX_REASONABLE_ETA_MINUTES)
                    } else {
                        null
                    }

                    BatteryEtaEstimate(
                        minutesToFull = minutesToFull,
                        minutesTo80 = minutesTo80,
                        minutesToEmpty = null
                    )
                }
            }

            SessionMode.DISCHARGING_ACTIVE, SessionMode.IDLE_SCREEN_OFF -> {
                val drainMa = -signedAvgCurrentMa
                if (drainMa < 15.0 || currentMah <= 0.0) {
                    BatteryEtaEstimate(null, null, null)
                } else {
                    val mins = ((currentMah / drainMa) * 60.0)
                        .roundToLong()
                        .coerceIn(1L, MAX_REASONABLE_ETA_MINUTES)
                    BatteryEtaEstimate(
                        minutesToFull = null,
                        minutesTo80 = null,
                        minutesToEmpty = mins
                    )
                }
            }

            SessionMode.FULL_PLUGGED -> BatteryEtaEstimate(null, null, null)
        }
    }
}
