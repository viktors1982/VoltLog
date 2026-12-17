package com.voltlog.battery.ui.analytics

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.voltlog.battery.VoltLogContainer
import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.model.AnalyticsRange
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.data.repository.BatteryRepository
import com.voltlog.battery.domain.AppDrainCorrelator
import com.voltlog.battery.domain.AppDrainStat
import com.voltlog.battery.domain.BatteryAnalyticsEngine
import com.voltlog.battery.domain.BatteryAnalyticsSummary
import com.voltlog.battery.domain.BatteryHealthEstimator
import com.voltlog.battery.domain.BatteryHealthReport
import com.voltlog.battery.domain.NetworkDrainAnalyzer
import com.voltlog.battery.domain.NetworkDrainComparison
import com.voltlog.battery.domain.OvernightScorecard
import com.voltlog.battery.domain.OvernightStandbyEvaluator
import com.voltlog.battery.domain.SinceLastChargeCalculator
import com.voltlog.battery.monitor.AppUsageReader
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppDrainUiItem(
    val appName: String,
    val stat: AppDrainStat
)

data class AnalyticsUiState(
    val selectedRange: AnalyticsRange = AnalyticsRange.HOURS_24,
    val summary: BatteryAnalyticsSummary? = null,
    val samples: List<BatterySampleEntity> = emptyList(),
    val showWattsInChart: Boolean = false,
    val designCapacityMah: Int = 5000,
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
    val healthReport: BatteryHealthReport? = null,
    val overnightScorecard: OvernightScorecard? = null,
    val hasUsageAccess: Boolean = false,
    val appDrainItems: List<AppDrainUiItem> = emptyList(),
    val networkDrainComparison: NetworkDrainComparison? = null
)

private data class RangeBundle(
    val range: AnalyticsRange,
    val summary: BatteryAnalyticsSummary,
    val samples: List<BatterySampleEntity>,
    val designCapacityMah: Int
)

private data class AppAndNetworkBundle(
    val hasUsageAccess: Boolean,
    val appDrainItems: List<AppDrainUiItem>,
    val networkDrainComparison: NetworkDrainComparison
)

private data class GlobalHealthBundle(
    val healthReport: BatteryHealthReport,
    val overnightScorecard: OvernightScorecard?
)

@OptIn(ExperimentalCoroutinesApi::class)
class AnalyticsViewModel(
    private val batteryRepository: BatteryRepository,
    private val settingsRepository: SettingsRepository,
    private val appUsageReader: AppUsageReader
) : ViewModel() {

    private val selectedRange = MutableStateFlow(AnalyticsRange.HOURS_24)
    private val showWattsInChart = MutableStateFlow(false)
    private val manualRefreshTick = MutableStateFlow(0L)

    private val _shareEvents = MutableSharedFlow<ReportCardShareEvent>(extraBufferCapacity = 1)
    val shareEvents: SharedFlow<ReportCardShareEvent> = _shareEvents.asSharedFlow()

    // Slides the left window boundary forward automatically while Analytics is visible.
    private val windowClockFlow = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(WINDOW_REFRESH_INTERVAL_MS)
        }
    }

    private val designCapacityFlow = settingsRepository.settingsFlow
        .map { it.designCapacityMah }
        .distinctUntilChanged()

    private val temperatureUnitFlow = settingsRepository.settingsFlow
        .map { it.temperatureUnit }
        .distinctUntilChanged()

    private val globalHealthFlow = combine(
        batteryRepository.observeChargingSessions(limit = 500),
        batteryRepository.observeRecentCompletedIdleSessions(limit = 20),
        designCapacityFlow
    ) { chargingSessions, idleSessions, designCapacityMah ->
        val health = BatteryHealthEstimator.estimate(
            sessions = chargingSessions,
            designCapacityMah = designCapacityMah
        )
        val overnight = OvernightStandbyEvaluator.findLatestScorecard(
            sessions = idleSessions,
            designCapacityMah = designCapacityMah
        )
        GlobalHealthBundle(
            healthReport = health,
            overnightScorecard = overnight
        )
    }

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
            designCapacityFlow
        ) { sessions, samples, designCapacityMah ->
            val summary = BatteryAnalyticsEngine.summarizeSessions(
                sessions = sessions,
                designCapacityMah = designCapacityMah,
                windowStartMs = sinceMs
            )
            RangeBundle(
                range = range,
                summary = summary,
                samples = samples,
                designCapacityMah = designCapacityMah
            )
        }
    }

    // Decoupled from per-sample Room emissions so UsageStatsManager IPC + 10k-sample correlation
    // and Wi-Fi/5G/4G radio aggregation refresh on range change, 60s window advance, or ON_RESUME.
    private val appAndNetworkFlow = combine(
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
            emit(
                AppAndNetworkBundle(
                    hasUsageAccess = usageGranted,
                    appDrainItems = items,
                    networkDrainComparison = networkComparison
                )
            )
        }
    }

    val uiState: StateFlow<AnalyticsUiState> = combine(
        rangeDataFlow,
        globalHealthFlow,
        appAndNetworkFlow,
        showWattsInChart,
        temperatureUnitFlow
    ) { rangeBundle, globalBundle, appNetBundle, showWatts, tempUnit ->
        AnalyticsUiState(
            selectedRange = rangeBundle.range,
            summary = rangeBundle.summary,
            samples = rangeBundle.samples,
            showWattsInChart = showWatts,
            designCapacityMah = rangeBundle.designCapacityMah,
            temperatureUnit = tempUnit,
            healthReport = globalBundle.healthReport,
            overnightScorecard = globalBundle.overnightScorecard,
            hasUsageAccess = appNetBundle.hasUsageAccess,
            appDrainItems = appNetBundle.appDrainItems,
            networkDrainComparison = appNetBundle.networkDrainComparison
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AnalyticsUiState()
    )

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

    fun selectRange(range: AnalyticsRange) {
        selectedRange.value = range
    }

    fun setShowWatts(showWatts: Boolean) {
        showWattsInChart.value = showWatts
    }

    fun refreshWindow() {
        manualRefreshTick.value = System.currentTimeMillis()
    }

    fun createUsageAccessIntent() = appUsageReader.createUsageAccessSettingsIntent()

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
        private const val MAX_APP_DRAIN_SAMPLES = 10_000
        private const val MAX_NETWORK_SAMPLES = 12_000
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
