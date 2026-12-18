package com.voltlog.battery.ui.analytics

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltlog.battery.R
import com.voltlog.battery.data.model.AnalyticsCategory
import com.voltlog.battery.data.model.AnalyticsRange
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.domain.BatteryHealthReport
import com.voltlog.battery.domain.HealthConfidence
import com.voltlog.battery.domain.InternalResistanceEstimate
import com.voltlog.battery.domain.ModeAggregateSummary
import com.voltlog.battery.domain.NetworkDrainComparison
import com.voltlog.battery.domain.OvernightScorecard
import com.voltlog.battery.ui.components.BatteryHealthTrendChart
import com.voltlog.battery.ui.components.BatteryLevelTimelineChart
import com.voltlog.battery.ui.components.ChartCardContainer
import com.voltlog.battery.ui.components.CurrentOrPowerHistoryChart
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.KeyValueRow
import com.voltlog.battery.ui.components.ModeBreakdownBar
import com.voltlog.battery.ui.components.StatusPillBadge
import com.voltlog.battery.ui.components.TemperatureHistoryChart
import com.voltlog.battery.ui.components.analyticsCategoryLabel
import com.voltlog.battery.ui.components.healthConfidenceLabel
import com.voltlog.battery.ui.components.networkTypeLabel
import com.voltlog.battery.ui.components.resistanceConditionLabel
import com.voltlog.battery.ui.dashboard.ReportCardShareEvent
import com.voltlog.battery.ui.theme.LocalVoltLogColors
import java.util.Locale
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalyticsScreen(
    viewModel: AnalyticsViewModel,
    modifier: Modifier = Modifier,
    onOpenSmartPlanner: () -> Unit = {},
    onOpenSession: (Long) -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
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
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                windowInsets = topAndHorizontalInsets,
                title = {
                    Text(
                        text = stringResource(R.string.analytics_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                actions = {
                    IconButton(onClick = { viewModel.shareDiagnosticReport(context) }) {
                        Icon(
                            imageVector = Icons.Rounded.Description,
                            contentDescription = stringResource(R.string.action_share_diagnostic_report)
                        )
                    }
                    IconButton(onClick = { viewModel.shareReportCard(context) }) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = stringResource(R.string.action_share_report_card)
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        val cat = state.selectedCategory
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // v3.0: Clean category filter tabs to eliminate clutter across 22+ analytics modules
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AnalyticsCategory.entries.forEach { category ->
                        FilterChip(
                            selected = cat == category,
                            onClick = { viewModel.selectCategory(category) },
                            label = { Text(text = analyticsCategoryLabel(category)) }
                        )
                    }
                }
            }

            // Range filter selector (always near the top so users can slice 6h / 24h / 7d / 30d cleanly)
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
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

            // v3.0 + v4.0: Personalized Battery Optimization Advisor, Safety Shield & Week-over-Week Trend (Overview)
            if (cat == AnalyticsCategory.OVERVIEW) {
                state.safetyShield?.let { shield ->
                    item {
                        SafetyShieldHeroCard(report = shield)
                    }
                }

                state.optimizationPlan?.let { plan ->
                    item {
                        OptimizationActionPlanCard(
                            plan = plan,
                            temperatureUnit = state.temperatureUnit,
                            onOpenSmartPlanner = onOpenSmartPlanner,
                            onOpenSafetyTab = { viewModel.selectCategory(AnalyticsCategory.SAFETY) }
                        )
                    }
                }

                state.weeklyTrend?.let { trend ->
                    item {
                        WeeklyTrendComparisonCard(
                            report = trend,
                            temperatureUnit = state.temperatureUnit
                        )
                    }
                }

                // v2.2: Smart Battery Insights Feed
                if (state.insights.isNotEmpty()) {
                    item {
                        SmartInsightsCard(
                            insights = state.insights,
                            temperatureUnit = state.temperatureUnit
                        )
                    }
                }
            }

            // v4.0: Dedicated Safety & Security Hub (7 research-backed safety & privacy modules)
            if (cat == AnalyticsCategory.SAFETY) {
                state.safetyShield?.let { shield ->
                    item {
                        SafetyShieldHeroCard(report = shield)
                    }
                }
                state.usbSecurity?.let { usb ->
                    item {
                        UsbSecurityAuditCard(report = usb)
                    }
                }
                state.chargerSafety?.let { cs ->
                    item {
                        ChargerSafetyGuardCard(report = cs)
                    }
                }
                state.microShort?.let { ms ->
                    item {
                        MicroShortSafetyCard(report = ms)
                    }
                }
                state.copperGuard?.let { cg ->
                    item {
                        CopperDissolutionCard(report = cg)
                    }
                }
                state.thermalTrap?.let { tt ->
                    item {
                        ThermalTrapCoolingCard(
                            report = tt,
                            temperatureUnit = state.temperatureUnit
                        )
                    }
                }
                state.swellingAssessment?.let { sw ->
                    item {
                        SwellingChecklistAndEmergencyCard(
                            assessment = sw,
                            checklist = state.swellingChecklist,
                            onUpdateChecklist = { viewModel.updateSwellingChecklist(it) }
                        )
                    }
                }
                state.privacyAudit?.let { pa ->
                    item {
                        PrivacySecurityAuditCard(report = pa)
                    }
                }
            }

            // Battery Health, Internal Resistance, RUL & Longevity Coach (Overview + Health Lab)
            if (cat == AnalyticsCategory.OVERVIEW || cat == AnalyticsCategory.HEALTH_LAB) {
                val healthReport = state.healthReport
                if (healthReport != null) {
                    item {
                        BatteryHealthCard(
                            report = healthReport,
                            designCapacityMah = state.designCapacityMah,
                            internalResistance = state.internalResistance
                        )
                    }
                }

                state.rulForecast?.let { rul ->
                    item {
                        BatteryRulForecastCard(forecast = rul)
                    }
                }

                val coach = state.longevityCoach
                if (coach != null) {
                    item {
                        LongevityCoachCard(report = coach)
                    }
                }
            }

            // Deep Electrochemical Health Lab cards (Health Lab)
            if (cat == AnalyticsCategory.HEALTH_LAB) {
                state.calendarAging?.let { cal ->
                    item {
                        CalendarAgingCard(report = cal)
                    }
                }
                state.socWindow?.let { soc ->
                    item {
                        SocWindowCard(report = soc)
                    }
                }
                state.voltageProfile?.let { vp ->
                    item {
                        VoltageProfileCard(report = vp)
                    }
                }
                state.icaReport?.let { ica ->
                    item {
                        IncrementalCapacityCard(report = ica)
                    }
                }
                state.dvDqReport?.let { dv ->
                    item {
                        DifferentialVoltageCard(report = dv)
                    }
                }
                state.tempCompResistance?.let { tcr ->
                    item {
                        TempCompensatedResistanceCard(
                            report = tcr,
                            temperatureUnit = state.temperatureUnit
                        )
                    }
                }
                state.hysteresisReport?.let { hyst ->
                    item {
                        VoltageHysteresisCard(report = hyst)
                    }
                }
                state.coldShutdown?.let { cs ->
                    item {
                        ColdShutdownPeukertCard(
                            report = cs,
                            temperatureUnit = state.temperatureUnit
                        )
                    }
                }
            }

            // 7-Day Daily Breakdown & Overnight Scorecard (Overview + Drain & Sleep)
            if (cat == AnalyticsCategory.OVERVIEW || cat == AnalyticsCategory.DRAIN_SLEEP) {
                val weekly = state.weeklyBreakdown
                if (weekly != null) {
                    item {
                        WeeklyBreakdownCard(breakdown = weekly)
                    }
                }

                val overnight = state.overnightScorecard
                if (overnight != null) {
                    item {
                        OvernightScorecardCard(scorecard = overnight)
                    }
                }

                state.dozeReport?.takeIf { it.idleSessionCount > 0 || it.overnightHistory.isNotEmpty() }?.let { doze ->
                    item {
                        DozeTrendCard(report = doze)
                    }
                }
            }

            // Charging & Thermal Intelligence (Charging & Heat + key Thermal on Overview)
            if (cat == AnalyticsCategory.CHARGING_HEAT || cat == AnalyticsCategory.OVERVIEW) {
                val thermal = state.thermalExposure
                if (thermal != null) {
                    item {
                        ThermalExposureCard(
                            report = thermal,
                            temperatureUnit = state.temperatureUnit
                        )
                    }
                }
            }

            if (cat == AnalyticsCategory.CHARGING_HEAT) {
                state.adaptiveChargeAdvice?.let { adv ->
                    item {
                        AdaptiveChargeTargetCard(
                            advice = adv,
                            temperatureUnit = state.temperatureUnit
                        )
                    }
                }

                state.trickleSoak?.let { soak ->
                    item {
                        TrickleSoakCard(
                            report = soak,
                            temperatureUnit = state.temperatureUnit
                        )
                    }
                }

                state.chargingSources?.let { sources ->
                    item {
                        ChargingSourcesCard(
                            comparison = sources,
                            temperatureUnit = state.temperatureUnit
                        )
                    }
                }

                state.chargingEfficiency?.let { eff ->
                    item {
                        ChargingEfficiencyCarbonCard(report = eff)
                    }
                }

                state.thermalTrap?.let { tt ->
                    item {
                        ThermalTrapCoolingCard(
                            report = tt,
                            temperatureUnit = state.temperatureUnit
                        )
                    }
                }

                val energyCost = state.energyCost
                if (energyCost != null) {
                    item {
                        EnergyCostCard(
                            summary = energyCost,
                            currency = state.energyCurrency
                        )
                    }
                }
            }

            // Drain, Display, Radio & Battery Saver ROI (Drain & Sleep + key radio on Overview)
            if (cat == AnalyticsCategory.DRAIN_SLEEP) {
                state.drainAnomalies?.let { anom ->
                    item {
                        DrainAnomalyAuditorCard(
                            report = anom,
                            temperatureUnit = state.temperatureUnit,
                            onOpenSession = onOpenSession
                        )
                    }
                }

                state.hourlyHeatmap?.let { hm ->
                    item {
                        HourlyHeatmapCard(
                            heatmap = hm,
                            temperatureUnit = state.temperatureUnit
                        )
                    }
                }

                state.displayPower?.let { dp ->
                    item {
                        DisplayPowerCard(report = dp)
                    }
                }

                state.powerSaveRoi?.let { roi ->
                    item {
                        PowerSaveRoiCard(report = roi)
                    }
                }
            }

            if (cat == AnalyticsCategory.DRAIN_SLEEP || cat == AnalyticsCategory.OVERVIEW) {
                // Wi-Fi vs 5G vs 4G Radio Drain Comparison
                item {
                    NetworkDrainComparisonCard(
                        comparison = state.networkDrainComparison
                    )
                }

                // Per-App Drain Attribution (opt-in Usage Access)
                item {
                    AppDrainSectionCard(
                        hasUsageAccess = state.hasUsageAccess,
                        items = state.appDrainItems,
                        onEnableUsageAccess = {
                            runCatching { context.startActivity(viewModel.createUsageAccessIntent()) }
                        }
                    )
                }
            }

            val summary = state.summary
            val hasData = state.samples.size >= 2 || (summary != null && summary.totalDurationMs > 0L)

            if (!hasData && cat == AnalyticsCategory.OVERVIEW) {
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
            } else if (hasData && (cat == AnalyticsCategory.OVERVIEW || cat == AnalyticsCategory.DRAIN_SLEEP || cat == AnalyticsCategory.CHARGING_HEAT)) {
                if (summary != null) {
                    if (cat == AnalyticsCategory.OVERVIEW || cat == AnalyticsCategory.DRAIN_SLEEP) {
                        item {
                            val semantic = LocalVoltLogColors.current
                            ModeSummaryCard(
                                title = stringResource(R.string.summary_discharge_title),
                                accentColor = semantic.discharging,
                                summary = summary.discharge,
                                showDeepSleep = false,
                                showChargePeaks = false,
                                temperatureUnit = state.temperatureUnit
                            )
                        }

                        item {
                            val semantic = LocalVoltLogColors.current
                            ModeSummaryCard(
                                title = stringResource(R.string.summary_idle_title),
                                accentColor = semantic.idle,
                                summary = summary.idle,
                                showDeepSleep = true,
                                showChargePeaks = false,
                                temperatureUnit = state.temperatureUnit
                            )
                        }
                    }

                    if (cat == AnalyticsCategory.OVERVIEW || cat == AnalyticsCategory.CHARGING_HEAT) {
                        item {
                            val semantic = LocalVoltLogColors.current
                            ModeSummaryCard(
                                title = stringResource(R.string.summary_charge_title),
                                accentColor = semantic.charging,
                                summary = summary.charging,
                                showDeepSleep = false,
                                showChargePeaks = true,
                                temperatureUnit = state.temperatureUnit
                            )
                        }
                    }

                    if (summary.totalDurationMs > 0L && cat == AnalyticsCategory.OVERVIEW) {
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
                    if (cat == AnalyticsCategory.OVERVIEW || cat == AnalyticsCategory.DRAIN_SLEEP) {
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
                    }

                    if (cat == AnalyticsCategory.OVERVIEW || cat == AnalyticsCategory.CHARGING_HEAT) {
                        item {
                            val unitSym = if (state.temperatureUnit == TemperatureUnit.FAHRENHEIT) "°F" else "°C"
                            ChartCardContainer(
                                title = stringResource(R.string.chart_temp_title, unitSym)
                            ) {
                                TemperatureHistoryChart(
                                    samples = state.samples,
                                    temperatureUnit = state.temperatureUnit
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BatteryHealthCard(
    report: BatteryHealthReport,
    designCapacityMah: Int,
    internalResistance: InternalResistanceEstimate? = null
) {
    val semantic = LocalVoltLogColors.current
    val confidenceColor = when (report.confidence) {
        HealthConfidence.HIGH -> semantic.charging
        HealthConfidence.MEDIUM -> semantic.full
        HealthConfidence.LOW -> semantic.tempAmber
        HealthConfidence.INSUFFICIENT -> MaterialTheme.colorScheme.outline
    }

    val healthColor = when {
        report.healthPercent == null -> MaterialTheme.colorScheme.onSurface
        report.healthPercent >= 90.0 -> semantic.charging
        report.healthPercent >= 80.0 -> semantic.full
        else -> semantic.tempAmber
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
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.HealthAndSafety,
                        contentDescription = null,
                        tint = semantic.full,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.section_battery_health),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                StatusPillBadge(
                    text = healthConfidenceLabel(report.confidence),
                    color = confidenceColor
                )
            }

            if (report.measuredFullCapacityMah != null && report.healthPercent != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.health_measured_capacity),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${FormatUtils.formatMah(report.measuredFullCapacityMah)} / $designCapacityMah mAh",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = FormatUtils.formatPercent(report.healthPercent),
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        color = healthColor
                    )
                }

                LinearProgressIndicator(
                    progress = { (report.healthPercent / 100.0).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = healthColor,
                    trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                )

                Text(
                    text = pluralStringResource(
                        R.plurals.health_qualifying_sessions,
                        report.qualifyingSessionCount,
                        report.qualifyingSessionCount,
                        report.totalPercentMeasured
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (report.excludedSessionCount > 0) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.health_excluded_sessions_note,
                            report.excludedSessionCount,
                            report.excludedSessionCount
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.tempAmber
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.health_insufficient_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            KeyValueRow(
                label = stringResource(R.string.health_wear_cycles_30d),
                value = stringResource(R.string.health_wear_cycles_value, report.estimatedWearCycles30d),
                valueColor = if (report.estimatedWearCycles30d > 20.0) semantic.tempAmber else semantic.charging
            )

            if (internalResistance != null) {
                val rColor = FormatUtils.resistanceConditionColor(internalResistance.condition, semantic)
                val rInt = kotlin.math.round(internalResistance.medianMilliohms).toInt()
                val sagInt = kotlin.math.round(internalResistance.voltageSagPerAmpMv).toInt()
                KeyValueRow(
                    label = stringResource(R.string.health_internal_resistance),
                    value = "${resistanceConditionLabel(internalResistance.condition)} • ${
                        pluralStringResource(
                            R.plurals.health_voltage_sag_format,
                            internalResistance.pairCount,
                            rInt,
                            sagInt,
                            internalResistance.pairCount
                        )
                    }",
                    valueColor = rColor
                )
            }

            Text(
                text = stringResource(R.string.health_80_tip),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (report.trendPoints.size >= 2) {
                Spacer(modifier = Modifier.height(4.dp))
                BatteryHealthTrendChart(
                    points = report.trendPoints,
                    designCapacityMah = designCapacityMah
                )
            }
        }
    }
}

@Composable
private fun OvernightScorecardCard(
    scorecard: OvernightScorecard
) {
    val semantic = LocalVoltLogColors.current
    val gradeColor = FormatUtils.overnightGradeColor(scorecard.grade, semantic)
    val session = scorecard.session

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
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bedtime,
                            contentDescription = null,
                            tint = semantic.idle,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = stringResource(R.string.section_overnight_scorecard),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = "${FormatUtils.formatDateTime(session.startTimeMs)} – ${FormatUtils.formatShortTime(session.endTimeMs)} (${FormatUtils.formatDurationMs(scorecard.metrics.durationMs)})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(gradeColor.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = scorecard.grade.badge,
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                        color = gradeColor
                    )
                }
            }

            val drainRateText = if (!scorecard.drainPercentPerHour.isFinite() || scorecard.drainPercentPerHour < 0.005) {
                String.format(Locale.getDefault(), "%.2f %%/h", 0.0)
            } else {
                String.format(Locale.getDefault(), "-%.2f %%/h", scorecard.drainPercentPerHour)
            }
            KeyValueRow(
                label = stringResource(R.string.overnight_drain_rate),
                value = drainRateText,
                valueColor = gradeColor
            )
            KeyValueRow(
                label = stringResource(R.string.label_deep_sleep),
                value = FormatUtils.formatPercent(scorecard.deepSleepPercent),
                valueColor = when {
                    scorecard.deepSleepPercent == null -> MaterialTheme.colorScheme.onSurface
                    scorecard.deepSleepPercent >= 90.0 -> semantic.charging
                    scorecard.deepSleepPercent >= 75.0 -> semantic.tempAmber
                    else -> semantic.tempHotRed
                }
            )
            KeyValueRow(
                label = stringResource(R.string.label_avg_current),
                value = FormatUtils.formatSignedMa(scorecard.avgCurrentMa)
            )
            KeyValueRow(
                label = stringResource(R.string.overnight_lost_charge),
                value = FormatUtils.formatMah(scorecard.totalLostMah)
            )

            if (scorecard.hasWakelockWarning) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = semantic.tempHotRed,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.overnight_wakelock_warning),
                        style = MaterialTheme.typography.labelMedium,
                        color = semantic.tempHotRed
                    )
                }
            } else if (scorecard.drainPercentPerHour < 0.8) {
                Text(
                    text = stringResource(R.string.overnight_excellent_note),
                    style = MaterialTheme.typography.labelMedium,
                    color = semantic.charging
                )
            }
        }
    }
}

@Composable
private fun NetworkDrainComparisonCard(
    comparison: NetworkDrainComparison?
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CellTower,
                    contentDescription = null,
                    tint = semantic.full,
                    modifier = Modifier.size(20.dp)
                )
                Column {
                    Text(
                        text = stringResource(R.string.section_network_drain),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.network_drain_subtitle),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            val buckets = comparison?.buckets.orEmpty()
            if (buckets.isEmpty()) {
                Text(
                    text = stringResource(R.string.network_drain_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val headlineText = when {
                    comparison?.fiveGVsWifiDeltaPercent != null -> {
                        val d = comparison.fiveGVsWifiDeltaPercent
                        if (d >= 0.0) stringResource(R.string.network_5g_vs_wifi_more, d)
                        else stringResource(R.string.network_5g_vs_wifi_less, abs(d))
                    }
                    comparison?.fiveGVsFourGDeltaPercent != null -> {
                        val d = comparison.fiveGVsFourGDeltaPercent
                        if (d >= 0.0) stringResource(R.string.network_5g_vs_4g_more, d)
                        else stringResource(R.string.network_5g_vs_4g_less, abs(d))
                    }
                    comparison?.fourGVsWifiDeltaPercent != null -> {
                        val d = comparison.fourGVsWifiDeltaPercent
                        if (d >= 0.0) stringResource(R.string.network_4g_vs_wifi_more, d)
                        else stringResource(R.string.network_4g_vs_wifi_less, abs(d))
                    }
                    else -> null
                }
                if (headlineText != null) {
                    StatusPillBadge(
                        text = headlineText,
                        color = semantic.tempAmber
                    )
                }

                val maxMa = buckets.maxOfOrNull { abs(it.avgCurrentMa) }?.coerceAtLeast(1.0) ?: 1.0
                buckets.forEachIndexed { idx, bucket ->
                    val accent = FormatUtils.networkTypeColor(bucket.networkType, semantic)
                    val frac = (abs(bucket.avgCurrentMa) / maxMa).toFloat().coerceIn(0.06f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = networkTypeLabel(bucket.networkType),
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${FormatUtils.formatSignedMa(bucket.avgCurrentMa)} • ${FormatUtils.formatRatePctPerHour(bucket.estimatedRatePctPerHour)}",
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = accent
                            )
                        }
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = accent,
                            trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                        )
                        val powerPart = bucket.avgPowerW?.let { " • ${FormatUtils.formatSignedWatts(it)}" } ?: ""
                        Text(
                            text = "${FormatUtils.formatDurationMs(bucket.activeDurationMs)}$powerPart • ${bucket.sampleCount} ${stringResource(R.string.label_samples).lowercase(Locale.getDefault())}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (idx < buckets.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                    }
                }
            }
        }
    }
}

@Composable
private fun AppDrainSectionCard(
    hasUsageAccess: Boolean,
    items: List<AppDrainUiItem>,
    onEnableUsageAccess: () -> Unit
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Apps,
                    contentDescription = null,
                    tint = semantic.discharging,
                    modifier = Modifier.size(20.dp)
                )
                Column {
                    Text(
                        text = stringResource(R.string.section_app_drain),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (hasUsageAccess) {
                        Text(
                            text = stringResource(R.string.app_drain_subtitle),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (!hasUsageAccess) {
                Text(
                    text = stringResource(R.string.app_drain_opt_in_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.app_drain_opt_in_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(onClick = onEnableUsageAccess) {
                    Text(text = stringResource(R.string.app_drain_enable_button))
                }
            } else if (items.isEmpty()) {
                Text(
                    text = stringResource(R.string.app_drain_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val maxMah = items.maxOfOrNull { it.stat.estimatedDrainMah }?.coerceAtLeast(1.0) ?: 1.0
                items.forEachIndexed { idx, item ->
                    val stat = item.stat
                    val barFrac = (stat.estimatedDrainMah / maxMah).toFloat().coerceIn(0.05f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.appName,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            val pctText = when {
                                !stat.estimatedPercentDrain.isFinite() || stat.estimatedPercentDrain <= 0.0 ->
                                    String.format(Locale.getDefault(), "%.1f%%", 0.0)
                                stat.estimatedPercentDrain < 0.05 ->
                                    String.format(Locale.getDefault(), "<%.1f%%", 0.1)
                                else ->
                                    String.format(Locale.getDefault(), "-%.1f%%", stat.estimatedPercentDrain)
                            }
                            Text(
                                text = "${FormatUtils.formatMah(stat.estimatedDrainMah)} ($pctText)",
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                color = semantic.discharging
                            )
                        }
                        LinearProgressIndicator(
                            progress = { barFrac },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = semantic.discharging,
                            trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                        )
                        Text(
                            text = "${FormatUtils.formatDurationMs(stat.foregroundDurationMs)} • ${stringResource(R.string.label_avg_short)} ${FormatUtils.formatSignedMa(stat.avgDrainMa)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (idx < items.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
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
    showChargePeaks: Boolean,
    temperatureUnit: TemperatureUnit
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
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPillBadge(
                    text = title,
                    color = accentColor,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.width(8.dp))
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
                    summary.deepSleepPercent >= 85.0 -> semantic.charging
                    summary.deepSleepPercent >= 60.0 -> semantic.tempAmber
                    else -> semantic.tempHotRed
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
                    valueColor = semantic.charging
                )
                KeyValueRow(
                    label = stringResource(R.string.label_peak_power),
                    value = FormatUtils.formatAbsWatts(summary.peakAbsPowerW),
                    valueColor = semantic.charging
                )
            }

            if (summary.maxTempC != null) {
                KeyValueRow(
                    label = stringResource(R.string.label_max_temp),
                    value = FormatUtils.formatTemp(summary.maxTempC, temperatureUnit),
                    valueColor = if (summary.maxTempC >= 40.0) semantic.tempHotRed else MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
