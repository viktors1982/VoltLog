package com.voltlog.battery.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.voltlog.battery.VoltLogContainer
import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.data.repository.BatteryRepository
import com.voltlog.battery.domain.BatteryAnalyticsEngine
import com.voltlog.battery.domain.SessionComputedMetrics
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SessionListItem(
    val session: BatterySessionEntity,
    val metrics: SessionComputedMetrics
)

data class SessionsUiState(
    val selectedFilter: SessionMode? = null,
    val items: List<SessionListItem> = emptyList(),
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS
)

data class SessionDetailUiState(
    val isLoaded: Boolean = false,
    val session: BatterySessionEntity? = null,
    val metrics: SessionComputedMetrics? = null,
    val chartSamples: List<BatterySampleEntity> = emptyList(),
    val recentSamples: List<BatterySampleEntity> = emptyList(),
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS
)

class SessionsViewModel(
    private val batteryRepository: BatteryRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val selectedFilter = MutableStateFlow<SessionMode?>(null)

    val uiState: StateFlow<SessionsUiState> = combine(
        batteryRepository.observeSessions(250),
        selectedFilter,
        settingsRepository.settingsFlow
    ) { sessions, filter, settings ->
        val filtered = if (filter == null) sessions else sessions.filter { it.mode == filter }
        val items = filtered.map { session ->
            SessionListItem(
                session = session,
                metrics = BatteryAnalyticsEngine.computeSessionMetrics(
                    session = session,
                    designCapacityMah = settings.designCapacityMah
                )
            )
        }
        SessionsUiState(
            selectedFilter = filter,
            items = items,
            temperatureUnit = settings.temperatureUnit
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SessionsUiState()
    )

    fun setFilter(mode: SessionMode?) {
        selectedFilter.value = mode
    }

    fun deleteCompletedSession(
        sessionId: Long,
        onDeleted: () -> Unit = {},
        onNotDeleted: () -> Unit = {}
    ) {
        viewModelScope.launch {
            val deleted = runCatching { batteryRepository.deleteCompletedSession(sessionId) }
                .getOrDefault(false)
            if (deleted) {
                onDeleted()
            } else {
                onNotDeleted()
            }
        }
    }

    fun observeSessionDetail(sessionId: Long): Flow<SessionDetailUiState> {
        return combine(
            batteryRepository.observeSessionById(sessionId),
            batteryRepository.observeChartSamplesForSession(sessionId),
            batteryRepository.observeRecentSamplesForSession(sessionId),
            settingsRepository.settingsFlow
        ) { session, chartSamples, recentSamples, settings ->
            SessionDetailUiState(
                isLoaded = true,
                session = session,
                metrics = session?.let {
                    BatteryAnalyticsEngine.computeSessionMetrics(it, settings.designCapacityMah)
                },
                chartSamples = chartSamples,
                recentSamples = recentSamples,
                temperatureUnit = settings.temperatureUnit
            )
        }
    }

    companion object {
        fun factory(container: VoltLogContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                SessionsViewModel(
                    batteryRepository = container.batteryRepository,
                    settingsRepository = container.settingsRepository
                )
            }
        }
    }
}
