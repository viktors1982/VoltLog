package com.voltlog.battery.monitor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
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
        if (!isStopping && container.batteryRepository.isServiceRunning.value) {
            container.batteryRepository.liveReading.value?.let { updateNotification(it) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        if (intent?.action == ACTION_STOP) {
            if (isStopping && stopJob?.isActive == true) {
                return START_NOT_STICKY
            }
            val gen = ++lifecycleGeneration
            isStopping = true
            unregisterSystemReceiverIfNeeded()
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
        VoltLogTileService.requestRefresh(this)

        val priorStartupJob = startupJob
        startupJob = null
        priorStartupJob?.cancel()
        val priorLifecycleJobs = snapshotJobs(inFlightLifecycleJobs)
        stopJob = null

        val isSystemStickyRestart = (intent == null)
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
                val thresholdsChanged = latest.toAlertThresholds() != previous.toAlertThresholds()
                cachedSettings = latest
                if (!isStopping && container.batteryRepository.isServiceRunning.value) {
                    val live = container.batteryRepository.liveReading.value
                    if (live != null) {
                        if (iconChanged) {
                            updateNotification(live)
                        }
                        if (thresholdsChanged) {
                            evaluateAndDispatchAlerts(live)
                        }
                    }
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
        val alerts = alertEngine.evaluate(
            reading = reading,
            thresholds = cachedSettings.toAlertThresholds()
        )
        alerts.forEach { postAlertNotification(it) }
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

    private suspend fun stopMonitoringAndSelf(startId: Int? = null) {
        pollingJob?.cancel()
        pollingJob = null
        pollTickPending.set(false)
        eventConsumerJob?.cancel()
        eventConsumerJob = null
        eventChannel?.close()
        eventChannel = null
        unregisterSystemReceiverIfNeeded()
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

    private fun createNotificationChannels() {
        val monitorChannel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        notificationManager.createNotificationChannel(monitorChannel)

        val alertsChannel = NotificationChannel(
            ALERT_CHANNEL_ID,
            getString(R.string.alert_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.alert_channel_desc)
            setShowBadge(true)
            enableVibration(true)
        }
        notificationManager.createNotificationChannel(alertsChannel)
    }

    private fun postAlertNotification(event: BatteryAlertEvent) {
        val openAppIntent = PendingIntent.getActivity(
            this,
            100 + event.type.ordinal,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val reading = event.reading
        val tempStr = String.format(Locale.getDefault(), "%.1f °C", reading.temperatureC)

        val (title, body) = when (event.type) {
            BatteryAlertType.CHARGE_TARGET_REACHED -> {
                val target = event.thresholdValue ?: reading.levelPercent
                getString(R.string.alert_charge_target_title, reading.levelPercent) to
                    getString(R.string.alert_charge_target_body, target)
            }

            BatteryAlertType.LOW_BATTERY -> {
                getString(R.string.alert_low_battery_title, reading.levelPercent) to
                    getString(R.string.alert_low_battery_body, event.thresholdValue ?: reading.levelPercent)
            }

            BatteryAlertType.HIGH_TEMPERATURE -> {
                getString(R.string.alert_high_temp_title, tempStr) to
                    getString(R.string.alert_high_temp_body, event.thresholdValue ?: 40)
            }

            BatteryAlertType.COLD_CHARGING -> {
                getString(R.string.alert_cold_charge_title, tempStr) to
                    getString(R.string.alert_cold_charge_body)
            }

            BatteryAlertType.THERMAL_THROTTLING -> {
                getString(R.string.alert_thermal_throttle_title) to
                    getString(R.string.alert_thermal_throttle_body, tempStr)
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

        val title: String
        val content: String

        if (reading == null) {
            title = getString(R.string.app_name)
            content = getString(R.string.service_running)
        } else {
            val modeLabel = when (reading.mode) {
                SessionMode.CHARGING -> getString(R.string.mode_charging)
                SessionMode.DISCHARGING_ACTIVE -> getString(R.string.mode_discharging)
                SessionMode.IDLE_SCREEN_OFF -> getString(R.string.mode_idle)
                SessionMode.FULL_PLUGGED -> getString(R.string.mode_full_plugged)
            }

            if (reading.mode == SessionMode.IDLE_SCREEN_OFF) {
                title = "$modeLabel • ${reading.levelPercent}%"
                content = getString(R.string.notif_idle_passive)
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

                val tempText = String.format(Locale.getDefault(), "%.1f°C", reading.temperatureC)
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
            .addAction(0, getString(R.string.notif_action_stop), stopIntent)

        val iconMode = cachedSettings.statusIconMode
        val dynamicIcon = if (reading != null &&
            reading.mode != SessionMode.IDLE_SCREEN_OFF &&
            iconMode != StatusIconMode.BATTERY
        ) {
            runCatching { DynamicStatusIconRenderer.render(reading, iconMode) }.getOrNull()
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

    companion object {
        const val CHANNEL_ID = "voltlog_monitor_channel"
        const val ALERT_CHANNEL_ID = "voltlog_alerts_channel"
        const val NOTIFICATION_ID = 1001
        private const val ALERT_NOTIFICATION_BASE_ID = 2001
        private const val WIDGET_UPDATE_THROTTLE_MS = 30_000L
        const val ACTION_START = "com.voltlog.battery.action.START"
        const val ACTION_STOP = "com.voltlog.battery.action.STOP"

        fun start(context: Context): Boolean {
            val intent = Intent(context, BatteryMonitorService::class.java).apply {
                action = ACTION_START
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
    }
}
