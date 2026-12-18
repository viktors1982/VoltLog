package com.voltlog.battery.ui.analytics

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.voltlog.battery.R
import com.voltlog.battery.data.model.EnergyCurrency
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.domain.BatteryInsight
import com.voltlog.battery.domain.BatteryInsightType
import com.voltlog.battery.domain.EnergyCostSummary
import com.voltlog.battery.domain.InsightSeverity
import com.voltlog.battery.domain.LongevityCoachReport
import com.voltlog.battery.domain.ThermalExposureReport
import com.voltlog.battery.domain.WeeklyBatteryBreakdown
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.KeyValueRow
import com.voltlog.battery.ui.components.StatusPillBadge
import com.voltlog.battery.ui.theme.LocalVoltLogColors
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SmartInsightsCard(
    insights: List<BatteryInsight>,
    temperatureUnit: TemperatureUnit
) {
    if (insights.isEmpty()) return
    val semantic = LocalVoltLogColors.current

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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = semantic.full,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.section_smart_insights),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            insights.forEachIndexed { idx, insight ->
                val accent = when (insight.severity) {
                    InsightSeverity.CRITICAL -> semantic.tempHotRed
                    InsightSeverity.WARNING -> semantic.tempAmber
                    InsightSeverity.INFO -> semantic.idle
                    InsightSeverity.POSITIVE -> semantic.charging
                }
                val icon = when (insight.severity) {
                    InsightSeverity.CRITICAL, InsightSeverity.WARNING -> Icons.Rounded.Warning
                    InsightSeverity.INFO -> Icons.Rounded.Info
                    InsightSeverity.POSITIVE -> Icons.Rounded.CheckCircle
                }
                val (title, desc) = resolveInsightCopy(insight, temperatureUnit)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = accent
                        )
                        Text(
                            text = desc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (idx < insights.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                }
            }
        }
    }
}

@Composable
private fun resolveInsightCopy(
    insight: BatteryInsight,
    temperatureUnit: TemperatureUnit
): Pair<String, String> = when (insight.type) {
    BatteryInsightType.OVERNIGHT_VAMPIRE_DRAIN -> {
        val dsStr = FormatUtils.formatPercent(insight.secondaryValue)
        stringResource(R.string.insight_vampire_title) to
            stringResource(R.string.insight_vampire_desc, insight.primaryValue ?: 0.0, dsStr)
    }
    BatteryInsightType.ACTIVE_DRAIN_SPIKE -> {
        stringResource(R.string.insight_spike_title, insight.secondaryValue ?: 0.0) to
            stringResource(R.string.insight_spike_desc, insight.primaryValue ?: 0.0)
    }
    BatteryInsightType.HOT_CHARGING_STRESS -> {
        val tempStr = FormatUtils.formatTemp(insight.primaryValue, temperatureUnit)
        stringResource(R.string.insight_hot_charge_title, tempStr) to
            stringResource(R.string.insight_hot_charge_desc)
    }
    BatteryInsightType.SLOW_AC_CABLE_DETECTED -> {
        stringResource(R.string.insight_slow_cable_title, insight.primaryValue ?: 0.0) to
            stringResource(R.string.insight_slow_cable_desc)
    }
    BatteryInsightType.HIGH_WEAR_HABIT -> {
        val fullCount = (insight.primaryValue ?: 0.0).roundToInt()
        val totalCount = (insight.secondaryValue ?: 0.0).roundToInt()
        stringResource(R.string.insight_high_wear_title) to
            pluralStringResource(
                R.plurals.insight_high_wear_desc,
                totalCount,
                fullCount,
                totalCount
            )
    }
    BatteryInsightType.HEALTHY_STREAK -> {
        stringResource(R.string.insight_healthy_streak_title) to
            stringResource(R.string.insight_healthy_streak_desc)
    }
}

@Composable
fun LongevityCoachCard(
    report: LongevityCoachReport
) {
    val semantic = LocalVoltLogColors.current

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
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = semantic.charging,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.section_longevity_coach),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                StatusPillBadge(
                    text = stringResource(R.string.longevity_goal_badge, report.goalCapPercent),
                    color = semantic.charging
                )
            }

            if (report.totalEvaluatedSessions == 0) {
                Text(
                    text = stringResource(R.string.longevity_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                KeyValueRow(
                    label = stringResource(R.string.longevity_current_streak),
                    value = pluralStringResource(
                        R.plurals.longevity_streak_value,
                        report.currentHealthyStreak,
                        report.currentHealthyStreak
                    ),
                    valueColor = if (report.currentHealthyStreak >= 3) semantic.charging else MaterialTheme.colorScheme.onSurface
                )
                KeyValueRow(
                    label = stringResource(R.string.longevity_best_streak),
                    value = pluralStringResource(
                        R.plurals.longevity_streak_value,
                        report.bestHealthyStreak,
                        report.bestHealthyStreak
                    )
                )
                KeyValueRow(
                    label = stringResource(R.string.longevity_compliance),
                    value = "${report.compliancePercent}% (${report.compliantSessionsCount}/${report.totalEvaluatedSessions})",
                    valueColor = if (report.compliancePercent >= 70) semantic.charging else semantic.tempAmber
                )
                KeyValueRow(
                    label = stringResource(R.string.longevity_wear_saved),
                    value = stringResource(R.string.health_wear_cycles_value, report.wearCyclesSaved30d),
                    valueColor = semantic.full
                )
                val projectedMonths = report.projectedMonthsTo80Health
                if (projectedMonths != null) {
                    KeyValueRow(
                        label = stringResource(R.string.longevity_projected_80),
                        value = if (projectedMonths <= 0) {
                            stringResource(R.string.longevity_already_below_80)
                        } else {
                            pluralStringResource(
                                R.plurals.longevity_months_value,
                                projectedMonths,
                                projectedMonths
                            )
                        },
                        valueColor = if (projectedMonths <= 0) semantic.tempAmber else semantic.charging
                    )
                }
            }
        }
    }
}

@Composable
fun ThermalExposureCard(
    report: ThermalExposureReport,
    temperatureUnit: TemperatureUnit
) {
    val semantic = LocalVoltLogColors.current
    val scoreColor = when {
        report.safetyScore >= 85 -> semantic.charging
        report.safetyScore >= 65 -> semantic.tempAmber
        else -> semantic.tempHotRed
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
                        imageVector = Icons.Rounded.LocalFireDepartment,
                        contentDescription = null,
                        tint = scoreColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.section_thermal_exposure),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(
                    text = "${stringResource(R.string.thermal_safety_score_label)} ${report.safetyScore}/100",
                    color = scoreColor
                )
            }

            if (report.totalDurationMs <= 0L) {
                Text(
                    text = stringResource(R.string.thermal_exposure_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    text = stringResource(
                        R.string.thermal_avg_peak_format,
                        FormatUtils.formatTemp(report.weightedAvgTempC, temperatureUnit),
                        FormatUtils.formatTemp(report.peakTempC, temperatureUnit)
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // 4-zone segmented thermal exposure bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))
                ) {
                    val segments = listOf(
                        report.coolDurationMs to semantic.full,
                        report.optimalDurationMs to semantic.charging,
                        report.warmDurationMs to semantic.tempAmber,
                        report.hotDurationMs to semantic.tempHotRed
                    )
                    segments.forEach { (durMs, color) ->
                        val frac = (durMs.toFloat() / report.totalDurationMs.toFloat()).coerceIn(0f, 1f)
                        if (frac > 0.005f) {
                            Box(
                                modifier = Modifier
                                    .weight(frac)
                                    .fillMaxHeight()
                                    .background(color)
                            )
                        }
                    }
                }

                val coolBound = FormatUtils.formatTempThreshold(30, temperatureUnit)
                val optUpperBound = FormatUtils.formatTempThreshold(35, temperatureUnit)
                val hotBound = FormatUtils.formatTempThreshold(40, temperatureUnit)
                KeyValueRow(
                    label = stringResource(R.string.thermal_zone_cool, coolBound),
                    value = "${FormatUtils.formatPercent(report.coolPercent)} (${FormatUtils.formatDurationMs(report.coolDurationMs)})",
                    valueColor = semantic.full
                )
                KeyValueRow(
                    label = stringResource(R.string.thermal_zone_optimal, coolBound, optUpperBound),
                    value = "${FormatUtils.formatPercent(report.optimalPercent)} (${FormatUtils.formatDurationMs(report.optimalDurationMs)})",
                    valueColor = semantic.charging
                )
                KeyValueRow(
                    label = stringResource(R.string.thermal_zone_warm, optUpperBound, hotBound),
                    value = "${FormatUtils.formatPercent(report.warmPercent)} (${FormatUtils.formatDurationMs(report.warmDurationMs)})",
                    valueColor = semantic.tempAmber
                )
                KeyValueRow(
                    label = stringResource(R.string.thermal_zone_hot, hotBound),
                    value = "${FormatUtils.formatPercent(report.hotPercent)} (${FormatUtils.formatDurationMs(report.hotDurationMs)})",
                    valueColor = if (report.hotDurationMs > 0L) semantic.tempHotRed else MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (report.hotDurationMs > 0L) {
                    Text(
                        text = stringResource(
                            R.string.thermal_hot_breakdown,
                            FormatUtils.formatDurationMs(report.hotChargingDurationMs),
                            FormatUtils.formatDurationMs(report.hotActiveDurationMs)
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = semantic.tempHotRed
                    )
                }
            }
        }
    }
}

@Composable
fun WeeklyBreakdownCard(
    breakdown: WeeklyBatteryBreakdown
) {
    val semantic = LocalVoltLogColors.current
    var selectedIdx by remember(breakdown.days.size) {
        mutableIntStateOf((breakdown.days.size - 1).coerceAtLeast(0))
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
                        imageVector = Icons.Rounded.CalendarMonth,
                        contentDescription = null,
                        tint = semantic.idle,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.section_weekly_breakdown),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (breakdown.activeDayCount > 0) {
                    StatusPillBadge(
                        text = stringResource(R.string.weekly_avg_sot, FormatUtils.formatDurationMs(breakdown.avgScreenOnMs)),
                        color = semantic.charging
                    )
                }
            }

            if (breakdown.activeDayCount == 0) {
                Text(
                    text = stringResource(R.string.weekly_breakdown_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val maxSot = breakdown.days.maxOfOrNull { it.screenOnMs }?.coerceAtLeast(60_000L) ?: 60_000L
                val locale = Locale.getDefault()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(116.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    breakdown.days.forEachIndexed { idx, day ->
                        val frac = (day.screenOnMs.toFloat() / maxSot.toFloat()).coerceIn(0.05f, 1f)
                        val isSelected = idx == selectedIdx
                        val barColor = if (isSelected) semantic.charging else semantic.idle.copy(alpha = 0.7f)
                        val dayLabel = day.date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { selectedIdx = idx }
                                .padding(vertical = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom
                        ) {
                            Text(
                                text = formatCompactBarDuration(day.screenOnMs, locale),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) semantic.charging else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Clip
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.65f)
                                    .weight(1f),
                                contentAlignment = Alignment.BottomCenter
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight(if (day.screenOnMs > 0L) frac else 0.04f)
                                        .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                        .background(barColor)
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = dayLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                ),
                                color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }

                val selectedDay = breakdown.days.getOrNull(selectedIdx)
                if (selectedDay != null) {
                    Text(
                        text = stringResource(
                            R.string.weekly_day_detail_format,
                            selectedDay.date.toString(),
                            FormatUtils.formatDurationMs(selectedDay.screenOnMs),
                            FormatUtils.formatDurationMs(selectedDay.idleMs),
                            selectedDay.chargeAddedPercent
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = stringResource(R.string.weekly_total_charge, breakdown.totalChargeAddedPercent),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun EnergyCostCard(
    summary: EnergyCostSummary,
    currency: EnergyCurrency
) {
    val semantic = LocalVoltLogColors.current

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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Eco,
                    contentDescription = null,
                    tint = semantic.charging,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.section_energy_cost),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (summary.chargingSessionCount == 0 || summary.totalBatteryWh <= 0.0) {
                Text(
                    text = stringResource(R.string.energy_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                KeyValueRow(
                    label = stringResource(R.string.energy_battery_delivered),
                    value = String.format(Locale.getDefault(), "%.1f Wh", summary.totalBatteryWh)
                )
                KeyValueRow(
                    label = stringResource(R.string.energy_wall_consumed),
                    value = String.format(Locale.getDefault(), "%.3f kWh", summary.totalWallKwh)
                )
                KeyValueRow(
                    label = stringResource(R.string.energy_cost_label),
                    value = FormatUtils.formatCurrency(summary.totalCost, currency),
                    valueColor = semantic.full
                )
                if (summary.projectedYearlyCost != null && summary.projectedYearlyKwh != null) {
                    val yearlyKwhStr = stringResource(
                        R.string.energy_yearly_kwh_format,
                        summary.projectedYearlyKwh
                    )
                    KeyValueRow(
                        label = stringResource(R.string.energy_yearly_projection),
                        value = "${FormatUtils.formatCurrency(summary.projectedYearlyCost, currency)} ($yearlyKwhStr)"
                    )
                }
                KeyValueRow(
                    label = stringResource(R.string.energy_co2_label),
                    value = FormatUtils.formatCo2Grams(summary.co2Grams),
                    valueColor = semantic.charging
                )
            }
        }
    }
}

internal fun formatCompactBarDuration(
    durationMs: Long,
    locale: Locale = Locale.getDefault()
): String {
    if (durationMs <= 0L) return "—"
    val totalMinutes = (durationMs / 60_000L).coerceAtLeast(1L)
    return if (totalMinutes >= 60L) {
        val hours = durationMs / 3_600_000.0
        if (hours >= 9.95) {
            "${hours.roundToInt()}h"
        } else {
            String.format(locale, "%.1fh", hours)
        }
    } else {
        "${totalMinutes}m"
    }
}
