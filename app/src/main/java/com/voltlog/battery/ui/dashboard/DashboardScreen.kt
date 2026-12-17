package com.voltlog.battery.ui.dashboard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.ElectricBolt
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltlog.battery.R
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.ThermalState
import com.voltlog.battery.domain.SinceLastChargeAnchorType
import com.voltlog.battery.domain.SinceLastChargeStats
import com.voltlog.battery.monitor.BatteryMonitorService
import com.voltlog.battery.ui.benchmark.ChargerBenchmarkSheet
import com.voltlog.battery.ui.benchmark.ChargerBenchmarkViewModel
import com.voltlog.battery.ui.components.ChartCardContainer
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.LiveCurrentWaveformChart
import com.voltlog.battery.ui.components.MetricTileCard
import com.voltlog.battery.ui.components.StatusPillBadge
import com.voltlog.battery.ui.components.healthStateLabel
import com.voltlog.battery.ui.components.plugTypeLabel
import com.voltlog.battery.ui.components.sessionModeLabel
import com.voltlog.battery.ui.components.thermalStateLabel
import kotlin.math.roundToInt
import com.voltlog.battery.ui.theme.ChargingGreen
import com.voltlog.battery.ui.theme.DischargingCoral
import com.voltlog.battery.ui.theme.FullTeal
import com.voltlog.battery.ui.theme.IdleIndigo
import com.voltlog.battery.ui.theme.TempAmber
import com.voltlog.battery.ui.theme.TempHotRed

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    benchmarkViewModel: ChargerBenchmarkViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var isIgnoringBatteryOpt by remember { mutableStateOf(checkIgnoringBatteryOpt(context)) }
    var showBenchmarkSheet by remember { mutableStateOf(false) }
    var interruptionDismissedForSession by remember(state.settings.lastInterruptionTimestampMs) {
        mutableStateOf(false)
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val noCardDataMsg = stringResource(R.string.report_card_no_data)
    val exportErrorPrefix = stringResource(R.string.export_error)

    LaunchedEffect(Unit) {
        viewModel.shareEvents.collect { event ->
            when (event) {
                is ReportCardShareEvent.LaunchShare -> {
                    runCatching { context.startActivity(event.intent) }
                        .onFailure { err -> snackbarHostState.showSnackbar("$exportErrorPrefix: ${err.message}") }
                }
                ReportCardShareEvent.NoData -> snackbarHostState.showSnackbar(noCardDataMsg)
                is ReportCardShareEvent.Error -> snackbarHostState.showSnackbar("$exportErrorPrefix: ${event.message}")
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isIgnoringBatteryOpt = checkIgnoringBatteryOpt(context)
                viewModel.refreshNow()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        // Start foreground service regardless so logging works even if user dismissed notifications.
        BatteryMonitorService.start(context)
    }

    fun startMonitoring() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        BatteryMonitorService.start(context)
    }

    val topAndHorizontalInsets = WindowInsets.safeDrawing.only(
        WindowInsetsSides.Top + WindowInsetsSides.Horizontal
    )

    Scaffold(
        modifier = modifier,
        contentWindowInsets = topAndHorizontalInsets,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                windowInsets = topAndHorizontalInsets,
                title = {
                    Text(
                        text = stringResource(R.string.dashboard_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                actions = {
                    IconButton(onClick = { viewModel.shareReportCard(context) }) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = stringResource(R.string.action_share_report_card)
                        )
                    }
                    IconButton(onClick = { showBenchmarkSheet = true }) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = stringResource(R.string.benchmark_title)
                        )
                    }
                    IconButton(onClick = { viewModel.refreshNow() }) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.action_refresh)
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ServiceControlCard(
                    isRunning = state.isServiceRunning,
                    onStart = { startMonitoring() },
                    onStop = { viewModel.stopMonitoring(context) }
                )
            }

            val showInterruption = !interruptionDismissedForSession && (
                (state.settings.monitoringEnabled && !state.isServiceRunning) ||
                    state.settings.lastInterruptionTimestampMs > 0L
                )
            if (showInterruption) {
                item {
                    BackgroundInterruptionBanner(
                        isServiceRunning = state.isServiceRunning,
                        interruptionTimestampMs = state.settings.lastInterruptionTimestampMs,
                        onResume = { startMonitoring() },
                        onDismiss = {
                            interruptionDismissedForSession = true
                            viewModel.dismissInterruptionBanner()
                        }
                    )
                }
            }

            if (!isIgnoringBatteryOpt) {
                item {
                    BatteryOptimizationBanner(
                        onOpenSettings = { openAppBatterySettings(context) }
                    )
                }
            }

            item {
                HeroBatteryCard(
                    reading = state.reading,
                    liveRatePercentPerHour = state.liveRatePercentPerHour,
                    etaFull = state.eta.minutesToFull,
                    eta80 = state.eta.minutesTo80,
                    etaEmpty = state.eta.minutesToEmpty,
                    dualCellMode = state.settings.dualCellMode
                )
            }

            val sotStats = state.sinceLastCharge
            if (sotStats != null) {
                item {
                    SinceLastChargeCard(
                        stats = sotStats,
                        onReset = { viewModel.resetSinceLastCharge() }
                    )
                }
            }

            item {
                TelemetryMetricsGrid(
                    reading = state.reading,
                    rollingAvgCurrentMa = state.rollingAvgCurrentMa,
                    estimatedCapacityMah = state.estimatedCapacityMah,
                    designCapacityMah = state.settings.designCapacityMah
                )
            }

            item {
                ChargerBenchmarkLaunchCard(
                    onOpenBenchmark = { showBenchmarkSheet = true }
                )
            }

            item {
                ChartCardContainer(
                    title = stringResource(R.string.chart_live_current_title),
                    subtitle = stringResource(R.string.chart_live_hint)
                ) {
                    LiveCurrentWaveformChart(readings = state.liveBuffer)
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.power_note_pixel),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showBenchmarkSheet) {
        ChargerBenchmarkSheet(
            viewModel = benchmarkViewModel,
            onDismiss = { showBenchmarkSheet = false }
        )
    }
}

@Composable
private fun ChargerBenchmarkLaunchCard(
    onOpenBenchmark: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(R.string.benchmark_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.benchmark_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            FilledTonalButton(onClick = onOpenBenchmark) {
                Icon(
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(text = stringResource(R.string.benchmark_open_button))
            }
        }
    }
}

@Composable
private fun ServiceControlCard(
    isRunning: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    val accent = if (isRunning) ChargingGreen else MaterialTheme.colorScheme.outline
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isRunning) {
                ChargingGreen.copy(alpha = 0.12f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = stringResource(
                        if (isRunning) R.string.service_running else R.string.service_stopped
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isRunning) accent else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(
                        if (isRunning) R.string.service_running_desc else R.string.service_stopped_desc
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            if (isRunning) {
                FilledTonalButton(
                    onClick = onStop,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = DischargingCoral.copy(alpha = 0.2f),
                        contentColor = DischargingCoral
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = stringResource(R.string.action_stop))
                }
            } else {
                Button(onClick = onStart) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = stringResource(R.string.action_start))
                }
            }
        }
    }
}

@Composable
private fun BatteryOptimizationBanner(
    onOpenSettings: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = TempAmber.copy(alpha = 0.14f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Icon(
                imageVector = Icons.Rounded.Warning,
                contentDescription = null,
                tint = TempAmber,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.banner_battery_opt_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.banner_battery_opt_desc),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            FilledTonalButton(onClick = onOpenSettings) {
                Text(text = stringResource(R.string.action_open_settings))
            }
        }
    }
}

@Composable
private fun BackgroundInterruptionBanner(
    isServiceRunning: Boolean,
    interruptionTimestampMs: Long,
    onResume: () -> Unit,
    onDismiss: () -> Unit
) {
    val accent = if (isServiceRunning) TempAmber else DischargingCoral
    val bodyText = if (isServiceRunning && interruptionTimestampMs > 0L) {
        stringResource(
            R.string.banner_interruption_resumed_desc,
            FormatUtils.formatDateTime(interruptionTimestampMs)
        )
    } else {
        stringResource(R.string.banner_interruption_desc)
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = accent.copy(alpha = 0.14f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.banner_interruption_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = bodyText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) {
                    Text(text = stringResource(R.string.action_dismiss))
                }
                if (!isServiceRunning) {
                    Spacer(modifier = Modifier.width(6.dp))
                    FilledTonalButton(onClick = onResume) {
                        Text(text = stringResource(R.string.action_resume))
                    }
                }
            }
        }
    }
}

@Composable
private fun SinceLastChargeCard(
    stats: SinceLastChargeStats,
    onReset: () -> Unit
) {
    val anchorTime = FormatUtils.formatShortTime(stats.anchorTimestampMs)
    val anchorBadge = when (stats.anchorType) {
        SinceLastChargeAnchorType.CHARGE_THRESHOLD ->
            stringResource(R.string.sot_anchor_charge, stats.startLevelPercent, anchorTime)
        SinceLastChargeAnchorType.MANUAL_RESET ->
            stringResource(R.string.sot_anchor_manual, anchorTime)
        SinceLastChargeAnchorType.TRACKING_START ->
            stringResource(R.string.sot_anchor_tracking, anchorTime)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = FullTeal,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.sot_card_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = anchorBadge,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onReset) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = stringResource(R.string.sot_reset_action),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.sot_screen_on),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = FormatUtils.formatDurationMs(stats.screenOnDurationMs),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = ChargingGreen
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(R.string.sot_screen_off),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = FormatUtils.formatDurationMs(stats.screenOffDurationMs),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = IdleIndigo
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(
                        text = stringResource(R.string.sot_projected),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stats.projectedTotalScreenOnMs?.let { FormatUtils.formatDurationMs(it) } ?: "—",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = FullTeal
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(
                        R.string.sot_used_format,
                        stats.startLevelPercent,
                        stats.currentLevelPercent,
                        stats.usedPercent
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )

                val ratesText = when {
                    stats.avgScreenOnDrainPctPerHour != null && stats.avgScreenOffDrainPctPerHour != null ->
                        stringResource(
                            R.string.sot_active_idle_rates,
                            stats.avgScreenOnDrainPctPerHour,
                            stats.avgScreenOffDrainPctPerHour
                        )
                    stats.avgScreenOnDrainPctPerHour != null ->
                        stringResource(R.string.sot_active_rate_only, stats.avgScreenOnDrainPctPerHour)
                    stats.avgScreenOffDrainPctPerHour != null ->
                        stringResource(R.string.sot_idle_rate_only, stats.avgScreenOffDrainPctPerHour)
                    else -> null
                }
                if (ratesText != null) {
                    Text(
                        text = ratesText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroBatteryCard(
    reading: LiveBatteryReading?,
    liveRatePercentPerHour: Double?,
    etaFull: Long?,
    eta80: Long?,
    etaEmpty: Long?,
    dualCellMode: Boolean = false
) {
    val mode = reading?.mode ?: SessionMode.DISCHARGING_ACTIVE
    val modeColor = FormatUtils.modeColor(mode)
    val level = reading?.levelPercent ?: 0
    val currentColor = when {
        reading?.currentNowMa == null -> MaterialTheme.colorScheme.onSurface
        reading.currentNowMa >= 0.0 -> ChargingGreen
        else -> DischargingCoral
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val badgeText = if (reading != null && reading.plugType != PlugType.NONE) {
                    "${sessionModeLabel(mode)} • ${plugTypeLabel(reading.plugType)}"
                } else {
                    sessionModeLabel(mode)
                }
                StatusPillBadge(text = badgeText, color = modeColor)
                Text(
                    text = "$level%",
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                    color = modeColor
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.metric_current_now),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = FormatUtils.formatSignedMa(reading?.currentNowMa),
                        style = MaterialTheme.typography.displaySmall,
                        color = currentColor
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = stringResource(R.string.metric_power),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = FormatUtils.formatSignedWatts(reading?.powerW),
                        style = MaterialTheme.typography.headlineMedium,
                        color = currentColor
                    )
                }
            }

            LinearProgressIndicator(
                progress = { (level.coerceIn(0, 100) / 100f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(6.dp)),
                color = modeColor,
                trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
            )

            // Contextual live rate & ETA footer (resolve stringResource in @Composable scope)
            val rateLabel = stringResource(R.string.metric_live_rate)
            val eta80Label = stringResource(R.string.metric_eta_80)
            val etaFullLabel = stringResource(R.string.metric_eta_full)
            val etaEmptyLabel = stringResource(R.string.metric_eta_empty)
            val footerItems = buildList {
                if (liveRatePercentPerHour != null) {
                    add("$rateLabel: ${FormatUtils.formatRatePctPerHour(liveRatePercentPerHour)}")
                }
                if (eta80 != null) {
                    add("$eta80Label: ${FormatUtils.formatEtaMinutes(eta80)}")
                }
                if (etaFull != null) {
                    add("$etaFullLabel: ${FormatUtils.formatEtaMinutes(etaFull)}")
                }
                if (etaEmpty != null) {
                    add("$etaEmptyLabel: ${FormatUtils.formatEtaMinutes(etaEmpty)}")
                }
            }
            if (footerItems.isNotEmpty()) {
                Text(
                    text = footerItems.joinToString("  •  "),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (reading != null && reading.thermalState != ThermalState.UNKNOWN) {
                    val thermalColor = FormatUtils.thermalColor(reading.thermalState)
                    val thermalLabel = thermalStateLabel(reading.thermalState)
                    val validHeadroom = reading.thermalHeadroom?.takeIf { it.isFinite() && it >= 0f }
                    val headroomSuffix = if (validHeadroom != null) {
                        val remainingPct = ((1.0f - validHeadroom).coerceIn(0f, 1f) * 100f).roundToInt()
                        " • ${stringResource(R.string.thermal_headroom_format, remainingPct)}"
                    } else {
                        ""
                    }
                    StatusPillBadge(
                        text = "$thermalLabel$headroomSuffix",
                        color = thermalColor
                    )
                }
                if (dualCellMode) {
                    StatusPillBadge(
                        text = stringResource(R.string.dual_cell_active_badge),
                        color = FullTeal
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryMetricsGrid(
    reading: LiveBatteryReading?,
    rollingAvgCurrentMa: Double?,
    estimatedCapacityMah: Double?,
    designCapacityMah: Int
) {
    val tempColor = when {
        (reading?.temperatureC ?: 0.0) >= 40.0 -> TempHotRed
        (reading?.temperatureC ?: 0.0) >= 35.0 -> TempAmber
        else -> ChargingGreen
    }
    val unavailable = stringResource(R.string.sensor_unavailable)
    val healthSubtitle = if (reading != null) healthStateLabel(reading.health) else null
    val nominalSubtitle = stringResource(R.string.label_nominal_mah, designCapacityMah)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MetricTileCard(
                label = stringResource(R.string.metric_current_avg),
                value = FormatUtils.formatSignedMa(rollingAvgCurrentMa),
                subtitle = reading?.currentAvgMa?.let { "HAL: ${FormatUtils.formatSignedMa(it)}" },
                icon = Icons.Rounded.Speed,
                accentColor = IdleIndigo,
                modifier = Modifier.weight(1f)
            )
            MetricTileCard(
                label = stringResource(R.string.metric_voltage),
                value = FormatUtils.formatVoltageV(reading?.voltageMv ?: 0),
                subtitle = reading?.voltageMv?.takeIf { it > 0 }?.let { "$it mV" },
                icon = Icons.Rounded.ElectricBolt,
                accentColor = FullTeal,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MetricTileCard(
                label = stringResource(R.string.metric_temperature),
                value = FormatUtils.formatTempC(reading?.temperatureC),
                subtitle = healthSubtitle,
                icon = Icons.Rounded.Thermostat,
                accentColor = tempColor,
                modifier = Modifier.weight(1f)
            )
            MetricTileCard(
                label = stringResource(R.string.metric_charge_remaining),
                value = FormatUtils.formatMah(reading?.chargeRemainingMah),
                subtitle = nominalSubtitle,
                icon = if (reading?.mode == SessionMode.CHARGING) {
                    Icons.Rounded.BatteryChargingFull
                } else {
                    Icons.Rounded.BatteryStd
                },
                accentColor = ChargingGreen,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MetricTileCard(
                label = stringResource(R.string.metric_estimated_capacity),
                value = estimatedCapacityMah?.let { FormatUtils.formatMah(it) } ?: "—",
                subtitle = estimatedCapacityMah?.let { est ->
                    val pct = (est / designCapacityMah.coerceAtLeast(1) * 100.0).coerceIn(0.0, 120.0)
                    "${FormatUtils.formatPercent(pct)} / $designCapacityMah"
                },
                icon = Icons.Rounded.BatteryFull,
                accentColor = FullTeal,
                modifier = Modifier.weight(1f)
            )
            MetricTileCard(
                label = stringResource(R.string.metric_cycles),
                value = reading?.cycleCount?.toString() ?: unavailable,
                subtitle = reading?.technology ?: "Li-ion",
                icon = Icons.Rounded.DataUsage,
                accentColor = IdleIndigo,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

private fun checkIgnoringBatteryOpt(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

private fun openAppBatterySettings(context: Context) {
    val appDetailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
    }
    runCatching {
        context.startActivity(appDetailsIntent)
    }.onFailure {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}
