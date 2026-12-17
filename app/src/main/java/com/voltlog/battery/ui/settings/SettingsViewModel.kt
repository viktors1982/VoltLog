package com.voltlog.battery.ui.settings

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.voltlog.battery.VoltLogContainer
import com.voltlog.battery.data.model.CurrentSignMode
import com.voltlog.battery.data.model.CurrentUnitMode
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.data.prefs.VoltLogSettings
import com.voltlog.battery.data.repository.BatteryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ExportType(val mimeType: String) {
    SAMPLES_CSV("text/csv"),
    SESSIONS_CSV("text/csv"),
    JSON_ARCHIVE("application/json")
}

sealed interface ExportEvent {
    data class ShareFile(val uri: Uri, val mimeType: String, val fileName: String) : ExportEvent
    data object EmptyData : ExportEvent
    data class Error(val message: String) : ExportEvent
}

data class SettingsUiState(
    val settings: VoltLogSettings = VoltLogSettings(),
    val liveReading: LiveBatteryReading? = null,
    val sampleCount: Int = 0,
    val sessionCount: Int = 0,
    val isExporting: Boolean = false
)

class SettingsViewModel(
    private val batteryRepository: BatteryRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _exportEvents = MutableSharedFlow<ExportEvent>(extraBufferCapacity = 1)
    val exportEvents: SharedFlow<ExportEvent> = _exportEvents.asSharedFlow()

    private val _isExporting = MutableStateFlow(false)

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settingsFlow,
        batteryRepository.liveReading,
        batteryRepository.observeSampleCount(),
        batteryRepository.observeSessionCount(),
        _isExporting
    ) { settings, live, samples, sessions, exporting ->
        SettingsUiState(
            settings = settings,
            liveReading = live,
            sampleCount = samples,
            sessionCount = sessions,
            isExporting = exporting
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsUiState()
    )

    fun setSignMode(mode: CurrentSignMode) {
        viewModelScope.launch {
            settingsRepository.setSignMode(mode)
            if (mode == CurrentSignMode.AUTO) {
                settingsRepository.resetDetectedPolarity()
            }
            runCatching { batteryRepository.captureLivePreview() }
        }
    }

    fun refreshDiagnostics() {
        viewModelScope.launch {
            runCatching { batteryRepository.captureLivePreview() }
        }
    }

    fun setUnitMode(mode: CurrentUnitMode) {
        viewModelScope.launch {
            settingsRepository.setUnitMode(mode)
            runCatching { batteryRepository.captureLivePreview() }
        }
    }

    fun setDesignCapacityMah(capacityMah: Int) {
        viewModelScope.launch {
            settingsRepository.setDesignCapacityMah(capacityMah)
        }
    }

    fun setSamplingIntervalSeconds(seconds: Int) {
        viewModelScope.launch {
            settingsRepository.setSamplingIntervalSeconds(seconds)
        }
    }

    fun setRetentionDays(days: Int) {
        viewModelScope.launch {
            settingsRepository.setRetentionDays(days)
        }
    }

    fun clearAllData() {
        viewModelScope.launch {
            batteryRepository.clearAllData()
        }
    }

    fun export(context: Context, type: ExportType) {
        if (!_isExporting.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                val file = when (type) {
                    ExportType.SAMPLES_CSV -> batteryRepository.exportSamplesCsvToCache()
                    ExportType.SESSIONS_CSV -> batteryRepository.exportSessionsCsvToCache()
                    ExportType.JSON_ARCHIVE -> batteryRepository.exportJsonToCache()
                }
                if (file == null) {
                    _exportEvents.emit(ExportEvent.EmptyData)
                } else {
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )
                    _exportEvents.emit(
                        ExportEvent.ShareFile(
                            uri = uri,
                            mimeType = type.mimeType,
                            fileName = file.name
                        )
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                _exportEvents.emit(ExportEvent.Error(err.message ?: "Unknown error"))
            } finally {
                _isExporting.value = false
            }
        }
    }

    companion object {
        fun factory(container: VoltLogContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                SettingsViewModel(
                    batteryRepository = container.batteryRepository,
                    settingsRepository = container.settingsRepository
                )
            }
        }
    }
}
