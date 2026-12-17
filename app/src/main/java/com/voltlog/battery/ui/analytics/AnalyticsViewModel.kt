package com.voltlog.battery.ui.analytics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.voltlog.battery.VoltLogContainer
import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.model.AnalyticsRange
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.data.repository.BatteryRepository
import com.voltlog.battery.domain.AppDrainCorrelator
import com.voltlog.battery.domain.AppDrainStat
import com.voltlog.battery.domain.BatteryAnalyticsEngine
import com.voltlog.battery.domain.BatteryAnalyticsSummary
import com.voltlog.battery.domain.BatteryHealthEstimator
import com.voltlog.battery.domain.BatteryHealthReport
import com.voltlog.battery.domain.OvernightScorecard
import com.voltlog.battery.domain.OvernightStandbyEvaluator
import com.voltlog.battery.monitor.AppUsageReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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
    val healthReport: BatteryHealthReport? = null,
    val overnightScorecard: OvernightScorecard? = null,
    val hasUsageAccess: Boolean = false,
    val appDrainItems: List<AppDrainUiItem> = emptyList()
)

private data class RangeBundle(
    val range: AnalyticsRange,
    val summary: BatteryAnalyticsSummary,
    val samples: List<BatterySampleEntity>,
    val designCapacityMah: Int
)

private data class AppDrainBundle(
    val hasUsageAccess: Boolean,
    val appDrainItems: List<AppDrainUiItem>
)

private data class GlobalHealthBundle(
    val healthReport: BatteryHealthReport,
    val overnightScorecard: OvernightScorecard?
)

@OptIn(ExperimentalCoroutinesApi::class)
class AnalyticsViewModel(
    private val batteryRepository: BatteryRepository,
    settingsRepository: SettingsRepository,
    private val appUsageReader: AppUsageReader
) : ViewModel() {

    private val selectedRange = MutableStateFlow(AnalyticsRange.HOURS_24)
    private val showWattsInChart = MutableStateFlow(false)
    private val manualRefreshTick = MutableStateFlow(0L)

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
    // only refreshes on range selection, 60s window advance, ON_RESUME, or design capacity change.
    private val appDrainFlow = combine(
        windowSpecFlow,
        designCapacityFlow
    ) { (range, nowMs), designCapacityMah ->
        Triple(range, nowMs, designCapacityMah)
    }.flatMapLatest { (range, nowMs, designCapacityMah) ->
        flow {
            val usageGranted = appUsageReader.hasUsageAccess()
            val items = if (usageGranted) {
                computeAppDrainItems(
                    sinceMs = nowMs - range.durationMs,
                    nowMs = nowMs,
                    designCapacityMah = designCapacityMah
                )
            } else {
                emptyList()
            }
            emit(
                AppDrainBundle(
                    hasUsageAccess = usageGranted,
                    appDrainItems = items
                )
            )
        }
    }

    val uiState: StateFlow<AnalyticsUiState> = combine(
        rangeDataFlow,
        globalHealthFlow,
        appDrainFlow,
        showWattsInChart
    ) { rangeBundle, globalBundle, appDrainBundle, showWatts ->
        AnalyticsUiState(
            selectedRange = rangeBundle.range,
            summary = rangeBundle.summary,
            samples = rangeBundle.samples,
            showWattsInChart = showWatts,
            designCapacityMah = rangeBundle.designCapacityMah,
            healthReport = globalBundle.healthReport,
            overnightScorecard = globalBundle.overnightScorecard,
            hasUsageAccess = appDrainBundle.hasUsageAccess,
            appDrainItems = appDrainBundle.appDrainItems
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AnalyticsUiState()
    )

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

    companion object {
        private const val WINDOW_REFRESH_INTERVAL_MS = 60_000L
        private const val MAX_APP_DRAIN_SAMPLES = 10_000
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
