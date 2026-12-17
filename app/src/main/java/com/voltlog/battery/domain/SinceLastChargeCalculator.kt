package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

enum class SinceLastChargeAnchorType {
    CHARGE_THRESHOLD,
    MANUAL_RESET,
    TRACKING_START
}

data class SinceLastChargeStats(
    val anchorTimestampMs: Long,
    val anchorType: SinceLastChargeAnchorType,
    val startLevelPercent: Int,
    val currentLevelPercent: Int,
    val screenOnDurationMs: Long,
    val screenOffDurationMs: Long,
    val totalDurationMs: Long,
    val usedPercent: Int,
    val avgScreenOnDrainPctPerHour: Double?,
    val avgScreenOffDrainPctPerHour: Double?,
    val projectedTotalScreenOnMs: Long?
)

/**
 * Computes Screen-On Time (SoT), Screen-Off standby time, drain rates, and projected full-cycle
 * SoT since the last qualifying charge unplug (supporting custom charge limits such as 80% on
 * Pixel / Samsung devices) or an explicit user manual reset.
 */
object SinceLastChargeCalculator {

    const val DEFAULT_RESET_THRESHOLD_PERCENT = 80
    const val ANY_CHARGE_THRESHOLD = 0
    const val ANY_CHARGE_MIN_GAIN_PCT = 10
    const val MIN_ANCHOR_PLUG_DURATION_MS = 60_000L
    private const val MAX_CONTIGUOUS_PLUG_GAP_MS = 5L * 60_000L
    private const val MIN_SOT_FOR_PROJECTION_MS = 5L * 60_000L
    private const val MIN_USED_PCT_FOR_PROJECTION = 3.0
    private const val MAX_PROJECTED_SOT_MS = 72L * 3_600_000L

    private data class Anchor(
        val timestampMs: Long,
        val startLevelPercent: Int,
        val type: SinceLastChargeAnchorType
    )

    fun compute(
        sessions: List<BatterySessionEntity>,
        resetThresholdPercent: Int = DEFAULT_RESET_THRESHOLD_PERCENT,
        manualResetTimestampMs: Long = 0L,
        designCapacityMah: Int = 5000,
        liveReading: LiveBatteryReading? = null,
        manualResetLevelPercent: Int = -1
    ): SinceLastChargeStats? {
        if (sessions.isEmpty()) return null

        val chronological = sessions.sortedWith(
            compareBy<BatterySessionEntity> { it.startTimeMs }.thenBy { it.id }
        )

        val chargeAnchor = findLatestQualifyingChargeAnchor(
            chronological = chronological,
            resetThresholdPercent = resetThresholdPercent,
            designCapacityMah = designCapacityMah
        )

        val effectiveAnchor = resolveEffectiveAnchor(
            chronological = chronological,
            chargeAnchor = chargeAnchor,
            manualResetTimestampMs = manualResetTimestampMs,
            manualResetLevelPercent = manualResetLevelPercent,
            liveReading = liveReading
        ) ?: return null

        var screenOnDurationMs = 0L
        var screenOffDurationMs = 0L
        var activeDrainPct = 0.0
        var idleDrainPct = 0.0
        var briefTopUpGainPct = 0
        var pendingTopUpGainPct = 0
        var pendingTopUpEndMs = 0L
        var lastUnpluggedLevel: Int? = null
        var lastUnpluggedEndMs = effectiveAnchor.timestampMs
        var hasUnpluggedAfterAnchor = false

        for (session in chronological) {
            if (session.endTimeMs <= effectiveAnchor.timestampMs) continue

            val overlapRatio = computeStartClipRatio(session, effectiveAnchor.timestampMs)
            if (overlapRatio <= 0.0) continue

            val metrics = BatteryAnalyticsEngine.computeSessionMetrics(session, designCapacityMah)
            val clippedDurationMs = (metrics.durationMs * overlapRatio).roundToLong()

            when (session.mode) {
                SessionMode.DISCHARGING_ACTIVE -> {
                    hasUnpluggedAfterAnchor = true
                    if (pendingTopUpGainPct > 0) {
                        briefTopUpGainPct += pendingTopUpGainPct
                        pendingTopUpGainPct = 0
                    }
                    screenOnDurationMs += clippedDurationMs
                    val pctDrop = positiveDrainPercent(metrics, designCapacityMah) * overlapRatio
                    activeDrainPct += pctDrop
                    if (session.endTimeMs >= lastUnpluggedEndMs) {
                        lastUnpluggedEndMs = session.endTimeMs
                        lastUnpluggedLevel = session.endLevel
                    }
                }

                SessionMode.IDLE_SCREEN_OFF -> {
                    hasUnpluggedAfterAnchor = true
                    if (pendingTopUpGainPct > 0) {
                        briefTopUpGainPct += pendingTopUpGainPct
                        pendingTopUpGainPct = 0
                    }
                    screenOffDurationMs += clippedDurationMs
                    val pctDrop = positiveDrainPercent(metrics, designCapacityMah) * overlapRatio
                    idleDrainPct += pctDrop
                    if (session.endTimeMs >= lastUnpluggedEndMs) {
                        lastUnpluggedEndMs = session.endTimeMs
                        lastUnpluggedLevel = session.endLevel
                    }
                }

                SessionMode.CHARGING, SessionMode.FULL_PLUGGED -> {
                    // Brief non-qualifying plug-in during the cycle: hold its positive % gain
                    // as pending until a subsequent unplugged session or unplugged live reading
                    // reflects the post-top-up battery level (prevents double-counting usedPercent).
                    if (hasUnpluggedAfterAnchor && !session.isActive) {
                        val gain = (session.endLevel - session.startLevel).coerceAtLeast(0)
                        if (gain > 0) {
                            pendingTopUpGainPct += gain
                            pendingTopUpEndMs = max(pendingTopUpEndMs, session.endTimeMs)
                        }
                    }
                }
            }
        }

        val liveUnpluggedApplies = liveReading != null &&
            liveReading.mode != SessionMode.CHARGING &&
            liveReading.mode != SessionMode.FULL_PLUGGED &&
            liveReading.timestampMs >= lastUnpluggedEndMs

        if (liveUnpluggedApplies && pendingTopUpGainPct > 0 && liveReading!!.timestampMs >= pendingTopUpEndMs) {
            briefTopUpGainPct += pendingTopUpGainPct
            pendingTopUpGainPct = 0
        }

        val currentLevel = when {
            liveUnpluggedApplies -> liveReading!!.levelPercent
            lastUnpluggedLevel != null -> lastUnpluggedLevel
            liveReading != null -> liveReading.levelPercent
            else -> effectiveAnchor.startLevelPercent
        }.coerceIn(0, 100)

        val totalDurationMs = screenOnDurationMs + screenOffDurationMs
        val usedPercent = ((effectiveAnchor.startLevelPercent - currentLevel) + briefTopUpGainPct)
            .coerceAtLeast(0)

        val avgScreenOnRate = if (screenOnDurationMs >= BatteryAnalyticsEngine.MIN_DURATION_FOR_RATE_MS) {
            (activeDrainPct / (screenOnDurationMs / 3_600_000.0)).coerceAtLeast(0.0)
        } else {
            null
        }

        val avgScreenOffRate = if (screenOffDurationMs >= BatteryAnalyticsEngine.MIN_DURATION_FOR_RATE_MS) {
            (idleDrainPct / (screenOffDurationMs / 3_600_000.0)).coerceAtLeast(0.0)
        } else {
            null
        }

        val effectiveUsedPct = max(usedPercent.toDouble(), activeDrainPct + idleDrainPct)
        val projectedTotalSoT = if (
            screenOnDurationMs >= MIN_SOT_FOR_PROJECTION_MS &&
            effectiveUsedPct >= MIN_USED_PCT_FOR_PROJECTION &&
            effectiveAnchor.startLevelPercent > 0
        ) {
            val rawProjected = ((screenOnDurationMs.toDouble() * effectiveAnchor.startLevelPercent.toDouble()) / effectiveUsedPct)
                .roundToLong()
            val maxBound = max(screenOnDurationMs, MAX_PROJECTED_SOT_MS)
            rawProjected.coerceIn(screenOnDurationMs, maxBound)
        } else {
            null
        }

        return SinceLastChargeStats(
            anchorTimestampMs = effectiveAnchor.timestampMs,
            anchorType = effectiveAnchor.type,
            startLevelPercent = effectiveAnchor.startLevelPercent,
            currentLevelPercent = currentLevel,
            screenOnDurationMs = screenOnDurationMs,
            screenOffDurationMs = screenOffDurationMs,
            totalDurationMs = totalDurationMs,
            usedPercent = usedPercent,
            avgScreenOnDrainPctPerHour = avgScreenOnRate,
            avgScreenOffDrainPctPerHour = avgScreenOffRate,
            projectedTotalScreenOnMs = projectedTotalSoT
        )
    }

    private fun findLatestQualifyingChargeAnchor(
        chronological: List<BatterySessionEntity>,
        resetThresholdPercent: Int,
        designCapacityMah: Int
    ): Anchor? {
        var latestQualifying: Anchor? = null
        var idx = 0
        while (idx < chronological.size) {
            val session = chronological[idx]
            if (!isPluggedMode(session.mode)) {
                idx++
                continue
            }

            // Merge contiguous CHARGING / FULL_PLUGGED sessions into a single charge plug-in block.
            val blockStartLevel = session.startLevel
            var blockEndLevel = session.endLevel
            var blockMaxLevel = max(session.startLevel, session.endLevel)
            var blockEndTimeMs = session.endTimeMs
            var blockDurationMs = BatteryAnalyticsEngine.computeSessionMetrics(session, designCapacityMah).durationMs
            var blockStillActive = session.isActive

            var nextIdx = idx + 1
            while (nextIdx < chronological.size && isPluggedMode(chronological[nextIdx].mode)) {
                val next = chronological[nextIdx]
                val gapMs = next.startTimeMs - blockEndTimeMs
                if (gapMs > MAX_CONTIGUOUS_PLUG_GAP_MS) {
                    break
                }
                blockEndLevel = next.endLevel
                blockMaxLevel = max(blockMaxLevel, max(next.startLevel, next.endLevel))
                blockEndTimeMs = max(blockEndTimeMs, next.endTimeMs)
                blockDurationMs += BatteryAnalyticsEngine.computeSessionMetrics(next, designCapacityMah).durationMs
                blockStillActive = next.isActive
                nextIdx++
            }

            val hasFollowingSession = nextIdx < chronological.size
            // Do not wipe the current cycle while still plugged in on an active charging session.
            val isCompletedBlock = !blockStillActive || hasFollowingSession
            if (isCompletedBlock) {
                val gain = (blockEndLevel - blockStartLevel).coerceAtLeast(0)
                val effectiveLevel = max(blockEndLevel, blockMaxLevel)
                val qualifies = if (resetThresholdPercent <= ANY_CHARGE_THRESHOLD) {
                    gain >= ANY_CHARGE_MIN_GAIN_PCT ||
                        (effectiveLevel >= 95 && blockDurationMs >= MIN_ANCHOR_PLUG_DURATION_MS)
                } else {
                    val threshold = resetThresholdPercent.coerceIn(50, 100)
                    effectiveLevel >= threshold &&
                        (gain >= 1 || blockDurationMs >= MIN_ANCHOR_PLUG_DURATION_MS || effectiveLevel >= 99)
                }

                if (qualifies) {
                    latestQualifying = Anchor(
                        timestampMs = blockEndTimeMs,
                        startLevelPercent = blockEndLevel.coerceIn(0, 100),
                        type = SinceLastChargeAnchorType.CHARGE_THRESHOLD
                    )
                }
            }

            idx = nextIdx
        }
        return latestQualifying
    }

    private fun resolveEffectiveAnchor(
        chronological: List<BatterySessionEntity>,
        chargeAnchor: Anchor?,
        manualResetTimestampMs: Long,
        manualResetLevelPercent: Int,
        liveReading: LiveBatteryReading?
    ): Anchor? {
        if (manualResetTimestampMs > 0L &&
            (chargeAnchor == null || manualResetTimestampMs > chargeAnchor.timestampMs)
        ) {
            val startLevel = if (manualResetLevelPercent in 0..100) {
                manualResetLevelPercent
            } else {
                resolveLevelAtTimestamp(chronological, manualResetTimestampMs, liveReading)
            }
            if (startLevel != null) {
                return Anchor(
                    timestampMs = manualResetTimestampMs,
                    startLevelPercent = startLevel.coerceIn(0, 100),
                    type = SinceLastChargeAnchorType.MANUAL_RESET
                )
            }
        }

        if (chargeAnchor != null) return chargeAnchor

        val firstUnplugged = chronological.firstOrNull { !isPluggedMode(it.mode) } ?: return null
        return Anchor(
            timestampMs = firstUnplugged.startTimeMs,
            startLevelPercent = firstUnplugged.startLevel.coerceIn(0, 100),
            type = SinceLastChargeAnchorType.TRACKING_START
        )
    }

    private fun resolveLevelAtTimestamp(
        chronological: List<BatterySessionEntity>,
        timestampMs: Long,
        liveReading: LiveBatteryReading?
    ): Int? {
        val spanning = chronological.firstOrNull {
            it.startTimeMs <= timestampMs && it.endTimeMs >= timestampMs
        }
        if (spanning != null) {
            val span = (spanning.endTimeMs - spanning.startTimeMs).coerceAtLeast(0L)
            return if (span > 0L) {
                val frac = ((timestampMs - spanning.startTimeMs).toDouble() / span.toDouble())
                    .coerceIn(0.0, 1.0)
                (spanning.startLevel + (spanning.endLevel - spanning.startLevel) * frac)
                    .roundToLong()
                    .toInt()
            } else {
                spanning.startLevel
            }
        }
        val firstAfter = chronological.firstOrNull { it.startTimeMs >= timestampMs }
        if (firstAfter != null) return firstAfter.startLevel
        return liveReading?.levelPercent ?: chronological.lastOrNull()?.endLevel
    }

    private fun computeStartClipRatio(session: BatterySessionEntity, anchorTs: Long): Double {
        if (session.startTimeMs >= anchorTs) return 1.0
        val end = max(session.endTimeMs, session.startTimeMs)
        if (end <= anchorTs) return 0.0
        val span = end - session.startTimeMs
        if (span <= 0L) return 0.0
        return ((end - anchorTs).toDouble() / span.toDouble()).coerceIn(0.0, 1.0)
    }

    private fun positiveDrainPercent(
        metrics: SessionComputedMetrics,
        designCapacityMah: Int
    ): Double {
        val chargeMah = metrics.chargeDeltaMah
        if (chargeMah != null && designCapacityMah > 0) {
            val useCoulomb = when {
                metrics.levelDelta == 0 -> chargeMah <= 0.0
                abs(metrics.levelDelta) == 1 -> metrics.levelDelta < 0 && chargeMah < 0.0
                else -> false
            }
            if (useCoulomb) {
                return ((-chargeMah) / designCapacityMah * 100.0).coerceAtLeast(0.0)
            }
        }
        return (-metrics.levelDelta).coerceAtLeast(0).toDouble()
    }

    private fun isPluggedMode(mode: SessionMode): Boolean {
        return mode == SessionMode.CHARGING || mode == SessionMode.FULL_PLUGGED
    }
}
