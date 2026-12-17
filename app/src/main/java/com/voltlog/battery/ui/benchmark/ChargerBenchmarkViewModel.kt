package com.voltlog.battery.ui.benchmark

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.voltlog.battery.VoltLogContainer
import com.voltlog.battery.data.local.ChargerBenchmarkEntity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.data.repository.BatteryRepository
import com.voltlog.battery.domain.BenchmarkComparison
import com.voltlog.battery.domain.ChargerBenchmarkEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

sealed interface BenchmarkExportEvent {
    data class ShareCsv(val uri: Uri, val fileName: String) : BenchmarkExportEvent
    data object Empty : BenchmarkExportEvent
    data class Error(val message: String) : BenchmarkExportEvent
}

data class BenchmarkRunState(
    val isRunning: Boolean = false,
    val elapsedSeconds: Int = 0,
    val targetDurationSeconds: Int = ChargerBenchmarkEngine.DEFAULT_DURATION_SECONDS,
    val activeLabel: String = "",
    val samples: List<LiveBatteryReading> = emptyList()
) {
    val livePreview: ChargerBenchmarkEntity?
        get() = if (samples.isNotEmpty()) {
            ChargerBenchmarkEngine.summarize(
                label = activeLabel,
                samples = samples,
                durationSec = elapsedSeconds.coerceAtLeast(1)
            )
        } else {
            null
        }
}

data class ChargerBenchmarkUiState(
    val benchmarks: List<ChargerBenchmarkEntity> = emptyList(),
    val latestReading: LiveBatteryReading? = null,
    val runState: BenchmarkRunState = BenchmarkRunState(),
    val selectedCompareIds: List<Long> = emptyList(),
    val comparison: BenchmarkComparison? = null,
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS
)

class ChargerBenchmarkViewModel(
    private val batteryRepository: BatteryRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val runState = MutableStateFlow(BenchmarkRunState())
    private val selectedCompareIds = MutableStateFlow<List<Long>>(emptyList())
    private var benchmarkJob: Job? = null
    private var currentRunSaved = AtomicBoolean(false)

    private val _savedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val savedEvents: SharedFlow<Unit> = _savedEvents.asSharedFlow()

    private val _exportEvents = MutableSharedFlow<BenchmarkExportEvent>(extraBufferCapacity = 1)
    val exportEvents: SharedFlow<BenchmarkExportEvent> = _exportEvents.asSharedFlow()

    val uiState: StateFlow<ChargerBenchmarkUiState> = combine(
        batteryRepository.observeChargerBenchmarks(),
        batteryRepository.liveReading,
        runState,
        selectedCompareIds,
        settingsRepository.settingsFlow
    ) { benchmarks, live, run, selectedIds, settings ->
        val byId = benchmarks.associateBy { it.id }
        val validIds = selectedIds.filter { it in byId }.take(2)
        val comparison = if (validIds.size == 2) {
            val first = byId[validIds[0]]
            val second = byId[validIds[1]]
            if (first != null && second != null) {
                ChargerBenchmarkEngine.compare(first, second)
            } else {
                null
            }
        } else {
            null
        }
        ChargerBenchmarkUiState(
            benchmarks = benchmarks,
            latestReading = live,
            runState = run,
            selectedCompareIds = validIds,
            comparison = comparison,
            temperatureUnit = settings.temperatureUnit
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ChargerBenchmarkUiState()
    )

    fun toggleCompareSelection(id: Long) {
        val current = selectedCompareIds.value
        selectedCompareIds.value = when {
            id in current -> current.filterNot { it == id }
            current.size < 2 -> current + id
            else -> listOf(current[1], id)
        }
    }

    fun clearCompareSelection() {
        selectedCompareIds.value = emptyList()
    }

    fun exportBenchmarksCsv(context: Context) {
        viewModelScope.launch {
            try {
                val file = batteryRepository.exportBenchmarksCsvToCache()
                if (file == null) {
                    _exportEvents.emit(BenchmarkExportEvent.Empty)
                } else {
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )
                    _exportEvents.emit(BenchmarkExportEvent.ShareCsv(uri = uri, fileName = file.name))
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _exportEvents.emit(BenchmarkExportEvent.Error(t.message ?: "Export error"))
            }
        }
    }

    fun startBenchmark(label: String, durationSeconds: Int = ChargerBenchmarkEngine.DEFAULT_DURATION_SECONDS) {
        if (runState.value.isRunning) return
        val cleanLabel = label.trim().ifEmpty { "Charger Test" }
        val target = durationSeconds.coerceIn(10, 300)

        benchmarkJob?.cancel()
        val runSavedFlag = AtomicBoolean(false)
        currentRunSaved = runSavedFlag
        runState.value = BenchmarkRunState(
            isRunning = true,
            elapsedSeconds = 0,
            targetDurationSeconds = target,
            activeLabel = cleanLabel,
            samples = emptyList()
        )

        benchmarkJob = viewModelScope.launch {
            val collected = mutableListOf<LiveBatteryReading>()
            var unpluggedStreak = 0
            var pluggedElapsedSec = 0
            try {
                for (sec in 0..target) {
                    val reading = runCatchingNonCancellation {
                        batteryRepository.captureLivePreview()
                    }.getOrNull()
                    if (reading != null) {
                        if (reading.plugType != PlugType.NONE) {
                            unpluggedStreak = 0
                            collected.add(reading)
                            pluggedElapsedSec = sec
                        } else {
                            unpluggedStreak++
                            if (unpluggedStreak >= MAX_CONSECUTIVE_UNPLUGGED_TICKS) {
                                break
                            }
                        }
                    }
                    runState.value = BenchmarkRunState(
                        isRunning = true,
                        elapsedSeconds = sec,
                        targetDurationSeconds = target,
                        activeLabel = cleanLabel,
                        samples = collected.toList()
                    )
                    if (sec < target) {
                        delay(1_000L)
                    }
                }
                val finalDuration = if (unpluggedStreak >= MAX_CONSECUTIVE_UNPLUGGED_TICKS) {
                    pluggedElapsedSec
                } else {
                    target
                }
                runState.value = BenchmarkRunState(isRunning = false)
                val shouldSave = collected.isNotEmpty() &&
                    (unpluggedStreak < MAX_CONSECUTIVE_UNPLUGGED_TICKS ||
                        finalDuration >= ChargerBenchmarkEngine.MIN_EARLY_SAVE_SECONDS)
                if (shouldSave && runSavedFlag.compareAndSet(false, true)) {
                    persistSamples(cleanLabel, collected.toList(), finalDuration.coerceAtLeast(1))
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                runState.value = BenchmarkRunState(isRunning = false)
            }
        }
    }

    fun stopAndSaveEarly() {
        val current = runState.value
        if (!current.isRunning) return
        if (current.elapsedSeconds < ChargerBenchmarkEngine.MIN_EARLY_SAVE_SECONDS || current.samples.isEmpty()) {
            return
        }
        val runSavedFlag = currentRunSaved
        if (!runSavedFlag.compareAndSet(false, true)) return
        val label = current.activeLabel
        val samples = current.samples
        val elapsed = current.elapsedSeconds
        benchmarkJob?.cancel()
        benchmarkJob = null
        runState.value = BenchmarkRunState(isRunning = false)
        viewModelScope.launch {
            persistSamples(label, samples, elapsed)
        }
    }

    fun cancelBenchmark() {
        currentRunSaved.set(true)
        benchmarkJob?.cancel()
        benchmarkJob = null
        runState.value = BenchmarkRunState(isRunning = false)
    }

    fun deleteBenchmark(id: Long) {
        selectedCompareIds.value = selectedCompareIds.value.filterNot { it == id }
        viewModelScope.launch {
            runCatchingNonCancellation { batteryRepository.deleteChargerBenchmark(id) }
        }
    }

    private suspend fun persistSamples(
        label: String,
        samples: List<LiveBatteryReading>,
        durationSec: Int
    ) {
        val entity = ChargerBenchmarkEngine.summarize(
            label = label,
            samples = samples,
            durationSec = durationSec
        ) ?: return
        runCatchingNonCancellation {
            batteryRepository.saveChargerBenchmark(entity)
            _savedEvents.tryEmit(Unit)
        }
    }

    private inline fun <T> runCatchingNonCancellation(block: () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    override fun onCleared() {
        benchmarkJob?.cancel()
        super.onCleared()
    }

    companion object {
        private const val MAX_CONSECUTIVE_UNPLUGGED_TICKS = 3

        fun factory(container: VoltLogContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ChargerBenchmarkViewModel(
                    batteryRepository = container.batteryRepository,
                    settingsRepository = container.settingsRepository
                )
            }
        }
    }
}
