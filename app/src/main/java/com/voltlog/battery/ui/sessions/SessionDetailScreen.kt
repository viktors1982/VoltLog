package com.voltlog.battery.ui.sessions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltlog.battery.R
import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.SessionPresetTag
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.ui.components.ChartCardContainer
import com.voltlog.battery.ui.components.ChargingCurveChart
import com.voltlog.battery.ui.components.CurrentOrPowerHistoryChart
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.KeyValueRow
import com.voltlog.battery.ui.components.SectionHeader
import com.voltlog.battery.ui.components.StatusPillBadge
import com.voltlog.battery.ui.components.TemperatureHistoryChart
import com.voltlog.battery.ui.components.buildChargingCurvePoints
import com.voltlog.battery.ui.components.plugTypeLabel
import com.voltlog.battery.ui.components.resistanceConditionLabel
import com.voltlog.battery.ui.components.sessionModeLabel
import com.voltlog.battery.ui.components.sessionTagLabel
import com.voltlog.battery.ui.theme.LocalVoltLogColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SessionDetailScreen(
    sessionId: Long,
    viewModel: SessionsViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = LocalVoltLogColors.current
    val detailFlow = remember(sessionId) { viewModel.observeSessionDetail(sessionId) }
    val state by detailFlow.collectAsStateWithLifecycle(initialValue = SessionDetailUiState())
    var showWatts by rememberSaveable { mutableStateOf(false) }
    var showDeleteDialog by rememberSaveable { mutableStateOf(false) }
    var isDeleting by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val annotationSavedMsg = stringResource(R.string.session_annotation_saved)

    val topAndHorizontalInsets = WindowInsets.safeDrawing.only(
        WindowInsetsSides.Top + WindowInsetsSides.Horizontal
    )

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(text = stringResource(R.string.session_delete_title)) },
            text = { Text(text = stringResource(R.string.session_delete_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        isDeleting = true
                        viewModel.deleteCompletedSession(
                            sessionId = sessionId,
                            onDeleted = { onNavigateBack() },
                            onNotDeleted = { isDeleting = false }
                        )
                    }
                ) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = semantic.discharging
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(text = stringResource(R.string.action_cancel))
                }
            }
        )
    }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = topAndHorizontalInsets,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                windowInsets = topAndHorizontalInsets,
                title = {
                    Text(
                        text = stringResource(R.string.session_detail_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                },
                actions = {
                    val currentSession = state.session
                    if (currentSession != null && !currentSession.isActive) {
                        IconButton(onClick = { showDeleteDialog = true }) {
                            Icon(
                                imageVector = Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.action_delete)
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        val session = state.session
        val metrics = state.metrics

        if (session == null || metrics == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(20.dp),
                contentAlignment = Alignment.Center
            ) {
                if (!state.isLoaded || isDeleting) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = stringResource(R.string.session_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Text(
                        text = stringResource(R.string.session_not_found),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            return@Scaffold
        }

        val accent = FormatUtils.modeColor(session.mode, semantic)
        val deltaPrefix = if (metrics.levelDelta > 0) "+" else ""
        val chargingCurvePoints = remember(session.mode, state.chartSamples) {
            if (session.mode == SessionMode.CHARGING) {
                buildChargingCurvePoints(state.chartSamples)
            } else {
                emptyList()
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        val badgeLabel = if (session.plugType != PlugType.NONE) {
                            "${sessionModeLabel(session.mode)} • ${plugTypeLabel(session.plugType)}"
                        } else {
                            sessionModeLabel(session.mode)
                        }
                        StatusPillBadge(text = badgeLabel, color = accent)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "${FormatUtils.formatDateTime(session.startTimeMs)} – ${FormatUtils.formatDateTime(session.endTimeMs)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        KeyValueRow(
                            label = stringResource(R.string.label_duration),
                            value = FormatUtils.formatDurationMs(metrics.durationMs)
                        )
                        KeyValueRow(
                            label = stringResource(R.string.label_level_change),
                            value = "${session.startLevel}% → ${session.endLevel}% ($deltaPrefix${metrics.levelDelta}%)",
                            valueColor = accent
                        )
                        KeyValueRow(
                            label = stringResource(R.string.label_avg_rate),
                            value = FormatUtils.formatRatePctPerHour(metrics.ratePercentPerHour)
                        )
                        KeyValueRow(
                            label = stringResource(R.string.label_charge_delta),
                            value = FormatUtils.formatMah(metrics.chargeDeltaMah, signed = true)
                        )
                        KeyValueRow(
                            label = stringResource(R.string.label_avg_current),
                            value = FormatUtils.formatSignedMa(metrics.effectiveAvgCurrentMa)
                        )
                        if (session.mode != SessionMode.IDLE_SCREEN_OFF) {
                            KeyValueRow(
                                label = stringResource(R.string.label_peak_current),
                                value = FormatUtils.formatAbsMa(
                                    session.peakAbsCurrentMa.takeIf { session.currentSampleCount > 0 }
                                )
                            )
                        }
                        KeyValueRow(
                            label = stringResource(R.string.label_avg_power),
                            value = FormatUtils.formatSignedWatts(metrics.effectiveAvgPowerW)
                        )
                        if (session.mode != SessionMode.IDLE_SCREEN_OFF) {
                            KeyValueRow(
                                label = stringResource(R.string.label_peak_power),
                                value = FormatUtils.formatAbsWatts(
                                    session.peakAbsPowerW.takeIf { session.powerSampleCount > 0 }
                                )
                            )
                        }
                        if (session.mode == SessionMode.IDLE_SCREEN_OFF && metrics.deepSleepPercent != null) {
                            val dsColor = when {
                                metrics.deepSleepPercent >= 85.0 -> semantic.charging
                                metrics.deepSleepPercent >= 60.0 -> semantic.tempAmber
                                else -> semantic.tempHotRed
                            }
                            KeyValueRow(
                                label = stringResource(R.string.label_deep_sleep),
                                value = "${FormatUtils.formatPercent(metrics.deepSleepPercent)} (${FormatUtils.formatDurationMs(metrics.deepSleepDurationMs ?: 0L)})",
                                valueColor = dsColor
                            )
                        }
                        KeyValueRow(
                            label = stringResource(R.string.label_voltage_range),
                            value = "${FormatUtils.formatVoltageV(session.minVoltageMv)} – ${FormatUtils.formatVoltageV(session.maxVoltageMv)}"
                        )
                        KeyValueRow(
                            label = stringResource(R.string.label_max_temp),
                            value = "${FormatUtils.formatTemp(session.maxTempC, state.temperatureUnit)} (${stringResource(R.string.label_avg_short)} ${FormatUtils.formatTemp(session.avgTempC, state.temperatureUnit)})"
                        )
                        KeyValueRow(
                            label = stringResource(R.string.label_samples),
                            value = session.sampleCount.toString()
                        )
                        val resistance = state.internalResistance
                        if (resistance != null) {
                            val rColor = FormatUtils.resistanceConditionColor(resistance.condition, semantic)
                            KeyValueRow(
                                label = stringResource(R.string.health_internal_resistance),
                                value = "${resistanceConditionLabel(resistance.condition)} • ${
                                    pluralStringResource(
                                        R.plurals.health_voltage_sag_format,
                                        resistance.pairCount,
                                        kotlin.math.round(resistance.medianMilliohms).toInt(),
                                        kotlin.math.round(resistance.voltageSagPerAmpMv).toInt(),
                                        resistance.pairCount
                                    )
                                }",
                                valueColor = rColor
                            )
                        }
                    }
                }
            }

            // v3.0: Charging Quality Score (0-100, A+-D), CC/CV Phase Split & dQ/dV Peak
            val chargeScore = state.chargingScore
            if (chargeScore != null) {
                item {
                    val gradeColor = FormatUtils.chargeQualityGradeColor(chargeScore.grade, semantic)
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.section_charge_quality),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                StatusPillBadge(
                                    text = "${chargeScore.grade.badge} • ${chargeScore.score}/100",
                                    color = gradeColor
                                )
                            }
                            Text(
                                text = stringResource(
                                    R.string.charge_score_pillars,
                                    chargeScore.thermalScore,
                                    chargeScore.socCeilingScore,
                                    chargeScore.cRateScore,
                                    chargeScore.stabilityScore
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(
                                    R.string.charge_cc_cv_split,
                                    FormatUtils.formatDurationMs(chargeScore.ccPhaseDurationMs),
                                    FormatUtils.formatDurationMs(chargeScore.cvTaperDurationMs)
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            chargeScore.energyAddedWh?.let { wh ->
                                KeyValueRow(
                                    label = stringResource(R.string.charge_energy_added),
                                    value = FormatUtils.formatWh(wh),
                                    valueColor = semantic.charging
                                )
                            }
                            chargeScore.peakCRate?.let { c ->
                                KeyValueRow(
                                    label = stringResource(R.string.charge_peak_crate),
                                    value = String.format(java.util.Locale.getDefault(), "%.2fC", c)
                                )
                            }
                            state.icaReport?.peakVoltageMv?.let { mv ->
                                KeyValueRow(
                                    label = stringResource(R.string.ica_peak_voltage),
                                    value = "${FormatUtils.formatVoltageV(mv)} ($mv mV)",
                                    valueColor = semantic.full
                                )
                            }
                        }
                    }
                }
            }

            // v4.0 Feature #16: Per-Session Battery Health Outlier Exclusion Toggle
            if (session.mode == SessionMode.CHARGING && !session.isActive) {
                item {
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
                                    text = stringResource(R.string.session_exclude_health_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.session_exclude_health_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = session.excludeFromHealth,
                                onCheckedChange = { excluded ->
                                    viewModel.setSessionExcludeFromHealth(session.id, excluded)
                                }
                            )
                        }
                    }
                }
            }

            item {
                var noteDraft by remember(session.id, session.note) { mutableStateOf(session.note) }
                var tagDraft by remember(session.id, session.tag) {
                    mutableStateOf(SessionPresetTag.fromStorageKey(session.tag))
                }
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
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.session_annotation_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            SessionPresetTag.entries.forEach { preset ->
                                FilterChip(
                                    selected = tagDraft == preset,
                                    onClick = { tagDraft = preset },
                                    label = { Text(sessionTagLabel(preset)) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = noteDraft,
                            onValueChange = { noteDraft = it.take(240) },
                            placeholder = { Text(stringResource(R.string.session_note_placeholder)) },
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    viewModel.updateSessionAnnotation(
                                        sessionId = session.id,
                                        note = noteDraft,
                                        tag = tagDraft.storageKey,
                                        onSaved = {
                                            coroutineScope.launch {
                                                snackbarHostState.showSnackbar(annotationSavedMsg)
                                            }
                                        }
                                    )
                                }
                            ) {
                                Text(text = stringResource(R.string.action_save))
                            }
                        }
                    }
                }
            }

            if (chargingCurvePoints.size >= 2) {
                item {
                    val unitSym = if (state.temperatureUnit == TemperatureUnit.FAHRENHEIT) "°F" else "°C"
                    ChartCardContainer(
                        title = stringResource(R.string.chart_cc_cv_title, unitSym),
                        subtitle = stringResource(R.string.chart_cc_cv_subtitle, unitSym)
                    ) {
                        ChargingCurveChart(
                            samples = state.chartSamples,
                            temperatureUnit = state.temperatureUnit
                        )
                    }
                }
            }

            if (state.chartSamples.size >= 2) {
                item {
                    ChartCardContainer(
                        title = stringResource(R.string.chart_current_power_title),
                        headerAction = {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(
                                    selected = !showWatts,
                                    onClick = { showWatts = false },
                                    label = { Text("mA") }
                                )
                                FilterChip(
                                    selected = showWatts,
                                    onClick = { showWatts = true },
                                    label = { Text("W") }
                                )
                            }
                        }
                    ) {
                        CurrentOrPowerHistoryChart(
                            samples = state.chartSamples,
                            showWatts = showWatts
                        )
                    }
                }

                item {
                    val unitSym = if (state.temperatureUnit == TemperatureUnit.FAHRENHEIT) "°F" else "°C"
                    ChartCardContainer(
                        title = stringResource(R.string.chart_temp_title, unitSym)
                    ) {
                        TemperatureHistoryChart(
                            samples = state.chartSamples,
                            temperatureUnit = state.temperatureUnit
                        )
                    }
                }
            }

            if (state.recentSamples.isNotEmpty()) {
                item {
                    SectionHeader(title = stringResource(R.string.label_recent_samples))
                }
                items(
                    items = state.recentSamples,
                    key = { it.id }
                ) { sample ->
                    SampleRow(sample = sample, temperatureUnit = state.temperatureUnit)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                }
            }
        }
    }
}

@Composable
private fun SampleRow(
    sample: BatterySampleEntity,
    temperatureUnit: TemperatureUnit
) {
    val semantic = LocalVoltLogColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(
                text = FormatUtils.formatDetailTime(sample.timestampMs),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "${sample.levelPercent}% • ${FormatUtils.formatVoltageV(sample.voltageMv)} • ${FormatUtils.formatTemp(sample.temperatureC, temperatureUnit)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = FormatUtils.formatSignedMa(sample.currentNowMa),
                style = MaterialTheme.typography.labelLarge,
                color = FormatUtils.modeColor(sample.mode, semantic)
            )
            Text(
                text = FormatUtils.formatSignedWatts(sample.powerW),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
