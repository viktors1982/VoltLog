package com.voltlog.battery.monitor

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.voltlog.battery.MainActivity
import com.voltlog.battery.R
import com.voltlog.battery.VoltLogApp
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.StatusIconMode
import com.voltlog.battery.data.prefs.VoltLogSettings
import com.voltlog.battery.domain.BatteryAlertEngine
import com.voltlog.battery.domain.BatteryAlertEvent
import com.voltlog.battery.domain.BatteryAlertType
import com.voltlog.battery.domain.BatteryAnalyticsEngine
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.util.AppLocaleManager
import com.voltlog.battery.widget.VoltLogGlanceWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Foreground monitoring service using FOREGROUND_SERVICE_TYPE_SPECIAL_USE (Android 14/15/16/17).
 *
 * Power-friendly adaptive design:
 *  - Screen ON or Charging: actively logs samples at the user's configured interval.
 *  - Screen OFF + Unplugged (Idle / Dīkstāve): records exact transition boundaries and STOPS
 *    periodic polling with ZERO WakeLocks so the phone enters Android Doze / Deep Sleep normally.
 *    True idle drain & Deep Sleep % are computed from hardware chargeCounter & uptime deltas.
 */
class BatteryMonitorService : LifecycleService() {

    private val container by lazy { (application as VoltLogApp).container }
    private val notificationManager by lazy {
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }
    private val powerManager by lazy {
        getSystemService(Context.POWER_SERVICE) as PowerManager
    }

    private sealed interface MonitorEvent {
        data class StartupSnapshot(val generation: Long) : MonitorEvent
        data class StateTransition(
            val screenOnOverride: Boolean?,
            val batteryIntent: Intent?
        ) : MonitorEvent
        data object PollTick : MonitorEvent
    }

    private val alertEngine = BatteryAlertEngine()
    private val floatingHudOverlay by lazy {
        FloatingHudOverlay(this) { newX, newY ->
            lifecycleScope.launch {
                runCatchingNonCancellation {
                    container.settingsRepository.setFloatingHudPosition(newX, newY)
                }
            }
        }
    }

    @Volatile
    private var cachedSettings: VoltLogSettings = VoltLogSettings()
    private var settingsObserverJob: Job? = null
    private var lastWidgetUpdateElapsedMs: Long = Long.MIN_VALUE

    private var pollingJob: Job? = null
    private var startupJob: Job? = null
    private var eventConsumerJob: Job? = null
    private var eventChannel: Channel<MonitorEvent>? = null
    private var stopJob: Job? = null
    private val inFlightLifecycleJobs: MutableSet<Job> = Collections.synchronizedSet(mutableSetOf())
    private val inFlightWorkerJobs: MutableSet<Job> = Collections.synchronizedSet(mutableSetOf())
    private val pollTickPending = AtomicBoolean(false)
    private var lifecycleGeneration: Long = 0L
    private var receiverRegistered = false
    private var lastKnownScreenOn: Boolean? = null
    @Volatile
    private var isStopping = false

    private var lastLoggedLevelPercent: Int = -1
    private var lastLoggedChargeStatus: BatteryChargeStatus? = null
    private var lastLoggedPlugType: PlugType? = null

    private val systemEventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (isStopping) return
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    lastKnownScreenOn = false
                    handleStateTransition(screenOnOverride = false, batteryIntent = null)
                }

                Intent.ACTION_SCREEN_ON -> {
                    lastKnownScreenOn = true
                    handleStateTransition(screenOnOverride = true, batteryIntent = null)
                }

                Intent.ACTION_POWER_CONNECTED,
                Intent.ACTION_POWER_DISCONNECTED,
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    handleStateTransition(screenOnOverride = null, batteryIntent = null)
                }

                Intent.ACTION_BATTERY_CHANGED -> {
                    val rawLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val rawScale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    val levelPercent = if (rawLevel >= 0 && rawScale > 0) {
                        ((rawLevel * 100.0) / rawScale).roundToInt().coerceIn(0, 100)
                    } else {
                        lastLoggedLevelPercent
                    }
                    val chargeStatus = BatteryHardwareReader.mapChargeStatus(
                        intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
                    )
                    val plugType = BatteryHardwareReader.mapPlugType(
                        intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                    )

                    // Receiver is registered only after startup snapshot runs:
                    //  - If baseline is missing (transient startup failure), accept this broadcast to recover it.
                    //  - Otherwise ignore routine voltage/temperature jitter so user samplingIntervalSeconds
                    //    is respected while active and screen-off idle remains completely passive.
                    val prevStatus = lastLoggedChargeStatus
                    val statusOrPlugChanged = prevStatus == null ||
                        chargeStatus != prevStatus ||
                        plugType != lastLoggedPlugType
                    val levelChanged = lastLoggedLevelPercent != -1 && levelPercent != lastLoggedLevelPercent

                    if (statusOrPlugChanged || levelChanged) {
                        lastLoggedLevelPercent = levelPercent
                        lastLoggedChargeStatus = chargeStatus
                        lastLoggedPlugType = plugType
                        handleStateTransition(screenOnOverride = null, batteryIntent = Intent(intent))
                    }
                }
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        startObservingSettings()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        createNotificationChannels()
        floatingHudOverlay.onDisplayBoundsChanged()
        if (!isStopping && container.batteryRepository.isServiceRunning.value) {
            container.batteryRepository.liveReading.value?.let { updateNotification(it) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        if (intent?.action == ACTION_REFRESH_LOCALE) {
            createNotificationChannels()
            val running = !isStopping && container.batteryRepository.isServiceRunning.value
            if (running) {
                container.batteryRepository.liveReading.value?.let { updateNotification(it) }
            } else {
                stopSelf(startId)
            }
            return if (running) START_STICKY else START_NOT_STICKY
        }

        if (intent?.action == ACTION_HIDE_HUD) {
            cachedSettings = cachedSettings.copy(floatingHudEnabled = false)
            floatingHudOverlay.hide()
            val running = container.batteryRepository.isServiceRunning.value
            if (running) {
                container.batteryRepository.liveReading.value?.let { updateNotification(it) }
            }
            lifecycleScope.launch {
                runCatchingNonCancellation {
                    container.settingsRepository.setFloatingHudEnabled(false)
                }
                if (!container.batteryRepository.isServiceRunning.value) {
                    stopSelf(startId)
                }
            }
            return if (running) START_STICKY else START_NOT_STICKY
        }

        if (intent?.action == ACTION_STOP) {
            if (isStopping && stopJob?.isActive == true) {
                return START_NOT_STICKY
            }
            val gen = ++lifecycleGeneration
            isStopping = true
            unregisterSystemReceiverIfNeeded()
            container.networkTypeMonitor.stop()
            floatingHudOverlay.hide()
            lastKnownScreenOn = null
            pollTickPending.set(false)
            alertEngine.reset()

            val activeStartupJob = startupJob
            startupJob = null
            pollingJob?.cancel()
            pollingJob = null
            eventConsumerJob?.cancel()
            eventConsumerJob = null
            eventChannel?.close()
            eventChannel = null
            activeStartupJob?.cancel()

            // Cancel every tracked worker and join EVERY in-flight lifecycle + worker job
            // (including any earlier cancelled startupJob whose prior joiner was cancelled)
            // before disabling monitoring or closing the active Room session.
            val workerJobs = snapshotJobs(inFlightWorkerJobs)
            workerJobs.forEach { it.cancel() }
            val jobsToAwait = snapshotJobs(inFlightLifecycleJobs) + workerJobs

            lastLoggedLevelPercent = -1
            lastLoggedChargeStatus = null
            lastLoggedPlugType = null

            stopJob = trackJob(inFlightLifecycleJobs, lifecycleScope.launch {
                jobsToAwait.forEach { it.join() }
                if (lifecycleGeneration != gen) return@launch
                runCatchingNonCancellation { container.settingsRepository.setMonitoringEnabled(false) }
                runCatchingNonCancellation { container.batteryRepository.closeActiveSession() }
                if (lifecycleGeneration == gen) {
                    stopMonitoringAndSelf(startId)
                }
            })
            return START_NOT_STICKY
        }

        val gen = ++lifecycleGeneration
        isStopping = false

        val initialNotification = buildNotification(container.batteryRepository.liveReading.value)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        val startedForeground = runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                initialNotification,
                fgsType
            )
        }.isSuccess

        if (!startedForeground) {
            isStopping = true
            container.batteryRepository.setServiceRunning(false)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        container.batteryRepository.setServiceRunning(true)
        container.networkTypeMonitor.start()
        runCatching { notificationManager.cancel(BOOT_INTERRUPTION_NOTIFICATION_ID) }
        VoltLogTileService.requestRefresh(this)

        val priorStartupJob = startupJob
        startupJob = null
        priorStartupJob?.cancel()
        val priorLifecycleJobs = snapshotJobs(inFlightLifecycleJobs)
        stopJob = null

        val isSystemStickyRestart = (intent == null)
        val isAutoResumed = intent?.getBooleanExtra(EXTRA_AUTO_RESUMED, false) == true
        startupJob = trackJob(inFlightLifecycleJobs, lifecycleScope.launch {
            priorLifecycleJobs.forEach { it.join() }
            if (lifecycleGeneration != gen || isStopping) return@launch

            if (isSystemStickyRestart) {
                val settings = runCatchingNonCancellation {
                    container.settingsRepository.getCurrentSettings()
                }.getOrNull()
                if (settings != null) {
                    cachedSettings = settings
                }
                if (settings?.monitoringEnabled != true) {
                    if (lifecycleGeneration == gen) {
                        stopMonitoringAndSelf(startId)
                    }
                    return@launch
                }
            } else {
                runCatchingNonCancellation {
                    cachedSettings = container.settingsRepository.getCurrentSettings()
                    container.settingsRepository.setMonitoringEnabled(true)
                    // Preserve interruption timestamp on silent auto-resume so the user can see
                    // the gap notice in Dashboard until they dismiss it or manually tap Resume.
                    if (!isAutoResumed && cachedSettings.lastInterruptionTimestampMs > 0L) {
                        container.settingsRepository.setLastInterruptionTimestampMs(0L)
                    }
                }
            }

            if (lifecycleGeneration != gen || isStopping) return@launch

            startEventConsumer()
            eventChannel?.trySend(MonitorEvent.StartupSnapshot(gen))
        })

        return START_STICKY
    }

    override fun onDestroy() {
        isStopping = true
        lifecycleGeneration++
        pollTickPending.set(false)
        lastKnownScreenOn = null
        alertEngine.reset()
        settingsObserverJob?.cancel()
        settingsObserverJob = null
        pollingJob = null
        startupJob = null
        eventConsumerJob = null
        stopJob = null
        eventChannel?.close()
        eventChannel = null
        snapshotJobs(inFlightWorkerJobs).forEach { it.cancel() }
        snapshotJobs(inFlightLifecycleJobs).forEach { it.cancel() }
        unregisterSystemReceiverIfNeeded()
        container.networkTypeMonitor.stop()
        floatingHudOverlay.hide()
        container.batteryRepository.setServiceRunning(false)
        VoltLogTileService.requestRefresh(this)
        super.onDestroy()
    }

    private fun startObservingSettings() {
        settingsObserverJob?.cancel()
        settingsObserverJob = lifecycleScope.launch {
            container.settingsRepository.settingsFlow.collect { latest ->
                val previous = cachedSettings
                val iconChanged = latest.statusIconMode != previous.statusIconMode
                val tempUnitChanged = latest.temperatureUnit != previous.temperatureUnit
                val liveUpdatesChanged = latest.liveChargingUpdatesEnabled != previous.liveChargingUpdatesEnabled
                val hudChanged = latest.floatingHudEnabled != previous.floatingHudEnabled ||
                    latest.floatingHudPassThrough != previous.floatingHudPassThrough ||
                    latest.floatingHudMetricMode != previous.floatingHudMetricMode ||
                    latest.floatingHudSizeMode != previous.floatingHudSizeMode ||
                    tempUnitChanged
                val thresholdsChanged = latest.toAlertThresholds() != previous.toAlertThresholds()
                cachedSettings = latest
                if (!isStopping && container.batteryRepository.isServiceRunning.value) {
                    val live = container.batteryRepository.liveReading.value
                    if (hudChanged) {
                        syncFloatingHud(live)
                    }
                    if (live != null) {
                        if (iconChanged || liveUpdatesChanged || hudChanged || tempUnitChanged) {
                            updateNotification(live)
                        }
                        if (thresholdsChanged) {
                            evaluateAndDispatchAlerts(live)
                        }
                    }
                } else {
                    floatingHudOverlay.hide()
                }
            }
        }
    }

    private fun trackJob(registry: MutableSet<Job>, job: Job): Job {
        registry.add(job)
        job.invokeOnCompletion { registry.remove(job) }
        return job
    }

    private fun snapshotJobs(registry: MutableSet<Job>): List<Job> {
        return synchronized(registry) { registry.toList() }
    }

    private fun updateLastLoggedState(reading: LiveBatteryReading) {
        lastLoggedLevelPercent = reading.levelPercent
        lastLoggedChargeStatus = reading.chargeStatus
        lastLoggedPlugType = reading.plugType
    }

    private fun evaluateAndDispatchAlerts(reading: LiveBatteryReading) {
        val settings = cachedSettings
        val dispatch = alertEngine.evaluateWithQuietSplit(
            reading = reading,
            thresholds = settings.toAlertThresholds()
        )
        dispatch.notifiableAlerts.forEach { event ->
            postAlertNotification(event)
        }
        // Emit silent local Tasker / MacroDroid broadcasts for ALL triggered alerts even during
        // Quiet Hours so overnight 80% smart-plug cutoffs execute without waking the user.
        if (settings.automationBroadcastsEnabled) {
            dispatch.allTriggeredAlerts.forEach { event ->
                AutomationBroadcastEmitter.emitAlert(
                    context = this,
                    event = event,
                    designCapacityMah = settings.designCapacityMah
                )
            }
        }
    }

    private suspend fun refreshExternalSurfaces(
        reading: LiveBatteryReading,
        forceWidgetUpdate: Boolean
    ) {
        if (isStopping) return
        // Preserve 0-WakeLock overnight Deep Sleep: avoid waking Launcher/SystemUI for widget or
        // Quick Settings tile refreshes while the screen is OFF and unplugged. Surfaces refresh
        // immediately on ACTION_SCREEN_ON or ACTION_POWER_CONNECTED.
        if (reading.mode == SessionMode.IDLE_SCREEN_OFF) return

        val nowElapsed = SystemClock.elapsedRealtime()
        val shouldUpdateWidget = forceWidgetUpdate ||
            lastWidgetUpdateElapsedMs == Long.MIN_VALUE ||
            (nowElapsed - lastWidgetUpdateElapsedMs) >= WIDGET_UPDATE_THROTTLE_MS
        if (shouldUpdateWidget) {
            lastWidgetUpdateElapsedMs = nowElapsed
            runCatchingNonCancellation { VoltLogGlanceWidget.updateIfPlaced(this) }
        }
        if (forceWidgetUpdate) {
            VoltLogTileService.requestRefresh(this)
        }
    }

    private fun startEventConsumer() {
        if (eventConsumerJob?.isActive == true && eventChannel != null) return
        eventChannel?.close()
        pollTickPending.set(false)
        val channel = Channel<MonitorEvent>(Channel.UNLIMITED)
        eventChannel = channel
        eventConsumerJob = trackJob(inFlightWorkerJobs, lifecycleScope.launch {
            for (event in channel) {
                if (isStopping) break
                when (event) {
                    is MonitorEvent.StartupSnapshot -> {
                        if (lifecycleGeneration != event.generation) continue
                        val effectiveScreenOverride = lastKnownScreenOn
                        val reading = runCatchingNonCancellation {
                            container.batteryRepository.recordSample(
                                screenOnOverride = effectiveScreenOverride
                            )
                        }.getOrNull()
                        if (isStopping) break
                        if (reading != null) {
                            updateLastLoggedState(reading)
                            updateNotification(reading)
                            syncFloatingHud(reading)
                            evaluateAndDispatchAlerts(reading)
                            refreshExternalSurfaces(reading = reading, forceWidgetUpdate = true)
                            reconcilePolling(
                                isScreenOn = lastKnownScreenOn ?: reading.isScreenOn,
                                isPlugged = reading.plugType != PlugType.NONE
                            )
                        } else {
                            reconcilePolling(
                                isScreenOn = lastKnownScreenOn ?: powerManager.isInteractive,
                                isPlugged = false
                            )
                        }
                        registerSystemReceiverIfNeeded()
                    }

                    is MonitorEvent.StateTransition -> {
                        val effectiveScreenOverride = event.screenOnOverride ?: lastKnownScreenOn
                        val reading = runCatchingNonCancellation {
                            container.batteryRepository.recordSample(
                                batteryIntentOverride = event.batteryIntent,
                                screenOnOverride = effectiveScreenOverride
                            )
                        }.getOrNull()
                        if (isStopping) break
                        if (reading != null) {
                            updateLastLoggedState(reading)
                            updateNotification(reading)
                            syncFloatingHud(reading)
                            evaluateAndDispatchAlerts(reading)
                            refreshExternalSurfaces(reading = reading, forceWidgetUpdate = true)
                            reconcilePolling(
                                isScreenOn = effectiveScreenOverride ?: reading.isScreenOn,
                                isPlugged = reading.plugType != PlugType.NONE
                            )
                        } else if (effectiveScreenOverride != null) {
                            val isPlugged = lastLoggedPlugType != null && lastLoggedPlugType != PlugType.NONE
                            reconcilePolling(
                                isScreenOn = effectiveScreenOverride,
                                isPlugged = isPlugged
                            )
                        }
                    }

                    MonitorEvent.PollTick -> {
                        pollTickPending.set(false)
                        if (isStopping || pollingJob?.isActive != true) continue
                        val effectiveScreenOverride = lastKnownScreenOn
                        val reading = runCatchingNonCancellation {
                            container.batteryRepository.recordSample(
                                screenOnOverride = effectiveScreenOverride
                            )
                        }.getOrNull() ?: continue
                        if (isStopping) break
                        updateLastLoggedState(reading)
                        updateNotification(reading)
                        syncFloatingHud(reading)
                        evaluateAndDispatchAlerts(reading)
                        refreshExternalSurfaces(reading = reading, forceWidgetUpdate = false)
                        val isScreenOn = lastKnownScreenOn ?: powerManager.isInteractive
                        reconcilePolling(
                            isScreenOn = isScreenOn,
                            isPlugged = reading.plugType != PlugType.NONE
                        )
                    }
                }
            }
        })
    }

    private fun handleStateTransition(screenOnOverride: Boolean?, batteryIntent: Intent?) {
        if (isStopping) return
        eventChannel?.trySend(
            MonitorEvent.StateTransition(
                screenOnOverride = screenOnOverride,
                batteryIntent = batteryIntent
            )
        )
    }

    private fun reconcilePolling(isScreenOn: Boolean, isPlugged: Boolean) {
        if (isStopping) {
            pollingJob?.cancel()
            pollingJob = null
            pollTickPending.set(false)
            return
        }
        val shouldPollActively = isScreenOn || isPlugged
        if (!shouldPollActively) {
            pollingJob?.cancel()
            pollingJob = null
            pollTickPending.set(false)
            return
        }

        if (pollingJob?.isActive == true) return

        pollingJob = trackJob(inFlightWorkerJobs, lifecycleScope.launch {
            while (isActive && !isStopping) {
                val intervalMs = cachedSettings.samplingIntervalSeconds.coerceIn(2, 60) * 1000L
                delay(intervalMs)

                if (isStopping) break

                if (pollTickPending.compareAndSet(false, true)) {
                    val sent = eventChannel?.trySend(MonitorEvent.PollTick)?.isSuccess == true
                    if (!sent) {
                        pollTickPending.set(false)
                    }
                }
            }
        })
    }

    private fun registerSystemReceiverIfNeeded() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        ContextCompat.registerReceiver(
            this,
            systemEventReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
    }

    private fun unregisterSystemReceiverIfNeeded() {
        if (!receiverRegistered) return
        runCatching { unregisterReceiver(systemEventReceiver) }
        receiverRegistered = false
        lastKnownScreenOn = null
    }

    private fun syncFloatingHud(reading: LiveBatteryReading?) {
        val settings = cachedSettings
        if (isStopping || !settings.floatingHudEnabled) {
            floatingHudOverlay.hide()
            return
        }
        floatingHudOverlay.syncState(
            enabled = true,
            passThrough = settings.floatingHudPassThrough,
            posX = settings.floatingHudPosX,
            posY = settings.floatingHudPosY,
            reading = reading,
            temperatureUnit = settings.temperatureUnit,
            metricMode = settings.floatingHudMetricMode,
            sizeMode = settings.floatingHudSizeMode
        )
    }

    private suspend fun stopMonitoringAndSelf(startId: Int? = null) {
        pollingJob?.cancel()
        pollingJob = null
        pollTickPending.set(false)
        eventConsumerJob?.cancel()
        eventConsumerJob = null
        eventChannel?.close()
        eventChannel = null
        unregisterSystemReceiverIfNeeded()
        container.networkTypeMonitor.stop()
        floatingHudOverlay.hide()
        container.batteryRepository.setServiceRunning(false)
        VoltLogTileService.requestRefresh(this)
        withTimeoutOrNull(2_000L) {
            runCatchingNonCancellation { VoltLogGlanceWidget.updateIfPlaced(this@BatteryMonitorService) }
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (startId != null) {
            stopSelf(startId)
        } else {
            stopSelf()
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

    private fun localizedContext(): Context = AppLocaleManager.wrapContext(this)

    private fun createNotificationChannels() {
        val localized = localizedContext()
        val monitorChannel = NotificationChannel(
            CHANNEL_ID,
            localized.getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = localized.getString(R.string.notif_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        notificationManager.createNotificationChannel(monitorChannel)

        val liveChargingChannel = NotificationChannel(
            LIVE_CHARGING_CHANNEL_ID,
            localized.getString(R.string.notif_live_charging_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = localized.getString(R.string.notif_live_charging_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        notificationManager.createNotificationChannel(liveChargingChannel)

        val alertsChannel = NotificationChannel(
            ALERT_CHANNEL_ID,
            localized.getString(R.string.alert_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = localized.getString(R.string.alert_channel_desc)
            setShowBadge(true)
            enableVibration(true)
        }
        notificationManager.createNotificationChannel(alertsChannel)
    }

    private fun postAlertNotification(event: BatteryAlertEvent) {
        val localized = localizedContext()
        val openAppIntent = PendingIntent.getActivity(
            this,
            100 + event.type.ordinal,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val reading = event.reading
        val tempUnit = cachedSettings.temperatureUnit
        val tempStr = FormatUtils.formatTemp(reading.temperatureC, tempUnit)

        val (title, body) = when (event.type) {
            BatteryAlertType.CHARGE_TARGET_REACHED -> {
                val target = event.thresholdValue ?: reading.levelPercent
                localized.getString(R.string.alert_charge_target_title, reading.levelPercent) to
                    localized.getString(R.string.alert_charge_target_body, target)
            }

            BatteryAlertType.LOW_BATTERY -> {
                localized.getString(R.string.alert_low_battery_title, reading.levelPercent) to
                    localized.getString(R.string.alert_low_battery_body, event.thresholdValue ?: reading.levelPercent)
            }

            BatteryAlertType.HIGH_TEMPERATURE -> {
                val thresholdStr = FormatUtils.formatTempThreshold(event.thresholdValue ?: 40, tempUnit)
                localized.getString(R.string.alert_high_temp_title, tempStr) to
                    localized.getString(R.string.alert_high_temp_body_formatted, thresholdStr)
            }

            BatteryAlertType.COLD_CHARGING -> {
                val coldThresholdStr = FormatUtils.formatTempThreshold(5, tempUnit)
                localized.getString(R.string.alert_cold_charge_title, tempStr) to
                    localized.getString(R.string.alert_cold_charge_body_formatted, coldThresholdStr)
            }

            BatteryAlertType.THERMAL_THROTTLING -> {
                localized.getString(R.string.alert_thermal_throttle_title) to
                    localized.getString(R.string.alert_thermal_throttle_body, tempStr)
            }

            BatteryAlertType.FULL_CHARGE_COMPLETE -> {
                localized.getString(R.string.alert_full_charge_title) to
                    localized.getString(R.string.alert_full_charge_body)
            }

            BatteryAlertType.SLOW_CHARGER_DETECTED -> {
                val wattsStr = FormatUtils.formatAbsWatts(reading.powerW)
                localized.getString(R.string.alert_slow_charger_title, wattsStr) to
                    localized.getString(R.string.alert_slow_charger_body)
            }

            BatteryAlertType.LITHIUM_PLATING_RISK -> {
                val cRateVal = (event.thresholdValue ?: 50) / 100.0
                localized.getString(R.string.alert_lithium_plating_title, tempStr) to
                    localized.getString(R.string.alert_lithium_plating_body, cRateVal)
            }

            BatteryAlertType.TRICKLE_SOAK_WARNING -> {
                val mins = event.thresholdValue ?: 45
                localized.getString(R.string.alert_trickle_soak_title, reading.levelPercent) to
                    localized.getString(R.string.alert_trickle_soak_body, mins)
            }

            BatteryAlertType.RAPID_HEATING -> {
                val riseC = (event.thresholdValue ?: 30) / 10.0
                val deltaStr = FormatUtils.formatSignedTempDelta(riseC, tempUnit)
                localized.getString(R.string.alert_rapid_heating_title, tempStr) to
                    localized.getString(R.string.alert_rapid_heating_body, deltaStr)
            }

            BatteryAlertType.UNSTABLE_CHARGER_SAFETY -> {
                val mvStr = FormatUtils.formatVoltageV(reading.voltageMv)
                localized.getString(R.string.alert_unstable_charger_title) to
                    localized.getString(R.string.alert_unstable_charger_body, mvStr)
            }

            BatteryAlertType.USB_DATA_PORT_SECURITY -> {
                val isActiveHost = (event.thresholdValue ?: 1) >= 2
                if (isActiveHost) {
                    localized.getString(R.string.alert_usb_security_host_title) to
                        localized.getString(R.string.alert_usb_security_host_body)
                } else {
                    localized.getString(R.string.alert_usb_security_title) to
                        localized.getString(R.string.alert_usb_security_body)
                }
            }

            BatteryAlertType.DEEP_DISCHARGE_VOLTAGE_GUARD -> {
                val mvStr = FormatUtils.formatVoltageV(reading.voltageMv)
                localized.getString(R.string.alert_deep_discharge_title, mvStr) to
                    localized.getString(R.string.alert_deep_discharge_body, reading.levelPercent)
            }
        }

        val notif = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_battery_monitor)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openAppIntent)
            .build()

        runCatching {
            notificationManager.notify(ALERT_NOTIFICATION_BASE_ID + event.type.ordinal, notif)
        }
    }

    private fun updateNotification(reading: LiveBatteryReading) {
        runCatching {
            notificationManager.notify(NOTIFICATION_ID, buildNotification(reading))
        }
    }

    private fun buildNotification(reading: LiveBatteryReading?): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BatteryMonitorService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val showHideHudAction = cachedSettings.floatingHudEnabled && FloatingHudOverlay.canDrawOverlays(this)
        val hideHudIntent = if (showHideHudAction) {
            PendingIntent.getService(
                this,
                2,
                Intent(this, BatteryMonitorService::class.java).apply { action = ACTION_HIDE_HUD },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            null
        }

        if (Build.VERSION.SDK_INT >= 36 &&
            cachedSettings.liveChargingUpdatesEnabled &&
            reading != null &&
            reading.mode == SessionMode.CHARGING
        ) {
            val promoted = runCatching {
                buildLiveChargingNotificationApi36(
                    reading = reading,
                    openAppIntent = openAppIntent,
                    stopIntent = stopIntent,
                    hideHudIntent = hideHudIntent
                )
            }.getOrNull()
            if (promoted != null) {
                return promoted
            }
        }

        val localized = localizedContext()
        val title: String
        val content: String

        if (reading == null) {
            title = localized.getString(R.string.app_name)
            content = localized.getString(R.string.service_running)
        } else {
            val modeLabel = when (reading.mode) {
                SessionMode.CHARGING -> localized.getString(R.string.mode_charging)
                SessionMode.DISCHARGING_ACTIVE -> localized.getString(R.string.mode_discharging)
                SessionMode.IDLE_SCREEN_OFF -> localized.getString(R.string.mode_idle)
                SessionMode.FULL_PLUGGED -> localized.getString(R.string.mode_full_plugged)
            }

            if (reading.mode == SessionMode.IDLE_SCREEN_OFF) {
                title = "$modeLabel • ${reading.levelPercent}%"
                content = localized.getString(R.string.notif_idle_passive)
            } else {
                val currentText = reading.currentNowMa?.let { ma ->
                    val rounded = ma.roundToInt()
                    val sign = if (rounded > 0) "+" else ""
                    "$sign$rounded mA"
                } ?: "—"

                val powerText = reading.powerW?.let { w ->
                    val cleanW = if (abs(w) < 0.05) 0.0 else w
                    val sign = if (cleanW > 0.0) "+" else ""
                    String.format(Locale.getDefault(), "%s%.1f W", sign, cleanW)
                } ?: "—"

                val tempText = FormatUtils.formatTempCompact(reading.temperatureC, cachedSettings.temperatureUnit)
                val voltText = String.format(Locale.getDefault(), "%.2f V", reading.voltageV)

                title = "$modeLabel • ${reading.levelPercent}% • $currentText"
                content = "$powerText • $voltText • $tempText"
            }
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .addAction(0, localized.getString(R.string.notif_action_stop), stopIntent)

        if (hideHudIntent != null) {
            builder.addAction(0, localized.getString(R.string.notif_action_hide_hud), hideHudIntent)
        }

        val iconMode = cachedSettings.statusIconMode
        val dynamicIcon = if (reading != null &&
            reading.mode != SessionMode.IDLE_SCREEN_OFF &&
            iconMode != StatusIconMode.BATTERY
        ) {
            runCatching {
                DynamicStatusIconRenderer.render(reading, iconMode, cachedSettings.temperatureUnit)
            }.getOrNull()
        } else {
            null
        }

        if (dynamicIcon != null) {
            builder.setSmallIcon(dynamicIcon)
        } else {
            builder.setSmallIcon(R.drawable.ic_stat_battery_monitor)
        }

        return builder.build()
    }

    @RequiresApi(36)
    private fun buildLiveChargingNotificationApi36(
        reading: LiveBatteryReading,
        openAppIntent: PendingIntent,
        stopIntent: PendingIntent,
        hideHudIntent: PendingIntent?
    ): Notification {
        val powerText = reading.powerW?.takeIf(Double::isFinite)?.let { w ->
            val cleanW = if (abs(w) < 0.05) 0.0 else w
            val sign = if (cleanW > 0.0) "+" else ""
            String.format(Locale.getDefault(), "%s%.1f W", sign, cleanW)
        } ?: reading.currentNowMa?.takeIf(Double::isFinite)?.let { ma ->
            val rounded = ma.roundToInt()
            val sign = if (rounded > 0) "+" else ""
            "$sign$rounded mA"
        } ?: "—"

        val eta = BatteryAnalyticsEngine.estimateEta(
            levelPercent = reading.levelPercent,
            chargeCounterUah = reading.chargeCounterUah,
            designCapacityMah = cachedSettings.designCapacityMah,
            signedAvgCurrentMa = reading.currentNowMa ?: reading.currentAvgMa,
            mode = reading.mode
        )
        val localized = localizedContext()
        val etaPart = when {
            eta.minutesTo80 != null -> "${localized.getString(R.string.widget_eta_80_short)} ${FormatUtils.formatEtaMinutes(eta.minutesTo80)}"
            eta.minutesToFull != null -> "${localized.getString(R.string.widget_eta_full_short)} ${FormatUtils.formatEtaMinutes(eta.minutesToFull)}"
            else -> null
        }
        val tempText = FormatUtils.formatTempCompact(reading.temperatureC, cachedSettings.temperatureUnit)
        val title = "${localized.getString(R.string.mode_charging)} • ${reading.levelPercent}% • $powerText"
        val content = listOfNotNull(etaPart, tempText, String.format(Locale.getDefault(), "%.2f V", reading.voltageV))
            .joinToString(" • ")

        val fastSegment = Notification.ProgressStyle.Segment(80)
            .setColor(COLOR_LIVE_FAST_SEGMENT)
        val taperSegment = Notification.ProgressStyle.Segment(20)
            .setColor(COLOR_LIVE_TAPER_SEGMENT)
        val milestone80 = Notification.ProgressStyle.Point(80)
            .setColor(COLOR_LIVE_FAST_SEGMENT)

        val progressStyle = Notification.ProgressStyle()
            .setProgressSegments(listOf(fastSegment, taperSegment))
            .setProgressPoints(listOf(milestone80))
            .setProgress(reading.levelPercent.coerceIn(0, 100))
            .setStyledByProgress(true)

        val builder = Notification.Builder(this, LIVE_CHARGING_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(openAppIntent)
            .setStyle(progressStyle)
            .setShortCriticalText(formatLiveChargingShortText(reading.levelPercent, reading.powerW))
            .addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
            .addAction(
                Notification.Action.Builder(null, localized.getString(R.string.notif_action_stop), stopIntent).build()
            )

        if (hideHudIntent != null) {
            builder.addAction(
                Notification.Action.Builder(null, localized.getString(R.string.notif_action_hide_hud), hideHudIntent).build()
            )
        }

        // Always use a crisp monochrome vector icon for promoted Live Update chips so the
        // status bar chip renders `[⚡] 64% 28W` instead of duplicating bitmap text next to
        // shortCriticalText (e.g. `[28W] 64% 28W`).
        builder.setSmallIcon(R.drawable.ic_stat_battery_monitor)

        return builder.build()
    }

    enum class AlertDeliveryStatus {
        READY,
        PERMISSION_DENIED,
        NOTIFICATIONS_DISABLED,
        ALERT_CHANNEL_BLOCKED
    }

    companion object {
        const val CHANNEL_ID = "voltlog_monitor_channel"
        const val LIVE_CHARGING_CHANNEL_ID = "voltlog_live_charging_channel"
        const val ALERT_CHANNEL_ID = "voltlog_alerts_channel"
        const val NOTIFICATION_ID = 1001
        const val BOOT_INTERRUPTION_NOTIFICATION_ID = 1002
        private const val ALERT_NOTIFICATION_BASE_ID = 2001
        private const val TEST_ALERT_NOTIFICATION_ID = 2099
        private const val WIDGET_UPDATE_THROTTLE_MS = 30_000L
        private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
        private const val COLOR_LIVE_FAST_SEGMENT = 0xFF2EE59D.toInt()
        private const val COLOR_LIVE_TAPER_SEGMENT = 0xFF38BDF8.toInt()
        const val ACTION_START = "com.voltlog.battery.action.START"
        const val ACTION_STOP = "com.voltlog.battery.action.STOP"
        const val ACTION_HIDE_HUD = "com.voltlog.battery.action.HIDE_HUD"
        const val ACTION_REFRESH_LOCALE = "com.voltlog.battery.action.REFRESH_LOCALE"
        const val EXTRA_AUTO_RESUMED = "com.voltlog.battery.extra.AUTO_RESUMED"

        fun checkAlertDeliveryStatus(context: Context): AlertDeliveryStatus {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return AlertDeliveryStatus.PERMISSION_DENIED
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return AlertDeliveryStatus.NOTIFICATIONS_DISABLED
            if (!nm.areNotificationsEnabled()) {
                return AlertDeliveryStatus.NOTIFICATIONS_DISABLED
            }
            val existingChannel = nm.getNotificationChannel(ALERT_CHANNEL_ID)
            if (existingChannel != null && existingChannel.importance == NotificationManager.IMPORTANCE_NONE) {
                return AlertDeliveryStatus.ALERT_CHANNEL_BLOCKED
            }
            return AlertDeliveryStatus.READY
        }

        fun refreshLocaleIfRunning(context: Context, isRunning: Boolean) {
            if (!isRunning) return
            val intent = Intent(context, BatteryMonitorService::class.java).apply {
                action = ACTION_REFRESH_LOCALE
            }
            runCatching { context.startService(intent) }
        }

        internal fun formatLiveChargingShortText(levelPercent: Int, powerW: Double?): String {
            val pct = levelPercent.coerceIn(0, 100)
            val watts = powerW?.takeIf { it.isFinite() && it >= 0.5 }
            return if (watts != null) {
                val wInt = watts.roundToInt()
                val combined = "${pct}% ${wInt}W"
                if (combined.length <= 7) combined else "${wInt}W"
            } else {
                "$pct%"
            }
        }

        fun start(context: Context, autoResumed: Boolean = false): Boolean {
            val intent = Intent(context, BatteryMonitorService::class.java).apply {
                action = ACTION_START
                if (autoResumed) {
                    putExtra(EXTRA_AUTO_RESUMED, true)
                }
            }
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.isSuccess
        }

        fun stop(context: Context): Boolean {
            val intent = Intent(context, BatteryMonitorService::class.java).apply {
                action = ACTION_STOP
            }
            return runCatching {
                context.startService(intent)
            }.isSuccess
        }

        fun sendTestAlertNotification(context: Context): AlertDeliveryStatus {
            val status = checkAlertDeliveryStatus(context)
            if (status != AlertDeliveryStatus.READY) return status

            val localized = AppLocaleManager.wrapContext(context)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return AlertDeliveryStatus.NOTIFICATIONS_DISABLED
            val alertsChannel = NotificationChannel(
                ALERT_CHANNEL_ID,
                localized.getString(R.string.alert_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = localized.getString(R.string.alert_channel_desc)
                setShowBadge(true)
                enableVibration(true)
            }
            nm.createNotificationChannel(alertsChannel)

            // Re-check effective channel importance in case the user previously muted it.
            val effectiveChannel = nm.getNotificationChannel(ALERT_CHANNEL_ID)
            if (effectiveChannel != null && effectiveChannel.importance == NotificationManager.IMPORTANCE_NONE) {
                return AlertDeliveryStatus.ALERT_CHANNEL_BLOCKED
            }

            val openAppIntent = PendingIntent.getActivity(
                context,
                TEST_ALERT_NOTIFICATION_ID,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val title = localized.getString(R.string.alert_test_title)
            val body = localized.getString(R.string.alert_test_body)
            val notif = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_battery_monitor)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(openAppIntent)
                .build()
            val posted = runCatching {
                nm.notify(TEST_ALERT_NOTIFICATION_ID, notif)
            }.isSuccess
            return if (posted) AlertDeliveryStatus.READY else AlertDeliveryStatus.NOTIFICATIONS_DISABLED
        }
    }
}
