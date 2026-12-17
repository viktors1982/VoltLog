package com.voltlog.battery.widget

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.voltlog.battery.MainActivity
import com.voltlog.battery.R
import com.voltlog.battery.VoltLogApp
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.domain.BatteryAnalyticsEngine
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.util.AppLocaleManager
import kotlinx.coroutines.CancellationException
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private data class WidgetSnapshot(
    val reading: LiveBatteryReading?,
    val isMonitoring: Boolean,
    val etaLabel: String?,
    val deepSleepPercent: Double?,
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS
)

private inline fun <T> runCatchingNonCancellation(block: () -> T): Result<T> {
    return try {
        Result.success(block())
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }
}

class RefreshWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val app = context.applicationContext as? VoltLogApp
        if (app != null) {
            runCatchingNonCancellation { app.container.batteryRepository.captureLivePreview() }
        }
        runCatchingNonCancellation { VoltLogGlanceWidget().updateAll(context) }
    }
}

class VoltLogGlanceWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(COMPACT_SIZE, EXPANDED_SIZE)
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appContext = context.applicationContext ?: context
        val localizedContext = AppLocaleManager.wrapContext(context)
        val snapshot = loadSnapshot(appContext = appContext, localizedContext = localizedContext)

        provideContent {
            GlanceTheme {
                WidgetRoot(
                    context = localizedContext,
                    snapshot = snapshot
                )
            }
        }
    }

    private suspend fun loadSnapshot(
        appContext: Context,
        localizedContext: Context
    ): WidgetSnapshot {
        val app = appContext as? VoltLogApp
            ?: return WidgetSnapshot(null, false, null, null)

        val container = app.container
        val settings = runCatchingNonCancellation {
            container.settingsRepository.getCurrentSettings()
        }.getOrNull()
        val isRunning = container.batteryRepository.isServiceRunning.value
        val cached = container.batteryRepository.liveReading.value
        val nowElapsed = SystemClock.elapsedRealtime()
        val isStaleWhilePaused = cached != null &&
            !isRunning &&
            (nowElapsed < cached.elapsedRealtimeMs || (nowElapsed - cached.elapsedRealtimeMs) >= STALE_READING_MS)
        val reading = if (cached == null || isStaleWhilePaused) {
            runCatchingNonCancellation { container.batteryRepository.captureLivePreview() }.getOrNull() ?: cached
        } else {
            cached
        }

        val etaText = if (reading != null && settings != null) {
            val eta = BatteryAnalyticsEngine.estimateEta(
                levelPercent = reading.levelPercent,
                chargeCounterUah = reading.chargeCounterUah,
                designCapacityMah = settings.designCapacityMah,
                signedAvgCurrentMa = reading.currentNowMa ?: reading.currentAvgMa,
                mode = reading.mode
            )
            when {
                eta.minutesTo80 != null -> "${localizedContext.getString(R.string.widget_eta_80_short)} ${FormatUtils.formatEtaMinutes(eta.minutesTo80)}"
                eta.minutesToFull != null -> "${localizedContext.getString(R.string.widget_eta_full_short)} ${FormatUtils.formatEtaMinutes(eta.minutesToFull)}"
                eta.minutesToEmpty != null -> "${localizedContext.getString(R.string.widget_eta_empty_short)} ${FormatUtils.formatEtaMinutes(eta.minutesToEmpty)}"
                else -> null
            }
        } else {
            null
        }

        val deepSleepPct = runCatchingNonCancellation {
            container.batteryRepository.getLatestOvernightDeepSleepPercent()
        }.getOrNull()

        return WidgetSnapshot(
            reading = reading,
            isMonitoring = isRunning,
            etaLabel = etaText,
            deepSleepPercent = deepSleepPct,
            temperatureUnit = settings?.temperatureUnit ?: TemperatureUnit.CELSIUS
        )
    }

    @Composable
    private fun WidgetRoot(
        context: Context,
        snapshot: WidgetSnapshot
    ) {
        val size = LocalSize.current
        val isExpanded = size.width >= 210.dp && size.height >= 92.dp

        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .appWidgetBackground()
                .background(GlanceTheme.colors.widgetBackground)
                .cornerRadius(20.dp)
                .clickable(actionStartActivity<MainActivity>())
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            if (isExpanded) {
                ExpandedTelemetryContent(context = context, snapshot = snapshot)
            } else {
                CompactPillContent(context = context, snapshot = snapshot)
            }
        }
    }

    @Composable
    private fun CompactPillContent(
        context: Context,
        snapshot: WidgetSnapshot
    ) {
        val reading = snapshot.reading
        val accent = modeAccentColor(reading?.mode)
        val levelText = reading?.let { "${it.levelPercent}%" } ?: "—"
        val currentText = formatCompactCurrent(reading?.currentNowMa)
        val powerTempText = if (reading != null) {
            val w = reading.powerW?.let { watts ->
                val clean = if (abs(watts) < 0.05) 0.0 else watts
                val sign = if (clean > 0.0) "+" else ""
                String.format(Locale.getDefault(), "%s%.1fW", sign, clean)
            } ?: "—"
            val t = FormatUtils.formatTempCompact(reading.temperatureC, snapshot.temperatureUnit)
            "$w • $t"
        } else {
            context.getString(R.string.app_name)
        }

        Row(
            modifier = GlanceModifier.fillMaxSize(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Text(
                text = levelText,
                style = TextStyle(
                    color = accent,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.width(10.dp))
            Column(
                modifier = GlanceModifier.defaultWeight(),
                horizontalAlignment = Alignment.Horizontal.End
            ) {
                Text(
                    text = currentText,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1
                )
                Text(
                    text = powerTempText,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 11.sp
                    ),
                    maxLines = 1
                )
            }
        }
    }

    @Composable
    private fun ExpandedTelemetryContent(
        context: Context,
        snapshot: WidgetSnapshot
    ) {
        val reading = snapshot.reading
        val accent = modeAccentColor(reading?.mode)
        val modeLabel = when (reading?.mode) {
            SessionMode.CHARGING -> context.getString(R.string.mode_charging)
            SessionMode.DISCHARGING_ACTIVE -> context.getString(R.string.mode_discharging)
            SessionMode.IDLE_SCREEN_OFF -> context.getString(R.string.mode_idle)
            SessionMode.FULL_PLUGGED -> context.getString(R.string.mode_full_plugged)
            null -> context.getString(R.string.app_name)
        }

        Column(
            modifier = GlanceModifier.fillMaxSize(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            // Header row: App/Mode + Battery % + Refresh action
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = context.getString(R.string.app_name),
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        maxLines = 1
                    )
                    Text(
                        text = modeLabel,
                        style = TextStyle(
                            color = accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                }

                Text(
                    text = reading?.let { "${it.levelPercent}%" } ?: "—",
                    style = TextStyle(
                        color = accent,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1
                )

                Spacer(modifier = GlanceModifier.width(10.dp))

                Box(
                    modifier = GlanceModifier
                        .background(GlanceTheme.colors.surfaceVariant)
                        .cornerRadius(12.dp)
                        .clickable(actionRunCallback<RefreshWidgetAction>())
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "↻",
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurface,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = GlanceModifier.height(8.dp))

            // Primary telemetry row: Current / Power / Temp
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                MetricMiniColumn(
                    label = context.getString(R.string.metric_current_now),
                    value = formatCompactCurrent(reading?.currentNowMa),
                    valueColor = accent,
                    modifier = GlanceModifier.defaultWeight()
                )
                MetricMiniColumn(
                    label = context.getString(R.string.metric_power),
                    value = FormatUtils.formatSignedWatts(reading?.powerW),
                    valueColor = GlanceTheme.colors.onSurface,
                    modifier = GlanceModifier.defaultWeight()
                )
                MetricMiniColumn(
                    label = context.getString(R.string.metric_temperature),
                    value = FormatUtils.formatTemp(reading?.temperatureC, snapshot.temperatureUnit),
                    valueColor = GlanceTheme.colors.onSurface,
                    modifier = GlanceModifier.defaultWeight()
                )
            }

            Spacer(modifier = GlanceModifier.height(8.dp))

            // Footer row: ETA + Overnight Deep Sleep %
            val deepSleepText = snapshot.deepSleepPercent?.let {
                "${context.getString(R.string.label_deep_sleep)}: ${FormatUtils.formatPercent(it)}"
            } ?: "${context.getString(R.string.label_deep_sleep)}: —"

            val leftFooter = snapshot.etaLabel
                ?: if (snapshot.isMonitoring) {
                    context.getString(R.string.widget_status_logging)
                } else {
                    context.getString(R.string.widget_status_paused)
                }

            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                Text(
                    text = leftFooter,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    modifier = GlanceModifier.defaultWeight(),
                    maxLines = 1
                )
                Text(
                    text = deepSleepText,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1
                )
            }
        }
    }

    @Composable
    private fun MetricMiniColumn(
        label: String,
        value: String,
        valueColor: androidx.glance.unit.ColorProvider,
        modifier: GlanceModifier = GlanceModifier
    ) {
        Column(modifier = modifier) {
            Text(
                text = label,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 10.sp
                ),
                maxLines = 1
            )
            Text(
                text = value,
                style = TextStyle(
                    color = valueColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1
            )
        }
    }

    private fun modeAccentColor(mode: SessionMode?) = when (mode) {
        SessionMode.CHARGING -> ColorProvider(
            day = Color(0xFF006140),
            night = Color(0xFF2EE59D)
        )
        SessionMode.DISCHARGING_ACTIVE -> ColorProvider(
            day = Color(0xFFA62B0E),
            night = Color(0xFFFF7A59)
        )
        SessionMode.IDLE_SCREEN_OFF -> ColorProvider(
            day = Color(0xFF2D46A3),
            night = Color(0xFF7B9CFF)
        )
        SessionMode.FULL_PLUGGED -> ColorProvider(
            day = Color(0xFF00558E),
            night = Color(0xFF38BDF8)
        )
        null -> ColorProvider(
            day = Color(0xFF006140),
            night = Color(0xFF38D39F)
        )
    }

    private fun formatCompactCurrent(currentMa: Double?): String {
        if (currentMa == null || !currentMa.isFinite()) return "—"
        val rounded = currentMa.roundToInt()
        val sign = if (rounded > 0) "+" else ""
        return "$sign$rounded mA"
    }

    companion object {
        private const val STALE_READING_MS = 10_000L
        private val COMPACT_SIZE = DpSize(110.dp, 56.dp)
        private val EXPANDED_SIZE = DpSize(220.dp, 100.dp)

        suspend fun updateIfPlaced(context: Context) {
            runCatchingNonCancellation {
                val manager = GlanceAppWidgetManager(context.applicationContext)
                if (manager.getGlanceIds(VoltLogGlanceWidget::class.java).isNotEmpty()) {
                    VoltLogGlanceWidget().updateAll(context.applicationContext)
                }
            }
        }
    }
}
