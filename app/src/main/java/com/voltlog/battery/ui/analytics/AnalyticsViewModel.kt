package com.voltlog.battery.ui.analytics

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.voltlog.battery.BuildConfig
import com.voltlog.battery.R
import com.voltlog.battery.VoltLogContainer
import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.AnalyticsCategory
import com.voltlog.battery.data.model.AnalyticsRange
import com.voltlog.battery.data.model.EnergyCurrency
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.data.repository.BatteryRepository
import com.voltlog.battery.domain.AdaptiveChargeTargetAdvice
import com.voltlog.battery.domain.AppDrainCorrelator
import com.voltlog.battery.domain.AppDrainStat
import com.voltlog.battery.domain.BatteryAnalyticsEngine
import com.voltlog.battery.domain.BatteryAnalyticsSummary
import com.voltlog.battery.domain.BatteryDiagnosticReportGenerator
import com.voltlog.battery.domain.BatteryHealthEstimator
import com.voltlog.battery.domain.BatteryHealthReport
import com.voltlog.battery.domain.BatteryInsight
import com.voltlog.battery.domain.BatteryInsightEngine
import com.voltlog.battery.domain.BatteryLongevityCoach
import com.voltlog.battery.domain.BatteryOptimizationAdvisor
import com.voltlog.battery.domain.BatteryOptimizationPlan
import com.voltlog.battery.domain.BatteryRulForecast
import com.voltlog.battery.domain.BatteryRulForecaster
import com.voltlog.battery.domain.BatterySafetyShieldAnalyzer
import com.voltlog.battery.domain.BatterySafetyShieldReport
import com.voltlog.battery.domain.BatterySwellingEvaluator
import com.voltlog.battery.domain.CalendarAgingAnalyzer
import com.voltlog.battery.domain.CalendarAgingReport
import com.voltlog.battery.domain.ChargerSafetyAnalyzer
import com.voltlog.battery.domain.ChargerSafetyReport
import com.voltlog.battery.domain.ChargingEfficiencyAndCarbonAnalyzer
import com.voltlog.battery.domain.ChargingEfficiencyReport
import com.voltlog.battery.domain.ChargingSourceComparator
import com.voltlog.battery.domain.ChargingSourceComparison
import com.voltlog.battery.domain.ColdShutdownAndPeukertAnalyzer
import com.voltlog.battery.domain.ColdShutdownPeukertReport
import com.voltlog.battery.domain.CopperDissolutionGuard
import com.voltlog.battery.domain.CopperDissolutionReport
import com.voltlog.battery.domain.DailyBatteryStatsCalculator
import com.voltlog.battery.domain.DiagnosticReportInput
import com.voltlog.battery.domain.DifferentialVoltageAnalyzer
import com.voltlog.battery.domain.DifferentialVoltageReport
import com.voltlog.battery.domain.DisplayPowerAnalyzer
import com.voltlog.battery.domain.DisplayPowerReport
import com.voltlog.battery.domain.DozeEfficiencyAnalyzer
import com.voltlog.battery.domain.DozeEfficiencyReport
import com.voltlog.battery.domain.DrainAnomalyDetector
import com.voltlog.battery.domain.DrainAnomalyReport
import com.voltlog.battery.domain.EnergyCostCalculator
import com.voltlog.battery.domain.EnergyCostSummary
import com.voltlog.battery.domain.HourlyDrainHeatmap
import com.voltlog.battery.domain.HourlyDrainHeatmapAnalyzer
import com.voltlog.battery.domain.IncrementalCapacityAnalyzer
import com.voltlog.battery.domain.IncrementalCapacityReport
import com.voltlog.battery.domain.InternalResistanceEstimate
import com.voltlog.battery.domain.InternalResistanceEstimator
import com.voltlog.battery.domain.LongitudinalTrendAnalyzer
import com.voltlog.battery.domain.LongitudinalTrendReport
import com.voltlog.battery.domain.LongevityCoachReport
import com.voltlog.battery.domain.MicroShortDetector
import com.voltlog.battery.domain.MicroShortReport
import com.voltlog.battery.domain.NetworkDrainAnalyzer
import com.voltlog.battery.domain.NetworkDrainComparison
import com.voltlog.battery.domain.OvernightScorecard
import com.voltlog.battery.domain.OvernightStandbyEvaluator
import com.voltlog.battery.domain.PowerSaveRoiAnalyzer
import com.voltlog.battery.domain.PowerSaveRoiReport
import com.voltlog.battery.domain.PowerSpikeDetector
import com.voltlog.battery.domain.SinceLastChargeCalculator
import com.voltlog.battery.domain.SmartChargeTargetAdvisor
import com.voltlog.battery.domain.SocWindowAnalyzer
import com.voltlog.battery.domain.SocWindowReport
import com.voltlog.battery.domain.SwellingAssessment
import com.voltlog.battery.domain.SwellingChecklistInput
import com.voltlog.battery.domain.TempCompensatedResistanceAnalyzer
import com.voltlog.battery.domain.TempCompensatedResistanceReport
import com.voltlog.battery.domain.ThermalExposureAnalyzer
import com.voltlog.battery.domain.ThermalExposureReport
import com.voltlog.battery.domain.ThermalTrapAnalyzer
import com.voltlog.battery.domain.ThermalTrapReport
import com.voltlog.battery.domain.TrickleSoakAnalyzer
import com.voltlog.battery.domain.TrickleSoakReport
import com.voltlog.battery.domain.UsbSecurityAuditReport
import com.voltlog.battery.domain.UsbSecurityGuard
import com.voltlog.battery.domain.VoltageHysteresisAnalyzer
import com.voltlog.battery.domain.VoltageHysteresisReport
import com.voltlog.battery.domain.VoltageProfileAnalyzer
import com.voltlog.battery.domain.VoltageProfileReport
import com.voltlog.battery.domain.WeeklyBatteryBreakdown
import com.voltlog.battery.monitor.AppUsageReader
import com.voltlog.battery.monitor.PrivacySecurityAuditReport
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.dashboard.ReportCardShareEvent
import com.voltlog.battery.ui.share.BatteryReportCardRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppDrainUiItem(
    val appName: String,
    val stat: AppDrainStat
)

data class AnalyticsUiState(
    val selectedCategory: AnalyticsCategory = AnalyticsCategory.OVERVIEW,
    val selectedRange: AnalyticsRange = AnalyticsRange.HOURS_24,
    val summary: BatteryAnalyticsSummary? = null,
    val samples: List<BatterySampleEntity> = emptyList(),
    val showWattsInChart: Boolean = false,
    val designCapacityMah: Int = 5000,
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
    val energyCurrency: EnergyCurrency = EnergyCurrency.EUR,
    val healthReport: BatteryHealthReport? = null,
    val longevityCoach: LongevityCoachReport? = null,
    val overnightScorecard: OvernightScorecard? = null,
    val hasUsageAccess: Boolean = false,
    val appDrainItems: List<AppDrainUiItem> = emptyList(),
    val networkDrainComparison: NetworkDrainComparison? = null,
    val thermalExposure: ThermalExposureReport? = null,
    val internalResistance: InternalResistanceEstimate? = null,
    val weeklyBreakdown: WeeklyBatteryBreakdown? = null,
    val energyCost: EnergyCostSummary? = null,
    val insights: List<BatteryInsight> = emptyList(),
    // v3.0 Super-Pro Analytics Lab outputs
    val rulForecast: BatteryRulForecast? = null,
    val calendarAging: CalendarAgingReport? = null,
    val socWindow: SocWindowReport? = null,
    val voltageProfile: VoltageProfileReport? = null,
    val icaReport: IncrementalCapacityReport? = null,
    val chargingSources: ChargingSourceComparison? = null,
    val trickleSoak: TrickleSoakReport? = null,
    val hourlyHeatmap: HourlyDrainHeatmap? = null,
    val displayPower: DisplayPowerReport? = null,
    val dozeReport: DozeEfficiencyReport? = null,
    val powerSaveRoi: PowerSaveRoiReport? = null,
    val optimizationPlan: BatteryOptimizationPlan? = null,
    // v4.0 Safety, Security & Super-Top Science Lab outputs
    val safetyShield: BatterySafetyShieldReport? = null,
    val microShort: MicroShortReport? = null,
    val chargerSafety: ChargerSafetyReport? = null,
    val usbSecurity: UsbSecurityAuditReport? = null,
    val copperGuard: CopperDissolutionReport? = null,
    val thermalTrap: ThermalTrapReport? = null,
    val swellingAssessment: SwellingAssessment? = null,
    val swellingChecklist: SwellingChecklistInput = SwellingChecklistInput(),
    val privacyAudit: PrivacySecurityAuditReport? = null,
    val dvDqReport: DifferentialVoltageReport? = null,
    val tempCompResistance: TempCompensatedResistanceReport? = null,
    val hysteresisReport: VoltageHysteresisReport? = null,
    val coldShutdown: ColdShutdownPeukertReport? = null,
    val weeklyTrend: LongitudinalTrendReport? = null,
    val drainAnomalies: DrainAnomalyReport? = null,
    val adaptiveChargeAdvice: AdaptiveChargeTargetAdvice? = null,
    val chargingEfficiency: ChargingEfficiencyReport? = null
)

private data class RangeBundle(
    val range: AnalyticsRange,
    val summary: BatteryAnalyticsSummary,
    val samples: List<BatterySampleEntity>,
    val sessions: List<BatterySessionEntity>,
    val designCapacityMah: Int,
    val energyCost: EnergyCostSummary,
    val chargingSources: ChargingSourceComparison,
    val trickleSoak: TrickleSoakReport,
    val chargingEfficiency: ChargingEfficiencyReport,
    val drainAnomalies: DrainAnomalyReport
)

private data class SampleLabBundle(
    val hasUsageAccess: Boolean,
    val appDrainItems: List<AppDrainUiItem>,
    val networkDrainComparison: NetworkDrainComparison,
    val thermalExposure: ThermalExposureReport,
    val internalResistance: InternalResistanceEstimate?,
    val calendarAging: CalendarAgingReport,
    val socWindow: SocWindowReport,
    val voltageProfile: VoltageProfileReport,
    val icaReport: IncrementalCapacityReport,
    val hourlyHeatmap: HourlyDrainHeatmap,
    val displayPower: DisplayPowerReport,
    val powerSaveRoi: PowerSaveRoiReport,
    val hardwareSohPercent: Int? = null,
    val chargerSafety: ChargerSafetyReport? = null,
    val copperGuard: CopperDissolutionReport? = null,
    val thermalTrap: ThermalTrapReport? = null,
    val dvDqReport: DifferentialVoltageReport? = null,
    val tempCompResistance: TempCompensatedResistanceReport? = null,
    val hysteresisReport: VoltageHysteresisReport? = null
)

private data class LiveUiControlsBundle(
    val category: AnalyticsCategory,
    val showWatts: Boolean,
    val checklist: SwellingChecklistInput,
    val liveReading: LiveBatteryReading?,
    val privacyAudit: PrivacySecurityAuditReport?
)

private data class GlobalHealthBundle(
    val healthReport: BatteryHealthReport,
    val longevityCoach: LongevityCoachReport,
    val overnightScorecard: OvernightScorecard?,
    val dozeReport: DozeEfficiencyReport,
    val microShort: MicroShortReport,
    val weeklyBreakdown: WeeklyBatteryBreakdown,
    val weeklyTrend: LongitudinalTrendReport,
    val recentSessions7d: List<BatterySessionEntity>
)

private data class AnalyticsPrefsSlice(
    val designCapacityMah: Int,
    val temperatureUnit: TemperatureUnit,
    val electricityPricePerKwh: Double,
    val energyCurrency: EnergyCurrency,
    val longevityGoalPercent: Int,
    val firstLaunchTimestampMs: Long,
    val redactDeviceInReports: Boolean
)

@OptIn(ExperimentalCoroutinesApi::class)
class AnalyticsViewModel(
    private val batteryRepository: BatteryRepository,
    private val settingsRepository: SettingsRepository,
    private val appUsageReader: AppUsageReader
) : ViewModel() {

    private val selectedCategory = MutableStateFlow(AnalyticsCategory.OVERVIEW)
    private val selectedRange = MutableStateFlow(AnalyticsRange.HOURS_24)
    private val showWattsInChart = MutableStateFlow(false)
    private val manualRefreshTick = MutableStateFlow(0L)
    private val swellingChecklistState = MutableStateFlow(SwellingChecklistInput())

    @Volatile
    private var cachedPrivacyAudit: Pair<Long, PrivacySecurityAuditReport>? = null

    private val _shareEvents = MutableSharedFlow<ReportCardShareEvent>(extraBufferCapacity = 1)
    val shareEvents: SharedFlow<ReportCardShareEvent> = _shareEvents.asSharedFlow()

    // Slides the left window boundary forward automatically while Analytics is visible.
    private val windowClockFlow = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(WINDOW_REFRESH_INTERVAL_MS)
        }
    }

    private val prefsSliceFlow = settingsRepository.settingsFlow
        .map {
            AnalyticsPrefsSlice(
                designCapacityMah = it.designCapacityMah,
                temperatureUnit = it.temperatureUnit,
                electricityPricePerKwh = it.electricityPricePerKwh,
                energyCurrency = it.energyCurrency,
                longevityGoalPercent = it.longevityGoalPercent,
                firstLaunchTimestampMs = it.firstLaunchTimestampMs,
                redactDeviceInReports = it.redactDeviceInReports
            )
        }
        .distinctUntilChanged()

    private val designCapacityFlow = prefsSliceFlow
        .map { it.designCapacityMah }
        .distinctUntilChanged()

    private val fourteenDaySessionsFlow = combine(
        windowClockFlow,
        manualRefreshTick
    ) { _, _ ->
        System.currentTimeMillis()
    }.flatMapLatest { nowMs ->
        // 15-day query margin covers full 14 local calendar days (This Week vs Last Week) across DST.
        val querySinceMs = nowMs - (15L * 24L * 3_600_000L)
        batteryRepository.observeSessionsSince(querySinceMs).map { sessions -> nowMs to sessions }
    }

    private val globalHealthFlow = combine(
        batteryRepository.observeChargingSessions(limit = 500),
        batteryRepository.observeRecentCompletedIdleSessions(limit = 30),
        fourteenDaySessionsFlow,
        prefsSliceFlow
    ) { chargingSessions, idleSessions, (nowMs, recentSessions14d), prefs ->
        val sevenDaysCutoff = nowMs - (8L * 24L * 3_600_000L)
        val recentSessions7d = recentSessions14d.filter { it.endTimeMs >= sevenDaysCutoff }
        val health = BatteryHealthEstimator.estimate(
            sessions = chargingSessions,
            designCapacityMah = prefs.designCapacityMah,
            nowMs = nowMs
        )
        val longevity = BatteryLongevityCoach.evaluate(
            chargingSessions = chargingSessions,
            goalCapPercent = prefs.longevityGoalPercent,
            measuredHealthPercent = health.healthPercent,
            nowMs = nowMs
        )
        val overnight = OvernightStandbyEvaluator.findLatestScorecard(
            sessions = idleSessions,
            designCapacityMah = prefs.designCapacityMah
        )
        val dozeReport = DozeEfficiencyAnalyzer.analyze(
            idleSessions = idleSessions,
            designCapacityMah = prefs.designCapacityMah
        )
        val microShort = MicroShortDetector.analyze(
            idleSessions = idleSessions,
            designCapacityMah = prefs.designCapacityMah
        )
        val weekly = DailyBatteryStatsCalculator.compute(
            sessions = recentSessions7d,
            dayCount = 7,
            nowMs = nowMs
        )
        val weeklyTrend = LongitudinalTrendAnalyzer.analyze(
            sessions14d = recentSessions14d,
            designCapacityMah = prefs.designCapacityMah,
            nowMs = nowMs
        )
        GlobalHealthBundle(
            healthReport = health,
            longevityCoach = longevity,
            overnightScorecard = overnight,
            dozeReport = dozeReport,
            microShort = microShort,
            weeklyBreakdown = weekly,
            weeklyTrend = weeklyTrend,
            recentSessions7d = recentSessions7d
        )
    }.flowOn(Dispatchers.Default)

    private val windowSpecFlow = combine(
        selectedRange,
        windowClockFlow,
        manualRefreshTick
    ) { range, _, _ ->
        range to System.currentTimeMillis()
    }

    private val rangeDataFlow = windowSpecFlow.flatMapLatest { (range, nowMs) ->
        val sinceMs = nowMs - range.durationMs
        combine(
            batteryRepository.observeSessionsSince(sinceMs),
            batteryRepository.observeChartSamplesSince(sinceMs),
            prefsSliceFlow
        ) { sessions, samples, prefs ->
            val summary = BatteryAnalyticsEngine.summarizeSessions(
                sessions = sessions,
                designCapacityMah = prefs.designCapacityMah,
                windowStartMs = sinceMs
            )
            val energyCost = EnergyCostCalculator.compute(
                sessions = sessions,
                designCapacityMah = prefs.designCapacityMah,
                pricePerKwh = prefs.electricityPricePerKwh,
                windowStartMs = sinceMs,
                windowEndMs = nowMs,
                dataStartMs = prefs.firstLaunchTimestampMs.takeIf { it > 0L }
            )
            val chargingSources = ChargingSourceComparator.compare(sessions)
            val trickleSoak = TrickleSoakAnalyzer.analyze(sessions)
            val windowDays = (range.hours / 24.0).coerceAtLeast(1.0)
            val chargingEfficiency = ChargingEfficiencyAndCarbonAnalyzer.analyze(
                sessions = sessions,
                designCapacityMah = prefs.designCapacityMah,
                windowDays = windowDays
            )
            val drainAnomalies = DrainAnomalyDetector.detect(
                sessions = sessions,
                designCapacityMah = prefs.designCapacityMah
            )
            RangeBundle(
                range = range,
                summary = summary,
                samples = samples,
                sessions = sessions,
                designCapacityMah = prefs.designCapacityMah,
                energyCost = energyCost,
                chargingSources = chargingSources,
                trickleSoak = trickleSoak,
                chargingEfficiency = chargingEfficiency,
                drainAnomalies = drainAnomalies
            )
        }
    }.flowOn(Dispatchers.Default)

    // Decoupled from per-sample Room emissions so UsageStatsManager IPC + sample analytics
    // refresh on range change, 60s tick, or ON_RESUME on Dispatchers.IO.
    private val sampleLabFlow = combine(
        windowSpecFlow,
        designCapacityFlow
    ) { (range, nowMs), designCapacityMah ->
        Triple(range, nowMs, designCapacityMah)
    }.flatMapLatest { (range, nowMs, designCapacityMah) ->
        flow {
            val sinceMs = nowMs - range.durationMs
            val usageGranted = appUsageReader.hasUsageAccess()
            val items = if (usageGranted) {
                computeAppDrainItems(
                    sinceMs = sinceMs,
                    nowMs = nowMs,
                    designCapacityMah = designCapacityMah
                )
            } else {
                emptyList()
            }
            val networkComparison = computeNetworkComparison(
                sinceMs = sinceMs,
                designCapacityMah = designCapacityMah
            )
            val labResults = computeSampleLabMetrics(
                sinceMs = sinceMs,
                designCapacityMah = designCapacityMah
            )
            val hardwareSoh = withContext(Dispatchers.IO) {
                runCatching { batteryRepository.readPrivilegedBatteryInfo().stateOfHealthPercent }.getOrNull()
            }
            emit(
                labResults.copy(
                    hasUsageAccess = usageGranted,
                    appDrainItems = items,
                    networkDrainComparison = networkComparison,
                    hardwareSohPercent = hardwareSoh
                )
            )
        }
    }

    // Run PRAGMA quick_check once on ViewModel start and throttle re-checks to >=10 min
    // so large SQLite databases are never repeatedly full-scanned on 60s ticks or range toggles.
    private val privacyAuditFlow = manualRefreshTick.flatMapLatest {
        flow {
            val now = System.currentTimeMillis()
            val cached = cachedPrivacyAudit
            if (cached != null && now - cached.first < PRIVACY_AUDIT_CACHE_MS) {
                emit(cached.second)
                return@flow
            }
            val fresh = runCatching { batteryRepository.runPrivacySecurityAudit() }.getOrNull()
            if (fresh != null) {
                cachedPrivacyAudit = now to fresh
            }
            emit(fresh ?: cached?.second)
        }
    }

    // Observe safety-relevant live telemetry shifts so Safety Shield, USB Security, Cold Shutdown,
    // and Hot-Charging Cooling Break cards react immediately without re-querying Room.
    private val liveSafetySliceFlow = batteryRepository.liveReading
        .distinctUntilChanged { old, new ->
            old?.levelPercent == new?.levelPercent &&
                old?.plugType == new?.plugType &&
                old?.mode == new?.mode &&
                old?.health == new?.health &&
                (old?.temperatureTenthsC ?: 0) / 5 == (new?.temperatureTenthsC ?: 0) / 5 &&
                (old?.voltageMv ?: 0) / 25 == (new?.voltageMv ?: 0) / 25 &&
                old?.usbConnectedHostOrDeviceCount == new?.usbConnectedHostOrDeviceCount &&
                old?.externalHidInputCount == new?.externalHidInputCount
        }

    private val uiFilterFlow = combine(
        selectedCategory,
        showWattsInChart,
        swellingChecklistState,
        liveSafetySliceFlow,
        privacyAuditFlow
    ) { cat, watts, checklist, live, privacyAudit ->
        LiveUiControlsBundle(
            category = cat,
            showWatts = watts,
            checklist = checklist,
            liveReading = live,
            privacyAudit = privacyAudit
        )
    }

    val uiState: StateFlow<AnalyticsUiState> = combine(
        rangeDataFlow,
        globalHealthFlow,
        sampleLabFlow,
        uiFilterFlow,
        prefsSliceFlow
    ) { rangeBundle, globalBundle, labBundle, controls, prefs ->
        val category = controls.category
        val showWatts = controls.showWatts
        val checklist = controls.checklist
        val insights = BatteryInsightEngine.analyze(
            sessions = globalBundle.recentSessions7d,
            designCapacityMah = prefs.designCapacityMah,
            overnightScorecard = globalBundle.overnightScorecard,
            thermalReport = labBundle.thermalExposure
        )
        val live = controls.liveReading ?: batteryRepository.liveReading.value
        val liveBuffer = batteryRepository.liveBuffer.value
        val liveChargerSafety = labBundle.chargerSafety?.let { cs ->
            val liveBad = ChargerSafetyAnalyzer.isLiveBufferUnstable(liveBuffer)
            if (liveBad != cs.isLiveUnstable) cs.copy(isLiveUnstable = liveBad) else cs
        }
        val rulForecast = BatteryRulForecaster.forecast(
            healthReport = globalBundle.healthReport,
            hardwareCycleCount = live?.cycleCount,
            hardwareSohPercent = labBundle.hardwareSohPercent,
            internalResistance = labBundle.internalResistance,
            longevityReport = globalBundle.longevityCoach
        )
        val usbSecurity = UsbSecurityGuard.auditHistory(
            liveReading = live,
            sessions = rangeBundle.sessions
        )
        val swelling = BatterySwellingEvaluator.evaluate(
            liveHealthState = live?.health,
            internalResistanceMilliohms = labBundle.tempCompResistance?.compensated25CMilliohms
                ?: labBundle.internalResistance?.medianMilliohms,
            measuredHealthPercent = globalBundle.healthReport.healthPercent,
            thermalExposure = labBundle.thermalExposure,
            microShort = globalBundle.microShort,
            checklist = checklist
        )
        val liveVelocity = PowerSpikeDetector.analyze(liveBuffer)
        val safetyShield = BatterySafetyShieldAnalyzer.evaluate(
            liveReading = live,
            thermalExposure = labBundle.thermalExposure,
            thermalVelocity = liveVelocity,
            microShort = globalBundle.microShort,
            chargerSafety = liveChargerSafety,
            usbAudit = usbSecurity,
            copperGuard = labBundle.copperGuard,
            thermalTrap = labBundle.thermalTrap,
            swelling = swelling
        )
        val coldShutdown = ColdShutdownAndPeukertAnalyzer.analyze(
            liveReading = live,
            designCapacityMah = prefs.designCapacityMah,
            r25Milliohms = labBundle.tempCompResistance?.compensated25CMilliohms
                ?: labBundle.internalResistance?.medianMilliohms,
            avgActiveDischargeMa = rangeBundle.summary.discharge.weightedAvgCurrentMa
        )
        val adaptiveChargeAdvice = SmartChargeTargetAdvisor.advise(
            weeklyBreakdown = globalBundle.weeklyBreakdown,
            measuredHealthPercent = globalBundle.healthReport.healthPercent,
            liveReading = live
        )
        val optimizationPlan = BatteryOptimizationAdvisor.buildPlan(
            longevityCoach = globalBundle.longevityCoach,
            thermalExposure = labBundle.thermalExposure,
            calendarAging = labBundle.calendarAging,
            socWindow = labBundle.socWindow,
            trickleSoak = rangeBundle.trickleSoak,
            chargingSources = rangeBundle.chargingSources,
            networkComparison = labBundle.networkDrainComparison,
            displayPower = labBundle.displayPower,
            dozeReport = globalBundle.dozeReport,
            powerSaveRoi = labBundle.powerSaveRoi,
            voltageProfile = labBundle.voltageProfile,
            chargerSafety = liveChargerSafety,
            copperGuard = labBundle.copperGuard,
            microShort = globalBundle.microShort,
            thermalTrap = labBundle.thermalTrap
        )
        AnalyticsUiState(
            selectedCategory = category,
            selectedRange = rangeBundle.range,
            summary = rangeBundle.summary,
            samples = rangeBundle.samples,
            showWattsInChart = showWatts,
            designCapacityMah = rangeBundle.designCapacityMah,
            temperatureUnit = prefs.temperatureUnit,
            energyCurrency = prefs.energyCurrency,
            healthReport = globalBundle.healthReport,
            longevityCoach = globalBundle.longevityCoach,
            overnightScorecard = globalBundle.overnightScorecard,
            hasUsageAccess = labBundle.hasUsageAccess,
            appDrainItems = labBundle.appDrainItems,
            networkDrainComparison = labBundle.networkDrainComparison,
            thermalExposure = labBundle.thermalExposure,
            internalResistance = labBundle.internalResistance,
            weeklyBreakdown = globalBundle.weeklyBreakdown,
            energyCost = rangeBundle.energyCost,
            insights = insights,
            rulForecast = rulForecast,
            calendarAging = labBundle.calendarAging,
            socWindow = labBundle.socWindow,
            voltageProfile = labBundle.voltageProfile,
            icaReport = labBundle.icaReport,
            chargingSources = rangeBundle.chargingSources,
            trickleSoak = rangeBundle.trickleSoak,
            hourlyHeatmap = labBundle.hourlyHeatmap,
            displayPower = labBundle.displayPower,
            dozeReport = globalBundle.dozeReport,
            powerSaveRoi = labBundle.powerSaveRoi,
            optimizationPlan = optimizationPlan,
            safetyShield = safetyShield,
            microShort = globalBundle.microShort,
            chargerSafety = liveChargerSafety,
            usbSecurity = usbSecurity,
            copperGuard = labBundle.copperGuard,
            thermalTrap = labBundle.thermalTrap,
            swellingAssessment = swelling,
            swellingChecklist = checklist,
            privacyAudit = controls.privacyAudit,
            dvDqReport = labBundle.dvDqReport,
            tempCompResistance = labBundle.tempCompResistance,
            hysteresisReport = labBundle.hysteresisReport,
            coldShutdown = coldShutdown,
            weeklyTrend = globalBundle.weeklyTrend,
            drainAnomalies = rangeBundle.drainAnomalies,
            adaptiveChargeAdvice = adaptiveChargeAdvice,
            chargingEfficiency = rangeBundle.chargingEfficiency
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AnalyticsUiState()
    )

    private suspend fun computeSampleLabMetrics(
        sinceMs: Long,
        designCapacityMah: Int
    ): SampleLabBundle = withContext(Dispatchers.IO) {
        try {
            val windowSamples = batteryRepository.getSamplesWindowChronological(
                sinceMs = sinceMs,
                limit = MAX_ANALYTICS_SAMPLES
            )
            val windowSessions = batteryRepository.observeSessionsSince(sinceMs).first()
            val thermal = ThermalExposureAnalyzer.analyze(windowSamples)
            val resistance = InternalResistanceEstimator.estimate(windowSamples)
            val calendarAging = CalendarAgingAnalyzer.analyze(windowSamples)
            val socWindow = SocWindowAnalyzer.analyze(windowSamples, windowSessions)
            val voltageProfile = VoltageProfileAnalyzer.analyze(windowSamples, resistance?.medianMilliohms)
            val icaReport = IncrementalCapacityAnalyzer.analyze(windowSamples, windowSessions)
            val hourlyHeatmap = HourlyDrainHeatmapAnalyzer.analyze(windowSamples)
            val displayPower = DisplayPowerAnalyzer.analyze(windowSamples, designCapacityMah)
            val powerSaveRoi = PowerSaveRoiAnalyzer.analyze(windowSamples, designCapacityMah)
            val chargerSafety = ChargerSafetyAnalyzer.analyze(
                samples = windowSamples,
                sessions = windowSessions,
                liveBuffer = batteryRepository.liveBuffer.value
            )
            val copperGuard = CopperDissolutionGuard.analyze(windowSamples, windowSessions)
            val tempCompResistance = TempCompensatedResistanceAnalyzer.analyze(windowSamples)
            val effectiveRi = tempCompResistance.compensated25CMilliohms ?: resistance?.medianMilliohms
            val thermalTrap = ThermalTrapAnalyzer.analyze(windowSamples, effectiveRi)
            val dvDqReport = DifferentialVoltageAnalyzer.analyze(
                samples = windowSamples,
                designCapacityMah = designCapacityMah,
                internalResistanceMilliohms = effectiveRi,
                calendarAging = calendarAging,
                socWindow = socWindow
            )
            val hysteresisReport = VoltageHysteresisAnalyzer.analyze(windowSamples, effectiveRi)
            SampleLabBundle(
                hasUsageAccess = false,
                appDrainItems = emptyList(),
                networkDrainComparison = NetworkDrainAnalyzer.analyze(emptyList(), designCapacityMah),
                thermalExposure = thermal,
                internalResistance = resistance,
                calendarAging = calendarAging,
                socWindow = socWindow,
                voltageProfile = voltageProfile,
                icaReport = icaReport,
                hourlyHeatmap = hourlyHeatmap,
                displayPower = displayPower,
                powerSaveRoi = powerSaveRoi,
                chargerSafety = chargerSafety,
                copperGuard = copperGuard,
                thermalTrap = thermalTrap,
                dvDqReport = dvDqReport,
                tempCompResistance = tempCompResistance,
                hysteresisReport = hysteresisReport
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            SampleLabBundle(
                hasUsageAccess = false,
                appDrainItems = emptyList(),
                networkDrainComparison = NetworkDrainAnalyzer.analyze(emptyList(), designCapacityMah),
                thermalExposure = ThermalExposureAnalyzer.analyze(emptyList()),
                internalResistance = null,
                calendarAging = CalendarAgingAnalyzer.analyze(emptyList()),
                socWindow = SocWindowAnalyzer.analyze(emptyList(), emptyList()),
                voltageProfile = VoltageProfileAnalyzer.analyze(emptyList()),
                icaReport = IncrementalCapacityAnalyzer.analyze(emptyList()),
                hourlyHeatmap = HourlyDrainHeatmapAnalyzer.analyze(emptyList()),
                displayPower = DisplayPowerAnalyzer.analyze(emptyList(), designCapacityMah),
                powerSaveRoi = PowerSaveRoiAnalyzer.analyze(emptyList(), designCapacityMah)
            )
        }
    }

    private suspend fun computeNetworkComparison(
        sinceMs: Long,
        designCapacityMah: Int
    ): NetworkDrainComparison = withContext(Dispatchers.IO) {
        try {
            val samples = batteryRepository.getNetworkDischargeSamplesSince(
                sinceMs = sinceMs,
                limit = MAX_NETWORK_SAMPLES
            )
            NetworkDrainAnalyzer.analyze(
                samples = samples,
                designCapacityMah = designCapacityMah
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            NetworkDrainAnalyzer.analyze(emptyList(), designCapacityMah)
        }
    }

    private suspend fun computeAppDrainItems(
        sinceMs: Long,
        nowMs: Long,
        designCapacityMah: Int
    ): List<AppDrainUiItem> = withContext(Dispatchers.IO) {
        try {
            val events = appUsageReader.queryUsageEvents(sinceMs, nowMs)
            if (events.isEmpty()) return@withContext emptyList()
            val dischargeSamples = batteryRepository.getRecentActiveDischargeSamplesSince(
                sinceMs = sinceMs,
                limit = MAX_APP_DRAIN_SAMPLES
            )
            if (dischargeSamples.isEmpty()) return@withContext emptyList()
            val correlated = AppDrainCorrelator.correlate(
                events = events,
                samples = dischargeSamples,
                designCapacityMah = designCapacityMah,
                windowStartMs = sinceMs,
                windowEndMs = nowMs
            )
            correlated.take(MAX_APP_DRAIN_ITEMS).map { stat ->
                AppDrainUiItem(
                    appName = appUsageReader.resolveAppLabel(stat.packageName),
                    stat = stat
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun selectCategory(category: AnalyticsCategory) {
        selectedCategory.value = category
    }

    fun selectRange(range: AnalyticsRange) {
        selectedRange.value = range
    }

    fun setShowWatts(showWatts: Boolean) {
        showWattsInChart.value = showWatts
    }

    fun refreshWindow() {
        manualRefreshTick.value = System.currentTimeMillis()
    }

    fun updateSwellingChecklist(transform: (SwellingChecklistInput) -> SwellingChecklistInput) {
        swellingChecklistState.value = transform(swellingChecklistState.value)
    }

    fun createUsageAccessIntent() = appUsageReader.createUsageAccessSettingsIntent()

    fun shareDiagnosticReport(context: Context) {
        viewModelScope.launch {
            try {
                val state = uiState.value
                val live = batteryRepository.liveReading.value
                val settings = settingsRepository.getCurrentSettings()
                val reportText = withContext(Dispatchers.Default) {
                    BatteryDiagnosticReportGenerator.generateMarkdown(
                        DiagnosticReportInput(
                            deviceName = FormatUtils.formatDeviceName(Build.MANUFACTURER, Build.MODEL),
                            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                            appVersion = "v${BuildConfig.VERSION_NAME}",
                            designCapacityMah = state.designCapacityMah,
                            hardwareCycleCount = live?.cycleCount,
                            healthReport = state.healthReport,
                            rulForecast = state.rulForecast,
                            internalResistance = state.internalResistance,
                            calendarAging = state.calendarAging,
                            socWindow = state.socWindow,
                            voltageProfile = state.voltageProfile,
                            icaReport = state.icaReport,
                            thermalExposure = state.thermalExposure,
                            trickleSoak = state.trickleSoak,
                            chargingSources = state.chargingSources,
                            networkComparison = state.networkDrainComparison,
                            displayPower = state.displayPower,
                            dozeReport = state.dozeReport,
                            powerSaveRoi = state.powerSaveRoi,
                            hourlyHeatmap = state.hourlyHeatmap,
                            optimizationPlan = state.optimizationPlan,
                            safetyShield = state.safetyShield,
                            microShort = state.microShort,
                            chargerSafety = state.chargerSafety,
                            usbSecurity = state.usbSecurity,
                            copperGuard = state.copperGuard,
                            thermalTrap = state.thermalTrap,
                            dvDqReport = state.dvDqReport,
                            tempCompResistance = state.tempCompResistance,
                            hysteresisReport = state.hysteresisReport,
                            coldShutdown = state.coldShutdown,
                            weeklyTrend = state.weeklyTrend,
                            chargingEfficiency = state.chargingEfficiency,
                            redactDeviceInfo = settings.redactDeviceInReports
                        )
                    )
                }
                val subject = context.getString(R.string.diagnostic_report_subject)
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, subject)
                    putExtra(Intent.EXTRA_TEXT, reportText)
                }
                val chooser = Intent.createChooser(shareIntent, subject)
                _shareEvents.emit(ReportCardShareEvent.LaunchShare(chooser))
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _shareEvents.emit(ReportCardShareEvent.Error(t.message ?: "Error"))
            }
        }
    }

    fun shareReportCard(context: Context) {
        viewModelScope.launch {
            try {
                val state = uiState.value
                val settings = settingsRepository.getCurrentSettings()
                val recentSessions = batteryRepository.observeSessions(limit = 1_000).first()
                val live = batteryRepository.liveReading.value
                val sinceLastCharge = SinceLastChargeCalculator.compute(
                    sessions = recentSessions,
                    resetThresholdPercent = settings.sotResetThresholdPercent,
                    manualResetTimestampMs = settings.sotManualResetTimestampMs,
                    designCapacityMah = settings.designCapacityMah,
                    liveReading = live,
                    manualResetLevelPercent = settings.sotManualResetLevelPercent
                )
                val currentNetComp = state.networkDrainComparison
                val netComp = if (currentNetComp != null && currentNetComp.buckets.isNotEmpty()) {
                    currentNetComp
                } else {
                    val sevenDaysAgo = System.currentTimeMillis() - (7L * 24L * 3_600_000L)
                    computeNetworkComparison(
                        sinceMs = sevenDaysAgo,
                        designCapacityMah = settings.designCapacityMah
                    )
                }
                val hasAnything = sinceLastCharge != null ||
                    state.overnightScorecard != null ||
                    state.healthReport?.measuredFullCapacityMah != null ||
                    netComp.buckets.isNotEmpty()
                if (!hasAnything) {
                    _shareEvents.emit(ReportCardShareEvent.NoData)
                    return@launch
                }

                val cardData = BatteryReportCardRenderer.buildData(
                    context = context,
                    sinceLastCharge = sinceLastCharge,
                    overnight = state.overnightScorecard,
                    healthReport = state.healthReport,
                    networkComparison = netComp,
                    designCapacityMah = settings.designCapacityMah,
                    hardwareCycleCount = live?.cycleCount
                )
                val file = BatteryReportCardRenderer.renderAndSavePng(context, cardData)
                val intent = BatteryReportCardRenderer.createShareIntent(context, file)
                _shareEvents.emit(ReportCardShareEvent.LaunchShare(intent))
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _shareEvents.emit(ReportCardShareEvent.Error(t.message ?: "Error"))
            }
        }
    }

    companion object {
        private const val WINDOW_REFRESH_INTERVAL_MS = 60_000L
        private const val PRIVACY_AUDIT_CACHE_MS = 10L * 60_000L
        private const val MAX_APP_DRAIN_SAMPLES = 10_000
        private const val MAX_NETWORK_SAMPLES = 12_000
        private const val MAX_ANALYTICS_SAMPLES = 15_000
        private const val MAX_APP_DRAIN_ITEMS = 10

        fun factory(container: VoltLogContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                AnalyticsViewModel(
                    batteryRepository = container.batteryRepository,
                    settingsRepository = container.settingsRepository,
                    appUsageReader = container.appUsageReader
                )
            }
        }
    }
}
