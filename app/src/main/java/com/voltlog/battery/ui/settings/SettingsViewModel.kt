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
import com.voltlog.battery.data.model.EnergyCurrency
import com.voltlog.battery.data.model.HudMetricMode
import com.voltlog.battery.data.model.HudSizeMode
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.StatusIconMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.data.prefs.VoltLogSettings
import com.voltlog.battery.data.repository.BatteryRepository
import com.voltlog.battery.domain.ArchiveImportResult
import com.voltlog.battery.monitor.AutomationBroadcastEmitter
import com.voltlog.battery.monitor.BatteryMonitorService
import com.voltlog.battery.monitor.PrivilegedBatteryInfo
import com.voltlog.battery.monitor.VoltLogTileService
import com.voltlog.battery.util.AppShortcutsManager
import com.voltlog.battery.widget.VoltLogGlanceWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

sealed interface ImportEvent {
    data class Success(val result: ArchiveImportResult) : ImportEvent
    data class Error(val message: String) : ImportEvent
}

data class SettingsUiState(
    val settings: VoltLogSettings = VoltLogSettings(),
    val liveReading: LiveBatteryReading? = null,
    val isServiceRunning: Boolean = false,
    val sampleCount: Int = 0,
    val sessionCount: Int = 0,
    val isExporting: Boolean = false,
    val isImporting: Boolean = false,
    val privilegedBatteryInfo: PrivilegedBatteryInfo = PrivilegedBatteryInfo(false)
)

class SettingsViewModel(
    private val batteryRepository: BatteryRepository,
    private val settingsRepository: SettingsRepository,
    private val applicationScope: CoroutineScope
) : ViewModel() {

    private val _exportEvents = MutableSharedFlow<ExportEvent>(extraBufferCapacity = 1)
    val exportEvents: SharedFlow<ExportEvent> = _exportEvents.asSharedFlow()

    private val _importEvents = MutableSharedFlow<ImportEvent>(extraBufferCapacity = 1)
    val importEvents: SharedFlow<ImportEvent> = _importEvents.asSharedFlow()

    private val _isExporting = MutableStateFlow(false)
    private val _isImporting = MutableStateFlow(false)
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
        _isImporting,
        _privilegedInfo
    ) { base, exporting, importing, privInfo ->
        base.copy(
            isExporting = exporting,
            isImporting = importing,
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
            _privilegedInfo.value = withContext(Dispatchers.IO) {
                runCatching {
                    batteryRepository.readPrivilegedBatteryInfo()
                }.getOrDefault(PrivilegedBatteryInfo(false))
            }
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

    fun setFloatingHudMetricMode(mode: HudMetricMode) {
        viewModelScope.launch {
            settingsRepository.setFloatingHudMetricMode(mode)
        }
    }

    fun setFloatingHudSizeMode(mode: HudSizeMode) {
        viewModelScope.launch {
            settingsRepository.setFloatingHudSizeMode(mode)
        }
    }

    fun setFullChargeAlertEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setFullChargeAlertEnabled(enabled)
        }
    }

    fun setSlowChargerAlertEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setSlowChargerAlertEnabled(enabled)
        }
    }

    fun setQuietHoursEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setQuietHoursEnabled(enabled)
        }
    }

    fun setQuietHoursStartHour(hour: Int) {
        viewModelScope.launch {
            settingsRepository.setQuietHoursStartHour(hour)
        }
    }

    fun setQuietHoursEndHour(hour: Int) {
        viewModelScope.launch {
            settingsRepository.setQuietHoursEndHour(hour)
        }
    }

    fun setQuietHoursBypassCriticalTemp(bypass: Boolean) {
        viewModelScope.launch {
            settingsRepository.setQuietHoursBypassCriticalTemp(bypass)
        }
    }

    fun setEnergyCurrency(currency: EnergyCurrency) {
        viewModelScope.launch {
            settingsRepository.setEnergyCurrency(currency)
        }
    }

    fun setElectricityPriceCentsPerKwh(cents: Int) {
        viewModelScope.launch {
            settingsRepository.setElectricityPriceCentsPerKwh(cents)
        }
    }

    fun setLongevityGoalPercent(percent: Int) {
        viewModelScope.launch {
            settingsRepository.setLongevityGoalPercent(percent)
        }
    }

    fun setLithiumPlatingAlertEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setLithiumPlatingAlertEnabled(enabled)
        }
    }

    fun setTrickleSoakAlertEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setTrickleSoakAlertEnabled(enabled)
        }
    }

    fun setRapidHeatingAlertEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setRapidHeatingAlertEnabled(enabled)
        }
    }

    fun setAutomationBroadcastsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAutomationBroadcastsEnabled(enabled)
        }
    }

    fun setUnstableChargerAlertEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setUnstableChargerAlertEnabled(enabled)
        }
    }

    fun setUsbSecurityAlertEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setUsbSecurityAlertEnabled(enabled)
        }
    }

    fun setDeepDischargeAlertEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDeepDischargeAlertEnabled(enabled)
        }
    }

    fun setDailyBudgetTargetHour(hour: Int) {
        viewModelScope.launch {
            settingsRepository.setDailyBudgetTargetHour(hour)
        }
    }

    fun setRedactDeviceInReports(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setRedactDeviceInReports(enabled)
        }
    }

    fun sendTestAutomationBroadcast(context: Context): Boolean {
        val state = uiState.value
        return AutomationBroadcastEmitter.emitTestBroadcast(
            context = context,
            reading = state.liveReading,
            designCapacityMah = state.settings.designCapacityMah
        )
    }

    fun exportDiagnosticReport(context: Context) {
        if (!_isExporting.compareAndSet(expect = false, update = true)) return
        val appCtx = context.applicationContext
        viewModelScope.launch {
            try {
                val settings = settingsRepository.getCurrentSettings()
                val nowMs = System.currentTimeMillis()
                val since7d = nowMs - (7L * 24L * 3_600_000L)
                val since15d = nowMs - (15L * 24L * 3_600_000L)
                val chargingSessions = batteryRepository.observeChargingSessions(limit = 500).first()
                val idleSessions = batteryRepository.observeRecentCompletedIdleSessions(limit = 30).first()
                val sessions14d = batteryRepository.observeSessionsSince(since15d).first()
                val recentSessions = sessions14d.filter { it.endTimeMs >= since7d }
                val samples = batteryRepository.getSamplesWindowChronological(sinceMs = since7d, limit = 15_000)
                val live = batteryRepository.liveReading.value
                val priv = withContext(Dispatchers.IO) {
                    runCatching { batteryRepository.readPrivilegedBatteryInfo() }.getOrNull()
                }

                val markdown = withContext(Dispatchers.Default) {
                    val health = com.voltlog.battery.domain.BatteryHealthEstimator.estimate(chargingSessions, settings.designCapacityMah, nowMs)
                    val longevity = com.voltlog.battery.domain.BatteryLongevityCoach.evaluate(chargingSessions, settings.longevityGoalPercent, health.healthPercent, nowMs)
                    val ir = com.voltlog.battery.domain.InternalResistanceEstimator.estimate(samples)
                    val rul = com.voltlog.battery.domain.BatteryRulForecaster.forecast(health, live?.cycleCount, priv?.stateOfHealthPercent, ir, longevity)
                    val cal = com.voltlog.battery.domain.CalendarAgingAnalyzer.analyze(samples)
                    val soc = com.voltlog.battery.domain.SocWindowAnalyzer.analyze(samples, recentSessions)
                    val vp = com.voltlog.battery.domain.VoltageProfileAnalyzer.analyze(samples, ir?.medianMilliohms)
                    val ica = com.voltlog.battery.domain.IncrementalCapacityAnalyzer.analyze(samples, recentSessions)
                    val thermal = com.voltlog.battery.domain.ThermalExposureAnalyzer.analyze(samples)
                    val soak = com.voltlog.battery.domain.TrickleSoakAnalyzer.analyze(recentSessions)
                    val sources = com.voltlog.battery.domain.ChargingSourceComparator.compare(recentSessions)
                    val net = com.voltlog.battery.domain.NetworkDrainAnalyzer.analyze(samples, settings.designCapacityMah)
                    val disp = com.voltlog.battery.domain.DisplayPowerAnalyzer.analyze(samples, settings.designCapacityMah)
                    val doze = com.voltlog.battery.domain.DozeEfficiencyAnalyzer.analyze(idleSessions, settings.designCapacityMah)
                    val roi = com.voltlog.battery.domain.PowerSaveRoiAnalyzer.analyze(samples, settings.designCapacityMah)
                    val hm = com.voltlog.battery.domain.HourlyDrainHeatmapAnalyzer.analyze(samples)
                    val microShort = com.voltlog.battery.domain.MicroShortDetector.analyze(idleSessions, settings.designCapacityMah)
                    val chargerSafety = com.voltlog.battery.domain.ChargerSafetyAnalyzer.analyze(samples, recentSessions, batteryRepository.liveBuffer.value)
                    val usbSecurity = com.voltlog.battery.domain.UsbSecurityGuard.auditHistory(live, recentSessions)
                    val copperGuard = com.voltlog.battery.domain.CopperDissolutionGuard.analyze(samples, recentSessions)
                    val tempCompIr = com.voltlog.battery.domain.TempCompensatedResistanceAnalyzer.analyze(samples)
                    val effRi = tempCompIr.compensated25CMilliohms ?: ir?.medianMilliohms
                    val thermalTrap = com.voltlog.battery.domain.ThermalTrapAnalyzer.analyze(samples, effRi)
                    val dvDq = com.voltlog.battery.domain.DifferentialVoltageAnalyzer.analyze(samples, settings.designCapacityMah, effRi, cal, soc)
                    val hyst = com.voltlog.battery.domain.VoltageHysteresisAnalyzer.analyze(samples, effRi)
                    val coldShutdown = com.voltlog.battery.domain.ColdShutdownAndPeukertAnalyzer.analyze(live, settings.designCapacityMah, effRi)
                    val weeklyTrend = com.voltlog.battery.domain.LongitudinalTrendAnalyzer.analyze(sessions14d, settings.designCapacityMah, nowMs)
                    val chargeEff = com.voltlog.battery.domain.ChargingEfficiencyAndCarbonAnalyzer.analyze(recentSessions, settings.designCapacityMah, 7.0)
                    val safetyShield = com.voltlog.battery.domain.BatterySafetyShieldAnalyzer.evaluate(
                        liveReading = live,
                        thermalExposure = thermal,
                        microShort = microShort,
                        chargerSafety = chargerSafety,
                        usbAudit = usbSecurity,
                        copperGuard = copperGuard,
                        thermalTrap = thermalTrap
                    )
                    val plan = com.voltlog.battery.domain.BatteryOptimizationAdvisor.buildPlan(
                        longevityCoach = longevity, thermalExposure = thermal, calendarAging = cal,
                        socWindow = soc, trickleSoak = soak, chargingSources = sources,
                        networkComparison = net, displayPower = disp, dozeReport = doze,
                        powerSaveRoi = roi, voltageProfile = vp,
                        chargerSafety = chargerSafety, copperGuard = copperGuard,
                        microShort = microShort, thermalTrap = thermalTrap
                    )

                    com.voltlog.battery.domain.BatteryDiagnosticReportGenerator.generateMarkdown(
                        com.voltlog.battery.domain.DiagnosticReportInput(
                            deviceName = com.voltlog.battery.ui.components.FormatUtils.formatDeviceName(
                                android.os.Build.MANUFACTURER,
                                android.os.Build.MODEL
                            ),
                            androidVersion = "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})",
                            appVersion = "v${com.voltlog.battery.BuildConfig.VERSION_NAME}",
                            designCapacityMah = settings.designCapacityMah,
                            hardwareCycleCount = live?.cycleCount,
                            healthReport = health,
                            rulForecast = rul,
                            internalResistance = ir,
                            calendarAging = cal,
                            socWindow = soc,
                            voltageProfile = vp,
                            icaReport = ica,
                            thermalExposure = thermal,
                            trickleSoak = soak,
                            chargingSources = sources,
                            networkComparison = net,
                            displayPower = disp,
                            dozeReport = doze,
                            powerSaveRoi = roi,
                            hourlyHeatmap = hm,
                            optimizationPlan = plan,
                            safetyShield = safetyShield,
                            microShort = microShort,
                            chargerSafety = chargerSafety,
                            usbSecurity = usbSecurity,
                            copperGuard = copperGuard,
                            thermalTrap = thermalTrap,
                            dvDqReport = dvDq,
                            tempCompResistance = tempCompIr,
                            hysteresisReport = hyst,
                            coldShutdown = coldShutdown,
                            weeklyTrend = weeklyTrend,
                            chargingEfficiency = chargeEff,
                            redactDeviceInfo = settings.redactDeviceInReports
                        )
                    )
                }

                val file = withContext(Dispatchers.IO) {
                    val dir = java.io.File(appCtx.cacheDir, "exports").apply { mkdirs() }
                    val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", java.util.Locale.US)
                        .withZone(java.time.ZoneId.systemDefault())
                        .format(java.time.Instant.ofEpochMilli(nowMs))
                    val f = java.io.File(dir, "voltlog_diagnostic_report_$stamp.md")
                    f.writeText(markdown, Charsets.UTF_8)
                    f
                }
                val uri = FileProvider.getUriForFile(appCtx, "${appCtx.packageName}.fileprovider", file)
                _exportEvents.emit(
                    ExportEvent.ShareFile(
                        uri = uri,
                        mimeType = "text/markdown",
                        fileName = file.name
                    )
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                _exportEvents.emit(ExportEvent.Error(err.message ?: "Unknown error"))
            } finally {
                _isExporting.value = false
            }
        }
    }

    fun importJsonBackup(context: Context, uri: Uri) {
        if (!_isImporting.compareAndSet(expect = false, update = true)) return
        val appCtx = context.applicationContext
        viewModelScope.launch {
            try {
                val jsonText = withContext(Dispatchers.IO) {
                    appCtx.contentResolver.openInputStream(uri)?.use { stream ->
                        readUtf8Bounded(stream, MAX_IMPORT_BYTES)
                    } ?: error("Unable to read selected file")
                }
                val result = batteryRepository.importJsonArchive(jsonText)
                _importEvents.emit(ImportEvent.Success(result))
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                _importEvents.emit(ImportEvent.Error(err.message ?: "Invalid backup JSON"))
            } finally {
                _isImporting.value = false
            }
        }
    }

    fun onLanguageChanged(context: Context) {
        val appCtx = context.applicationContext
        BatteryMonitorService.refreshLocaleIfRunning(appCtx, batteryRepository.isServiceRunning.value)
        VoltLogTileService.requestRefresh(appCtx)
        AppShortcutsManager.refreshShortcuts(appCtx)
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
        internal const val MAX_IMPORT_BYTES = 24 * 1024 * 1024 // 24 MB safety cap against OOM

        internal fun readUtf8Bounded(stream: java.io.InputStream, maxBytes: Int = MAX_IMPORT_BYTES): String {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = stream.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException("Backup file exceeds ${maxBytes / (1024 * 1024)} MB limit")
                }
                out.write(buf, 0, read)
            }
            return out.toString(Charsets.UTF_8.name())
        }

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
