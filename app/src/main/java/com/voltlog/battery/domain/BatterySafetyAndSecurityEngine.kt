package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

// =================================================================================================
// Feature #2: Internal Micro-Short (ISC) & Abnormal Self-Discharge Detector
// Research: NASA JSC / NREL ISC & IEEE Li-ion safety diagnostics
// =================================================================================================

enum class MicroShortRisk {
    INSUFFICIENT_DATA,
    NORMAL,
    WATCH,
    SUSPECTED_SELF_DISCHARGE
}

data class MicroShortReport(
    val risk: MicroShortRisk,
    val evaluatedHighSleepSessions: Int,
    val wakelockDominatedSessions: Int,
    val medianHighSleepDrainPctPerHour: Double?,
    val medianHighSleepCurrentMa: Double?,
    val medianRestingVoltageDropMvPerHour: Double?,
    val anomalousSessionCount: Int
)

object MicroShortDetector {

    private const val MIN_IDLE_DURATION_MS = 2L * 3_600_000L // >= 2h uninterrupted idle
    private const val MIN_HIGH_DEEP_SLEEP_PCT = 85.0
    private const val WATCH_DRAIN_PCT_PER_HR = 1.0
    private const val SUSPECT_DRAIN_PCT_PER_HR = 1.8
    private const val WATCH_CURRENT_MA = 45.0
    private const val SUSPECT_CURRENT_MA = 85.0

    fun analyze(
        idleSessions: List<BatterySessionEntity>,
        designCapacityMah: Int
    ): MicroShortReport {
        val completed = idleSessions.filter {
            !it.isActive && it.mode == SessionMode.IDLE_SCREEN_OFF
        }
        val highSleepDrainRates = mutableListOf<Double>()
        val highSleepCurrents = mutableListOf<Double>()
        val voltageDropRates = mutableListOf<Double>()
        var wakelockCount = 0
        var anomalousCount = 0

        for (session in completed) {
            val metrics = BatteryAnalyticsEngine.computeSessionMetrics(session, designCapacityMah)
            if (metrics.durationMs < MIN_IDLE_DURATION_MS) continue
            val ds = metrics.deepSleepPercent ?: continue
            if (ds < MIN_HIGH_DEEP_SLEEP_PCT) {
                wakelockCount++
                continue
            }

            val hours = metrics.durationMs / 3_600_000.0
            val drainPctPerHr = (-(metrics.ratePercentPerHour ?: 0.0)).coerceAtLeast(0.0)
            val currentMa = abs(metrics.effectiveAvgCurrentMa ?: 0.0)

            highSleepDrainRates.add(drainPctPerHr)
            if (currentMa > 0.0 && currentMa.isFinite()) {
                highSleepCurrents.add(currentMa)
            }
            if (session.maxVoltageMv > session.minVoltageMv && session.minVoltageMv >= 2800 && hours > 0.0) {
                val mvPerHr = (session.maxVoltageMv - session.minVoltageMv) / hours
                if (mvPerHr.isFinite() && mvPerHr in 0.0..500.0) {
                    voltageDropRates.add(mvPerHr)
                }
            }
            if (drainPctPerHr >= SUSPECT_DRAIN_PCT_PER_HR || currentMa >= SUSPECT_CURRENT_MA) {
                anomalousCount++
            }
        }

        if (highSleepDrainRates.isEmpty()) {
            return MicroShortReport(
                risk = MicroShortRisk.INSUFFICIENT_DATA,
                evaluatedHighSleepSessions = 0,
                wakelockDominatedSessions = wakelockCount,
                medianHighSleepDrainPctPerHour = null,
                medianHighSleepCurrentMa = null,
                medianRestingVoltageDropMvPerHour = null,
                anomalousSessionCount = 0
            )
        }

        val medDrain = median(highSleepDrainRates)
        val medCurrent = highSleepCurrents.takeIf { it.isNotEmpty() }?.let { median(it) }
        val medVoltDrop = voltageDropRates.takeIf { it.isNotEmpty() }?.let { median(it) }

        val risk = when {
            (anomalousCount >= 2 && (medDrain >= SUSPECT_DRAIN_PCT_PER_HR || (medCurrent ?: 0.0) >= SUSPECT_CURRENT_MA)) ||
                (medDrain >= 2.4 && highSleepDrainRates.size >= 1) -> MicroShortRisk.SUSPECTED_SELF_DISCHARGE
            anomalousCount >= 1 || medDrain >= WATCH_DRAIN_PCT_PER_HR || (medCurrent ?: 0.0) >= WATCH_CURRENT_MA ->
                MicroShortRisk.WATCH
            else -> MicroShortRisk.NORMAL
        }

        return MicroShortReport(
            risk = risk,
            evaluatedHighSleepSessions = highSleepDrainRates.size,
            wakelockDominatedSessions = wakelockCount,
            medianHighSleepDrainPctPerHour = medDrain,
            medianHighSleepCurrentMa = medCurrent,
            medianRestingVoltageDropMvPerHour = medVoltDrop,
            anomalousSessionCount = anomalousCount
        )
    }

    private fun median(values: List<Double>): Double {
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 0) (s[m - 1] + s[m]) / 2.0 else s[m]
    }
}

// =================================================================================================
// Feature #3: Counterfeit / Faulty Charger & USB-C Cable Safety Guard
// Research: r/UsbCHardware, XDA, LTT Labs — ripple, overvoltage, brownout & micro-arcing flapping
// =================================================================================================

enum class ChargerSafetyGrade(val badge: String) {
    A("A"),
    B("B"),
    C("C"),
    D("D"),
    F("F")
}

data class ChargerSafetyReport(
    val grade: ChargerSafetyGrade,
    val ccCurrentRipplePercent: Double?,
    val overVoltageEventCount: Int,
    val pluggedBrownoutCount: Int,
    val disconnectLoopCount: Int,
    val evaluatedSamples: Int,
    val isLiveUnstable: Boolean,
    val safetyScore: Int // 0..100
)

object ChargerSafetyAnalyzer {

    const val OVER_VOLTAGE_MV = 4_550
    const val PLUGGED_BROWNOUT_MV = 3_450
    private const val SHORT_FLAP_MAX_DURATION_MS = 2L * 60_000L
    private const val FLAP_WINDOW_MS = 15L * 60_000L
    private const val MIN_CC_CURRENT_MA = 500.0
    private const val MAX_CC_LEVEL_PCT = 78
    private const val MAX_CC_SEGMENT_GAP_MS = 10L * 60_000L
    private const val MIN_OSCILLATION_STEP_MA = 150.0

    fun analyze(
        samples: List<BatterySampleEntity>,
        sessions: List<BatterySessionEntity>,
        liveBuffer: List<LiveBatteryReading> = emptyList()
    ): ChargerSafetyReport {
        val chargingSamples = samples
            .filter { it.mode == SessionMode.CHARGING && it.plugType != PlugType.NONE }
            .sortedBy { it.timestampMs }

        var overVoltageCount = 0
        var brownoutCount = 0

        // Group CC-phase samples by (sessionId, plugType, isScreenOn) so switching between a
        // 30W USB-PD brick and a 10W wireless pad (or turning the screen on/off) never creates
        // false "current ripple" across different sessions or power regimes.
        data class CcGroupKey(
            val sessionId: Long,
            val plugType: PlugType,
            val isScreenOn: Boolean
        )
        val groupedCc = LinkedHashMap<CcGroupKey, MutableList<Pair<Long, Double>>>()

        for (s in chargingSamples) {
            if (s.voltageMv >= OVER_VOLTAGE_MV || s.health == BatteryHealthState.OVER_VOLTAGE) {
                overVoltageCount++
            }
            if (s.voltageMv in 1000..PLUGGED_BROWNOUT_MV && s.levelPercent >= 10) {
                brownoutCount++
            }
            val ma = s.currentNowMa?.takeIf { it.isFinite() && it >= MIN_CC_CURRENT_MA }
            // Restrict ripple estimation to CC phase (< 78% SoC) and normal temp (< 39 C)
            // so intentional thermal throttling or CV taper is not mistaken for bad hardware.
            if (ma != null && s.levelPercent <= MAX_CC_LEVEL_PCT && s.temperatureC < 39.0) {
                val key = CcGroupKey(s.sessionId, s.plugType, s.isScreenOn)
                groupedCc.getOrPut(key) { mutableListOf() }.add(s.timestampMs to ma)
            }
        }

        val oscillatoryRipples = mutableListOf<Double>()
        val steadyRipples = mutableListOf<Double>()
        for (series in groupedCc.values) {
            for (segment in splitContiguousSegments(series, MAX_CC_SEGMENT_GAP_MS)) {
                if (segment.size < 5) continue
                if (hasOscillatoryRipple(segment)) {
                    computeCurrentRippleCvPercent(segment)?.let { oscillatoryRipples.add(it) }
                } else {
                    // Monotonic USB-PD PPS soft-start ramps or gentle tapers are not electrical
                    // oscillation; measure residual jitter around the linear trend instead.
                    computeDetrendedRipplePercent(segment)?.let { steadyRipples.add(it) }
                }
            }
        }

        val ripplePct = when {
            oscillatoryRipples.isNotEmpty() -> oscillatoryRipples.maxOrNull()
            steadyRipples.isNotEmpty() -> {
                val sorted = steadyRipples.sorted()
                sorted[sorted.size / 2]
            }
            else -> null
        }

        // Detect connector micro-arcing disconnect loops: >= 3 short charging sessions (< 2 min) inside 15 min
        val shortChargeStarts = sessions
            .filter {
                it.mode == SessionMode.CHARGING &&
                    !it.isActive &&
                    (it.endTimeMs - it.startTimeMs) in 1_000L..SHORT_FLAP_MAX_DURATION_MS &&
                    it.endLevel < 95
            }
            .map { it.startTimeMs }
            .sorted()

        var disconnectLoops = 0
        var i = 0
        while (i < shortChargeStarts.size) {
            var j = i
            while (j < shortChargeStarts.size && shortChargeStarts[j] - shortChargeStarts[i] <= FLAP_WINDOW_MS) {
                j++
            }
            val clusterSize = j - i
            if (clusterSize >= 3) {
                disconnectLoops++
                i = j
            } else {
                i++
            }
        }

        val liveUnstable = isLiveBufferUnstable(liveBuffer)

        var score = 100
        if (overVoltageCount > 0) score -= (overVoltageCount * 20).coerceAtMost(45)
        if (brownoutCount > 0) score -= (brownoutCount * 12).coerceAtMost(30)
        if (disconnectLoops > 0) score -= (disconnectLoops * 18).coerceAtMost(36)
        if (ripplePct != null) {
            when {
                ripplePct >= 40.0 -> score -= 28
                ripplePct >= 25.0 -> score -= 16
                ripplePct >= 15.0 -> score -= 7
            }
        }
        if (liveUnstable) score -= 12
        score = score.coerceIn(0, 100)

        val grade = when {
            score >= 90 -> ChargerSafetyGrade.A
            score >= 76 -> ChargerSafetyGrade.B
            score >= 60 -> ChargerSafetyGrade.C
            score >= 40 -> ChargerSafetyGrade.D
            else -> ChargerSafetyGrade.F
        }

        return ChargerSafetyReport(
            grade = grade,
            ccCurrentRipplePercent = ripplePct,
            overVoltageEventCount = overVoltageCount,
            pluggedBrownoutCount = brownoutCount,
            disconnectLoopCount = disconnectLoops,
            evaluatedSamples = chargingSamples.size,
            isLiveUnstable = liveUnstable,
            safetyScore = score
        )
    }

    fun isLiveBufferUnstable(liveBuffer: List<LiveBatteryReading>): Boolean {
        val last = liveBuffer.lastOrNull() ?: return false
        if (last.mode != SessionMode.CHARGING || last.plugType == PlugType.NONE) return false
        val recent = liveBuffer
            .takeLastWhile { it.mode == SessionMode.CHARGING && it.plugType == last.plugType }
            .takeLast(8)
        if (recent.isEmpty()) return false
        if (recent.any { it.voltageMv >= OVER_VOLTAGE_MV || it.health == BatteryHealthState.OVER_VOLTAGE }) {
            return true
        }
        val cc = recent
            .takeLastWhile { it.isScreenOn == last.isScreenOn }
            .filter { it.levelPercent <= MAX_CC_LEVEL_PCT && it.temperatureC < 39.0 }
            .mapNotNull { it.currentNowMa?.takeIf { ma -> ma.isFinite() && ma >= 300.0 } }
        if (cc.size < 5) return false
        if (!hasOscillatoryRipple(cc)) return false
        val cv = computeCurrentRippleCvPercent(cc) ?: return false
        return cv >= 38.0
    }

    /**
     * Distinguishes true alternating electrical oscillation / contact jitter (`+ / - / +`) from
     * one-way monotonic USB-PD PPS soft-start ramps (`500 -> 1500 -> 3000 -> 4500 mA`) or thermal
     * step-downs by requiring at least [minReversals] meaningful direction reversals.
     */
    internal fun hasOscillatoryRipple(
        currentsMa: List<Double>,
        minStepMa: Double = MIN_OSCILLATION_STEP_MA,
        minReversals: Int = 2
    ): Boolean {
        if (currentsMa.size < 4) return false
        var prevDir = 0
        var reversals = 0
        for (i in 1 until currentsMa.size) {
            val diff = currentsMa[i] - currentsMa[i - 1]
            if (abs(diff) < minStepMa) continue
            val dir = if (diff > 0.0) 1 else -1
            if (prevDir != 0 && dir != prevDir) {
                reversals++
                if (reversals >= minReversals) return true
            }
            prevDir = dir
        }
        return false
    }

    internal fun computeCurrentRippleCvPercent(currentsMa: List<Double>): Double? {
        if (currentsMa.size < 5) return null
        val mean = currentsMa.average()
        if (!mean.isFinite() || mean < 200.0) return null
        val variance = currentsMa.sumOf { (it - mean).pow(2) } / currentsMa.size
        val sd = sqrt(variance.coerceAtLeast(0.0))
        return ((sd / mean) * 100.0).coerceIn(0.0, 200.0)
    }

    private fun computeDetrendedRipplePercent(currentsMa: List<Double>): Double? {
        val n = currentsMa.size
        if (n < 5) return null
        val meanY = currentsMa.average()
        if (!meanY.isFinite() || meanY < 200.0) return null
        val meanX = (n - 1) / 2.0
        var num = 0.0
        var den = 0.0
        for (i in 0 until n) {
            val dx = i - meanX
            num += dx * (currentsMa[i] - meanY)
            den += dx * dx
        }
        val slope = if (den > 0.0) num / den else 0.0
        val intercept = meanY - slope * meanX
        val residualVar = currentsMa.indices.sumOf { i ->
            val pred = intercept + slope * i
            (currentsMa[i] - pred).pow(2)
        } / n
        val sd = sqrt(residualVar.coerceAtLeast(0.0))
        return ((sd / meanY) * 100.0).coerceIn(0.0, 200.0)
    }

    private fun splitContiguousSegments(
        series: List<Pair<Long, Double>>,
        maxGapMs: Long
    ): List<List<Double>> {
        if (series.isEmpty()) return emptyList()
        val result = mutableListOf<MutableList<Double>>()
        var current = mutableListOf(series.first().second)
        for (i in 1 until series.size) {
            if (series[i].first - series[i - 1].first > maxGapMs) {
                result.add(current)
                current = mutableListOf()
            }
            current.add(series[i].second)
        }
        if (current.isNotEmpty()) result.add(current)
        return result
    }
}

// =================================================================================================
// Feature #4: USB Public-Port "Juice-Jacking" & ChoiCeJacking Security Guard
// Research: Graz Univ. ChoiCeJacking (2025) & Android UsbManager / InputManager telemetry
// =================================================================================================

enum class UsbSecurityLevel {
    SAFE_UNPLUGGED_OR_POWER_ONLY,
    USB_DATA_PORT_CAUTION,
    ACTIVE_HOST_OR_HID_ALERT
}

data class UsbPortSecurityStatus(
    val level: UsbSecurityLevel,
    val plugType: PlugType,
    val connectedUsbCount: Int,
    val externalHidCount: Int
)

data class UsbSecurityAuditReport(
    val liveStatus: UsbPortSecurityStatus,
    val usbChargingSessionCount: Int,
    val safeAcOrWirelessSessionCount: Int,
    val usbChargingPercent: Double
)

object UsbSecurityGuard {

    fun evaluateLive(reading: LiveBatteryReading?): UsbPortSecurityStatus {
        if (reading == null || reading.plugType == PlugType.NONE || reading.plugType == PlugType.WIRELESS) {
            return UsbPortSecurityStatus(
                level = UsbSecurityLevel.SAFE_UNPLUGGED_OR_POWER_ONLY,
                plugType = reading?.plugType ?: PlugType.NONE,
                connectedUsbCount = 0,
                externalHidCount = 0
            )
        }
        val isDataCapablePort = reading.plugType == PlugType.USB || reading.plugType == PlugType.DOCK
        val hasActiveHostOrHid = reading.usbConnectedHostOrDeviceCount > 0 || reading.externalHidInputCount > 0
        // Trigger ACTIVE_HOST_OR_HID_ALERT on ANY wired charging port (including USB-C PD AC
        // ports that perform a Data Role Swap / AOAP ChoiCeJacking attack).
        val level = when {
            hasActiveHostOrHid -> UsbSecurityLevel.ACTIVE_HOST_OR_HID_ALERT
            isDataCapablePort -> UsbSecurityLevel.USB_DATA_PORT_CAUTION
            else -> UsbSecurityLevel.SAFE_UNPLUGGED_OR_POWER_ONLY
        }
        return UsbPortSecurityStatus(
            level = level,
            plugType = reading.plugType,
            connectedUsbCount = reading.usbConnectedHostOrDeviceCount,
            externalHidCount = reading.externalHidInputCount
        )
    }

    fun auditHistory(
        liveReading: LiveBatteryReading?,
        sessions: List<BatterySessionEntity>
    ): UsbSecurityAuditReport {
        val charging = sessions.filter { it.mode == SessionMode.CHARGING || it.mode == SessionMode.FULL_PLUGGED }
        val usbCount = charging.count { it.plugType == PlugType.USB || it.plugType == PlugType.DOCK }
        val safeCount = charging.count { it.plugType == PlugType.AC || it.plugType == PlugType.WIRELESS }
        val total = usbCount + safeCount
        val usbPct = if (total > 0) (usbCount.toDouble() / total) * 100.0 else 0.0
        return UsbSecurityAuditReport(
            liveStatus = evaluateLive(liveReading),
            usbChargingSessionCount = usbCount,
            safeAcOrWirelessSessionCount = safeCount,
            usbChargingPercent = usbPct
        )
    }
}

// =================================================================================================
// Feature #5: Deep-Discharge Copper Dissolution Guard (< 10% / < 3.40 V Audit)
// Research: Battery University & IEEE Li-ion anode copper current-collector dissolution
// =================================================================================================

enum class CopperDissolutionRisk {
    NONE,
    LOW,
    MODERATE,
    HIGH
}

data class CopperDissolutionReport(
    val risk: CopperDissolutionRisk,
    val lowestVoltageMv: Int?,
    val below3500MvMinutes: Int,
    val below3350MvMinutes: Int,
    val deepBelow10PctSessions: Int,
    val criticalBelow5PctSessions: Int,
    val sampleCount: Int
)

object CopperDissolutionGuard {

    const val CAUTION_VOLTAGE_MV = 3_500
    const val SEVERE_VOLTAGE_MV = 3_350
    const val ALERT_VOLTAGE_FLOOR_MV = 3_400
    private const val MAX_INTERVAL_MS = 10L * 60_000L

    fun analyze(
        samples: List<BatterySampleEntity>,
        sessions: List<BatterySessionEntity>
    ): CopperDissolutionReport {
        val sorted = samples.filter { it.voltageMv in 2_400..5_200 }.sortedBy { it.timestampMs }
        val minMv = sorted.minOfOrNull { it.voltageMv }

        var below3500Ms = 0L
        var below3350Ms = 0L

        for (i in sorted.indices) {
            val cur = sorted[i]
            val dtMs = if (i + 1 < sorted.size) {
                (sorted[i + 1].timestampMs - cur.timestampMs).coerceIn(1_000L, MAX_INTERVAL_MS)
            } else {
                5_000L
            }
            if (cur.voltageMv <= CAUTION_VOLTAGE_MV) {
                below3500Ms += dtMs
            }
            if (cur.voltageMv <= SEVERE_VOLTAGE_MV) {
                below3350Ms += dtMs
            }
        }

        val dischargeSessions = sessions.filter {
            it.mode == SessionMode.DISCHARGING_ACTIVE || it.mode == SessionMode.IDLE_SCREEN_OFF
        }
        val deep10 = dischargeSessions.count { it.endLevel <= 10 || it.minVoltageMv in 2_400..CAUTION_VOLTAGE_MV }
        val crit5 = dischargeSessions.count { it.endLevel <= 5 || it.minVoltageMv in 2_400..SEVERE_VOLTAGE_MV }

        val min3500 = (below3500Ms / 60_000L).toInt()
        val min3350 = (below3350Ms / 60_000L).toInt()

        val risk = when {
            min3350 >= 5 || crit5 >= 2 || (minMv != null && minMv <= 3_280) -> CopperDissolutionRisk.HIGH
            min3350 >= 1 || crit5 >= 1 || deep10 >= 3 || min3500 >= 25 -> CopperDissolutionRisk.MODERATE
            deep10 >= 1 || min3500 >= 3 -> CopperDissolutionRisk.LOW
            else -> CopperDissolutionRisk.NONE
        }

        return CopperDissolutionReport(
            risk = risk,
            lowestVoltageMv = minMv,
            below3500MvMinutes = min3500,
            below3350MvMinutes = min3350,
            deepBelow10PctSessions = deep10,
            criticalBelow5PctSessions = crit5,
            sampleCount = sorted.size
        )
    }
}

// =================================================================================================
// Feature #6: Thermal Trap / Pillow-Charging & Cooling-Rate Diagnostic
// Research: UL 2054 pillowing fire-prevention + Joule I^2*R vs Newton's Law of Cooling
// =================================================================================================

enum class ThermalDissipationStatus {
    INSUFFICIENT_DATA,
    GOOD_COOLING,
    INSULATED_SLOW_COOLING,
    EXTERNAL_HEAT_TRAP
}

data class ThermalTrapReport(
    val status: ThermalDissipationStatus,
    val avgJouleHeatingMwAtPeak: Double?,
    val externalHeatTrapMinutes: Int,
    val avgCoolingRateCPerMin: Double?,
    val coolingEpisodeCount: Int,
    val hotSampleCount: Int
)

object ThermalTrapAnalyzer {

    private const val HOT_TEMP_C = 38.0
    private const val EXTERNAL_TRAP_TEMP_C = 39.0
    private const val LOW_ELECTRICAL_LOAD_W = 2.0
    private const val COOLING_MAX_LOAD_W = 2.5
    private const val DEFAULT_RI_OHMS = 0.12 // 120 mOhm typical modern flagship cell
    private const val MAX_INTERVAL_MS = 10L * 60_000L

    fun analyze(
        samples: List<BatterySampleEntity>,
        internalResistanceMilliohms: Double? = null
    ): ThermalTrapReport {
        val sorted = samples.sortedBy { it.timestampMs }
        if (sorted.size < 3) {
            return ThermalTrapReport(
                status = ThermalDissipationStatus.INSUFFICIENT_DATA,
                avgJouleHeatingMwAtPeak = null,
                externalHeatTrapMinutes = 0,
                avgCoolingRateCPerMin = null,
                coolingEpisodeCount = 0,
                hotSampleCount = 0
            )
        }

        val riOhms = (internalResistanceMilliohms?.takeIf { it.isFinite() && it in 20.0..800.0 } ?: (DEFAULT_RI_OHMS * 1000.0)) / 1000.0
        var hotCount = 0
        var externalTrapMs = 0L
        val jouleListMw = mutableListOf<Double>()

        for (i in sorted.indices) {
            val s = sorted[i]
            val tempC = s.temperatureC
            if (tempC < HOT_TEMP_C) continue
            hotCount++

            val powerW = resolveAbsPowerW(s)
            val amps = s.currentNowMa?.takeIf { it.isFinite() }?.let { abs(it) / 1000.0 }
            val jouleMw = amps?.let { (it * it * riOhms) * 1000.0 }?.takeIf { it.isFinite() }
            if (jouleMw != null) {
                jouleListMw.add(jouleMw)
            }

            // Require a known electrical load measurement so devices without current/power HAL
            // sensors are never falsely diagnosed as an external heat trap under heavy load.
            val effectiveJouleMw = jouleMw ?: if (powerW != null && s.voltageMv > 0) {
                val estA = powerW / (s.voltageMv / 1000.0)
                estA * estA * riOhms * 1000.0
            } else {
                null
            }

            // Hot battery (>= 39C) while total electrical load is low (< 2W) & Joule heating < 120mW
            // signals external / trapped ambient heat (pillow, blanket, car dash, direct sun, thick case).
            if (tempC >= EXTERNAL_TRAP_TEMP_C &&
                powerW != null && powerW <= LOW_ELECTRICAL_LOAD_W &&
                effectiveJouleMw != null && effectiveJouleMw <= 120.0
            ) {
                val dtMs = if (i + 1 < sorted.size) {
                    (sorted[i + 1].timestampMs - s.timestampMs).coerceIn(1_000L, MAX_INTERVAL_MS)
                } else {
                    5_000L
                }
                externalTrapMs += dtMs
            }
        }

        // Measure post-load cooling slopes (°C/min) after hot peaks once load drops <= 2.5 W
        val coolingRates = mutableListOf<Double>()
        var idx = 0
        while (idx < sorted.size - 1) {
            val start = sorted[idx]
            val startLoadW = resolveAbsPowerW(start)
            if (start.temperatureC >= HOT_TEMP_C && startLoadW != null && startLoadW <= COOLING_MAX_LOAD_W) {
                var endIdx = idx + 1
                while (endIdx < sorted.size) {
                    val cur = sorted[endIdx]
                    val dtFromPrev = cur.timestampMs - sorted[endIdx - 1].timestampMs
                    val totalDt = cur.timestampMs - start.timestampMs
                    val curLoad = resolveAbsPowerW(cur)
                    if (dtFromPrev > MAX_INTERVAL_MS || curLoad == null || curLoad > COOLING_MAX_LOAD_W || totalDt > 20L * 60_000L) {
                        break
                    }
                    endIdx++
                }
                val last = sorted[endIdx - 1]
                val durMin = (last.timestampMs - start.timestampMs) / 60_000.0
                val dropC = start.temperatureC - last.temperatureC
                // Capture both active cooling (>= 0.3C over >= 2 min) AND stagnant/insulated heat
                // (>= 4 min at low load with negligible drop) so slow cooling isn't silently dropped.
                if ((durMin >= 2.0 && dropC >= 0.3) || (durMin >= 4.0 && dropC >= -0.5)) {
                    coolingRates.add((dropC.coerceAtLeast(0.0) / durMin).coerceIn(0.0, 5.0))
                }
                idx = endIdx
            } else {
                idx++
            }
        }

        val trapMin = (externalTrapMs / 60_000L).toInt()
        val avgCooling = coolingRates.takeIf { it.isNotEmpty() }?.average()
        val avgJoule = jouleListMw.takeIf { it.isNotEmpty() }?.average()

        val status = when {
            hotCount == 0 -> ThermalDissipationStatus.INSUFFICIENT_DATA
            trapMin >= 5 -> ThermalDissipationStatus.EXTERNAL_HEAT_TRAP
            avgCooling != null && avgCooling < 0.25 -> ThermalDissipationStatus.INSULATED_SLOW_COOLING
            avgCooling != null -> ThermalDissipationStatus.GOOD_COOLING
            else -> ThermalDissipationStatus.INSUFFICIENT_DATA
        }

        return ThermalTrapReport(
            status = status,
            avgJouleHeatingMwAtPeak = avgJoule,
            externalHeatTrapMinutes = trapMin,
            avgCoolingRateCPerMin = avgCooling,
            coolingEpisodeCount = coolingRates.size,
            hotSampleCount = hotCount
        )
    }

    private fun resolveAbsPowerW(s: BatterySampleEntity): Double? {
        val explicit = s.powerW?.takeIf { it.isFinite() }?.let { abs(it) }
        if (explicit != null) return explicit
        val ma = s.currentNowMa?.takeIf { it.isFinite() } ?: return null
        if (s.voltageMv <= 0) return null
        return (abs(ma) / 1000.0) * (s.voltageMv / 1000.0)
    }
}

// =================================================================================================
// Feature #7: Battery Swelling ("Pillowing") Early-Warning Evaluator & SHA-256 Report Integrity
// Research: UL 2054, iFixit, UK Fire Service early signs + tamper-evident SHA-256 checksum
// =================================================================================================

enum class SwellingRiskLevel {
    NONE,
    MONITOR,
    HIGH_INSPECT,
    CRITICAL_STOP_USING
}

data class SwellingChecklistInput(
    val backCoverOrScreenLifting: Boolean = false,
    val flatTableWobble: Boolean = false,
    val sweetOrChemicalOdor: Boolean = false,
    val hissingOrCrackling: Boolean = false,
    val unusuallyHotAtIdle: Boolean = false
)

data class SwellingAssessment(
    val riskLevel: SwellingRiskLevel,
    val telemetryPrecursorCount: Int,
    val physicalSymptomCount: Int,
    val hasCriticalPhysicalRedFlag: Boolean
)

object BatterySwellingEvaluator {

    fun evaluate(
        liveHealthState: BatteryHealthState?,
        internalResistanceMilliohms: Double?,
        measuredHealthPercent: Double?,
        thermalExposure: ThermalExposureReport?,
        microShort: MicroShortReport?,
        checklist: SwellingChecklistInput = SwellingChecklistInput()
    ): SwellingAssessment {
        var telemetryFlags = 0
        val hardwareAlert = liveHealthState == BatteryHealthState.OVERHEAT ||
            liveHealthState == BatteryHealthState.OVER_VOLTAGE ||
            liveHealthState == BatteryHealthState.DEAD
        if (hardwareAlert) telemetryFlags += 2
        if (internalResistanceMilliohms != null && internalResistanceMilliohms >= 220.0) telemetryFlags += 1
        if (measuredHealthPercent != null && measuredHealthPercent < 75.0) telemetryFlags += 1
        if (thermalExposure != null && (thermalExposure.peakTempC ?: 0.0) >= 45.0) telemetryFlags += 1
        if (microShort != null && microShort.risk == MicroShortRisk.SUSPECTED_SELF_DISCHARGE) telemetryFlags += 1

        val criticalPhysical = checklist.backCoverOrScreenLifting ||
            checklist.sweetOrChemicalOdor ||
            checklist.hissingOrCrackling

        val physicalCount = listOf(
            checklist.backCoverOrScreenLifting,
            checklist.flatTableWobble,
            checklist.sweetOrChemicalOdor,
            checklist.hissingOrCrackling,
            checklist.unusuallyHotAtIdle
        ).count { it }

        val risk = when {
            criticalPhysical -> SwellingRiskLevel.CRITICAL_STOP_USING
            physicalCount >= 2 || telemetryFlags >= 3 -> SwellingRiskLevel.HIGH_INSPECT
            physicalCount == 1 || telemetryFlags >= 1 -> SwellingRiskLevel.MONITOR
            else -> SwellingRiskLevel.NONE
        }

        return SwellingAssessment(
            riskLevel = risk,
            telemetryPrecursorCount = telemetryFlags,
            physicalSymptomCount = physicalCount,
            hasCriticalPhysicalRedFlag = criticalPhysical
        )
    }
}

object ReportIntegritySigner {

    fun computeSha256Hex(content: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(content.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    fun shortFingerprint(sha256Hex: String): String {
        val clean = sha256Hex.trim()
        return if (clean.length <= 16) clean else "${clean.take(8)}…${clean.takeLast(8)}"
    }
}

// =================================================================================================
// Feature #1: Composite Battery Safety Shield (UL 2054 / IEC 62133-2 Risk Index)
// =================================================================================================

enum class SafetyRiskLevel {
    SAFE,
    ADVISORY,
    ELEVATED,
    CRITICAL
}

enum class SafetyFlagType {
    HARDWARE_HEALTH_FAULT,
    THERMAL_RUNAWAY_PRECURSOR,
    MICRO_SHORT_SUSPECTED,
    UNSTABLE_CHARGER_OR_CABLE,
    USB_PUBLIC_PORT_RISK,
    COPPER_DISSOLUTION_DEEP_DISCHARGE,
    EXTERNAL_THERMAL_TRAP,
    SWELLING_PRECURSOR
}

data class BatterySafetyShieldReport(
    val safetyScore: Int, // 0..100
    val riskLevel: SafetyRiskLevel,
    val activeFlags: List<SafetyFlagType>,
    val passedChecksCount: Int,
    val totalChecksCount: Int
)

object BatterySafetyShieldAnalyzer {

    private const val TOTAL_SAFETY_CHECKS = 8

    fun evaluate(
        liveReading: LiveBatteryReading?,
        thermalExposure: ThermalExposureReport? = null,
        thermalVelocity: LiveThermalAndSpikeStatus? = null,
        microShort: MicroShortReport? = null,
        chargerSafety: ChargerSafetyReport? = null,
        usbAudit: UsbSecurityAuditReport? = null,
        copperGuard: CopperDissolutionReport? = null,
        thermalTrap: ThermalTrapReport? = null,
        swelling: SwellingAssessment? = null
    ): BatterySafetyShieldReport {
        val flags = mutableListOf<SafetyFlagType>()
        var penalty = 0

        // 1. Hardware HAL health fault
        val halHealth = liveReading?.health
        val halFault = halHealth == BatteryHealthState.OVERHEAT ||
            halHealth == BatteryHealthState.OVER_VOLTAGE ||
            halHealth == BatteryHealthState.DEAD
        if (halFault) {
            flags.add(SafetyFlagType.HARDWARE_HEALTH_FAULT)
            penalty += 35
        }

        // 2. Thermal runaway precursor (UL 2054 slope / extreme peak >= 45 C)
        val rapidHeat = thermalVelocity?.trend == ThermalVelocityTrend.HEATING_FAST
        val extremePeak = (liveReading?.temperatureC ?: 0.0) >= 45.0 ||
            (thermalExposure?.peakTempC ?: 0.0) >= 45.0
        if (rapidHeat || extremePeak) {
            flags.add(SafetyFlagType.THERMAL_RUNAWAY_PRECURSOR)
            penalty += if (extremePeak && rapidHeat) 32 else 18
        }

        // 3. Internal micro-short / abnormal self-discharge
        if (microShort != null && microShort.risk == MicroShortRisk.SUSPECTED_SELF_DISCHARGE) {
            flags.add(SafetyFlagType.MICRO_SHORT_SUSPECTED)
            penalty += 22
        } else if (microShort != null && microShort.risk == MicroShortRisk.WATCH) {
            penalty += 7
        }

        // 4. Charger / cable electrical safety (ripple / overvoltage / disconnect loops)
        if (chargerSafety != null && (chargerSafety.grade == ChargerSafetyGrade.D || chargerSafety.grade == ChargerSafetyGrade.F || chargerSafety.isLiveUnstable)) {
            flags.add(SafetyFlagType.UNSTABLE_CHARGER_OR_CABLE)
            penalty += if (chargerSafety.grade == ChargerSafetyGrade.F) 25 else 15
        }

        // 5. Deep-discharge copper dissolution risk
        if (copperGuard != null && (copperGuard.risk == CopperDissolutionRisk.HIGH || copperGuard.risk == CopperDissolutionRisk.MODERATE)) {
            flags.add(SafetyFlagType.COPPER_DISSOLUTION_DEEP_DISCHARGE)
            penalty += if (copperGuard.risk == CopperDissolutionRisk.HIGH) 18 else 10
        }

        // 6. External thermal trap / pillow-charging hazard
        if (thermalTrap != null && thermalTrap.status == ThermalDissipationStatus.EXTERNAL_HEAT_TRAP) {
            flags.add(SafetyFlagType.EXTERNAL_THERMAL_TRAP)
            penalty += 14
        }

        // 7. Battery swelling / pillowing precursor
        if (swelling != null && (swelling.riskLevel == SwellingRiskLevel.HIGH_INSPECT || swelling.riskLevel == SwellingRiskLevel.CRITICAL_STOP_USING)) {
            flags.add(SafetyFlagType.SWELLING_PRECURSOR)
            penalty += if (swelling.riskLevel == SwellingRiskLevel.CRITICAL_STOP_USING) 40 else 18
        }

        // 8. Active USB Host / external HID cyber-physical risk
        if (usbAudit != null && usbAudit.liveStatus.level == UsbSecurityLevel.ACTIVE_HOST_OR_HID_ALERT) {
            flags.add(SafetyFlagType.USB_PUBLIC_PORT_RISK)
            penalty += 15
        }

        val passed = (TOTAL_SAFETY_CHECKS - flags.size).coerceIn(0, TOTAL_SAFETY_CHECKS)

        val score = (100 - penalty).coerceIn(0, 100)
        val riskLevel = when {
            swelling?.riskLevel == SwellingRiskLevel.CRITICAL_STOP_USING || halFault || score < 45 -> SafetyRiskLevel.CRITICAL
            score < 70 || flags.size >= 2 -> SafetyRiskLevel.ELEVATED
            score < 90 || flags.isNotEmpty() -> SafetyRiskLevel.ADVISORY
            else -> SafetyRiskLevel.SAFE
        }

        return BatterySafetyShieldReport(
            safetyScore = score,
            riskLevel = riskLevel,
            activeFlags = flags,
            passedChecksCount = passed.coerceIn(0, TOTAL_SAFETY_CHECKS),
            totalChecksCount = TOTAL_SAFETY_CHECKS
        )
    }
}
