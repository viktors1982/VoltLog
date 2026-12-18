package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

// =================================================================================================
// Feature #8: Differential Voltage Analysis (dV/dQ DVA) & LLI vs LAM Degradation Fingerprinting
// Research: IEEE / Accure / ScienceDirect non-destructive Li-ion DVA diagnostics
// =================================================================================================

enum class DegradationMode {
    INSUFFICIENT_DATA,
    HEALTHY_BALANCED,
    LLI_DOMINANT,      // Loss of Lithium Inventory (SEI growth / high-SoC calendar stress)
    LAM_DOMINANT,      // Loss of Active Material (mechanical cycling / impedance growth)
    MIXED_AGING
}

data class DvDqPoint(
    val capacityPercent: Int,
    val dvDqMvPer100Mah: Double
)

data class DifferentialVoltageReport(
    val points: List<DvDqPoint>,
    val primaryPeakSocPercent: Int?,
    val primaryPeakDvDq: Double?,
    val degradationMode: DegradationMode,
    val evaluatedSamples: Int
)

object DifferentialVoltageAnalyzer {

    private const val MIN_STEP_MAH = 20.0
    private const val MAX_SAMPLE_GAP_MS = 180_000L

    fun analyze(
        samples: List<BatterySampleEntity>,
        designCapacityMah: Int,
        internalResistanceMilliohms: Double? = null,
        calendarAging: CalendarAgingReport? = null,
        socWindow: SocWindowReport? = null
    ): DifferentialVoltageReport {
        val designMah = designCapacityMah.coerceAtLeast(500).toDouble()
        val riOhms = (internalResistanceMilliohms?.takeIf { it.isFinite() && it in 20.0..800.0 } ?: 100.0) / 1000.0

        // Prefer low-to-moderate C-rate charging samples (<= 0.75C) where dV/dQ plateaus are cleanest,
        // and fall back to IR-compensated fast-charging samples (<= 1.40C) for modern 30W-45W PD phones.
        val lowCCharging = samples
            .filter {
                it.mode == SessionMode.CHARGING &&
                    it.voltageMv in 3_200..4_600 &&
                    it.chargeCounterUah != null && it.chargeCounterUah > 0L &&
                    (it.currentNowMa == null || (it.currentNowMa > 50.0 && it.currentNowMa / designMah <= 0.75))
            }
            .sortedBy { it.timestampMs }

        var chosenSamples = lowCCharging
        var smoothed = buildSmoothedDvDqCurve(lowCCharging, riOhms)

        if (smoothed.size < 3) {
            val wideCharging = samples
                .filter {
                    it.mode == SessionMode.CHARGING &&
                        it.voltageMv in 3_200..4_600 &&
                        it.chargeCounterUah != null && it.chargeCounterUah > 0L &&
                        (it.currentNowMa == null || (it.currentNowMa > 50.0 && it.currentNowMa / designMah <= 1.40))
                }
                .sortedBy { it.timestampMs }
            if (wideCharging.size > lowCCharging.size) {
                val wideSmoothed = buildSmoothedDvDqCurve(wideCharging, riOhms)
                if (wideSmoothed.size > smoothed.size) {
                    chosenSamples = wideCharging
                    smoothed = wideSmoothed
                }
            }
        }

        if (chosenSamples.size < 6 || smoothed.isEmpty()) {
            return DifferentialVoltageReport(
                points = emptyList(),
                primaryPeakSocPercent = null,
                primaryPeakDvDq = null,
                degradationMode = DegradationMode.INSUFFICIENT_DATA,
                evaluatedSamples = chosenSamples.size
            )
        }

        val midRangePeak = smoothed
            .filter { it.capacityPercent in 20..85 }
            .maxByOrNull { it.dvDqMvPer100Mah }
            ?: smoothed.maxByOrNull { it.dvDqMvPer100Mah }

        val mode = classifyDegradationMode(
            hasCurve = smoothed.size >= 3,
            peakDvDq = midRangePeak?.dvDqMvPer100Mah,
            internalResistanceMilliohms = internalResistanceMilliohms,
            calendarAging = calendarAging,
            socWindow = socWindow
        )

        return DifferentialVoltageReport(
            points = smoothed,
            primaryPeakSocPercent = midRangePeak?.capacityPercent,
            primaryPeakDvDq = midRangePeak?.dvDqMvPer100Mah,
            degradationMode = mode,
            evaluatedSamples = chosenSamples.size
        )
    }

    private fun buildSmoothedDvDqCurve(
        charging: List<BatterySampleEntity>,
        riOhms: Double
    ): List<DvDqPoint> {
        if (charging.size < 6) return emptyList()
        val binValues = LinkedHashMap<Int, MutableList<Double>>()
        var anchor = charging.first()
        for (i in 1 until charging.size) {
            val cur = charging[i]
            val gap = cur.timestampMs - charging[i - 1].timestampMs
            if (cur.sessionId != anchor.sessionId || gap > MAX_SAMPLE_GAP_MS) {
                anchor = cur
                continue
            }
            val dqMah = ((cur.chargeCounterUah ?: 0L) - (anchor.chargeCounterUah ?: 0L)) / 1000.0
            if (dqMah < MIN_STEP_MAH) continue

            val vAnchorOcv = anchor.voltageMv - ((anchor.currentNowMa ?: 0.0) / 1000.0) * riOhms * 1000.0
            val vCurOcv = cur.voltageMv - ((cur.currentNowMa ?: 0.0) / 1000.0) * riOhms * 1000.0
            val dvMv = vCurOcv - vAnchorOcv
            val dvDq = (dvMv / dqMah) * 100.0 // mV per 100 mAh
            if (dvDq.isFinite() && dvDq in 0.0..450.0) {
                val midSoc = ((anchor.levelPercent + cur.levelPercent) / 2)
                    .coerceIn(5, 95)
                    .let { (it / 5) * 5 }
                binValues.getOrPut(midSoc) { mutableListOf() }.add(dvDq)
            }
            anchor = cur
        }

        val rawPoints = binValues.entries
            .sortedBy { it.key }
            .map { (soc, vals) -> DvDqPoint(soc, vals.average()) }

        // 3-point moving average smoothing
        return rawPoints.mapIndexed { idx, p ->
            val window = rawPoints.subList(maxOf(0, idx - 1), minOf(rawPoints.size, idx + 2))
            DvDqPoint(p.capacityPercent, window.map { it.dvDqMvPer100Mah }.average())
        }
    }

    private fun classifyDegradationMode(
        hasCurve: Boolean,
        peakDvDq: Double?,
        internalResistanceMilliohms: Double?,
        calendarAging: CalendarAgingReport?,
        socWindow: SocWindowReport?
    ): DegradationMode {
        if (!hasCurve || peakDvDq == null) return DegradationMode.INSUFFICIENT_DATA
        val highCalendarSei = (calendarAging?.seiStressMultiplier ?: 1.0) >= 1.8 ||
            (calendarAging?.highSocPercent ?: 0.0) >= 35.0
        val highMechanicalCycling = (socWindow?.deepDischargeCount ?: 0) >= 3 ||
            (internalResistanceMilliohms ?: 0.0) >= 175.0 ||
            peakDvDq >= 110.0

        return when {
            highCalendarSei && highMechanicalCycling -> DegradationMode.MIXED_AGING
            highCalendarSei -> DegradationMode.LLI_DOMINANT
            highMechanicalCycling -> DegradationMode.LAM_DOMINANT
            else -> DegradationMode.HEALTHY_BALANCED
        }
    }
}

// =================================================================================================
// Feature #9: Temperature-Compensated Internal Resistance (R_i at 25°C) & Impedance Trend
// Research: Arrhenius impedance thermal normalization (E_a,R ~= 0.22 eV)
// =================================================================================================

enum class ImpedanceTrend {
    INSUFFICIENT_DATA,
    STABLE,
    RISING,
    ACCELERATING
}

data class TempCompensatedResistanceReport(
    val rawMedianMilliohms: Double?,
    val compensated25CMilliohms: Double?,
    val avgMeasurementTempC: Double?,
    val thermalBiasMilliohms: Double?, // raw - compensated25C
    val impedanceChangePercent: Double?, // second half vs first half of window
    val trend: ImpedanceTrend,
    val pairCount: Int
)

object TempCompensatedResistanceAnalyzer {

    private const val REFERENCE_TEMP_K = 298.15 // 25.0 °C
    private const val EA_OVER_KB_K = 2_550.0 // E_a,R ≈ 0.22 eV / k_B
    private const val MIN_CURRENT_STEP_MA = 350.0
    private const val MAX_PAIR_GAP_MS = 60_000L
    private const val MIN_VALID_MOHM = 15.0
    private const val MAX_VALID_MOHM = 900.0

    fun analyze(samples: List<BatterySampleEntity>): TempCompensatedResistanceReport {
        val sorted = samples.sortedBy { it.timestampMs }
        val rawObs = mutableListOf<Double>()
        val compObs = mutableListOf<Pair<Long, Double>>() // (ts, R_25)
        val temps = mutableListOf<Double>()

        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val cur = sorted[i]
            val dt = cur.timestampMs - prev.timestampMs
            if (dt <= 0L || dt > MAX_PAIR_GAP_MS) continue
            if (cur.plugType != prev.plugType) continue
            if (abs(cur.levelPercent - prev.levelPercent) > 1) continue
            if (cur.voltageMv !in 2_800..5_200 || prev.voltageMv !in 2_800..5_200) continue

            val iPrev = prev.currentNowMa?.takeIf { it.isFinite() } ?: continue
            val iCur = cur.currentNowMa?.takeIf { it.isFinite() } ?: continue
            val dI = iCur - iPrev
            if (abs(dI) < MIN_CURRENT_STEP_MA) continue

            val dV = (cur.voltageMv - prev.voltageMv).toDouble()
            // Positive current convention (+ charging, - discharging) => dV and dI have same sign
            val rMohm = (dV / dI) * 1000.0
            if (!rMohm.isFinite() || rMohm !in MIN_VALID_MOHM..MAX_VALID_MOHM) continue

            val avgTempC = ((prev.temperatureC + cur.temperatureC) / 2.0).coerceIn(-15.0, 65.0)
            val r25 = normalizeResistanceTo25C(rMohm, avgTempC)

            rawObs.add(rMohm)
            compObs.add(cur.timestampMs to r25)
            temps.add(avgTempC)
        }

        if (compObs.size < 3) {
            return TempCompensatedResistanceReport(
                rawMedianMilliohms = null,
                compensated25CMilliohms = null,
                avgMeasurementTempC = null,
                thermalBiasMilliohms = null,
                impedanceChangePercent = null,
                trend = ImpedanceTrend.INSUFFICIENT_DATA,
                pairCount = compObs.size
            )
        }

        val rawMed = median(rawObs)
        val compMed = median(compObs.map { it.second })
        val avgT = temps.average()

        var changePct: Double? = null
        val trend = if (compObs.size >= 8) {
            val mid = compObs.size / 2
            val earlyMed = median(compObs.subList(0, mid).map { it.second })
            val recentMed = median(compObs.subList(mid, compObs.size).map { it.second })
            val pct = if (earlyMed > 1.0) ((recentMed - earlyMed) / earlyMed) * 100.0 else 0.0
            changePct = pct
            when {
                pct >= 20.0 -> ImpedanceTrend.ACCELERATING
                pct >= 8.0 -> ImpedanceTrend.RISING
                else -> ImpedanceTrend.STABLE
            }
        } else {
            ImpedanceTrend.STABLE
        }

        return TempCompensatedResistanceReport(
            rawMedianMilliohms = rawMed,
            compensated25CMilliohms = compMed,
            avgMeasurementTempC = avgT,
            thermalBiasMilliohms = rawMed - compMed,
            impedanceChangePercent = changePct,
            trend = trend,
            pairCount = compObs.size
        )
    }

    /**
     * Arrhenius thermal compensation: R(T) = R_25 * exp(E_a/k_B * (1/T - 1/298.15))
     * => R_25 = R(T) * exp(-E_a/k_B * (1/T - 1/298.15))
     */
    fun normalizeResistanceTo25C(rawMilliohms: Double, tempC: Double): Double {
        val tK = (tempC.coerceIn(-20.0, 70.0)) + 273.15
        val factor = exp(-EA_OVER_KB_K * ((1.0 / tK) - (1.0 / REFERENCE_TEMP_K)))
        return (rawMilliohms * factor).coerceIn(10.0, 1_200.0)
    }

    /**
     * Inverse Arrhenius scaling: predicts cell internal resistance at target temperature [tempC]
     * from reference 25°C resistance [r25Milliohms].
     */
    fun predictResistanceAtTemp(r25Milliohms: Double, tempC: Double): Double {
        val tK = (tempC.coerceIn(-20.0, 70.0)) + 273.15
        val factor = exp(EA_OVER_KB_K * ((1.0 / tK) - (1.0 / REFERENCE_TEMP_K)))
        return (r25Milliohms * factor).coerceIn(10.0, 2_500.0)
    }

    private fun median(values: List<Double>): Double {
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 0) (s[m - 1] + s[m]) / 2.0 else s[m]
    }
}

// =================================================================================================
// Feature #10: OCV Charge–Discharge Voltage Hysteresis & Post-Charge Relaxation Analyzer
// Research: Plett one-state hysteresis model & voltage relaxation OCV extraction
// =================================================================================================

enum class PolarizationHealth {
    INSUFFICIENT_DATA,
    LOW_POLARIZATION,
    NORMAL,
    ELEVATED_HYSTERESIS
}

data class VoltageHysteresisReport(
    val health: PolarizationHealth,
    val meanHysteresisMv: Double?,
    val maxHysteresisMv: Double?,
    val pairedSocBins: Int,
    val avgPostChargeRelaxationDropMv: Double?,
    val relaxationEventCount: Int
)

object VoltageHysteresisAnalyzer {

    private const val DEFAULT_RI_OHMS = 0.11

    fun analyze(
        samples: List<BatterySampleEntity>,
        internalResistanceMilliohms: Double? = null
    ): VoltageHysteresisReport {
        val sorted = samples
            .filter { it.voltageMv in 2_800..5_000 }
            .sortedBy { it.timestampMs }

        if (sorted.size < 4) {
            return VoltageHysteresisReport(
                health = PolarizationHealth.INSUFFICIENT_DATA,
                meanHysteresisMv = null,
                maxHysteresisMv = null,
                pairedSocBins = 0,
                avgPostChargeRelaxationDropMv = null,
                relaxationEventCount = 0
            )
        }

        val riOhms = (internalResistanceMilliohms?.takeIf { it.isFinite() && it in 20.0..800.0 } ?: (DEFAULT_RI_OHMS * 1000.0)) / 1000.0
        val chargeBins = mutableMapOf<Int, MutableList<Double>>()
        val dischargeBins = mutableMapOf<Int, MutableList<Double>>()

        for (s in sorted) {
            if (s.levelPercent !in 15..89) continue
            val bin = (s.levelPercent / 10) * 10
            val iAmps = (s.currentNowMa ?: 0.0) / 1000.0
            val quasiOcvMv = s.voltageMv - (iAmps * riOhms * 1000.0)
            if (!quasiOcvMv.isFinite() || quasiOcvMv !in 2_800.0..4_700.0) continue

            when (s.mode) {
                SessionMode.CHARGING -> chargeBins.getOrPut(bin) { mutableListOf() }.add(quasiOcvMv)
                SessionMode.DISCHARGING_ACTIVE, SessionMode.IDLE_SCREEN_OFF ->
                    dischargeBins.getOrPut(bin) { mutableListOf() }.add(quasiOcvMv)
                SessionMode.FULL_PLUGGED -> Unit
            }
        }

        val diffs = mutableListOf<Double>()
        for (bin in (20..80 step 10)) {
            val cList = chargeBins[bin]
            val dList = dischargeBins[bin]
            if (!cList.isNullOrEmpty() && !dList.isNullOrEmpty()) {
                val h = (cList.average() - dList.average()).coerceAtLeast(0.0)
                if (h <= 450.0) diffs.add(h)
            }
        }

        // Post-charge relaxation: find transitions from CHARGING/FULL_PLUGGED to unplugged rest within 1..20 min
        val relaxationDrops = mutableListOf<Double>()
        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val cur = sorted[i]
            val wasCharging = prev.mode == SessionMode.CHARGING || prev.mode == SessionMode.FULL_PLUGGED
            val nowResting = cur.mode == SessionMode.IDLE_SCREEN_OFF ||
                (cur.mode == SessionMode.DISCHARGING_ACTIVE && abs(cur.currentNowMa ?: 999.0) <= 250.0)
            if (wasCharging && nowResting) {
                val dtMs = cur.timestampMs - prev.timestampMs
                if (dtMs in 30_000L..(20L * 60_000L) && abs(cur.levelPercent - prev.levelPercent) <= 1) {
                    val dropMv = (prev.voltageMv - cur.voltageMv).toDouble()
                    if (dropMv in 5.0..450.0) {
                        relaxationDrops.add(dropMv)
                    }
                }
            }
        }

        val meanH = diffs.takeIf { it.isNotEmpty() }?.average()
        val maxH = diffs.maxOrNull()
        val avgRelax = relaxationDrops.takeIf { it.isNotEmpty() }?.average()

        val health = when {
            meanH == null && avgRelax == null -> PolarizationHealth.INSUFFICIENT_DATA
            (meanH != null && meanH >= 95.0) || (avgRelax != null && avgRelax >= 180.0) ->
                PolarizationHealth.ELEVATED_HYSTERESIS
            (meanH != null && meanH <= 35.0) -> PolarizationHealth.LOW_POLARIZATION
            else -> PolarizationHealth.NORMAL
        }

        return VoltageHysteresisReport(
            health = health,
            meanHysteresisMv = meanH,
            maxHysteresisMv = maxH,
            pairedSocBins = diffs.size,
            avgPostChargeRelaxationDropMv = avgRelax,
            relaxationEventCount = relaxationDrops.size
        )
    }
}

// =================================================================================================
// Feature #11: Cold-Weather Shutdown Margin & Peukert Effective Capacity Analyzer
// Research: Peukert's Law (C_eff = C_nom * (I_ref/I)^(k-1)) & PMIC cutoff voltage sag (3.30V)
// =================================================================================================

enum class ShutdownRiskLevel {
    SAFE,
    CAUTION,
    HIGH_SHUTDOWN_RISK
}

data class ColdShutdownPeukertReport(
    val currentVoltageMv: Int,
    val estimatedRAtCurrentTempMohm: Double,
    val predictedBurstSagMv: Int, // Under 2.5A camera/5G/gaming burst
    val shutdownMarginMv: Int, // Margin above 3300 mV PMIC cutoff
    val liveShutdownRisk: ShutdownRiskLevel,
    val coldZeroCShutdownRisk: ShutdownRiskLevel,
    val peukertExponent: Double,
    val peukertEffectiveCapacityPercent: Double, // % of nominal usable at current/avg draw
    val peukertEffectiveCapacityMah: Int
)

object ColdShutdownAndPeukertAnalyzer {

    private const val PMIC_CUTOFF_MV = 3_300
    private const val PEAK_BURST_AMPS = 2.5
    private const val DEFAULT_R25_MOHM = 110.0

    fun analyze(
        liveReading: LiveBatteryReading?,
        designCapacityMah: Int,
        r25Milliohms: Double? = null,
        avgActiveDischargeMa: Double? = null
    ): ColdShutdownPeukertReport? {
        val reading = liveReading ?: return null
        if (reading.voltageMv !in 2_500..5_200) return null

        val safeDesignMah = designCapacityMah.coerceAtLeast(500)
        val r25 = r25Milliohms?.takeIf { it.isFinite() && it in 20.0..800.0 } ?: DEFAULT_R25_MOHM
        val tempC = reading.temperatureC.coerceIn(-20.0, 60.0)
        val rAtTemp = TempCompensatedResistanceAnalyzer.predictResistanceAtTemp(r25, tempC)
        val sagMv = (PEAK_BURST_AMPS * rAtTemp).roundToInt()

        // Strip current IR shift (both discharge sag and charging voltage inflation) to recover
        // true OCV before projecting a 2.5 A burst load against the 3.30 V PMIC cutoff.
        val signedCurrentA = ((reading.currentNowMa?.takeIf { it.isFinite() } ?: 0.0) / 1000.0)
            .coerceIn(-6.0, 6.0)
        val ocvApproxMv = (reading.voltageMv - (signedCurrentA * rAtTemp).roundToInt())
            .coerceIn(2_500, 4_600)
        val burstTerminalMv = minOf(reading.voltageMv, ocvApproxMv - sagMv)
        val marginMv = burstTerminalMv - PMIC_CUTOFF_MV

        val liveRisk = when {
            marginMv <= 150 -> ShutdownRiskLevel.HIGH_SHUTDOWN_RISK
            marginMv <= 350 -> ShutdownRiskLevel.CAUTION
            else -> ShutdownRiskLevel.SAFE
        }

        // Forecast 0 °C cold-weather risk at the user's current SoC
        val rAtZeroC = TempCompensatedResistanceAnalyzer.predictResistanceAtTemp(r25, 0.0)
        val coldBurstMarginMv = ocvApproxMv - (PEAK_BURST_AMPS * rAtZeroC).roundToInt() - PMIC_CUTOFF_MV
        val coldRisk = when {
            coldBurstMarginMv <= 150 -> ShutdownRiskLevel.HIGH_SHUTDOWN_RISK
            coldBurstMarginMv <= 380 -> ShutdownRiskLevel.CAUTION
            else -> ShutdownRiskLevel.SAFE
        }

        // Peukert's Law with temperature-adjusted exponent k(T):
        // At 25°C, Li-ion k ≈ 1.03; in cold weather k rises steeply (~1.16 at 0°C).
        val coldPenalty = ((25.0 - tempC).coerceAtLeast(0.0) / 25.0) * 0.13
        val k = (1.03 + coldPenalty).coerceIn(1.02, 1.30)

        val refCurrentMa = safeDesignMah * 0.2 // 0.2C (5-hour nominal rating)
        val evalDrawMa = when {
            reading.mode == SessionMode.DISCHARGING_ACTIVE && (reading.currentNowMa ?: 0.0) < -50.0 ->
                abs(reading.currentNowMa!!)
            avgActiveDischargeMa != null && avgActiveDischargeMa > 50.0 -> abs(avgActiveDischargeMa)
            else -> refCurrentMa
        }.coerceAtLeast(refCurrentMa)

        val effRatio = (refCurrentMa / evalDrawMa).pow(k - 1.0).coerceIn(0.45, 1.0)
        val effPct = effRatio * 100.0
        val effMah = (safeDesignMah * effRatio).roundToInt()

        return ColdShutdownPeukertReport(
            currentVoltageMv = reading.voltageMv,
            estimatedRAtCurrentTempMohm = rAtTemp,
            predictedBurstSagMv = sagMv,
            shutdownMarginMv = marginMv,
            liveShutdownRisk = liveRisk,
            coldZeroCShutdownRisk = coldRisk,
            peukertExponent = k,
            peukertEffectiveCapacityPercent = effPct,
            peukertEffectiveCapacityMah = effMah
        )
    }
}

// =================================================================================================
// Feature #12: Week-over-Week Longitudinal Trend Comparator ("This Week vs Last Week")
// Research: Reddit r/androidapps & GSam/BatteryOne longitudinal update regression checks
// =================================================================================================

enum class WeeklyTrendVerdict {
    INSUFFICIENT_DATA,
    IMPROVING,
    STABLE,
    REGRESSING
}

data class WeeklyPeriodMetrics(
    val activeDrainPctPerHour: Double?,
    val idleDrainPctPerHour: Double?,
    val avgTempC: Double?,
    val avgChargePowerW: Double?,
    val avgDailyChargedMah: Double,
    val wearCycles: Double,
    val sessionCount: Int
)

data class LongitudinalTrendReport(
    val verdict: WeeklyTrendVerdict,
    val currentWeek: WeeklyPeriodMetrics,
    val previousWeek: WeeklyPeriodMetrics,
    val activeDrainDeltaPercent: Double?, // negative = improved (lower drain)
    val idleDrainDeltaPercent: Double?,   // negative = improved
    val tempDeltaC: Double?               // negative = cooler
)

object LongitudinalTrendAnalyzer {

    private const val SEVEN_DAYS_MS = 7L * 24L * 3_600_000L

    fun analyze(
        sessions14d: List<BatterySessionEntity>,
        designCapacityMah: Int,
        nowMs: Long = System.currentTimeMillis()
    ): LongitudinalTrendReport {
        val splitMs = nowMs - SEVEN_DAYS_MS
        val start14dMs = nowMs - (2L * SEVEN_DAYS_MS)

        val currentList = sessions14d.filter { it.endTimeMs > splitMs && it.endTimeMs <= nowMs + 60_000L }
        val prevList = sessions14d.filter { it.endTimeMs in start14dMs..splitMs }

        val cur = summarizePeriod(currentList, designCapacityMah)
        val prev = summarizePeriod(prevList, designCapacityMah)

        if (cur.sessionCount < 2 || prev.sessionCount < 2) {
            return LongitudinalTrendReport(
                verdict = WeeklyTrendVerdict.INSUFFICIENT_DATA,
                currentWeek = cur,
                previousWeek = prev,
                activeDrainDeltaPercent = null,
                idleDrainDeltaPercent = null,
                tempDeltaC = null
            )
        }

        val activeDeltaPct = pctChange(prev.activeDrainPctPerHour, cur.activeDrainPctPerHour)
        val idleDeltaPct = pctChange(prev.idleDrainPctPerHour, cur.idleDrainPctPerHour)
        val tempDelta = if (cur.avgTempC != null && prev.avgTempC != null) {
            cur.avgTempC - prev.avgTempC
        } else {
            null
        }

        var score = 0
        if (activeDeltaPct != null) {
            when {
                activeDeltaPct <= -8.0 -> score += 2
                activeDeltaPct >= 10.0 -> score -= 2
            }
        }
        if (idleDeltaPct != null) {
            when {
                idleDeltaPct <= -12.0 -> score += 1
                idleDeltaPct >= 15.0 -> score -= 1
            }
        }
        if (tempDelta != null) {
            when {
                tempDelta <= -1.2 -> score += 1
                tempDelta >= 1.5 -> score -= 1
            }
        }

        val verdict = when {
            score >= 1 -> WeeklyTrendVerdict.IMPROVING
            score <= -1 -> WeeklyTrendVerdict.REGRESSING
            else -> WeeklyTrendVerdict.STABLE
        }

        return LongitudinalTrendReport(
            verdict = verdict,
            currentWeek = cur,
            previousWeek = prev,
            activeDrainDeltaPercent = activeDeltaPct,
            idleDrainDeltaPercent = idleDeltaPct,
            tempDeltaC = tempDelta
        )
    }

    private fun summarizePeriod(
        sessions: List<BatterySessionEntity>,
        designCapacityMah: Int
    ): WeeklyPeriodMetrics {
        val summary = BatteryAnalyticsEngine.summarizeSessions(sessions, designCapacityMah)
        val activeDrain = summary.discharge.weightedRatePercentPerHour?.let { abs(it) }
        val idleDrain = summary.idle.weightedRatePercentPerHour?.let { abs(it) }
        val avgChargeW = summary.charging.weightedAvgPowerW?.takeIf { it > 0.0 }

        val temps = sessions.filter { it.avgTempC in -10.0..75.0 }.map { it.avgTempC }
        val avgTemp = temps.takeIf { it.isNotEmpty() }?.average()

        var chargedMah = 0.0
        var wear = 0.0
        for (s in sessions) {
            if (s.mode == SessionMode.CHARGING && s.endLevel > s.startLevel) {
                val m = BatteryAnalyticsEngine.computeSessionMetrics(s, designCapacityMah)
                chargedMah += (m.chargeDeltaMah ?: 0.0).coerceAtLeast(0.0)
                wear += BatteryHealthEstimator.estimateSessionWearCycles(s.startLevel, s.endLevel)
            }
        }

        return WeeklyPeriodMetrics(
            activeDrainPctPerHour = activeDrain,
            idleDrainPctPerHour = idleDrain,
            avgTempC = avgTemp,
            avgChargePowerW = avgChargeW,
            avgDailyChargedMah = chargedMah / 7.0,
            wearCycles = wear,
            sessionCount = sessions.size
        )
    }

    private fun pctChange(oldVal: Double?, newVal: Double?): Double? {
        if (oldVal == null || newVal == null || oldVal <= 0.05) return null
        return ((newVal - oldVal) / oldVal) * 100.0
    }
}

// =================================================================================================
// Feature #13: Session Anomaly & Parasitic Drain Spike Auditor ("Rogue Session Finder")
// Research: Robust Median + MAD Z-score outlier detection across user's own session baselines
// =================================================================================================

enum class SessionAnomalyKind {
    HIGH_ACTIVE_DRAIN,
    PARASITIC_IDLE_DRAIN,
    THERMAL_SPIKE_SESSION
}

data class SessionAnomaly(
    val sessionId: Long,
    val startTimeMs: Long,
    val kind: SessionAnomalyKind,
    val observedValue: Double,
    val baselineValue: Double,
    val multiplier: Double,
    val durationMs: Long
)

data class DrainAnomalyReport(
    val anomalies: List<SessionAnomaly>,
    val evaluatedSessionCount: Int,
    val activeBaselinePctPerHour: Double?,
    val idleBaselinePctPerHour: Double?
)

object DrainAnomalyDetector {

    private const val MIN_ACTIVE_DURATION_MS = 10L * 60_000L
    private const val MIN_IDLE_DURATION_MS = 30L * 60_000L

    fun detect(
        sessions: List<BatterySessionEntity>,
        designCapacityMah: Int
    ): DrainAnomalyReport {
        val completed = sessions.filter { !it.isActive }
        val activePairs = mutableListOf<Pair<BatterySessionEntity, Double>>()
        val idlePairs = mutableListOf<Pair<BatterySessionEntity, Double>>()

        for (s in completed) {
            val m = BatteryAnalyticsEngine.computeSessionMetrics(s, designCapacityMah)
            val rawRate = m.ratePercentPerHour ?: continue
            val absRate = abs(rawRate)
            if (!absRate.isFinite() || absRate <= 0.0) continue
            when (s.mode) {
                SessionMode.DISCHARGING_ACTIVE ->
                    if (m.durationMs >= MIN_ACTIVE_DURATION_MS && m.levelDelta < 0) {
                        activePairs.add(s to absRate)
                    }
                SessionMode.IDLE_SCREEN_OFF ->
                    if (m.durationMs >= MIN_IDLE_DURATION_MS && m.levelDelta < 0) {
                        idlePairs.add(s to absRate)
                    }
                else -> Unit
            }
        }

        val anomalies = mutableListOf<SessionAnomaly>()
        val activeBaseline = activePairs.takeIf { it.size >= 3 }?.let { median(it.map { p -> p.second }) }
        val idleBaseline = idlePairs.takeIf { it.size >= 3 }?.let { median(it.map { p -> p.second }) }

        if (activeBaseline != null && activeBaseline > 0.5) {
            val mad = mad(activePairs.map { it.second }, activeBaseline).coerceAtLeast(1.5)
            for ((s, rate) in activePairs) {
                val mult = rate / activeBaseline
                if (rate >= activeBaseline + 2.2 * mad && mult >= 1.55 && rate >= 14.0) {
                    anomalies.add(
                        SessionAnomaly(
                            sessionId = s.id,
                            startTimeMs = s.startTimeMs,
                            kind = SessionAnomalyKind.HIGH_ACTIVE_DRAIN,
                            observedValue = rate,
                            baselineValue = activeBaseline,
                            multiplier = mult,
                            durationMs = (s.endTimeMs - s.startTimeMs).coerceAtLeast(0L)
                        )
                    )
                }
            }
        }

        if (idleBaseline != null && idleBaseline > 0.05) {
            val mad = mad(idlePairs.map { it.second }, idleBaseline).coerceAtLeast(0.25)
            for ((s, rate) in idlePairs) {
                val mult = rate / idleBaseline
                if (rate >= idleBaseline + 2.2 * mad && mult >= 1.8 && rate >= 1.5) {
                    anomalies.add(
                        SessionAnomaly(
                            sessionId = s.id,
                            startTimeMs = s.startTimeMs,
                            kind = SessionAnomalyKind.PARASITIC_IDLE_DRAIN,
                            observedValue = rate,
                            baselineValue = idleBaseline,
                            multiplier = mult,
                            durationMs = (s.endTimeMs - s.startTimeMs).coerceAtLeast(0L)
                        )
                    )
                }
            }
        }

        // Thermal spike sessions across any mode
        val tempValues = completed.filter { it.maxTempC in 10.0..75.0 }.map { it.maxTempC }
        if (tempValues.size >= 4) {
            val baseTemp = median(tempValues)
            val tempMad = mad(tempValues, baseTemp).coerceAtLeast(1.5)
            for (s in completed) {
                if (s.maxTempC >= 41.0 && s.maxTempC >= baseTemp + 2.2 * tempMad) {
                    anomalies.add(
                        SessionAnomaly(
                            sessionId = s.id,
                            startTimeMs = s.startTimeMs,
                            kind = SessionAnomalyKind.THERMAL_SPIKE_SESSION,
                            observedValue = s.maxTempC,
                            baselineValue = baseTemp,
                            multiplier = if (baseTemp > 1.0) s.maxTempC / baseTemp else 1.0,
                            durationMs = (s.endTimeMs - s.startTimeMs).coerceAtLeast(0L)
                        )
                    )
                }
            }
        }

        val sortedAnomalies = anomalies
            .sortedWith(compareByDescending<SessionAnomaly> { it.multiplier }.thenByDescending { it.startTimeMs })
            .take(6)

        return DrainAnomalyReport(
            anomalies = sortedAnomalies,
            evaluatedSessionCount = completed.size,
            activeBaselinePctPerHour = activeBaseline,
            idleBaselinePctPerHour = idleBaseline
        )
    }

    private fun median(values: List<Double>): Double {
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 0) (s[m - 1] + s[m]) / 2.0 else s[m]
    }

    private fun mad(values: List<Double>, med: Double): Double {
        val absDevs = values.map { abs(it - med) }
        return median(absDevs) * 1.4826 // consistent estimator for Gaussian std dev
    }
}
