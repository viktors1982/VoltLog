package com.voltlog.battery.ui.dashboard

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.voltlog.battery.VoltLogContainer
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.data.prefs.VoltLogSettings
import com.voltlog.battery.data.repository.BatteryRepository
import com.voltlog.battery.domain.BatteryAnalyticsEngine
import com.voltlog.battery.domain.BatteryEtaEstimate
import com.voltlog.battery.monitor.BatteryMonitorService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DashboardUiState(
    val reading: LiveBatteryReading? = null,
    val liveBuffer: List<LiveBatteryReading> = emptyList(),
    val isServiceRunning: Boolean = false,
    val settings: VoltLogSettings = VoltLogSettings(),
    val rollingAvgCurrentMa: Double? = null,
    val liveRatePercentPerHour: Double? = null,
    val estimatedCapacityMah: Double? = null,
    val eta: BatteryEtaEstimate = BatteryEtaEstimate(null, null, null)
)

class DashboardViewModel(
    private val batteryRepository: BatteryRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    /**
     * Cold polling flow active ONLY while DashboardScreen is visible (STARTED lifecycle),
     * preventing sensor reads when the user switches tabs or backgrounds the app.
     */
    private val livePreviewTicker = flow {
        emit(Unit)
        while (true) {
            runCatching { batteryRepository.captureLivePreview() }
            delay(UI_LIVE_POLL_MS)
        }
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        livePreviewTicker,
        batteryRepository.liveReading,
        batteryRepository.liveBuffer,
        batteryRepository.isServiceRunning,
        settingsRepository.settingsFlow
    ) { _, reading, buffer, serviceRunning, settings ->
        // Restrict rolling average to the current contiguous mode & plugType so plugging or
        // unplugging a charger immediately produces an accurate current average and ETA.
        val recentCurrents = if (reading != null) {
            buffer.takeLastWhile { it.mode == reading.mode && it.plugType == reading.plugType }
                .takeLast(12)
                .mapNotNull { it.currentNowMa }
        } else {
            emptyList()
        }
        val rollingAvg = if (recentCurrents.isNotEmpty()) {
            recentCurrents.average()
        } else {
            reading?.currentNowMa ?: reading?.currentAvgMa
        }

        val estimatedCap = reading?.let {
            BatteryAnalyticsEngine.estimateFullCapacityMah(it.chargeCounterUah, it.levelPercent)
        }

        val liveRate = if (reading != null) {
            BatteryAnalyticsEngine.estimateLiveRatePercentPerHour(
                levelPercent = reading.levelPercent,
                chargeCounterUah = reading.chargeCounterUah,
                designCapacityMah = settings.designCapacityMah,
                signedCurrentMa = rollingAvg
            )
        } else {
            null
        }

        val eta = if (reading != null) {
            BatteryAnalyticsEngine.estimateEta(
                levelPercent = reading.levelPercent,
                chargeCounterUah = reading.chargeCounterUah,
                designCapacityMah = settings.designCapacityMah,
                signedAvgCurrentMa = rollingAvg,
                mode = reading.mode
            )
        } else {
            BatteryEtaEstimate(null, null, null)
        }

        DashboardUiState(
            reading = reading,
            liveBuffer = buffer,
            isServiceRunning = serviceRunning,
            settings = settings,
            rollingAvgCurrentMa = rollingAvg,
            liveRatePercentPerHour = liveRate,
            estimatedCapacityMah = estimatedCap,
            eta = eta
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(2_000L),
        initialValue = DashboardUiState()
    )

    fun refreshNow() {
        viewModelScope.launch {
            runCatching { batteryRepository.captureLivePreview() }
        }
    }

    fun stopMonitoring(context: Context) {
        viewModelScope.launch {
            settingsRepository.setMonitoringEnabled(false)
            val stoppedViaService = BatteryMonitorService.stop(context)
            if (!stoppedViaService) {
                runCatching { batteryRepository.closeActiveSession() }
                batteryRepository.setServiceRunning(false)
            }
        }
    }

    companion object {
        private const val UI_LIVE_POLL_MS = 1_500L

        fun factory(container: VoltLogContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                DashboardViewModel(
                    batteryRepository = container.batteryRepository,
                    settingsRepository = container.settingsRepository
                )
            }
        }
    }
}
