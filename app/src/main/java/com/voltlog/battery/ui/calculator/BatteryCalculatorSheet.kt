package com.voltlog.battery.ui.calculator

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voltlog.battery.R
import com.voltlog.battery.data.local.ChargerBenchmarkEntity
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.domain.BatteryRuntimeSimulator
import com.voltlog.battery.domain.LifespanProjectionEngine
import com.voltlog.battery.domain.PowerSavingOptions
import com.voltlog.battery.domain.PowerSavingSimulator
import com.voltlog.battery.domain.SmartChargePlanner
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.KeyValueRow
import com.voltlog.battery.ui.theme.LocalVoltLogColors
import com.voltlog.battery.util.OemBatteryGuide
import java.time.LocalTime
import java.util.Locale
import kotlin.math.roundToInt

private const val TAB_DISCHARGE = 0
private const val TAB_CHARGE = 1
private const val TAB_LIFESPAN = 2
const val CALCULATOR_TAB_SMART_PLAN = 3
const val CALCULATOR_TAB_OPTIMIZE = 4

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BatteryCalculatorSheet(
    currentLevelPercent: Int,
    designCapacityMah: Int,
    liveDrawWatts: Double?,
    savedBenchmarks: List<ChargerBenchmarkEntity>,
    onDismiss: () -> Unit,
    liveChargeWatts: Double? = null,
    temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
    initialTab: Int? = null,
    observedActiveDrainPctPerHour: Double? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val semantic = LocalVoltLogColors.current
    val context = LocalContext.current

    var activeTab by rememberSaveable(initialTab) {
        mutableIntStateOf(
            initialTab?.coerceIn(TAB_DISCHARGE, CALCULATOR_TAB_OPTIMIZE)
                ?: if (liveChargeWatts != null && liveDrawWatts == null) TAB_CHARGE else TAB_DISCHARGE
        )
    }

    // v4.0 Feature #17: Interactive Power-Saving What-If Optimizer state
    var opt60Hz by rememberSaveable { mutableStateOf(true) }
    var optLowerBright by rememberSaveable { mutableStateOf(true) }
    var optPrefer4g by rememberSaveable { mutableStateOf(false) }
    var optOledBlack by rememberSaveable { mutableStateOf(true) }
    var optBatterySaver by rememberSaveable { mutableStateOf(false) }
    var optOvernightFix by rememberSaveable { mutableStateOf(false) }

    // Discharge tab state (clamped to slider bounds 0.2..12.0 W)
    var dischargeStartPct by rememberSaveable { mutableIntStateOf(currentLevelPercent.coerceIn(5, 100)) }
    var dischargeWatts by rememberSaveable {
        val initial = liveDrawWatts?.takeIf { it.isFinite() && it >= 0.2 }?.coerceIn(0.2, 12.0) ?: 2.5
        mutableFloatStateOf(((initial * 10.0).roundToInt() / 10.0).toFloat())
    }

    // Charge tab state
    var chargeStartPct by rememberSaveable { mutableIntStateOf(currentLevelPercent.coerceIn(0, 95)) }
    var chargeTargetPct by rememberSaveable { mutableIntStateOf(if (chargeStartPct < 80) 80 else 100) }
    var chargerWatts by rememberSaveable {
        val preferred = liveChargeWatts?.takeIf { it.isFinite() && it >= 5.0 }
            ?: savedBenchmarks.maxByOrNull { it.avgPowerW }?.avgPowerW
        mutableFloatStateOf((preferred?.coerceIn(5.0, 100.0) ?: 27.0).roundToInt().toFloat())
    }

    // v3.0 Lifespan What-If Lab state
    var lifeMinSoc by rememberSaveable { mutableIntStateOf(20) }
    var lifeMaxSoc by rememberSaveable { mutableIntStateOf(80) }
    var lifeAvgTempC by rememberSaveable { mutableFloatStateOf(30f) }
    var lifeDailyCycles by rememberSaveable { mutableFloatStateOf(0.8f) }

    // v3.0 Smart Overnight Plan state
    var wakeHour by rememberSaveable { mutableIntStateOf(7) }
    var planTargetPct by rememberSaveable { mutableIntStateOf(if (currentLevelPercent < 80) 80 else 100) }
    var currentMinuteOfDay by remember {
        val now = LocalTime.now()
        mutableIntStateOf(now.hour * 60 + now.minute)
    }
    LaunchedEffect(activeTab) {
        if (activeTab == CALCULATOR_TAB_SMART_PLAN) {
            while (true) {
                val now = LocalTime.now()
                currentMinuteOfDay = now.hour * 60 + now.minute
                delay(30_000L)
            }
        }
    }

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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.calc_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = activeTab == TAB_DISCHARGE,
                    onClick = { activeTab = TAB_DISCHARGE },
                    label = { Text(stringResource(R.string.calc_tab_discharge)) }
                )
                FilterChip(
                    selected = activeTab == TAB_CHARGE,
                    onClick = { activeTab = TAB_CHARGE },
                    label = { Text(stringResource(R.string.calc_tab_charge)) }
                )
                FilterChip(
                    selected = activeTab == TAB_LIFESPAN,
                    onClick = { activeTab = TAB_LIFESPAN },
                    label = { Text(stringResource(R.string.calc_tab_lifespan)) }
                )
                FilterChip(
                    selected = activeTab == CALCULATOR_TAB_SMART_PLAN,
                    onClick = { activeTab = CALCULATOR_TAB_SMART_PLAN },
                    label = { Text(stringResource(R.string.calc_tab_smart_plan)) }
                )
                FilterChip(
                    selected = activeTab == CALCULATOR_TAB_OPTIMIZE,
                    onClick = { activeTab = CALCULATOR_TAB_OPTIMIZE },
                    label = { Text(stringResource(R.string.calc_tab_optimize)) }
                )
            }

            when (activeTab) {
                TAB_DISCHARGE -> {
                    val result = remember(dischargeStartPct, dischargeWatts, designCapacityMah) {
                        BatteryRuntimeSimulator.simulateDischarge(
                            startLevelPercent = dischargeStartPct,
                            designCapacityMah = designCapacityMah,
                            drawWatts = dischargeWatts.toDouble()
                        )
                    }

                    Text(
                        text = stringResource(R.string.calc_start_level, dischargeStartPct),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Slider(
                        value = dischargeStartPct.toFloat(),
                        onValueChange = { dischargeStartPct = it.roundToInt().coerceIn(5, 100) },
                        valueRange = 5f..100f
                    )

                    Text(
                        text = stringResource(
                            R.string.calc_power_draw,
                            dischargeWatts.toDouble(),
                            result.drawCurrentMa.roundToInt()
                        ),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Slider(
                        value = dischargeWatts,
                        onValueChange = { dischargeWatts = (it * 10f).roundToInt() / 10f },
                        valueRange = 0.2f..12.0f
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val presets = listOf(
                            0.4f to R.string.calc_preset_idle,
                            2.2f to R.string.calc_preset_wifi,
                            3.8f to R.string.calc_preset_5g,
                            6.5f to R.string.calc_preset_gaming
                        )
                        presets.forEach { (watts, labelRes) ->
                            FilterChip(
                                selected = kotlin.math.abs(dischargeWatts - watts) < 0.15f,
                                onClick = { dischargeWatts = watts },
                                label = { Text(stringResource(labelRes)) }
                            )
                        }
                    }

                    val finishTime = FormatUtils.formatShortTime(
                        System.currentTimeMillis() + result.minutesToEmpty * 60_000L
                    )
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            KeyValueRow(
                                label = stringResource(R.string.calc_result_to_empty),
                                value = FormatUtils.formatEtaMinutes(result.minutesToEmpty),
                                valueColor = semantic.discharging
                            )
                            if (result.minutesTo20Percent != null) {
                                KeyValueRow(
                                    label = stringResource(R.string.calc_result_to_20),
                                    value = FormatUtils.formatEtaMinutes(result.minutesTo20Percent),
                                    valueColor = semantic.tempAmber
                                )
                            }
                            KeyValueRow(
                                label = stringResource(R.string.calc_result_drain_rate),
                                value = FormatUtils.formatRatePctPerHour(-result.ratePercentPerHour)
                            )
                            Text(
                                text = stringResource(R.string.calc_finish_at, finishTime),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                TAB_CHARGE -> {
                    val safeTarget = chargeTargetPct.coerceAtLeast((chargeStartPct + 1).coerceAtMost(100))
                    val result = remember(chargeStartPct, safeTarget, chargerWatts, designCapacityMah) {
                        BatteryRuntimeSimulator.simulateCharge(
                            startLevelPercent = chargeStartPct,
                            targetLevelPercent = safeTarget,
                            designCapacityMah = designCapacityMah,
                            chargerWatts = chargerWatts.toDouble()
                        )
                    }

                    Text(
                        text = stringResource(R.string.calc_start_level, chargeStartPct),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Slider(
                        value = chargeStartPct.toFloat(),
                        onValueChange = {
                            val v = it.roundToInt().coerceIn(0, 95)
                            chargeStartPct = v
                            if (chargeTargetPct <= v) {
                                chargeTargetPct = (v + 1).coerceAtMost(100)
                            }
                        },
                        valueRange = 0f..95f
                    )

                    Text(
                        text = stringResource(R.string.calc_target_level, safeTarget),
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(80, 85, 90, 100).filter { it > chargeStartPct }.forEach { target ->
                            FilterChip(
                                selected = safeTarget == target,
                                onClick = { chargeTargetPct = target },
                                label = { Text("$target%") }
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.calc_charger_power, chargerWatts.toDouble()),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Slider(
                        value = chargerWatts,
                        onValueChange = { chargerWatts = it.roundToInt().toFloat() },
                        valueRange = 5f..100f
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(5f, 15f, 27f, 45f, 65f).forEach { w ->
                            FilterChip(
                                selected = kotlin.math.abs(chargerWatts - w) < 1f,
                                onClick = { chargerWatts = w },
                                label = { Text("${w.toInt()}W") }
                            )
                        }
                        savedBenchmarks.take(3).forEach { bench ->
                            val w = bench.avgPowerW.toFloat().coerceIn(5f, 100f)
                            FilterChip(
                                selected = kotlin.math.abs(chargerWatts - w) < 0.8f,
                                onClick = { chargerWatts = w },
                                label = { Text("${bench.label.take(12)} (${w.roundToInt()}W)") }
                            )
                        }
                    }

                    val finishTime = FormatUtils.formatShortTime(
                        System.currentTimeMillis() + result.estimatedMinutes * 60_000L
                    )
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            KeyValueRow(
                                label = stringResource(R.string.calc_result_total_charge),
                                value = FormatUtils.formatEtaMinutes(result.estimatedMinutes),
                                valueColor = semantic.charging
                            )
                            KeyValueRow(
                                label = stringResource(R.string.calc_result_energy_added),
                                value = String.format(Locale.getDefault(), "%.1f Wh", result.energyAddedWh)
                            )
                            Text(
                                text = stringResource(
                                    R.string.calc_result_cc_cv_split,
                                    FormatUtils.formatEtaMinutes(result.ccMinutes),
                                    FormatUtils.formatEtaMinutes(result.cvTaperMinutes)
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(R.string.calc_finish_at, finishTime),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                color = semantic.full
                            )
                        }
                    }
                }

                TAB_LIFESPAN -> {
                    val sim = remember(lifeMinSoc, lifeMaxSoc, lifeAvgTempC, lifeDailyCycles, designCapacityMah) {
                        LifespanProjectionEngine.simulate(
                            minSocPercent = lifeMinSoc,
                            maxSocPercent = lifeMaxSoc,
                            avgTempC = lifeAvgTempC.toDouble(),
                            dailyEnergyCycles = lifeDailyCycles.toDouble(),
                            designCapacityMah = designCapacityMah
                        )
                    }
                    val storage = remember { LifespanProjectionEngine.storageAdvice(20.0) }

                    Text(
                        text = stringResource(R.string.lifespan_window_label, lifeMinSoc, lifeMaxSoc),
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val windowPresets = listOf(
                            0 to 100,
                            20 to 80,
                            30 to 80,
                            40 to 80,
                            20 to 85,
                            15 to 90
                        )
                        windowPresets.forEach { (lo, hi) ->
                            FilterChip(
                                selected = lifeMinSoc == lo && lifeMaxSoc == hi,
                                onClick = {
                                    lifeMinSoc = lo
                                    lifeMaxSoc = hi
                                },
                                label = { Text("$lo–$hi%") }
                            )
                        }
                    }

                    Text(
                        text = stringResource(
                            R.string.lifespan_avg_temp_label,
                            FormatUtils.formatTemp(lifeAvgTempC.toDouble(), temperatureUnit)
                        ),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Slider(
                        value = lifeAvgTempC,
                        onValueChange = { lifeAvgTempC = it.roundToInt().toFloat() },
                        valueRange = 20f..45f
                    )

                    Text(
                        text = stringResource(R.string.lifespan_daily_cycles_label, lifeDailyCycles.toDouble()),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Slider(
                        value = lifeDailyCycles,
                        onValueChange = { lifeDailyCycles = (it * 10f).roundToInt() / 10f },
                        valueRange = 0.3f..2.0f
                    )

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            KeyValueRow(
                                label = stringResource(R.string.lifespan_years_to_80),
                                value = stringResource(R.string.lifespan_years_val, sim.yearsTo80Health),
                                valueColor = semantic.charging
                            )
                            KeyValueRow(
                                label = stringResource(R.string.lifespan_vs_full),
                                value = stringResource(
                                    R.string.lifespan_vs_full_val,
                                    sim.lifespanMultiplierVsFull,
                                    sim.baselineYearsFull0To100
                                ),
                                valueColor = if (sim.lifespanMultiplierVsFull >= 1.4) semantic.charging else semantic.full
                            )
                            KeyValueRow(
                                label = stringResource(R.string.lifespan_total_cycles),
                                value = "~${sim.totalEquivalentCyclesTo80}"
                            )
                            KeyValueRow(
                                label = stringResource(R.string.lifespan_lifetime_kwh),
                                value = String.format(Locale.getDefault(), "%.1f kWh", sim.lifetimeEnergyDeliveredKwh)
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 4.dp),
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                            )
                            Text(
                                text = stringResource(R.string.lifespan_storage_title),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(
                                    R.string.lifespan_storage_body,
                                    storage.recommendedMinSoc,
                                    storage.recommendedMaxSoc,
                                    FormatUtils.formatTempThreshold(storage.recommendedMaxTempC, temperatureUnit),
                                    storage.estimatedMonthlySelfDischargePct,
                                    storage.estimatedMonthsBeforeTopUp
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                CALCULATOR_TAB_SMART_PLAN -> {
                    val nowMin = currentMinuteOfDay
                    val wakeMin = wakeHour * 60
                    val safePlanTarget = planTargetPct.coerceAtLeast((currentLevelPercent + 1).coerceAtMost(100))
                    val plan = remember(currentLevelPercent, safePlanTarget, nowMin, wakeMin, chargerWatts, designCapacityMah) {
                        SmartChargePlanner.plan(
                            currentLevelPercent = currentLevelPercent.coerceIn(0, 99),
                            targetLevelPercent = safePlanTarget,
                            currentMinuteOfDay = nowMin,
                            wakeUpMinuteOfDay = wakeMin,
                            chargerWatts = chargerWatts.toDouble(),
                            designCapacityMah = designCapacityMah
                        )
                    }

                    Text(
                        text = stringResource(R.string.smart_plan_wake_label, SmartChargePlanner.formatMinuteOfDay(wakeMin)),
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(5, 6, 7, 8, 9, 10).forEach { h ->
                            FilterChip(
                                selected = wakeHour == h,
                                onClick = { wakeHour = h },
                                label = { Text(String.format(Locale.US, "%02d:00", h)) }
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.calc_target_level, safePlanTarget),
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(80, 85, 90, 100).filter { it > currentLevelPercent.coerceAtMost(99) }.forEach { tgt ->
                            FilterChip(
                                selected = safePlanTarget == tgt,
                                onClick = { planTargetPct = tgt },
                                label = { Text("$tgt%") }
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.calc_charger_power, chargerWatts.toDouble()),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Slider(
                        value = chargerWatts,
                        onValueChange = { chargerWatts = it.roundToInt().toFloat() },
                        valueRange = 5f..100f
                    )

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            KeyValueRow(
                                label = stringResource(R.string.smart_plan_ideal_plugin),
                                value = if (plan.needsImmediatePlugIn) {
                                    stringResource(R.string.smart_plan_plug_now)
                                } else {
                                    SmartChargePlanner.formatMinuteOfDay(plan.idealPlugInMinuteOfDay)
                                },
                                valueColor = semantic.charging
                            )
                            KeyValueRow(
                                label = stringResource(R.string.calc_result_total_charge),
                                value = FormatUtils.formatEtaMinutes(plan.chargeDurationMinutes)
                            )
                            KeyValueRow(
                                label = stringResource(R.string.smart_plan_soak_saved),
                                value = if (plan.soakAvoidedMinutes <= 0L) {
                                    FormatUtils.formatDurationMs(0L)
                                } else {
                                    FormatUtils.formatEtaMinutes(plan.soakAvoidedMinutes)
                                },
                                valueColor = semantic.full
                            )
                            KeyValueRow(
                                label = stringResource(R.string.smart_plan_cool_charger),
                                value = stringResource(
                                    R.string.smart_plan_cool_charger_val,
                                    plan.recommendedCoolChargerWatts,
                                    FormatUtils.formatTempThreshold(32, temperatureUnit)
                                )
                            )
                        }
                    }
                }

                CALCULATOR_TAB_OPTIMIZE -> {
                    val effectiveBaselineDrain = observedActiveDrainPctPerHour
                        ?.takeIf { it.isFinite() && it in 4.0..35.0 }
                        ?: 12.5
                    val sim = remember(
                        opt60Hz,
                        optLowerBright,
                        optPrefer4g,
                        optOledBlack,
                        optBatterySaver,
                        optOvernightFix,
                        designCapacityMah,
                        effectiveBaselineDrain
                    ) {
                        PowerSavingSimulator.simulate(
                            options = PowerSavingOptions(
                                limitRefresh60Hz = opt60Hz,
                                lowerBrightness30Pct = optLowerBright,
                                prefer4gOver5g = optPrefer4g,
                                useOledPureBlack = optOledBlack,
                                enableBatterySaver = optBatterySaver,
                                restrictOvernightWakelocks = optOvernightFix
                            ),
                            designCapacityMah = designCapacityMah,
                            baselineActiveDrainPctPerHour = effectiveBaselineDrain
                        )
                    }

                    Text(
                        text = stringResource(R.string.opt_sim_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = opt60Hz,
                            onClick = { opt60Hz = !opt60Hz },
                            label = { Text(stringResource(R.string.opt_sim_60hz)) }
                        )
                        FilterChip(
                            selected = optLowerBright,
                            onClick = { optLowerBright = !optLowerBright },
                            label = { Text(stringResource(R.string.opt_sim_brightness)) }
                        )
                        FilterChip(
                            selected = optPrefer4g,
                            onClick = { optPrefer4g = !optPrefer4g },
                            label = { Text(stringResource(R.string.opt_sim_4g)) }
                        )
                        FilterChip(
                            selected = optOledBlack,
                            onClick = { optOledBlack = !optOledBlack },
                            label = { Text(stringResource(R.string.opt_sim_oled)) }
                        )
                        FilterChip(
                            selected = optBatterySaver,
                            onClick = { optBatterySaver = !optBatterySaver },
                            label = { Text(stringResource(R.string.opt_sim_battery_saver)) }
                        )
                        FilterChip(
                            selected = optOvernightFix,
                            onClick = { optOvernightFix = !optOvernightFix },
                            label = { Text(stringResource(R.string.opt_sim_wakelocks)) }
                        )
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            KeyValueRow(
                                label = stringResource(R.string.opt_sim_projected_sot),
                                value = "${FormatUtils.formatEtaMinutes(sim.projectedSotMinutes.toLong())} (+${sim.extraSotMinutes} min)",
                                valueColor = semantic.charging
                            )
                            KeyValueRow(
                                label = stringResource(R.string.opt_sim_drain_reduction),
                                value = String.format(Locale.getDefault(), "-%.0f%%", sim.totalDrainReductionPercent),
                                valueColor = semantic.full
                            )
                            KeyValueRow(
                                label = stringResource(R.string.opt_sim_daily_mah_saved),
                                value = stringResource(R.string.opt_sim_daily_mah_val, sim.dailyMahSaved)
                            )
                            KeyValueRow(
                                label = stringResource(R.string.opt_sim_annual_cycles_saved),
                                value = stringResource(R.string.opt_sim_annual_cycles_val, sim.annualWearCyclesSaved),
                                valueColor = semantic.charging
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilledTonalButton(onClick = { OemBatteryGuide.openDisplaySettings(context) }) {
                            Text(text = stringResource(R.string.opt_action_open_display))
                        }
                        FilledTonalButton(onClick = { OemBatteryGuide.openNetworkSettings(context) }) {
                            Text(text = stringResource(R.string.opt_action_open_network))
                        }
                        FilledTonalButton(onClick = { OemBatteryGuide.openBatterySaverSettings(context) }) {
                            Text(text = stringResource(R.string.opt_action_open_battery))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}
