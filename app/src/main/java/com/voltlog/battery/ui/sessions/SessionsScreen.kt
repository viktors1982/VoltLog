package com.voltlog.battery.ui.sessions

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltlog.battery.R
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.StatusPillBadge
import com.voltlog.battery.ui.components.plugTypeLabel
import com.voltlog.battery.ui.components.sessionModeLabel
import com.voltlog.battery.ui.theme.LocalVoltLogColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsScreen(
    viewModel: SessionsViewModel,
    onSessionClick: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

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
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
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
                        SessionCard(
                            item = item,
                            temperatureUnit = state.temperatureUnit,
                            onClick = { onSessionClick(item.session.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionCard(
    item: SessionListItem,
    temperatureUnit: TemperatureUnit,
    onClick: () -> Unit
) {
    val semantic = LocalVoltLogColors.current
    val session = item.session
    val metrics = item.metrics
    val accent = FormatUtils.modeColor(session.mode, semantic)

    val deltaPrefix = if (metrics.levelDelta > 0) "+" else ""
    val levelSummary = "${session.startLevel}% → ${session.endLevel}% ($deltaPrefix${metrics.levelDelta}%)"

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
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
                    text = badgeLabel,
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
                    Text(
                        text = FormatUtils.formatDurationMs(metrics.durationMs),
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurface
                    )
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
