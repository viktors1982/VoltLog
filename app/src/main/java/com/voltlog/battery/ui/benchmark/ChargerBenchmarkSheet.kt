package com.voltlog.battery.ui.benchmark

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltlog.battery.R
import com.voltlog.battery.data.local.ChargerBenchmarkEntity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.domain.ChargerBenchmarkEngine
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.KeyValueRow
import com.voltlog.battery.ui.components.SectionHeader
import com.voltlog.battery.ui.components.StatusPillBadge
import com.voltlog.battery.ui.components.plugTypeLabel
import com.voltlog.battery.ui.theme.ChargingGreen
import com.voltlog.battery.ui.theme.FullTeal
import com.voltlog.battery.ui.theme.TempAmber
import com.voltlog.battery.ui.theme.TempHotRed

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChargerBenchmarkSheet(
    viewModel: ChargerBenchmarkViewModel,
    onDismiss: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var labelInput by rememberSaveable { mutableStateOf("") }
    var showSavedBanner by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.savedEvents.collect {
            showSavedBanner = true
            delay(3_000L)
            showSavedBanner = false
        }
    }

    val run = state.runState
    val isPlugged = state.latestReading != null && state.latestReading?.plugType != PlugType.NONE
    val maxBenchmarkPowerW = state.benchmarks.maxOfOrNull { it.peakPowerW }?.coerceAtLeast(1.0) ?: 1.0

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = ChargingGreen
                        )
                        Text(
                            text = stringResource(R.string.benchmark_title),
                            style = MaterialTheme.typography.titleLarge
                        )
                    }
                    Text(
                        text = stringResource(R.string.benchmark_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (showSavedBanner) {
                        StatusPillBadge(
                            text = stringResource(R.string.benchmark_saved_msg),
                            color = ChargingGreen
                        )
                    }
                }
            }

            if (!isPlugged && !run.isRunning) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = TempAmber.copy(alpha = 0.14f)
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = TempAmber,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = stringResource(R.string.benchmark_not_charging_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            item {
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
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = labelInput,
                            onValueChange = { labelInput = it.take(48) },
                            enabled = !run.isRunning,
                            singleLine = true,
                            label = { Text(stringResource(R.string.benchmark_label_hint)) },
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (!run.isRunning) {
                            val presetPd = stringResource(R.string.benchmark_preset_pd)
                            val presetQi = stringResource(R.string.benchmark_preset_qi)
                            val presetUsb = stringResource(R.string.benchmark_preset_usb)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                listOf(presetPd, presetQi, presetUsb).forEach { preset ->
                                    SuggestionChip(
                                        onClick = { labelInput = preset },
                                        label = { Text(preset) }
                                    )
                                }
                            }

                            Button(
                                onClick = {
                                    val defaultName = labelInput.trim().ifEmpty {
                                        when (state.latestReading?.plugType) {
                                            PlugType.WIRELESS -> presetQi
                                            PlugType.USB -> presetUsb
                                            else -> presetPd
                                        }
                                    }
                                    labelInput = defaultName
                                    viewModel.startBenchmark(defaultName)
                                },
                                enabled = isPlugged,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(text = stringResource(R.string.benchmark_start))
                            }
                        } else {
                            val progress = (run.elapsedSeconds.toFloat() / run.targetDurationSeconds.coerceAtLeast(1))
                                .coerceIn(0f, 1f)
                            Text(
                                text = stringResource(
                                    R.string.benchmark_running_progress,
                                    run.elapsedSeconds,
                                    run.targetDurationSeconds
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                color = ChargingGreen
                            )
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = ChargingGreen
                            )
                            val preview = run.livePreview
                            if (preview != null) {
                                KeyValueRow(
                                    label = stringResource(R.string.label_avg_power),
                                    value = "${FormatUtils.formatAbsWatts(preview.avgPowerW)} (${stringResource(R.string.label_max_short)} ${FormatUtils.formatAbsWatts(preview.peakPowerW)})",
                                    valueColor = ChargingGreen
                                )
                                KeyValueRow(
                                    label = stringResource(R.string.label_avg_current),
                                    value = "${FormatUtils.formatAbsMa(preview.avgCurrentMa)} (${stringResource(R.string.label_max_short)} ${FormatUtils.formatAbsMa(preview.peakCurrentMa)})"
                                )
                                KeyValueRow(
                                    label = stringResource(R.string.benchmark_stability),
                                    value = FormatUtils.formatPercent(preview.stabilityPercent)
                                )
                                KeyValueRow(
                                    label = stringResource(R.string.benchmark_temp_delta),
                                    value = FormatUtils.formatSignedTempDelta(preview.tempDeltaC)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { viewModel.cancelBenchmark() },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(text = stringResource(R.string.benchmark_cancel))
                                }
                                FilledTonalButton(
                                    onClick = { viewModel.stopAndSaveEarly() },
                                    enabled = run.elapsedSeconds >= ChargerBenchmarkEngine.MIN_EARLY_SAVE_SECONDS,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Stop,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(text = stringResource(R.string.benchmark_stop_save))
                                }
                            }
                        }
                    }
                }
            }

            item {
                SectionHeader(title = stringResource(R.string.benchmark_saved_title))
            }

            if (state.benchmarks.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        )
                    ) {
                        Text(
                            text = stringResource(R.string.benchmark_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(
                    items = state.benchmarks,
                    key = { it.id }
                ) { benchmark ->
                    BenchmarkResultCard(
                        benchmark = benchmark,
                        relativePowerFraction = (benchmark.peakPowerW / maxBenchmarkPowerW)
                            .toFloat()
                            .coerceIn(0.05f, 1f),
                        onDelete = { viewModel.deleteBenchmark(benchmark.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun BenchmarkResultCard(
    benchmark: ChargerBenchmarkEntity,
    relativePowerFraction: Float,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = benchmark.label,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${FormatUtils.formatDateTime(benchmark.timestampMs)} • ${benchmark.durationSec}s • ${benchmark.startLevelPercent}% → ${benchmark.endLevelPercent}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                StatusPillBadge(
                    text = plugTypeLabel(benchmark.plugType),
                    color = FullTeal
                )
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            LinearProgressIndicator(
                progress = { relativePowerFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = ChargingGreen,
                trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)
            )

            KeyValueRow(
                label = stringResource(R.string.label_avg_power),
                value = "${FormatUtils.formatAbsWatts(benchmark.avgPowerW)} (${stringResource(R.string.label_max_short)} ${FormatUtils.formatAbsWatts(benchmark.peakPowerW)})",
                valueColor = ChargingGreen
            )
            KeyValueRow(
                label = stringResource(R.string.label_avg_current),
                value = "${FormatUtils.formatAbsMa(benchmark.avgCurrentMa)} (${stringResource(R.string.label_max_short)} ${FormatUtils.formatAbsMa(benchmark.peakCurrentMa)})"
            )
            KeyValueRow(
                label = stringResource(R.string.label_voltage_range),
                value = "${FormatUtils.formatVoltageV(benchmark.minVoltageMv)} – ${FormatUtils.formatVoltageV(benchmark.maxVoltageMv)}"
            )
            KeyValueRow(
                label = stringResource(R.string.benchmark_stability),
                value = FormatUtils.formatPercent(benchmark.stabilityPercent),
                valueColor = if (benchmark.stabilityPercent >= 85.0) ChargingGreen else TempAmber
            )
            KeyValueRow(
                label = stringResource(R.string.benchmark_temp_delta),
                value = "${FormatUtils.formatSignedTempDelta(benchmark.tempDeltaC)} (${FormatUtils.formatTempC(benchmark.endTempC)})",
                valueColor = if (benchmark.endTempC >= 40.0 || benchmark.tempDeltaC >= 4.0) TempHotRed else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
