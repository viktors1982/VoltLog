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
import com.voltlog.battery.data.model.AppThemeMode
import com.voltlog.battery.data.model.CurrentSignMode
import com.voltlog.battery.data.model.CurrentUnitMode
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.StatusIconMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.data.prefs.VoltLogSettings
import com.voltlog.battery.data.repository.BatteryRepository
import com.voltlog.battery.monitor.BatteryMonitorService
import com.voltlog.battery.monitor.PrivilegedBatteryInfo
import com.voltlog.battery.monitor.VoltLogTileService
import com.voltlog.battery.widget.VoltLogGlanceWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
    BENCHMARKS_CSV("text/csv"),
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
    val isServiceRunning: Boolean = false,
    val sampleCount: Int = 0,
    val sessionCount: Int = 0,
    val isExporting: Boolean = false,
    val privilegedBatteryInfo: PrivilegedBatteryInfo = PrivilegedBatteryInfo(false)
)

class SettingsViewModel(
    private val batteryRepository: BatteryRepository,
    private val settingsRepository: SettingsRepository,
    private val applicationScope: CoroutineScope
) : ViewModel() {

    private val _exportEvents = MutableSharedFlow<ExportEvent>(extraBufferCapacity = 1)
    val exportEvents: SharedFlow<ExportEvent> = _exportEvents.asSharedFlow()

    private val _isExporting = MutableStateFlow(false)
    private val _privilegedInfo = MutableStateFlow(PrivilegedBatteryInfo(false))

    private val coreSettingsFlow = combine(
        settingsRepository.settingsFlow,
        batteryRepository.liveReading,
        batteryRepository.isServiceRunning,
        batteryRepository.observeSampleCount(),
        batteryRepository.observeSessionCount()
    ) { settings, live, running, samples, sessions ->
        SettingsUiState(
            settings = settings,
            liveReading = live,
            isServiceRunning = running,
            sampleCount = samples,
            sessionCount = sessions
        )
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        coreSettingsFlow,
        _isExporting,
        _privilegedInfo
    ) { base, exporting, privInfo ->
        base.copy(
            isExporting = exporting,
            privilegedBatteryInfo = privInfo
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
            runCatchingNonCancellation { batteryRepository.captureLivePreview() }
        }
    }

    fun refreshDiagnostics() {
        viewModelScope.launch {
            runCatchingNonCancellation { batteryRepository.captureLivePreview() }
            _privilegedInfo.value = runCatching {
                batteryRepository.readPrivilegedBatteryInfo()
            }.getOrDefault(PrivilegedBatteryInfo(false))
        }
    }

    fun setUnitMode(mode: CurrentUnitMode) {
        viewModelScope.launch {
            settingsRepository.setUnitMode(mode)
            runCatchingNonCancellation { batteryRepository.captureLivePreview() }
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

    fun setChargeAlarmEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setChargeAlarmEnabled(enabled)
        }
    }

    fun setChargeTargetPercent(percent: Int) {
        viewModelScope.launch {
            settingsRepository.setChargeTargetPercent(percent)
        }
    }

    fun setLowBatteryAlarmEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setLowBatteryAlarmEnabled(enabled)
        }
    }

    fun setLowBatteryPercent(percent: Int) {
        viewModelScope.launch {
            settingsRepository.setLowBatteryPercent(percent)
        }
    }

    fun setHighTempAlarmEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setHighTempAlarmEnabled(enabled)
        }
    }

    fun setHighTempCelsius(tempC: Int) {
        viewModelScope.launch {
            settingsRepository.setHighTempCelsius(tempC)
        }
    }

    fun setColdChargeWarningEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setColdChargeWarningEnabled(enabled)
        }
    }

    fun setThermalThrottleAlertEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setThermalThrottleAlertEnabled(enabled)
        }
    }

    fun setStatusIconMode(mode: StatusIconMode) {
        viewModelScope.launch {
            settingsRepository.setStatusIconMode(mode)
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch {
            settingsRepository.setThemeMode(mode)
        }
    }

    fun setTemperatureUnit(context: Context, unit: TemperatureUnit) {
        val appCtx = context.applicationContext
        viewModelScope.launch {
            settingsRepository.setTemperatureUnit(unit)
            VoltLogTileService.requestRefresh(appCtx)
            applicationScope.launch {
                VoltLogGlanceWidget.updateIfPlaced(appCtx)
            }
        }
    }

    fun setDualCellMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDualCellMode(enabled)
            runCatchingNonCancellation { batteryRepository.captureLivePreview() }
        }
    }

    fun setSotResetThresholdPercent(percent: Int) {
        viewModelScope.launch {
            settingsRepository.setSotResetThresholdPercent(percent)
        }
    }

    fun setLiveChargingUpdatesEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setLiveChargingUpdatesEnabled(enabled)
        }
    }

    fun setFloatingHudEnabled(context: Context, enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setFloatingHudEnabled(enabled)
            if (enabled && !batteryRepository.isServiceRunning.value) {
                BatteryMonitorService.start(context.applicationContext)
            }
        }
    }

    fun setFloatingHudPassThrough(passThrough: Boolean) {
        viewModelScope.launch {
            settingsRepository.setFloatingHudPassThrough(passThrough)
        }
    }

    fun onLanguageChanged(context: Context) {
        val appCtx = context.applicationContext
        BatteryMonitorService.refreshLocaleIfRunning(appCtx, batteryRepository.isServiceRunning.value)
        VoltLogTileService.requestRefresh(appCtx)
        applicationScope.launch {
            VoltLogGlanceWidget.updateIfPlaced(appCtx)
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
                    ExportType.BENCHMARKS_CSV -> batteryRepository.exportBenchmarksCsvToCache()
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
                    settingsRepository = container.settingsRepository,
                    applicationScope = container.applicationScope
                )
            }
        }
    }
}
