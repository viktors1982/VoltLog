package com.voltlog.battery.ui.calculator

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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voltlog.battery.R
import com.voltlog.battery.data.local.ChargerBenchmarkEntity
import com.voltlog.battery.domain.BatteryRuntimeSimulator
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.KeyValueRow
import com.voltlog.battery.ui.theme.LocalVoltLogColors
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BatteryCalculatorSheet(
    currentLevelPercent: Int,
    designCapacityMah: Int,
    liveDrawWatts: Double?,
    savedBenchmarks: List<ChargerBenchmarkEntity>,
    onDismiss: () -> Unit,
    liveChargeWatts: Double? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val semantic = LocalVoltLogColors.current

    var isChargeTab by rememberSaveable { mutableStateOf(liveChargeWatts != null && liveDrawWatts == null) }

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

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !isChargeTab,
                    onClick = { isChargeTab = false },
                    label = { Text(stringResource(R.string.calc_tab_discharge)) }
                )
                FilterChip(
                    selected = isChargeTab,
                    onClick = { isChargeTab = true },
                    label = { Text(stringResource(R.string.calc_tab_charge)) }
                )
            }

            if (!isChargeTab) {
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
            } else {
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
                            value = String.format(java.util.Locale.getDefault(), "%.1f Wh", result.energyAddedWh)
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

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}
