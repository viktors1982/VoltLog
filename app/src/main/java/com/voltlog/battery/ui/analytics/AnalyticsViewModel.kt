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
import com.voltlog.battery.domain.BatteryAnalyticsEngine
import com.voltlog.battery.domain.BatteryAnalyticsSummary
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn

data class AnalyticsUiState(
    val selectedRange: AnalyticsRange = AnalyticsRange.HOURS_24,
    val summary: BatteryAnalyticsSummary? = null,
    val samples: List<BatterySampleEntity> = emptyList(),
    val showWattsInChart: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
class AnalyticsViewModel(
    private val batteryRepository: BatteryRepository,
    settingsRepository: SettingsRepository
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

    private val rangeDataFlow = combine(
        selectedRange,
        windowClockFlow,
        manualRefreshTick
    ) { range, _, _ ->
        range to System.currentTimeMillis()
    }.flatMapLatest { (range, nowMs) ->
        val sinceMs = nowMs - range.durationMs
        combine(
            batteryRepository.observeSessionsSince(sinceMs),
            batteryRepository.observeChartSamplesSince(sinceMs),
            settingsRepository.settingsFlow
        ) { sessions, samples, settings ->
            val summary = BatteryAnalyticsEngine.summarizeSessions(
                sessions = sessions,
                designCapacityMah = settings.designCapacityMah,
                windowStartMs = sinceMs
            )
            Triple(range, summary, samples)
        }
    }

    val uiState: StateFlow<AnalyticsUiState> = combine(
        rangeDataFlow,
        showWattsInChart
    ) { (range, summary, samples), showWatts ->
        AnalyticsUiState(
            selectedRange = range,
            summary = summary,
            samples = samples,
            showWattsInChart = showWatts
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AnalyticsUiState()
    )

    fun selectRange(range: AnalyticsRange) {
        selectedRange.value = range
    }

    fun setShowWatts(showWatts: Boolean) {
        showWattsInChart.value = showWatts
    }

    fun refreshWindow() {
        manualRefreshTick.value = System.currentTimeMillis()
    }

    companion object {
        private const val WINDOW_REFRESH_INTERVAL_MS = 60_000L

        fun factory(container: VoltLogContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                AnalyticsViewModel(
                    batteryRepository = container.batteryRepository,
                    settingsRepository = container.settingsRepository
                )
            }
        }
    }
}
