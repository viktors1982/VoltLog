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
import com.voltlog.battery.util.AppLocaleManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Foreground monitoring service using FOREGROUND_SERVICE_TYPE_SPECIAL_USE (Android 14/15/16).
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
        createNotificationChannel()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        createNotificationChannel()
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
                val enabled = runCatchingNonCancellation {
                    container.settingsRepository.getCurrentSettings().monitoringEnabled
                }.getOrDefault(false)
                if (!enabled) {
                    if (lifecycleGeneration == gen) {
                        stopMonitoringAndSelf(startId)
                    }
                    return@launch
                }
            } else {
                runCatchingNonCancellation { container.settingsRepository.setMonitoringEnabled(true) }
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
        super.onDestroy()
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
                val intervalMs = runCatchingNonCancellation {
                    container.settingsRepository.getCurrentSettings().samplingIntervalSeconds * 1000L
                }.getOrDefault(5_000L)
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

    private fun stopMonitoringAndSelf(startId: Int? = null) {
        pollingJob?.cancel()
        pollingJob = null
        pollTickPending.set(false)
        eventConsumerJob?.cancel()
        eventConsumerJob = null
        eventChannel?.close()
        eventChannel = null
        unregisterSystemReceiverIfNeeded()
        container.batteryRepository.setServiceRunning(false)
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

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        notificationManager.createNotificationChannel(channel)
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

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_battery_monitor)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .addAction(0, getString(R.string.notif_action_stop), stopIntent)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "voltlog_monitor_channel"
        const val NOTIFICATION_ID = 1001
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
