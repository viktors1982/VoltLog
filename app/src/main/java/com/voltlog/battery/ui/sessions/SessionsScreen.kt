package com.voltlog.battery.ui.sessions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltlog.battery.R
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.SessionPresetTag
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.domain.SessionComparisonVerdict
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.KeyValueRow
import com.voltlog.battery.ui.components.StatusPillBadge
import com.voltlog.battery.ui.components.plugTypeLabel
import com.voltlog.battery.ui.components.sessionModeLabel
import com.voltlog.battery.ui.components.sessionTagLabel
import com.voltlog.battery.ui.theme.LocalVoltLogColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsScreen(
    viewModel: SessionsViewModel,
    onSessionClick: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showCompareSheet by remember { mutableStateOf(false) }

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
                        text = stringResource(R.string.sessions_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                actions = {
                    TextButton(
                        onClick = {
                            if (state.compareMode) {
                                showCompareSheet = false
                            }
                            viewModel.toggleCompareMode()
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.CompareArrows,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(
                                if (state.compareMode) R.string.sessions_compare_cancel else R.string.sessions_compare_toggle
                            )
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { viewModel.setSearchQuery(it) },
                placeholder = { Text(stringResource(R.string.sessions_search_hint)) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = if (state.searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { viewModel.setSearchQuery("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.chart_clear_selection))
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val filters = listOf(
                    null to R.string.mode_all,
                    SessionMode.CHARGING to R.string.mode_charging,
                    SessionMode.DISCHARGING_ACTIVE to R.string.mode_discharging,
                    SessionMode.IDLE_SCREEN_OFF to R.string.mode_idle,
                    SessionMode.FULL_PLUGGED to R.string.mode_full_plugged
                )
                filters.forEach { (mode, labelRes) ->
                    FilterChip(
                        selected = state.selectedFilter == mode,
                        onClick = { viewModel.setFilter(mode) },
                        label = { Text(text = stringResource(labelRes)) }
                    )
                }
            }

            if (state.availableTags.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.availableTags.forEach { presetTag ->
                        FilterChip(
                            selected = state.selectedTagFilter == presetTag,
                            onClick = { viewModel.setTagFilter(presetTag) },
                            label = { Text(text = sessionTagLabel(presetTag)) }
                        )
                    }
                }
            }

            if (state.compareMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.sessions_compare_pick_hint, state.selectedCompareIds.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FilledTonalButton(
                        onClick = { showCompareSheet = true },
                        enabled = state.comparisonVerdict != null
                    ) {
                        Text(text = stringResource(R.string.sessions_compare_run))
                    }
                }
            }

            if (state.items.isEmpty()) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    )
                ) {
                    Text(
                        text = stringResource(R.string.empty_sessions),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(
                        items = state.items,
                        key = { it.session.id }
                    ) { item ->
                        val compareIndex = state.selectedCompareIds.indexOf(item.session.id)
                        SessionCard(
                            item = item,
                            temperatureUnit = state.temperatureUnit,
                            compareBadge = when (compareIndex) {
                                0 -> "A"
                                1 -> "B"
                                else -> null
                            },
                            onClick = {
                                if (state.compareMode) {
                                    viewModel.toggleCompareSession(item.session.id)
                                } else {
                                    onSessionClick(item.session.id)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    val verdict = state.comparisonVerdict
    if (showCompareSheet && verdict != null) {
        SessionComparisonSheet(
            verdict = verdict,
            temperatureUnit = state.temperatureUnit,
            onDismiss = { showCompareSheet = false }
        )
    }
}

@Composable
private fun SessionCard(
    item: SessionListItem,
    temperatureUnit: TemperatureUnit,
    compareBadge: String? = null,
    onClick: () -> Unit
) {
    val semantic = LocalVoltLogColors.current
    val session = item.session
    val metrics = item.metrics
    val accent = FormatUtils.modeColor(session.mode, semantic)

    val deltaPrefix = if (metrics.levelDelta > 0) "+" else ""
    val levelSummary = "${session.startLevel}% → ${session.endLevel}% ($deltaPrefix${metrics.levelDelta}%)"
    val parsedTag = SessionPresetTag.fromStorageKey(session.tag)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        border = if (compareBadge != null) BorderStroke(2.dp, semantic.full) else null,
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val badgeLabel = if (session.plugType != PlugType.NONE) {
                    "${sessionModeLabel(session.mode)} • ${plugTypeLabel(session.plugType)}"
                } else {
                    sessionModeLabel(session.mode)
                }
                StatusPillBadge(
                    text = if (compareBadge != null) "[$compareBadge] $badgeLabel" else badgeLabel,
                    color = accent,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(8.dp))

                if (session.isActive) {
                    StatusPillBadge(
                        text = stringResource(R.string.session_active_badge),
                        color = semantic.charging
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item.chargingScore?.let { cs ->
                            StatusPillBadge(
                                text = "${cs.grade.badge} (${cs.score})",
                                color = FormatUtils.chargeQualityGradeColor(cs.grade, semantic)
                            )
                        }
                        Text(
                            text = FormatUtils.formatDurationMs(metrics.durationMs),
                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            if (parsedTag != SessionPresetTag.NONE || session.note.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (parsedTag != SessionPresetTag.NONE) {
                        StatusPillBadge(
                            text = sessionTagLabel(parsedTag),
                            color = semantic.full
                        )
                    }
                    if (session.note.isNotBlank()) {
                        Text(
                            text = session.note,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${FormatUtils.formatDateTime(session.startTimeMs)} – ${FormatUtils.formatShortTime(session.endTimeMs)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = levelSummary,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = accent
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = FormatUtils.formatRatePctPerHour(metrics.ratePercentPerHour),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${FormatUtils.formatSignedMa(metrics.effectiveAvgCurrentMa)} • ${FormatUtils.formatSignedWatts(metrics.effectiveAvgPowerW)}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            val deepSleepLabel = stringResource(R.string.label_deep_sleep)
            val peakPowerLabel = stringResource(R.string.label_peak_power)
            val maxShortLabel = stringResource(R.string.label_max_short)
            val bottomTags = buildList {
                if (session.mode == SessionMode.IDLE_SCREEN_OFF && metrics.deepSleepPercent != null) {
                    add("$deepSleepLabel: ${FormatUtils.formatPercent(metrics.deepSleepPercent)}")
                }
                if (session.mode == SessionMode.CHARGING && session.powerSampleCount > 0 && session.peakAbsPowerW > 0.0) {
                    add("$peakPowerLabel: ${FormatUtils.formatAbsWatts(session.peakAbsPowerW)}")
                }
                if (metrics.chargeDeltaMah != null) {
                    add(FormatUtils.formatMah(metrics.chargeDeltaMah, signed = true))
                }
                add("$maxShortLabel ${FormatUtils.formatTemp(session.maxTempC, temperatureUnit)}")
            }

            if (bottomTags.isNotEmpty()) {
                val bottomColor = when {
                    session.mode == SessionMode.IDLE_SCREEN_OFF &&
                        metrics.deepSleepPercent != null &&
                        metrics.deepSleepPercent < 60.0 -> semantic.tempHotRed
                    session.maxTempC >= 40.0 -> semantic.tempAmber
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Spacer(modifier = Modifier.height(1.dp))
                Text(
                    text = bottomTags.joinToString("  •  "),
                    style = MaterialTheme.typography.labelMedium,
                    color = bottomColor
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionComparisonSheet(
    verdict: SessionComparisonVerdict,
    temperatureUnit: TemperatureUnit,
    onDismiss: () -> Unit
) {
    val semantic = LocalVoltLogColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.sessions_compare_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = "${stringResource(R.string.sessions_compare_session_a)}: ${FormatUtils.formatDateTime(verdict.sessionA.startTimeMs)} (${verdict.sessionA.startLevel}% → ${verdict.sessionA.endLevel}%)",
                style = MaterialTheme.typography.labelLarge,
                color = semantic.idle
            )
            Text(
                text = "${stringResource(R.string.sessions_compare_session_b)}: ${FormatUtils.formatDateTime(verdict.sessionB.startTimeMs)} (${verdict.sessionB.startLevel}% → ${verdict.sessionB.endLevel}%)",
                style = MaterialTheme.typography.labelLarge,
                color = semantic.charging
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

            KeyValueRow(
                label = stringResource(R.string.label_duration),
                value = "${FormatUtils.formatDurationMs(verdict.metricsA.durationMs)} vs ${FormatUtils.formatDurationMs(verdict.metricsB.durationMs)}"
            )
            KeyValueRow(
                label = stringResource(R.string.label_avg_rate),
                value = "${FormatUtils.formatRatePctPerHour(verdict.metricsA.ratePercentPerHour)} vs ${FormatUtils.formatRatePctPerHour(verdict.metricsB.ratePercentPerHour)}"
            )
            KeyValueRow(
                label = stringResource(R.string.label_avg_current),
                value = "${FormatUtils.formatSignedMa(verdict.metricsA.effectiveAvgCurrentMa)} vs ${FormatUtils.formatSignedMa(verdict.metricsB.effectiveAvgCurrentMa)}"
            )
            KeyValueRow(
                label = stringResource(R.string.label_avg_power),
                value = "${FormatUtils.formatSignedWatts(verdict.metricsA.effectiveAvgPowerW)} vs ${FormatUtils.formatSignedWatts(verdict.metricsB.effectiveAvgPowerW)}"
            )
            KeyValueRow(
                label = stringResource(R.string.label_max_temp),
                value = "${FormatUtils.formatTemp(verdict.sessionA.maxTempC, temperatureUnit)} vs ${FormatUtils.formatTemp(verdict.sessionB.maxTempC, temperatureUnit)} (${FormatUtils.formatSignedTempDelta(verdict.maxTempDeltaC, temperatureUnit)})"
            )
            if (verdict.deepSleepDeltaPct != null) {
                KeyValueRow(
                    label = stringResource(R.string.label_deep_sleep),
                    value = "${FormatUtils.formatPercent(verdict.metricsA.deepSleepPercent)} vs ${FormatUtils.formatPercent(verdict.metricsB.deepSleepPercent)}"
                )
            }
            if (verdict.avgPowerDeltaW != null) {
                KeyValueRow(
                    label = "${stringResource(R.string.sessions_compare_delta)} (W)",
                    value = FormatUtils.formatSignedWatts(verdict.avgPowerDeltaW),
                    valueColor = semantic.full
                )
            }
        }
    }
}
