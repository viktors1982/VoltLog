package com.voltlog.battery.ui.analytics

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.ElectricBolt
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voltlog.battery.R
import com.voltlog.battery.data.model.OptimizationActionTarget
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.domain.BatteryLifecycleStage
import com.voltlog.battery.domain.BatteryOptimizationPlan
import com.voltlog.battery.domain.BatteryRulForecast
import com.voltlog.battery.domain.BrightnessTier
import com.voltlog.battery.domain.CalendarAgingReport
import com.voltlog.battery.domain.CalendarAgingRisk
import com.voltlog.battery.domain.ChargingSourceComparison
import com.voltlog.battery.domain.DisplayPowerReport
import com.voltlog.battery.domain.DozeEfficiencyReport
import com.voltlog.battery.domain.FuelGaugeHealth
import com.voltlog.battery.domain.HourlyDrainHeatmap
import com.voltlog.battery.domain.IncrementalCapacityReport
import com.voltlog.battery.domain.OptimizationRecommendation
import com.voltlog.battery.domain.OptimizationRecommendationType
import com.voltlog.battery.domain.PowerSaveRoiReport
import com.voltlog.battery.domain.RecommendationImpact
import com.voltlog.battery.domain.SleepDrainTrend
import com.voltlog.battery.domain.SocWindowReport
import com.voltlog.battery.domain.TrickleSoakReport
import com.voltlog.battery.domain.VoltageProfileReport
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.KeyValueRow
import com.voltlog.battery.ui.components.StatusPillBadge
import com.voltlog.battery.ui.components.plugTypeLabel
import com.voltlog.battery.ui.theme.LocalVoltLogColors
import com.voltlog.battery.util.OemBatteryGuide
import java.util.Locale
import kotlin.math.roundToInt

// =================================================================================================
// Feature #18: Personalized Battery Care Score & Optimization Action Plan
// =================================================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OptimizationActionPlanCard(
    plan: BatteryOptimizationPlan,
    temperatureUnit: TemperatureUnit,
    onOpenSmartPlanner: () -> Unit = {},
    onOpenSafetyTab: () -> Unit = {}
) {
    val semantic = LocalVoltLogColors.current
    val context = LocalContext.current
    val scoreColor = when {
        plan.careScore >= 85 -> semantic.charging
        plan.careScore >= 65 -> semantic.full
        plan.careScore >= 45 -> semantic.tempAmber
        else -> semantic.tempHotRed
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.58f)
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
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = scoreColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.section_optimization_plan),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (plan.estimatedExtraSotMinutes > 0 || plan.estimatedExtraLifespanPercent > 0) {
                            Text(
                                text = stringResource(
                                    R.string.opt_potential_gains,
                                    plan.estimatedExtraSotMinutes,
                                    plan.estimatedExtraLifespanPercent
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = semantic.charging
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(scoreColor.copy(alpha = 0.16f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${plan.careScore}",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.ExtraBold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = scoreColor
                        )
                        Text(
                            text = stringResource(R.string.care_score_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = scoreColor
                        )
                    }
                }
            }

            plan.recommendations.take(5).forEachIndexed { idx, rec ->
                RecommendationRow(
                    rec = rec,
                    temperatureUnit = temperatureUnit,
                    context = context,
                    onOpenSmartPlanner = onOpenSmartPlanner,
                    onOpenSafetyTab = onOpenSafetyTab
                )
                if (idx < plan.recommendations.take(5).lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))
                }
            }
        }
    }
}

@Composable
private fun RecommendationRow(
    rec: OptimizationRecommendation,
    temperatureUnit: TemperatureUnit,
    context: Context,
    onOpenSmartPlanner: () -> Unit,
    onOpenSafetyTab: () -> Unit
) {
    val semantic = LocalVoltLogColors.current
    val impactColor = when {
        rec.type == OptimizationRecommendationType.EXCELLENT_CARE_HABITS -> semantic.charging
        rec.impact == RecommendationImpact.HIGH -> semantic.tempHotRed
        rec.impact == RecommendationImpact.MEDIUM -> semantic.tempAmber
        else -> semantic.full
    }
    val impactLabel = when (rec.impact) {
        RecommendationImpact.HIGH -> stringResource(R.string.opt_impact_high)
        RecommendationImpact.MEDIUM -> stringResource(R.string.opt_impact_medium)
        RecommendationImpact.LOW -> stringResource(R.string.opt_impact_low)
    }

    val (title, desc) = when (rec.type) {
        OptimizationRecommendationType.ENABLE_80_LIMIT ->
            stringResource(R.string.opt_rec_80_limit_title, (rec.secondaryMetric ?: 80.0).roundToInt()) to
                stringResource(R.string.opt_rec_80_limit_desc, (rec.primaryMetric ?: 0.0).roundToInt())

        OptimizationRecommendationType.AVOID_100_SOAK ->
            stringResource(R.string.opt_rec_soak_title) to
                stringResource(R.string.opt_rec_soak_desc, rec.primaryMetric ?: 0.0)

        OptimizationRecommendationType.COOL_CHARGING_HABITS ->
            stringResource(R.string.opt_rec_heat_title) to
                stringResource(
                    R.string.opt_rec_heat_desc,
                    (rec.secondaryMetric ?: 60.0).roundToInt(),
                    FormatUtils.formatTemp(rec.primaryMetric, temperatureUnit)
                )

        OptimizationRecommendationType.REDUCE_WIRELESS_HEAT ->
            stringResource(R.string.opt_rec_wireless_title) to
                stringResource(
                    R.string.opt_rec_wireless_desc,
                    FormatUtils.formatSignedTempDelta(rec.primaryMetric ?: 3.0, temperatureUnit)
                )

        OptimizationRecommendationType.LOWER_DISPLAY_DRAIN ->
            stringResource(R.string.opt_rec_display_title) to
                stringResource(
                    R.string.opt_rec_display_desc,
                    rec.primaryMetric ?: 25.0,
                    (rec.secondaryMetric ?: 45.0).roundToInt()
                )

        OptimizationRecommendationType.SWITCH_5G_TO_4G ->
            stringResource(R.string.opt_rec_5g_title) to
                stringResource(R.string.opt_rec_5g_desc, rec.primaryMetric ?: 20.0)

        OptimizationRecommendationType.FIX_OVERNIGHT_WAKELOCKS ->
            stringResource(R.string.opt_rec_wakelocks_title) to
                stringResource(R.string.opt_rec_wakelocks_desc, rec.primaryMetric ?: 1.5)

        OptimizationRecommendationType.REDUCE_DEEP_DISCHARGES -> {
            val count = (rec.primaryMetric ?: 2.0).roundToInt().coerceAtLeast(1)
            stringResource(R.string.opt_rec_deep_discharge_title) to
                pluralStringResource(R.plurals.opt_rec_deep_discharge_desc, count, count)
        }

        OptimizationRecommendationType.USE_BATTERY_SAVER ->
            stringResource(R.string.opt_rec_power_save_title, rec.primaryMetric ?: 15.0) to
                stringResource(R.string.opt_rec_power_save_desc, (rec.secondaryMetric ?: 35.0).roundToInt())

        OptimizationRecommendationType.FUEL_GAUGE_CALIBRATION_CHECK -> {
            val jumps = (rec.primaryMetric ?: 3.0).roundToInt().coerceAtLeast(1)
            stringResource(R.string.opt_rec_fuel_gauge_title) to
                pluralStringResource(R.plurals.opt_rec_fuel_gauge_desc, jumps, jumps)
        }

        OptimizationRecommendationType.FIX_UNSTABLE_CHARGER -> {
            val ripple = rec.primaryMetric ?: 0.0
            val loops = (rec.secondaryMetric ?: 0.0).roundToInt()
            val desc = if (ripple >= 1.0 || loops > 0) {
                stringResource(R.string.opt_rec_unstable_charger_desc, ripple, loops)
            } else {
                stringResource(R.string.opt_rec_unstable_charger_voltage_desc)
            }
            stringResource(R.string.opt_rec_unstable_charger_title) to desc
        }

        OptimizationRecommendationType.AVOID_DEEP_VOLTAGE_DISCHARGE ->
            stringResource(R.string.opt_rec_copper_title) to
                stringResource(R.string.opt_rec_copper_desc, (rec.primaryMetric ?: 3400.0).roundToInt())

        OptimizationRecommendationType.CHECK_SELF_DISCHARGE_SAFETY ->
            stringResource(R.string.opt_rec_micro_short_title) to
                stringResource(R.string.opt_rec_micro_short_desc, rec.primaryMetric ?: 1.8)

        OptimizationRecommendationType.CHECK_THERMAL_TRAP -> {
            val trapMin = (rec.primaryMetric ?: 0.0).roundToInt()
            val desc = if (trapMin > 0) {
                stringResource(R.string.opt_rec_thermal_trap_desc, trapMin)
            } else {
                val slopeStr = FormatUtils.formatTempSlopePerMin(-(rec.secondaryMetric ?: 0.15), temperatureUnit)
                stringResource(R.string.opt_rec_thermal_slow_cooling_desc, slopeStr)
            }
            stringResource(R.string.opt_rec_thermal_trap_title) to desc
        }

        OptimizationRecommendationType.EXCELLENT_CARE_HABITS ->
            stringResource(R.string.opt_rec_excellent_title) to
                stringResource(R.string.opt_rec_excellent_desc)
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            StatusPillBadge(text = impactLabel, color = impactColor)
        }
        Text(
            text = desc,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val actionLabelRes = when (rec.target) {
            OptimizationActionTarget.DISPLAY_SETTINGS -> R.string.opt_action_open_display
            OptimizationActionTarget.BATTERY_SETTINGS,
            OptimizationActionTarget.CHARGING_LIMIT,
            OptimizationActionTarget.APP_STANDBY -> R.string.opt_action_open_battery
            OptimizationActionTarget.NETWORK_SETTINGS -> R.string.opt_action_open_network
            OptimizationActionTarget.CALCULATOR_LAB -> R.string.opt_action_open_planner
            OptimizationActionTarget.SAFETY_TAB -> R.string.opt_action_open_safety
            else -> null
        }
        if (actionLabelRes != null) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                FilledTonalButton(
                    onClick = {
                        when (rec.target) {
                            OptimizationActionTarget.DISPLAY_SETTINGS -> OemBatteryGuide.openDisplaySettings(context)
                            OptimizationActionTarget.NETWORK_SETTINGS -> OemBatteryGuide.openNetworkSettings(context)
                            OptimizationActionTarget.CALCULATOR_LAB -> onOpenSmartPlanner()
                            OptimizationActionTarget.SAFETY_TAB -> onOpenSafetyTab()
                            else -> OemBatteryGuide.openBatterySaverSettings(context)
                        }
                    }
                ) {
                    Text(
                        text = stringResource(actionLabelRes),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}

// =================================================================================================
// Feature #3: Remaining Useful Life (RUL) & Knee-Point Forecast Card
// =================================================================================================

@Composable
fun BatteryRulForecastCard(forecast: BatteryRulForecast) {
    val semantic = LocalVoltLogColors.current
    val stageColor = FormatUtils.lifecycleStageColor(forecast.stage, semantic)
    val stageLabel = when (forecast.stage) {
        BatteryLifecycleStage.FRESH -> stringResource(R.string.rul_stage_fresh)
        BatteryLifecycleStage.STEADY_DECLINE -> stringResource(R.string.rul_stage_steady)
        BatteryLifecycleStage.APPROACHING_KNEE -> stringResource(R.string.rul_stage_approaching_knee)
        BatteryLifecycleStage.PAST_KNEE -> stringResource(R.string.rul_stage_past_knee)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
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
                        imageVector = Icons.Rounded.HourglassTop,
                        contentDescription = null,
                        tint = stageColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.section_rul_forecast),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                StatusPillBadge(text = stageLabel, color = stageColor)
            }

            KeyValueRow(
                label = stringResource(R.string.rul_fade_velocity),
                value = stringResource(R.string.rul_fade_velocity_val, forecast.degradationPctPer100Cycles)
            )
            KeyValueRow(
                label = stringResource(R.string.rul_remaining_cycles),
                value = "~${forecast.estimatedRemainingCyclesTo80}",
                valueColor = stageColor
            )
            forecast.estimatedMonthsTo80?.let { m80 ->
                KeyValueRow(
                    label = stringResource(R.string.rul_months_to_80),
                    value = pluralStringResource(R.plurals.rul_months_format, m80, m80),
                    valueColor = stageColor
                )
            }
            forecast.estimatedMonthsTo70Eol?.let { m70 ->
                KeyValueRow(
                    label = stringResource(R.string.rul_months_to_70),
                    value = pluralStringResource(R.plurals.rul_months_format, m70, m70)
                )
            }
            if (forecast.resistancePenaltyApplied) {
                Text(
                    text = stringResource(R.string.rul_resistance_note),
                    style = MaterialTheme.typography.labelMedium,
                    color = semantic.tempAmber
                )
            }
        }
    }
}

// =================================================================================================
// Feature #1: Electrochemical Calendar Aging & SEI Growth Index Card
// =================================================================================================

@Composable
fun CalendarAgingCard(report: CalendarAgingReport) {
    val semantic = LocalVoltLogColors.current
    val riskColor = FormatUtils.calendarRiskColor(report.risk, semantic)
    val riskLabel = when (report.risk) {
        CalendarAgingRisk.OPTIMAL -> stringResource(R.string.calendar_risk_optimal)
        CalendarAgingRisk.MODERATE -> stringResource(R.string.calendar_risk_moderate)
        CalendarAgingRisk.ELEVATED -> stringResource(R.string.calendar_risk_elevated)
        CalendarAgingRisk.HIGH -> stringResource(R.string.calendar_risk_high)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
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
                        imageVector = Icons.Rounded.Science,
                        contentDescription = null,
                        tint = riskColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.section_calendar_aging),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.calendar_aging_subtitle),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                StatusPillBadge(text = riskLabel, color = riskColor)
            }

            KeyValueRow(
                label = stringResource(R.string.calendar_sei_multiplier),
                value = String.format(Locale.getDefault(), "%.2f×", report.seiStressMultiplier),
                valueColor = riskColor
            )
            KeyValueRow(
                label = stringResource(R.string.calendar_annual_fade),
                value = stringResource(R.string.calendar_annual_fade_val, report.estimatedAnnualFadePct),
                valueColor = riskColor
            )
            KeyValueRow(
                label = stringResource(R.string.calendar_high_soc_dwell),
                value = "${FormatUtils.formatDurationMs(report.highSocDurationMs)} (${FormatUtils.formatPercent(report.highSocPercent)})"
            )
            if (report.hotHighSocDurationMs > 0L) {
                KeyValueRow(
                    label = stringResource(R.string.calendar_hot_high_soc),
                    value = FormatUtils.formatDurationMs(report.hotHighSocDurationMs),
                    valueColor = semantic.tempHotRed
                )
            }
        }
    }
}

// =================================================================================================
// Feature #4: SoC Window & Depth of Discharge (BU-808) Card
// =================================================================================================

@Composable
fun SocWindowCard(report: SocWindowReport) {
    val semantic = LocalVoltLogColors.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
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
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = semantic.charging,
                    modifier = Modifier.size(20.dp)
                )
                Column {
                    Text(
                        text = stringResource(R.string.section_soc_window),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.soc_window_subtitle),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 5-band stacked SoC bar: Deep Low | Low | 20-80% Optimal | High | 90-100% Peak
            val segments = listOf(
                report.deepLowPct to semantic.tempHotRed,
                report.lowPct to semantic.tempAmber,
                report.optimalPct to semantic.charging,
                report.highPct to semantic.full,
                report.peakVoltagePct to semantic.discharging
            )
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .clip(RoundedCornerShape(7.dp))
            ) {
                var x = 0f
                segments.forEach { (pct, color) ->
                    val w = ((pct / 100.0).toFloat() * size.width).coerceAtLeast(0f)
                    if (w > 0.5f) {
                        drawRect(color = color, topLeft = Offset(x, 0f), size = Size(w, size.height))
                        x += w
                    }
                }
            }

            KeyValueRow(
                label = stringResource(R.string.soc_zone_sweet_spot),
                value = FormatUtils.formatPercent(report.optimalPct),
                valueColor = semantic.charging
            )
            KeyValueRow(
                label = stringResource(R.string.soc_zone_peak),
                value = FormatUtils.formatPercent(report.peakVoltagePct),
                valueColor = if (report.peakVoltagePct >= 25.0) semantic.tempAmber else MaterialTheme.colorScheme.onSurface
            )
            KeyValueRow(
                label = stringResource(R.string.soc_zone_deep_low),
                value = FormatUtils.formatPercent(report.deepLowPct),
                valueColor = if (report.deepLowPct >= 10.0) semantic.tempHotRed else MaterialTheme.colorScheme.onSurface
            )
            report.avgDepthOfDischargePct?.let { dod ->
                KeyValueRow(
                    label = stringResource(R.string.soc_avg_dod),
                    value = FormatUtils.formatPercent(dod)
                )
            }
            KeyValueRow(
                label = stringResource(R.string.soc_deep_discharges),
                value = "${report.deepDischargeCount}"
            )
            KeyValueRow(
                label = stringResource(R.string.soc_life_multiplier),
                value = stringResource(R.string.soc_life_multiplier_val, report.cycleLifeMultiplier),
                valueColor = if (report.cycleLifeMultiplier >= 1.8) semantic.charging else semantic.full
            )
        }
    }
}

// =================================================================================================
// Feature #5: Voltage-vs-SoC Open-Circuit Curve & Fuel Gauge Health Card
// =================================================================================================

@Composable
fun VoltageProfileCard(report: VoltageProfileReport) {
    val semantic = LocalVoltLogColors.current
    val healthColor = FormatUtils.fuelGaugeColor(report.fuelGaugeHealth, semantic)
    val healthLabel = when (report.fuelGaugeHealth) {
        FuelGaugeHealth.CALIBRATED -> stringResource(R.string.fuel_gauge_calibrated)
        FuelGaugeHealth.MINOR_DRIFT -> stringResource(R.string.fuel_gauge_minor_drift)
        FuelGaugeHealth.RECALIBRATION_RECOMMENDED -> stringResource(R.string.fuel_gauge_recal)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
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
                        imageVector = Icons.Rounded.ElectricBolt,
                        contentDescription = null,
                        tint = semantic.full,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.section_voltage_profile),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.voltage_profile_subtitle),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                StatusPillBadge(text = healthLabel, color = healthColor)
            }

            if (report.bins.size >= 2) {
                val lineColor = semantic.full
                val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                        .padding(vertical = 4.dp)
                ) {
                    val minV = (report.bins.minOf { it.estimatedOcvMv } - 80).coerceAtLeast(3000).toFloat()
                    val maxV = (report.bins.maxOf { it.estimatedOcvMv } + 80).coerceAtMost(4600).toFloat()
                    val vSpan = (maxV - minV).coerceAtLeast(200f)

                    // Horizontal guide lines
                    for (step in 0..2) {
                        val y = size.height * (step / 2f)
                        drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    }

                    val path = Path()
                    report.bins.forEachIndexed { idx, bin ->
                        val x = ((bin.socBucketCenter / 100f) * size.width).coerceIn(0f, size.width)
                        val y = (size.height - ((bin.estimatedOcvMv - minV) / vSpan) * size.height)
                            .coerceIn(4f, size.height - 4f)
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        drawCircle(color = lineColor, radius = 4.5f, center = Offset(x, y))
                    }
                    drawPath(
                        path = path,
                        color = lineColor,
                        style = Stroke(width = 3.5f, cap = StrokeCap.Round)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    listOf("0%", "25%", "50%", "75%", "100%").forEach { lbl ->
                        Text(
                            text = lbl,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (report.minObservedMv != null && report.maxObservedMv != null) {
                KeyValueRow(
                    label = stringResource(R.string.voltage_observed_range),
                    value = "${FormatUtils.formatVoltageV(report.minObservedMv)} – ${FormatUtils.formatVoltageV(report.maxObservedMv)}"
                )
            }
            KeyValueRow(
                label = stringResource(R.string.voltage_sudden_jumps),
                value = "${report.suddenPercentJumpCount}",
                valueColor = if (report.suddenPercentJumpCount > 0) semantic.tempAmber else semantic.charging
            )
            if (report.highVoltageCeilingStress) {
                Text(
                    text = stringResource(R.string.voltage_ceiling_warn),
                    style = MaterialTheme.typography.labelMedium,
                    color = semantic.tempAmber
                )
            }
            if (report.lowVoltageKneeSag) {
                Text(
                    text = stringResource(R.string.voltage_sag_warn),
                    style = MaterialTheme.typography.labelMedium,
                    color = semantic.tempHotRed
                )
            }
            if (report.fuelGaugeHealth != FuelGaugeHealth.CALIBRATED) {
                Text(
                    text = stringResource(R.string.voltage_recal_tip),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// =================================================================================================
// Feature #6: Incremental Capacity (dQ/dV) & Coulombic Balance Card
// =================================================================================================

@Composable
fun IncrementalCapacityCard(report: IncrementalCapacityReport) {
    val semantic = LocalVoltLogColors.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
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
                    imageVector = Icons.Rounded.Insights,
                    contentDescription = null,
                    tint = semantic.idle,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.section_ica_coulombic),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (report.peakVoltageMv == null && report.coulombicBalancePercent == null) {
                Text(
                    text = stringResource(R.string.ica_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                report.peakVoltageMv?.let { mv ->
                    KeyValueRow(
                        label = stringResource(R.string.ica_peak_voltage),
                        value = "${FormatUtils.formatVoltageV(mv)} ($mv mV)",
                        valueColor = semantic.full
                    )
                }
                report.peakDqDvMahPerV?.let { mag ->
                    KeyValueRow(
                        label = stringResource(R.string.ica_peak_magnitude),
                        value = String.format(Locale.getDefault(), "%.0f mAh/V", mag)
                    )
                }
                report.coulombicBalancePercent?.let { cb ->
                    val cbColor = if (cb in 94.0..104.0) semantic.charging else semantic.tempAmber
                    KeyValueRow(
                        label = stringResource(R.string.ica_coulombic_balance),
                        value = FormatUtils.formatPercent(cb),
                        valueColor = cbColor
                    )
                }
                if (report.totalChargedMah > 0.0 || report.totalDischargedMah > 0.0) {
                    KeyValueRow(
                        label = stringResource(R.string.ica_total_throughput),
                        value = "+${FormatUtils.formatMah(report.totalChargedMah)} / -${FormatUtils.formatMah(report.totalDischargedMah)}"
                    )
                }
            }
        }
    }
}

// =================================================================================================
// Feature #13: 24-Hour Circadian Drain & Heat Pattern Heatmap
// =================================================================================================

@Composable
fun HourlyHeatmapCard(
    heatmap: HourlyDrainHeatmap,
    temperatureUnit: TemperatureUnit
) {
    val semantic = LocalVoltLogColors.current
    var showTemp by rememberSaveable { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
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
                        imageVector = Icons.Rounded.Timeline,
                        contentDescription = null,
                        tint = semantic.discharging,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.section_hourly_heatmap),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = !showTemp,
                        onClick = { showTemp = false },
                        label = { Text(stringResource(R.string.heatmap_mode_drain)) }
                    )
                    FilterChip(
                        selected = showTemp,
                        onClick = { showTemp = true },
                        label = { Text(stringResource(R.string.heatmap_mode_temp)) }
                    )
                }
            }

            // 24-column circadian bar heatmap (00..23h)
            val emptyBarColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
            ) {
                val gap = 3.dp.toPx()
                val colWidth = ((size.width - gap * 23f) / 24f).coerceAtLeast(2f)
                val maxDrain = heatmap.buckets.mapNotNull { it.avgDrainCurrentMa }.maxOrNull()?.coerceAtLeast(200.0) ?: 600.0

                heatmap.buckets.forEachIndexed { idx, bucket ->
                    val x = idx * (colWidth + gap)
                    val (frac, barColor) = if (!showTemp) {
                        val ma = bucket.avgDrainCurrentMa
                        if (ma == null) {
                            0.08f to emptyBarColor
                        } else {
                            val f = (ma / maxDrain).toFloat().coerceIn(0.12f, 1f)
                            val c = when {
                                f >= 0.78f -> semantic.tempHotRed
                                f >= 0.50f -> semantic.tempAmber
                                else -> semantic.discharging
                            }
                            f to c
                        }
                    } else {
                        val t = bucket.avgTempC
                        if (t == null) {
                            0.08f to emptyBarColor
                        } else {
                            val f = ((t - 18.0) / 28.0).toFloat().coerceIn(0.12f, 1f)
                            val c = when {
                                t >= 39.0 -> semantic.tempHotRed
                                t >= 35.0 -> semantic.tempAmber
                                t >= 30.0 -> semantic.full
                                else -> semantic.charging
                            }
                            f to c
                        }
                    }
                    val barH = size.height * frac
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(x, size.height - barH),
                        size = Size(colWidth, barH),
                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                listOf("00h", "06h", "12h", "18h", "23h").forEach { lbl ->
                    Text(
                        text = lbl,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            heatmap.peakDrainHour?.let { h ->
                val ma = heatmap.buckets.getOrNull(h)?.avgDrainCurrentMa
                KeyValueRow(
                    label = stringResource(R.string.heatmap_peak_drain),
                    value = String.format(Locale.US, "%02d:00–%02d:59 (%s)", h, h, FormatUtils.formatAbsMa(ma)),
                    valueColor = semantic.discharging
                )
            }
            heatmap.peakHeatHour?.let { h ->
                val t = heatmap.buckets.getOrNull(h)?.avgTempC
                KeyValueRow(
                    label = stringResource(R.string.heatmap_peak_heat),
                    value = String.format(Locale.US, "%02d:00 (%s)", h, FormatUtils.formatTemp(t, temperatureUnit)),
                    valueColor = semantic.tempAmber
                )
            }
            heatmap.coolestHour?.let { h ->
                val t = heatmap.buckets.getOrNull(h)?.avgTempC
                KeyValueRow(
                    label = stringResource(R.string.heatmap_coolest_hour),
                    value = String.format(Locale.US, "%02d:00 (%s)", h, FormatUtils.formatTemp(t, temperatureUnit)),
                    valueColor = semantic.charging
                )
            }
        }
    }
}

// =================================================================================================
// Feature #14: Display Brightness & Refresh Rate Power Impact Card
// =================================================================================================

@Composable
fun DisplayPowerCard(report: DisplayPowerReport) {
    val semantic = LocalVoltLogColors.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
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
                    imageVector = Icons.Rounded.Brightness6,
                    contentDescription = null,
                    tint = semantic.tempAmber,
                    modifier = Modifier.size(20.dp)
                )
                Column {
                    Text(
                        text = stringResource(R.string.section_display_power),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.display_power_subtitle),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (report.brightnessStats.isEmpty() && report.standardRefreshStat == null && report.highRefreshStat == null) {
                Text(
                    text = stringResource(R.string.display_power_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                report.highVsLowBrightnessPenaltyPct?.takeIf { it > 1.0 }?.let { pen ->
                    StatusPillBadge(
                        text = stringResource(R.string.display_brightness_penalty, pen),
                        color = semantic.tempAmber
                    )
                }
                report.highRefreshPenaltyPct?.takeIf { it > 1.0 }?.let { pen ->
                    StatusPillBadge(
                        text = stringResource(R.string.display_refresh_penalty, pen),
                        color = semantic.discharging
                    )
                }

                listOf(
                    BrightnessTier.LOW to R.string.display_brightness_low,
                    BrightnessTier.MEDIUM to R.string.display_brightness_med,
                    BrightnessTier.HIGH to R.string.display_brightness_high
                ).forEach { (tier, resId) ->
                    report.brightnessStats[tier]?.let { stat ->
                        KeyValueRow(
                            label = stringResource(resId),
                            value = "${FormatUtils.formatAbsMa(stat.avgCurrentMa)} • ${FormatUtils.formatAbsWatts(stat.avgPowerW)}"
                        )
                    }
                }

                report.standardRefreshStat?.let { stat ->
                    KeyValueRow(
                        label = stringResource(R.string.display_refresh_std),
                        value = "${FormatUtils.formatAbsMa(stat.avgCurrentMa)} • ${FormatUtils.formatAbsWatts(stat.avgPowerW)}",
                        valueColor = semantic.charging
                    )
                }
                report.highRefreshStat?.let { stat ->
                    KeyValueRow(
                        label = stringResource(R.string.display_refresh_high),
                        value = "${FormatUtils.formatAbsMa(stat.avgCurrentMa)} • ${FormatUtils.formatAbsWatts(stat.avgPowerW)}",
                        valueColor = semantic.discharging
                    )
                }
                report.estimatedExtraSotMinutesFromLowerDisplay?.let { mins ->
                    Text(
                        text = stringResource(R.string.display_extra_sot_gain, mins),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = semantic.charging
                    )
                }
            }
        }
    }
}

// =================================================================================================
// Feature #15: Doze Efficiency & 7-Night Overnight Trend Card
// =================================================================================================

@Composable
fun DozeTrendCard(report: DozeEfficiencyReport) {
    val semantic = LocalVoltLogColors.current
    val scoreColor = when {
        report.dozeEfficiencyScore >= 85 -> semantic.charging
        report.dozeEfficiencyScore >= 70 -> semantic.full
        report.dozeEfficiencyScore >= 55 -> semantic.tempAmber
        else -> semantic.tempHotRed
    }
    val trendLabel = when (report.trend) {
        SleepDrainTrend.IMPROVING -> stringResource(R.string.doze_trend_improving)
        SleepDrainTrend.STABLE -> stringResource(R.string.doze_trend_stable)
        SleepDrainTrend.WORSENING -> stringResource(R.string.doze_trend_worsening)
    }
    val trendColor = when (report.trend) {
        SleepDrainTrend.IMPROVING -> semantic.charging
        SleepDrainTrend.STABLE -> semantic.idle
        SleepDrainTrend.WORSENING -> semantic.tempHotRed
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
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
                        imageVector = Icons.Rounded.Bedtime,
                        contentDescription = null,
                        tint = semantic.idle,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.section_doze_trend),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(text = trendLabel, color = trendColor)
            }

            KeyValueRow(
                label = stringResource(R.string.doze_score_label),
                value = "${report.dozeEfficiencyScore} / 100",
                valueColor = scoreColor
            )
            report.avgOvernightDrainPctPerHour?.let { rate ->
                KeyValueRow(
                    label = stringResource(R.string.doze_avg_drain),
                    value = String.format(Locale.getDefault(), "-%.2f %%/h", rate)
                )
            }
            report.avgDeepSleepPercent?.let { ds ->
                KeyValueRow(
                    label = stringResource(R.string.label_deep_sleep),
                    value = FormatUtils.formatPercent(ds)
                )
            }
            KeyValueRow(
                label = stringResource(R.string.doze_awake_mins),
                value = FormatUtils.formatDurationMs(report.totalAwakeWhileScreenOffMinutes.toLong() * 60_000L)
            )

            if (report.overnightHistory.size >= 2) {
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    val maxDrain = report.overnightHistory.maxOf { it.drainPercentPerHour }.coerceAtLeast(1.0)
                    report.overnightHistory.forEach { night ->
                        val frac = (night.drainPercentPerHour / maxDrain).toFloat().coerceIn(0.18f, 1f)
                        val c = FormatUtils.overnightGradeColor(night.grade, semantic)
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = night.grade.badge,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = c
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height((48 * frac).dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(c.copy(alpha = 0.78f))
                            )
                            Text(
                                text = String.format(Locale.US, "%.1f", night.drainPercentPerHour),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

// =================================================================================================
// Feature #16: Battery Saver Real-World ROI Card
// =================================================================================================

@Composable
fun PowerSaveRoiCard(report: PowerSaveRoiReport) {
    val semantic = LocalVoltLogColors.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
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
                    imageVector = Icons.Rounded.BatterySaver,
                    contentDescription = null,
                    tint = semantic.charging,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.section_power_save_roi),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (!report.hasComparisonData) {
                Text(
                    text = stringResource(R.string.power_save_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val saved = report.powerSavedPercent ?: 0.0
                val extraMin = report.extraSotMinutesPerCharge ?: 0
                if (saved > 0.5) {
                    StatusPillBadge(
                        text = stringResource(R.string.power_save_saved_badge, saved, extraMin),
                        color = semantic.charging
                    )
                }
                KeyValueRow(
                    label = stringResource(R.string.power_save_normal_draw),
                    value = FormatUtils.formatAbsMa(report.normalAvgCurrentMa)
                )
                KeyValueRow(
                    label = stringResource(R.string.power_save_active_draw),
                    value = FormatUtils.formatAbsMa(report.powerSaveAvgCurrentMa),
                    valueColor = semantic.charging
                )
            }
        }
    }
}

// =================================================================================================
// Feature #7: Wired vs Wireless Charging Efficiency Card
// =================================================================================================

@Composable
fun ChargingSourcesCard(
    comparison: ChargingSourceComparison,
    temperatureUnit: TemperatureUnit
) {
    val semantic = LocalVoltLogColors.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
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
                    imageVector = Icons.Rounded.EvStation,
                    contentDescription = null,
                    tint = semantic.charging,
                    modifier = Modifier.size(20.dp)
                )
                Column {
                    Text(
                        text = stringResource(R.string.section_charging_sources),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.charging_sources_subtitle),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (comparison.stats.isEmpty()) {
                Text(
                    text = stringResource(R.string.charging_sources_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                comparison.wirelessTempPenaltyC?.takeIf { it > 0.5 }?.let { pen ->
                    StatusPillBadge(
                        text = stringResource(
                            R.string.charging_wireless_hotter,
                            FormatUtils.formatSignedTempDelta(pen, temperatureUnit)
                        ),
                        color = semantic.tempAmber
                    )
                }
                comparison.wiredSpeedAdvantageRatio?.takeIf { it > 1.1 }?.let { ratio ->
                    StatusPillBadge(
                        text = stringResource(R.string.charging_wired_faster, ratio),
                        color = semantic.charging
                    )
                }

                val maxW = comparison.stats.maxOf { it.avgPowerW }.coerceAtLeast(1.0)
                comparison.stats.forEachIndexed { idx, stat ->
                    val frac = (stat.avgPowerW / maxW).toFloat().coerceIn(0.08f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${plugTypeLabel(stat.plugType)} (${stat.sessionCount})",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${FormatUtils.formatAbsWatts(stat.avgPowerW)} • ${FormatUtils.formatTemp(stat.avgTempC, temperatureUnit)}",
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = semantic.charging
                            )
                        }
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = semantic.charging,
                            trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                        )
                    }
                    if (idx < comparison.stats.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))
                    }
                }
            }
        }
    }
}

// =================================================================================================
// Feature #8 & #9: 100% Trickle Soak & 80% Bypass Audit Card
// =================================================================================================

@Composable
fun TrickleSoakCard(
    report: TrickleSoakReport,
    temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS
) {
    val semantic = LocalVoltLogColors.current
    val gradeColor = FormatUtils.soakGradeColor(report.grade, semantic)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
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
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = gradeColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.section_trickle_soak),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(gradeColor.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = report.grade.badge,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                        color = gradeColor
                    )
                }
            }

            KeyValueRow(
                label = stringResource(R.string.soak_total_time),
                value = FormatUtils.formatDurationMs(report.totalSoakDurationMs),
                valueColor = gradeColor
            )
            if (report.longestSingleSoakMs > 0L) {
                KeyValueRow(
                    label = stringResource(R.string.soak_longest_event),
                    value = FormatUtils.formatDurationMs(report.longestSingleSoakMs)
                )
            }
            if (report.highTempSoakDurationMs > 0L) {
                KeyValueRow(
                    label = stringResource(
                        R.string.soak_hot_time,
                        FormatUtils.formatTempThreshold(35, temperatureUnit)
                    ),
                    value = FormatUtils.formatDurationMs(report.highTempSoakDurationMs),
                    valueColor = semantic.tempHotRed
                )
            }
            KeyValueRow(
                label = stringResource(R.string.soak_overnight_nights),
                value = "${report.overnightSoakCount}"
            )
            if (report.bypassHoldDurationMs > 0L) {
                KeyValueRow(
                    label = stringResource(R.string.soak_bypass_hold_time),
                    value = FormatUtils.formatDurationMs(report.bypassHoldDurationMs),
                    valueColor = semantic.charging
                )
            }
            if (report.totalSoakDurationMs >= 30L * 60_000L) {
                Text(
                    text = stringResource(R.string.soak_tip_adaptive),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
