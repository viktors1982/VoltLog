package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Classifies instantaneous battery states into discrete monitoring sessions and updates
 * incremental session aggregates cleanly across state transitions and device reboots.
 */
object SessionClassifier {

    private const val MAX_CLOCK_JUMP_BACK_MS = 60_000L

    fun determineMode(
        chargeStatus: BatteryChargeStatus,
        plugType: PlugType,
        isScreenOn: Boolean
    ): SessionMode {
        return if (plugType != PlugType.NONE) {
            when (chargeStatus) {
                BatteryChargeStatus.CHARGING -> SessionMode.CHARGING
                // Covers 100% Full AND Pixel Adaptive Charging / 80% Charge Limit bypass hold
                else -> SessionMode.FULL_PLUGGED
            }
        } else {
            if (isScreenOn) {
                SessionMode.DISCHARGING_ACTIVE
            } else {
                SessionMode.IDLE_SCREEN_OFF
            }
        }
    }

    fun hasRebootOrClockDiscontinuity(
        prevElapsedRealtimeMs: Long,
        nextElapsedRealtimeMs: Long,
        prevUptimeMs: Long,
        nextUptimeMs: Long,
        prevWallTimeMs: Long,
        nextWallTimeMs: Long
    ): Boolean {
        if (nextElapsedRealtimeMs < prevElapsedRealtimeMs) return true
        if (nextUptimeMs < prevUptimeMs) return true
        if (nextWallTimeMs < prevWallTimeMs - MAX_CLOCK_JUMP_BACK_MS) return true
        return false
    }

    fun shouldStartNewSession(
        activeSession: BatterySessionEntity?,
        reading: LiveBatteryReading
    ): Boolean {
        if (activeSession == null) return true
        if (activeSession.mode != reading.mode) return true
        if (reading.mode == SessionMode.CHARGING && activeSession.plugType != reading.plugType) {
            return true
        }
        return hasRebootOrClockDiscontinuity(
            prevElapsedRealtimeMs = activeSession.endElapsedRealtimeMs,
            nextElapsedRealtimeMs = reading.elapsedRealtimeMs,
            prevUptimeMs = activeSession.endUptimeMs,
            nextUptimeMs = reading.uptimeMs,
            prevWallTimeMs = activeSession.endTimeMs,
            nextWallTimeMs = reading.timestampMs
        )
    }

    fun createNewSession(reading: LiveBatteryReading): BatterySessionEntity {
        val currentMa = reading.currentNowMa
        val powerW = reading.powerW
        val tempC = reading.temperatureC
        return BatterySessionEntity(
            mode = reading.mode,
            plugType = reading.plugType,
            isActive = true,
            startTimeMs = reading.timestampMs,
            endTimeMs = reading.timestampMs,
            startElapsedRealtimeMs = reading.elapsedRealtimeMs,
            endElapsedRealtimeMs = reading.elapsedRealtimeMs,
            startUptimeMs = reading.uptimeMs,
            endUptimeMs = reading.uptimeMs,
            startLevel = reading.levelPercent,
            endLevel = reading.levelPercent,
            startChargeCounterUah = reading.chargeCounterUah,
            endChargeCounterUah = reading.chargeCounterUah,
            avgCurrentMa = currentMa ?: 0.0,
            peakAbsCurrentMa = currentMa?.let { abs(it) } ?: 0.0,
            avgPowerW = powerW ?: 0.0,
            peakAbsPowerW = powerW?.let { abs(it) } ?: 0.0,
            avgTempC = tempC,
            maxTempC = tempC,
            minVoltageMv = reading.voltageMv,
            maxVoltageMv = reading.voltageMv,
            sampleCount = 1,
            currentSampleCount = if (currentMa != null) 1 else 0,
            powerSampleCount = if (powerW != null) 1 else 0
        )
    }

    fun updateSessionWithReading(
        session: BatterySessionEntity,
        reading: LiveBatteryReading
    ): BatterySessionEntity {
        val nextSampleCount = session.sampleCount + 1
        val nextTempAvg = ((session.avgTempC * session.sampleCount) + reading.temperatureC) / nextSampleCount

        val currentMa = reading.currentNowMa
        val powerW = reading.powerW

        val nextCurrentCount = if (currentMa != null) session.currentSampleCount + 1 else session.currentSampleCount
        val nextAvgCurrent = if (currentMa != null && nextCurrentCount > 0) {
            ((session.avgCurrentMa * session.currentSampleCount) + currentMa) / nextCurrentCount
        } else {
            session.avgCurrentMa
        }
        val nextPowerCount = if (powerW != null) session.powerSampleCount + 1 else session.powerSampleCount
        val nextAvgPower = if (powerW != null && nextPowerCount > 0) {
            ((session.avgPowerW * session.powerSampleCount) + powerW) / nextPowerCount
        } else {
            session.avgPowerW
        }

        val nextPeakCurrent = if (currentMa != null) {
            max(session.peakAbsCurrentMa, abs(currentMa))
        } else {
            session.peakAbsCurrentMa
        }
        val nextPeakPower = if (powerW != null) {
            max(session.peakAbsPowerW, abs(powerW))
        } else {
            session.peakAbsPowerW
        }

        val nextMinVoltage = when {
            reading.voltageMv <= 0 -> session.minVoltageMv
            session.minVoltageMv <= 0 -> reading.voltageMv
            else -> min(session.minVoltageMv, reading.voltageMv)
        }
        val nextMaxVoltage = max(session.maxVoltageMv, reading.voltageMv)

        return session.copy(
            endTimeMs = max(session.endTimeMs, reading.timestampMs),
            endElapsedRealtimeMs = max(session.endElapsedRealtimeMs, reading.elapsedRealtimeMs),
            endUptimeMs = max(session.endUptimeMs, reading.uptimeMs),
            endLevel = reading.levelPercent,
            endChargeCounterUah = reading.chargeCounterUah ?: session.endChargeCounterUah,
            avgCurrentMa = nextAvgCurrent,
            peakAbsCurrentMa = nextPeakCurrent,
            avgPowerW = nextAvgPower,
            peakAbsPowerW = nextPeakPower,
            avgTempC = nextTempAvg,
            maxTempC = max(session.maxTempC, reading.temperatureC),
            minVoltageMv = nextMinVoltage,
            maxVoltageMv = nextMaxVoltage,
            sampleCount = nextSampleCount,
            currentSampleCount = nextCurrentCount,
            powerSampleCount = nextPowerCount
        )
    }

    /**
     * Closes an ongoing session safely. If a reboot happened since the session's last sample,
     * it closes at the session's last recorded boundary instead of mixing post-reboot clocks.
     */
    fun closeSession(
        session: BatterySessionEntity,
        closingReading: LiveBatteryReading?
    ): BatterySessionEntity {
        if (closingReading == null) {
            return session.copy(isActive = false)
        }
        val rebooted = hasRebootOrClockDiscontinuity(
            prevElapsedRealtimeMs = session.endElapsedRealtimeMs,
            nextElapsedRealtimeMs = closingReading.elapsedRealtimeMs,
            prevUptimeMs = session.endUptimeMs,
            nextUptimeMs = closingReading.uptimeMs,
            prevWallTimeMs = session.endTimeMs,
            nextWallTimeMs = closingReading.timestampMs
        )
        if (rebooted) {
            return session.copy(isActive = false)
        }
        // Only apply closing reading's timestamps, battery level, and charge counter to accurately
        // measure the exact boundary (crucial for Screen-Off -> Screen-On Idle sessions without
        // contaminating idle averages with the sudden Screen-On spike current).
        return session.copy(
            isActive = false,
            endTimeMs = max(session.endTimeMs, closingReading.timestampMs),
            endElapsedRealtimeMs = max(session.endElapsedRealtimeMs, closingReading.elapsedRealtimeMs),
            endUptimeMs = max(session.endUptimeMs, closingReading.uptimeMs),
            endLevel = closingReading.levelPercent,
            endChargeCounterUah = closingReading.chargeCounterUah ?: session.endChargeCounterUah
        )
    }

    fun toSampleEntity(sessionId: Long, reading: LiveBatteryReading): BatterySampleEntity {
        return BatterySampleEntity(
            sessionId = sessionId,
            timestampMs = reading.timestampMs,
            elapsedRealtimeMs = reading.elapsedRealtimeMs,
            uptimeMs = reading.uptimeMs,
            mode = reading.mode,
            levelPercent = reading.levelPercent,
            currentNowMa = reading.currentNowMa,
            currentAvgMa = reading.currentAvgMa,
            powerMw = reading.powerMw,
            voltageMv = reading.voltageMv,
            temperatureTenthsC = reading.temperatureTenthsC,
            chargeCounterUah = reading.chargeCounterUah,
            plugType = reading.plugType,
            chargeStatus = reading.chargeStatus,
            health = reading.health,
            isScreenOn = reading.isScreenOn,
            isPowerSaveMode = reading.isPowerSaveMode,
            cycleCount = reading.cycleCount,
            rawCurrentNow = reading.rawCurrentNow,
            networkType = reading.networkType,
            brightnessPercent = reading.brightnessPercent,
            refreshRateHz = reading.refreshRateHz,
            energyCounterNwh = reading.energyCounterNwh
        )
    }
}
