package com.voltlog.battery.ui.dashboard

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.voltlog.battery.VoltLogContainer
import com.voltlog.battery.data.local.ChargerBenchmarkEntity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.data.prefs.VoltLogSettings
import com.voltlog.battery.data.repository.BatteryRepository
import com.voltlog.battery.domain.BatteryAnalyticsEngine
import com.voltlog.battery.domain.BatteryEtaEstimate
import com.voltlog.battery.domain.BatteryHealthEstimator
import com.voltlog.battery.domain.BypassChargingDetector
import com.voltlog.battery.domain.BypassPowerStatus
import com.voltlog.battery.domain.CRateAndPlatingAnalyzer
import com.voltlog.battery.domain.CRatePlatingStatus
import com.voltlog.battery.domain.ChargingClassification
import com.voltlog.battery.domain.ChargingSpeedClassifier
import com.voltlog.battery.domain.LiveThermalAndSpikeStatus
import com.voltlog.battery.domain.NetworkDrainAnalyzer
import com.voltlog.battery.domain.OvernightStandbyEvaluator
import com.voltlog.battery.domain.PowerSpikeDetector
import com.voltlog.battery.domain.ReviewPromptPolicy
import com.voltlog.battery.domain.SinceLastChargeCalculator
import com.voltlog.battery.domain.SinceLastChargeStats
import com.voltlog.battery.monitor.BatteryMonitorService
import com.voltlog.battery.ui.share.BatteryReportCardRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface ReportCardShareEvent {
    data class LaunchShare(val intent: Intent) : ReportCardShareEvent
    data object NoData : ReportCardShareEvent
    data class Error(val message: String) : ReportCardShareEvent
}

data class DashboardUiState(
    val reading: LiveBatteryReading? = null,
    val liveBuffer: List<LiveBatteryReading> = emptyList(),
    val isServiceRunning: Boolean = false,
    val settings: VoltLogSettings = VoltLogSettings(),
    val rollingAvgCurrentMa: Double? = null,
    val liveRatePercentPerHour: Double? = null,
    val estimatedCapacityMah: Double? = null,
    val eta: BatteryEtaEstimate = BatteryEtaEstimate(null, null, null),
    val chargingClassification: ChargingClassification? = null,
    val cRateStatus: CRatePlatingStatus? = null,
    val bypassStatus: BypassPowerStatus? = null,
    val thermalAndSpike: LiveThermalAndSpikeStatus? = null,
    val sinceLastCharge: SinceLastChargeStats? = null,
    val savedBenchmarks: List<ChargerBenchmarkEntity> = emptyList(),
    val showReviewPrompt: Boolean = false
)

class DashboardViewModel(
    private val batteryRepository: BatteryRepository,
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    private val _shareEvents = MutableSharedFlow<ReportCardShareEvent>(extraBufferCapacity = 1)
    val shareEvents: SharedFlow<ReportCardShareEvent> = _shareEvents.asSharedFlow()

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

    private val coreLiveFlow = combine(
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

        val chargingClass = ChargingSpeedClassifier.classify(reading)
        val cRateStatus = CRateAndPlatingAnalyzer.analyze(reading, settings.designCapacityMah)
        val bypassStatus = BypassChargingDetector.detectLive(reading)
        val thermalAndSpike = PowerSpikeDetector.analyze(buffer)

        DashboardUiState(
            reading = reading,
            liveBuffer = buffer,
            isServiceRunning = serviceRunning,
            settings = settings,
            rollingAvgCurrentMa = rollingAvg,
            liveRatePercentPerHour = liveRate,
            estimatedCapacityMah = estimatedCap,
            eta = eta,
            chargingClassification = chargingClass,
            cRateStatus = cRateStatus,
            bypassStatus = bypassStatus,
            thermalAndSpike = thermalAndSpike
        )
    }

    private data class SotSettingsKey(
        val resetThresholdPercent: Int,
        val manualResetTimestampMs: Long,
        val manualResetLevelPercent: Int,
        val designCapacityMah: Int
    )

    private data class SotLiveKey(
        val levelPercent: Int,
        val mode: com.voltlog.battery.data.model.SessionMode,
        val timestampMs: Long
    )

    private val sotStatsFlow = combine(
        batteryRepository.observeSessions(limit = SOT_SESSION_WINDOW_LIMIT),
        settingsRepository.settingsFlow
            .map {
                SotSettingsKey(
                    resetThresholdPercent = it.sotResetThresholdPercent,
                    manualResetTimestampMs = it.sotManualResetTimestampMs,
                    manualResetLevelPercent = it.sotManualResetLevelPercent,
                    designCapacityMah = it.designCapacityMah
                )
            }
            .distinctUntilChanged(),
        batteryRepository.liveReading
            .map { r -> r?.let { SotLiveKey(it.levelPercent, it.mode, it.timestampMs) } }
            .distinctUntilChanged { old, new ->
                old?.levelPercent == new?.levelPercent && old?.mode == new?.mode
            }
    ) { recentSessions, settingsKey, _ ->
        SinceLastChargeCalculator.compute(
            sessions = recentSessions,
            resetThresholdPercent = settingsKey.resetThresholdPercent,
            manualResetTimestampMs = settingsKey.manualResetTimestampMs,
            designCapacityMah = settingsKey.designCapacityMah,
            liveReading = batteryRepository.liveReading.value,
            manualResetLevelPercent = settingsKey.manualResetLevelPercent
        )
    }.flowOn(Dispatchers.Default)

    private val reviewEligibilityFlow = combine(
        batteryRepository.observeCompletedSessionCount(),
        batteryRepository.observeBenchmarkCount()
    ) { completedSessions, savedBenchmarks ->
        completedSessions to savedBenchmarks
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        coreLiveFlow,
        sotStatsFlow,
        reviewEligibilityFlow,
        batteryRepository.observeChargerBenchmarks(limit = 10)
    ) { base, sot, (completedSessions, savedBenchmarksCount), benchmarks ->
        val showReview = ReviewPromptPolicy.shouldShow(
            onboardingCompleted = base.settings.onboardingCompleted,
            alreadyDismissed = base.settings.reviewPromptDismissed,
            firstLaunchTimestampMs = base.settings.firstLaunchTimestampMs,
            nowMs = System.currentTimeMillis(),
            completedSessionCount = completedSessions,
            savedBenchmarkCount = savedBenchmarksCount
        )
        base.copy(
            sinceLastCharge = sot,
            savedBenchmarks = benchmarks,
            showReviewPrompt = showReview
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

    fun resetSinceLastCharge() {
        viewModelScope.launch {
            val currentLevel = batteryRepository.liveReading.value?.levelPercent ?: -1
            settingsRepository.setSotManualResetTimestampMs(
                timestampMs = System.currentTimeMillis(),
                levelPercent = currentLevel
            )
        }
    }

    fun dismissInterruptionBanner() {
        viewModelScope.launch {
            settingsRepository.setLastInterruptionTimestampMs(0L)
        }
    }

    fun dismissBatteryOptBanner() {
        viewModelScope.launch {
            settingsRepository.setBatteryOptBannerDismissed(true)
        }
    }

    fun dismissReviewPrompt() {
        viewModelScope.launch {
            settingsRepository.setReviewPromptDismissed(true)
        }
    }

    fun stopMonitoring(context: Context) {
        viewModelScope.launch {
            settingsRepository.setMonitoringEnabled(false)
            settingsRepository.setLastInterruptionTimestampMs(0L)
            val stoppedViaService = BatteryMonitorService.stop(context)
            if (!stoppedViaService) {
                runCatching { batteryRepository.closeActiveSession() }
                batteryRepository.setServiceRunning(false)
            }
        }
    }

    fun shareReportCard(context: Context) {
        viewModelScope.launch {
            try {
                val state = uiState.value
                val chargingSessions = batteryRepository.observeChargingSessions(limit = 500).first()
                val idleSessions = batteryRepository.observeRecentCompletedIdleSessions(limit = 20).first()
                val healthReport = BatteryHealthEstimator.estimate(
                    sessions = chargingSessions,
                    designCapacityMah = state.settings.designCapacityMah
                )
                val overnight = OvernightStandbyEvaluator.findLatestScorecard(
                    sessions = idleSessions,
                    designCapacityMah = state.settings.designCapacityMah
                )
                val sevenDaysAgo = System.currentTimeMillis() - (7L * 24L * 3_600_000L)
                val networkSamples = batteryRepository.getNetworkDischargeSamplesSince(sevenDaysAgo)
                val networkComparison = NetworkDrainAnalyzer.analyze(
                    samples = networkSamples,
                    designCapacityMah = state.settings.designCapacityMah
                )

                val hasAnything = state.sinceLastCharge != null ||
                    overnight != null ||
                    healthReport.measuredFullCapacityMah != null ||
                    networkComparison.buckets.isNotEmpty()
                if (!hasAnything) {
                    _shareEvents.emit(ReportCardShareEvent.NoData)
                    return@launch
                }

                val cardData = BatteryReportCardRenderer.buildData(
                    context = context,
                    sinceLastCharge = state.sinceLastCharge,
                    overnight = overnight,
                    healthReport = healthReport,
                    networkComparison = networkComparison,
                    designCapacityMah = state.settings.designCapacityMah,
                    hardwareCycleCount = state.reading?.cycleCount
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
        private const val UI_LIVE_POLL_MS = 1_500L
        private const val SOT_SESSION_WINDOW_LIMIT = 1_000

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
