package com.voltlog.battery.monitor

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.voltlog.battery.R
import com.voltlog.battery.VoltLogApp
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.util.AppLocaleManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Android Quick Settings tile displaying live VoltLog telemetry (e.g. "+4.2 A • 18W" or
 * "-380 mA • 30°C" / "Paused") with one-tap start/stop toggle for background monitoring.
 */
class VoltLogTileService : TileService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var refreshJob: Job? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    override fun onStartListening() {
        super.onStartListening()
        refreshJob?.cancel()
        refreshJob = serviceScope.launch {
            refreshTileUi()
        }
    }

    override fun onStopListening() {
        refreshJob?.cancel()
        refreshJob = null
        super.onStopListening()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val app = application as? VoltLogApp ?: return
        val repo = app.container.batteryRepository
        val currentlyRunning = repo.isServiceRunning.value

        refreshJob?.cancel()
        if (currentlyRunning) {
            val stopped = BatteryMonitorService.stop(applicationContext)
            refreshJob = serviceScope.launch {
                if (!stopped) {
                    runCatchingNonCancellation { app.container.settingsRepository.setMonitoringEnabled(false) }
                    runCatchingNonCancellation { repo.closeActiveSession() }
                    repo.setServiceRunning(false)
                }
                val tempUnit = runCatchingNonCancellation {
                    app.container.settingsRepository.getCurrentSettings().temperatureUnit
                }.getOrDefault(TemperatureUnit.CELSIUS)
                applyTileState(isRunning = false, reading = repo.liveReading.value, temperatureUnit = tempUnit)
            }
        } else {
            val started = BatteryMonitorService.start(applicationContext)
            refreshJob = serviceScope.launch {
                val snapshot = runCatchingNonCancellation { repo.captureLivePreview() }.getOrNull()
                val tempUnit = runCatchingNonCancellation {
                    app.container.settingsRepository.getCurrentSettings().temperatureUnit
                }.getOrDefault(TemperatureUnit.CELSIUS)
                applyTileState(
                    isRunning = started || repo.isServiceRunning.value,
                    reading = snapshot,
                    temperatureUnit = tempUnit
                )
            }
        }
    }

    private suspend fun refreshTileUi() {
        val app = application as? VoltLogApp ?: return
        val repo = app.container.batteryRepository
        val isRunning = repo.isServiceRunning.value
        val cached = repo.liveReading.value
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isInteractive = pm?.isInteractive ?: true
        val nowElapsed = SystemClock.elapsedRealtime()
        val isStale = cached == null ||
            nowElapsed < cached.elapsedRealtimeMs ||
            (nowElapsed - cached.elapsedRealtimeMs) >= TILE_FRESH_READING_MS
        val reading = if (isInteractive && isStale) {
            runCatchingNonCancellation { repo.captureLivePreview() }.getOrNull() ?: cached
        } else {
            cached
        }
        val tempUnit = runCatchingNonCancellation {
            app.container.settingsRepository.getCurrentSettings().temperatureUnit
        }.getOrDefault(TemperatureUnit.CELSIUS)
        applyTileState(isRunning = isRunning, reading = reading, temperatureUnit = tempUnit)
    }

    private fun applyTileState(
        isRunning: Boolean,
        reading: LiveBatteryReading?,
        temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS
    ) {
        val tile = qsTile ?: return
        val localized = AppLocaleManager.wrapContext(this)
        tile.label = localized.getString(R.string.app_name)
        tile.state = if (isRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = formatSubtitle(localized, isRunning, reading, temperatureUnit)
        }
        tile.updateTile()
    }

    private fun formatSubtitle(
        localized: Context,
        isRunning: Boolean,
        reading: LiveBatteryReading?,
        temperatureUnit: TemperatureUnit
    ): String {
        if (!isRunning) {
            return localized.getString(R.string.tile_subtitle_paused)
        }
        if (reading == null) {
            return localized.getString(R.string.tile_subtitle_active)
        }
        if (reading.mode == SessionMode.IDLE_SCREEN_OFF) {
            return "${localized.getString(R.string.mode_idle)} • ${reading.levelPercent}%"
        }
        val ma = reading.currentNowMa
        val watts = reading.powerW?.takeIf(Double::isFinite)
        val displayTemp = if (temperatureUnit == TemperatureUnit.FAHRENHEIT) {
            FormatUtils.celsiusToFahrenheit(reading.temperatureC)
        } else {
            reading.temperatureC
        }
        val cleanTemp = if (displayTemp.isFinite() && abs(displayTemp) < 0.5) 0.0 else displayTemp
        val tempUnitSuffix = if (temperatureUnit == TemperatureUnit.FAHRENHEIT) "°F" else "°C"
        val tempText = String.format(Locale.getDefault(), "%.0f%s", cleanTemp, tempUnitSuffix)
        if (ma != null && ma.isFinite()) {
            val rounded = ma.roundToInt()
            if (abs(rounded) >= 1000) {
                val sign = if (ma > 0) "+" else ""
                val ampsText = String.format(Locale.getDefault(), "%s%.1f A", sign, ma / 1000.0)
                val wattText = watts?.let {
                    String.format(Locale.getDefault(), "%.0fW", abs(it))
                } ?: "${reading.levelPercent}%"
                return "$ampsText • $wattText"
            } else {
                val sign = if (rounded > 0) "+" else ""
                return "$sign$rounded mA • $tempText"
            }
        }
        return "${reading.levelPercent}% • $tempText"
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

    companion object {
        private const val TILE_FRESH_READING_MS = 5_000L

        fun requestRefresh(context: Context) {
            runCatching {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, VoltLogTileService::class.java)
                )
            }
        }
    }
}
