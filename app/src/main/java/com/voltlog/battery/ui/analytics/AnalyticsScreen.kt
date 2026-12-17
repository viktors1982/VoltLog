package com.voltlog.battery.ui.analytics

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltlog.battery.R
import com.voltlog.battery.data.model.AnalyticsRange
import com.voltlog.battery.domain.ModeAggregateSummary
import com.voltlog.battery.ui.components.BatteryLevelTimelineChart
import com.voltlog.battery.ui.components.ChartCardContainer
import com.voltlog.battery.ui.components.CurrentOrPowerHistoryChart
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.KeyValueRow
import com.voltlog.battery.ui.components.ModeBreakdownBar
import com.voltlog.battery.ui.components.StatusPillBadge
import com.voltlog.battery.ui.components.TemperatureHistoryChart
import com.voltlog.battery.ui.theme.ChargingGreen
import com.voltlog.battery.ui.theme.DischargingCoral
import com.voltlog.battery.ui.theme.IdleIndigo
import com.voltlog.battery.ui.theme.TempAmber
import com.voltlog.battery.ui.theme.TempHotRed

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalyticsScreen(
    viewModel: AnalyticsViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshWindow()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val topAndHorizontalInsets = WindowInsets.safeDrawing.only(
        WindowInsetsSides.Top + WindowInsetsSides.Horizontal
    )

    Scaffold(
        modifier = modifier,
        contentWindowInsets = topAndHorizontalInsets,
        topBar = {
            TopAppBar(
                windowInsets = topAndHorizontalInsets,
                title = {
                    Text(
                        text = stringResource(R.string.analytics_title),
                        style = MaterialTheme.typography.titleLarge
                    )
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val ranges = listOf(
                        AnalyticsRange.HOURS_6 to R.string.range_6h,
                        AnalyticsRange.HOURS_24 to R.string.range_24h,
                        AnalyticsRange.DAYS_7 to R.string.range_7d,
                        AnalyticsRange.DAYS_30 to R.string.range_30d
                    )
                    ranges.forEach { (range, labelRes) ->
                        FilterChip(
                            selected = state.selectedRange == range,
                            onClick = { viewModel.selectRange(range) },
                            label = { Text(text = stringResource(labelRes)) }
                        )
                    }
                }
            }

            val summary = state.summary
            val hasData = state.samples.size >= 2 || (summary != null && summary.totalDurationMs > 0L)

            if (!hasData) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        )
                    ) {
                        Text(
                            text = stringResource(R.string.empty_analytics),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp)
                        )
                    }
                }
            } else {
                if (summary != null) {
                    item {
                        ModeSummaryCard(
                            title = stringResource(R.string.summary_discharge_title),
                            accentColor = DischargingCoral,
                            summary = summary.discharge,
                            showDeepSleep = false,
                            showChargePeaks = false
                        )
                    }

                    item {
                        ModeSummaryCard(
                            title = stringResource(R.string.summary_idle_title),
                            accentColor = IdleIndigo,
                            summary = summary.idle,
                            showDeepSleep = true,
                            showChargePeaks = false
                        )
                    }

                    item {
                        ModeSummaryCard(
                            title = stringResource(R.string.summary_charge_title),
                            accentColor = ChargingGreen,
                            summary = summary.charging,
                            showDeepSleep = false,
                            showChargePeaks = true
                        )
                    }

                    if (summary.totalDurationMs > 0L) {
                        item {
                            ChartCardContainer(
                                title = stringResource(R.string.chart_mode_breakdown)
                            ) {
                                ModeBreakdownBar(
                                    dischargeMs = summary.discharge.totalDurationMs,
                                    idleMs = summary.idle.totalDurationMs,
                                    chargingMs = summary.charging.totalDurationMs,
                                    fullPluggedMs = summary.fullPluggedDurationMs
                                )
                            }
                        }
                    }
                }

                if (state.samples.size >= 2) {
                    item {
                        ChartCardContainer(
                            title = stringResource(R.string.chart_level_title)
                        ) {
                            BatteryLevelTimelineChart(samples = state.samples)
                        }
                    }

                    item {
                        ChartCardContainer(
                            title = stringResource(R.string.chart_current_power_title),
                            headerAction = {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChip(
                                        selected = !state.showWattsInChart,
                                        onClick = { viewModel.setShowWatts(false) },
                                        label = { Text("mA") }
                                    )
                                    FilterChip(
                                        selected = state.showWattsInChart,
                                        onClick = { viewModel.setShowWatts(true) },
                                        label = { Text("W") }
                                    )
                                }
                            }
                        ) {
                            CurrentOrPowerHistoryChart(
                                samples = state.samples,
                                showWatts = state.showWattsInChart
                            )
                        }
                    }

                    item {
                        ChartCardContainer(
                            title = stringResource(R.string.chart_temp_title)
                        ) {
                            TemperatureHistoryChart(samples = state.samples)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeSummaryCard(
    title: String,
    accentColor: Color,
    summary: ModeAggregateSummary,
    showDeepSleep: Boolean,
    showChargePeaks: Boolean
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StatusPillBadge(text = title, color = accentColor)
                Text(
                    text = "${stringResource(R.string.label_sessions_count)}: ${summary.sessionCount}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(10.dp))

            KeyValueRow(
                label = stringResource(R.string.label_total_time),
                value = FormatUtils.formatDurationMs(summary.totalDurationMs)
            )
            KeyValueRow(
                label = stringResource(R.string.label_avg_rate),
                value = FormatUtils.formatRatePctPerHour(summary.weightedRatePercentPerHour),
                valueColor = accentColor
            )
            KeyValueRow(
                label = stringResource(R.string.label_avg_current),
                value = FormatUtils.formatSignedMa(summary.weightedAvgCurrentMa)
            )
            KeyValueRow(
                label = stringResource(R.string.label_avg_power),
                value = FormatUtils.formatSignedWatts(summary.weightedAvgPowerW)
            )

            if (showDeepSleep) {
                val deepSleepColor = when {
                    summary.deepSleepPercent == null -> MaterialTheme.colorScheme.onSurface
                    summary.deepSleepPercent >= 85.0 -> ChargingGreen
                    summary.deepSleepPercent >= 60.0 -> TempAmber
                    else -> TempHotRed
                }
                KeyValueRow(
                    label = stringResource(R.string.label_deep_sleep),
                    value = FormatUtils.formatPercent(summary.deepSleepPercent),
                    valueColor = deepSleepColor
                )
            }

            if (showChargePeaks) {
                KeyValueRow(
                    label = stringResource(R.string.label_peak_current),
                    value = FormatUtils.formatAbsMa(summary.peakAbsCurrentMa),
                    valueColor = ChargingGreen
                )
                KeyValueRow(
                    label = stringResource(R.string.label_peak_power),
                    value = FormatUtils.formatAbsWatts(summary.peakAbsPowerW),
                    valueColor = ChargingGreen
                )
            }

            if (summary.maxTempC != null) {
                KeyValueRow(
                    label = stringResource(R.string.label_max_temp),
                    value = FormatUtils.formatTempC(summary.maxTempC),
                    valueColor = if (summary.maxTempC >= 40.0) TempHotRed else MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
