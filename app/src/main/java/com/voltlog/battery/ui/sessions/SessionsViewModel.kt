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
import com.voltlog.battery.data.model.SessionPresetTag
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.data.repository.BatteryRepository
import com.voltlog.battery.domain.BatteryAnalyticsEngine
import com.voltlog.battery.domain.ChargingSessionScore
import com.voltlog.battery.domain.ChargingSessionScorer
import com.voltlog.battery.domain.IncrementalCapacityAnalyzer
import com.voltlog.battery.domain.IncrementalCapacityReport
import com.voltlog.battery.domain.InternalResistanceEstimate
import com.voltlog.battery.domain.InternalResistanceEstimator
import com.voltlog.battery.domain.SessionComparator
import com.voltlog.battery.domain.SessionComparisonVerdict
import com.voltlog.battery.domain.SessionComputedMetrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SessionListItem(
    val session: BatterySessionEntity,
    val metrics: SessionComputedMetrics,
    val chargingScore: ChargingSessionScore? = null
)

data class SessionsUiState(
    val selectedFilter: SessionMode? = null,
    val selectedTagFilter: SessionPresetTag? = null,
    val availableTags: List<SessionPresetTag> = emptyList(),
    val searchQuery: String = "",
    val compareMode: Boolean = false,
    val selectedCompareIds: List<Long> = emptyList(),
    val comparisonVerdict: SessionComparisonVerdict? = null,
    val items: List<SessionListItem> = emptyList(),
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS
)

data class SessionDetailUiState(
    val isLoaded: Boolean = false,
    val session: BatterySessionEntity? = null,
    val metrics: SessionComputedMetrics? = null,
    val chartSamples: List<BatterySampleEntity> = emptyList(),
    val recentSamples: List<BatterySampleEntity> = emptyList(),
    val internalResistance: InternalResistanceEstimate? = null,
    val chargingScore: ChargingSessionScore? = null,
    val icaReport: IncrementalCapacityReport? = null,
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS
)

private data class SessionFilterState(
    val mode: SessionMode?,
    val tag: SessionPresetTag?,
    val query: String,
    val compareMode: Boolean,
    val selectedCompareIds: List<Long>
)

@OptIn(ExperimentalCoroutinesApi::class)
class SessionsViewModel(
    private val batteryRepository: BatteryRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val selectedFilter = MutableStateFlow<SessionMode?>(null)
    private val selectedTagFilter = MutableStateFlow<SessionPresetTag?>(null)
    private val searchQuery = MutableStateFlow("")
    private val compareMode = MutableStateFlow(false)
    private val selectedCompareIds = MutableStateFlow<List<Long>>(emptyList())

    private val filterStateFlow = combine(
        selectedFilter,
        selectedTagFilter,
        searchQuery,
        compareMode,
        selectedCompareIds
    ) { mode, tag, query, comparing, compareIds ->
        SessionFilterState(mode, tag, query, comparing, compareIds)
    }

    val uiState: StateFlow<SessionsUiState> = combine(
        batteryRepository.observeSessions(250),
        filterStateFlow,
        settingsRepository.settingsFlow
    ) { sessions, filterState, settings ->
        val availableTags = sessions
            .map { SessionPresetTag.fromStorageKey(it.tag) }
            .filter { it != SessionPresetTag.NONE }
            .distinct()
        val effectiveTag = filterState.tag?.takeIf { it in availableTags }
        val filtered = SessionComparator.filterSessions(
            sessions = sessions,
            modeFilter = filterState.mode,
            tagFilter = effectiveTag?.storageKey,
            query = filterState.query
        )
        val items = filtered.map { session ->
            SessionListItem(
                session = session,
                metrics = BatteryAnalyticsEngine.computeSessionMetrics(
                    session = session,
                    designCapacityMah = settings.designCapacityMah
                ),
                chargingScore = if (session.mode == SessionMode.CHARGING) {
                    ChargingSessionScorer.score(session, settings.designCapacityMah)
                } else {
                    null
                }
            )
        }
        val validIds = filterState.selectedCompareIds.filter { id ->
            sessions.any { it.id == id }
        }
        val verdict = if (filterState.compareMode && validIds.size == 2) {
            val sA = sessions.firstOrNull { it.id == validIds[0] }
            val sB = sessions.firstOrNull { it.id == validIds[1] }
            if (sA != null && sB != null) {
                SessionComparator.compare(sA, sB, settings.designCapacityMah)
            } else {
                null
            }
        } else {
            null
        }
        SessionsUiState(
            selectedFilter = filterState.mode,
            selectedTagFilter = effectiveTag,
            availableTags = availableTags,
            searchQuery = filterState.query,
            compareMode = filterState.compareMode,
            selectedCompareIds = validIds,
            comparisonVerdict = verdict,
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

    fun setTagFilter(tag: SessionPresetTag?) {
        selectedTagFilter.value = if (selectedTagFilter.value == tag) null else tag
    }

    fun setSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun toggleCompareMode() {
        val next = !compareMode.value
        compareMode.value = next
        if (!next) {
            selectedCompareIds.value = emptyList()
        }
    }

    fun toggleCompareSession(sessionId: Long) {
        val current = selectedCompareIds.value
        selectedCompareIds.value = when {
            sessionId in current -> current.filterNot { it == sessionId }
            current.size >= 2 -> listOf(current[1], sessionId)
            else -> current + sessionId
        }
    }

    fun clearCompareSelection() {
        selectedCompareIds.value = emptyList()
    }

    fun updateSessionAnnotation(
        sessionId: Long,
        note: String,
        tag: String,
        onSaved: () -> Unit = {}
    ) {
        viewModelScope.launch {
            val ok = runCatching {
                batteryRepository.updateSessionAnnotation(sessionId, note, tag)
            }.getOrDefault(false)
            if (ok) onSaved()
        }
    }

    fun setSessionExcludeFromHealth(
        sessionId: Long,
        excluded: Boolean
    ) {
        viewModelScope.launch {
            runCatching {
                batteryRepository.updateSessionExcludeFromHealth(sessionId, excluded)
            }
        }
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
        val sessionFlow = batteryRepository.observeSessionById(sessionId)
        // Estimate internal resistance from raw (non-downsampled) samples so long sessions
        // retain short-interval (<=60s) load transitions required by Ohm's law.
        val rawDiagnosticsFlow = sessionFlow
            .map { it?.sampleCount ?: 0 }
            .distinctUntilChanged()
            .mapLatest { count ->
                if (count < 2) {
                    Triple(null, null, emptyList<BatterySampleEntity>())
                } else {
                    val rawSamples = runCatching {
                        batteryRepository.getSamplesForSession(sessionId, limit = MAX_RESISTANCE_SAMPLES)
                    }.getOrDefault(emptyList())
                    val ir = InternalResistanceEstimator.estimate(rawSamples)
                    val ica = IncrementalCapacityAnalyzer.analyze(rawSamples)
                        .takeIf { it.peakVoltageMv != null }
                    Triple(ir, ica, rawSamples)
                }
            }
            .flowOn(Dispatchers.Default)

        return combine(
            sessionFlow,
            batteryRepository.observeChartSamplesForSession(sessionId),
            batteryRepository.observeRecentSamplesForSession(sessionId),
            rawDiagnosticsFlow,
            settingsRepository.settingsFlow
        ) { session, chartSamples, recentSamples, (resistance, ica, rawSamples), settings ->
            val chargeScore = session?.takeIf { it.mode == SessionMode.CHARGING }?.let {
                val samplesForSplit = if (rawSamples.size >= 2) rawSamples else chartSamples
                ChargingSessionScorer.score(it, settings.designCapacityMah, samplesForSplit)
            }
            SessionDetailUiState(
                isLoaded = true,
                session = session,
                metrics = session?.let {
                    BatteryAnalyticsEngine.computeSessionMetrics(it, settings.designCapacityMah)
                },
                chartSamples = chartSamples,
                recentSamples = recentSamples,
                internalResistance = resistance,
                chargingScore = chargeScore,
                icaReport = ica,
                temperatureUnit = settings.temperatureUnit
            )
        }.flowOn(Dispatchers.Default)
    }

    companion object {
        private const val MAX_RESISTANCE_SAMPLES = 2_000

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
