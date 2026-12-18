package com.voltlog.battery.ui.analytics

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ElectricBolt
import androidx.compose.material.icons.rounded.EnergySavingsLeaf
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.voltlog.battery.R
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.domain.AdaptiveChargeTargetAdvice
import com.voltlog.battery.domain.BatterySafetyShieldReport
import com.voltlog.battery.domain.ChargerSafetyReport
import com.voltlog.battery.domain.ChargingEfficiencyReport
import com.voltlog.battery.domain.ColdShutdownPeukertReport
import com.voltlog.battery.domain.CopperDissolutionGuard
import com.voltlog.battery.domain.CopperDissolutionReport
import com.voltlog.battery.domain.CopperDissolutionRisk
import com.voltlog.battery.domain.DegradationMode
import com.voltlog.battery.domain.DifferentialVoltageReport
import com.voltlog.battery.domain.DrainAnomalyReport
import com.voltlog.battery.domain.ImpedanceTrend
import com.voltlog.battery.domain.LongitudinalTrendReport
import com.voltlog.battery.domain.MicroShortReport
import com.voltlog.battery.domain.MicroShortRisk
import com.voltlog.battery.domain.PolarizationHealth
import com.voltlog.battery.domain.SafetyFlagType
import com.voltlog.battery.domain.SafetyRiskLevel
import com.voltlog.battery.domain.SessionAnomalyKind
import com.voltlog.battery.domain.ShutdownRiskLevel
import com.voltlog.battery.domain.SwellingAssessment
import com.voltlog.battery.domain.SwellingChecklistInput
import com.voltlog.battery.domain.SwellingRiskLevel
import com.voltlog.battery.domain.TempCompensatedResistanceReport
import com.voltlog.battery.domain.ThermalDissipationStatus
import com.voltlog.battery.domain.ThermalTrapReport
import com.voltlog.battery.domain.UsbSecurityAuditReport
import com.voltlog.battery.domain.UsbSecurityLevel
import com.voltlog.battery.domain.VoltageHysteresisReport
import com.voltlog.battery.domain.WeeklyTrendVerdict
import com.voltlog.battery.monitor.PrivacySecurityAuditReport
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.KeyValueRow
import com.voltlog.battery.ui.components.StatusPillBadge
import com.voltlog.battery.ui.theme.LocalVoltLogColors
import java.util.Locale
import kotlin.math.roundToInt

// =================================================================================================
// Feature #1: UL 2054 / IEC 62133 Composite Battery Safety Shield Hero Card
// =================================================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SafetyShieldHeroCard(report: BatterySafetyShieldReport) {
    val semantic = LocalVoltLogColors.current
    val riskColor = FormatUtils.safetyRiskColor(report.riskLevel, semantic)
    val riskLabel = when (report.riskLevel) {
        SafetyRiskLevel.SAFE -> stringResource(R.string.safety_level_safe)
        SafetyRiskLevel.ADVISORY -> stringResource(R.string.safety_level_advisory)
        SafetyRiskLevel.ELEVATED -> stringResource(R.string.safety_level_elevated)
        SafetyRiskLevel.CRITICAL -> stringResource(R.string.safety_level_critical)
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
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = riskColor,
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.safety_shield_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(
                                R.string.safety_shield_checks_passed,
                                report.passedChecksCount,
                                report.totalChecksCount
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(riskColor.copy(alpha = 0.16f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${report.safetyScore}",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.ExtraBold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = riskColor
                        )
                        Text(
                            text = riskLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = riskColor
                        )
                    }
                }
            }

            LinearProgressIndicator(
                progress = { (report.safetyScore / 100f).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = riskColor,
                trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
            )

            if (report.activeFlags.isEmpty()) {
                Text(
                    text = stringResource(R.string.safety_shield_all_clear),
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.charging
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    report.activeFlags.forEach { flag ->
                        StatusPillBadge(
                            text = safetyFlagLabel(flag),
                            color = riskColor
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun safetyFlagLabel(flag: SafetyFlagType): String = when (flag) {
    SafetyFlagType.HARDWARE_HEALTH_FAULT -> stringResource(R.string.safety_flag_hal_fault)
    SafetyFlagType.THERMAL_RUNAWAY_PRECURSOR -> stringResource(R.string.safety_flag_thermal_runaway)
    SafetyFlagType.MICRO_SHORT_SUSPECTED -> stringResource(R.string.safety_flag_micro_short)
    SafetyFlagType.UNSTABLE_CHARGER_OR_CABLE -> stringResource(R.string.safety_flag_unstable_charger)
    SafetyFlagType.USB_PUBLIC_PORT_RISK -> stringResource(R.string.safety_flag_usb_port)
    SafetyFlagType.COPPER_DISSOLUTION_DEEP_DISCHARGE -> stringResource(R.string.safety_flag_copper_dissolution)
    SafetyFlagType.EXTERNAL_THERMAL_TRAP -> stringResource(R.string.safety_flag_thermal_trap)
    SafetyFlagType.SWELLING_PRECURSOR -> stringResource(R.string.safety_flag_swelling)
}

// =================================================================================================
// Feature #2: Internal Micro-Short (ISC) & Abnormal Self-Discharge Card
// =================================================================================================

@Composable
fun MicroShortSafetyCard(report: MicroShortReport) {
    val semantic = LocalVoltLogColors.current
    val riskColor = when (report.risk) {
        MicroShortRisk.NORMAL -> semantic.charging
        MicroShortRisk.WATCH -> semantic.tempAmber
        MicroShortRisk.SUSPECTED_SELF_DISCHARGE -> semantic.tempHotRed
        MicroShortRisk.INSUFFICIENT_DATA -> MaterialTheme.colorScheme.outline
    }
    val riskLabel = when (report.risk) {
        MicroShortRisk.NORMAL -> stringResource(R.string.micro_short_normal)
        MicroShortRisk.WATCH -> stringResource(R.string.micro_short_watch)
        MicroShortRisk.SUSPECTED_SELF_DISCHARGE -> stringResource(R.string.micro_short_suspected)
        MicroShortRisk.INSUFFICIENT_DATA -> stringResource(R.string.health_confidence_insufficient)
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BatteryAlert,
                        contentDescription = null,
                        tint = riskColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.micro_short_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(text = riskLabel, color = riskColor)
            }

            if (report.evaluatedHighSleepSessions == 0) {
                Text(
                    text = stringResource(R.string.micro_short_insufficient_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                KeyValueRow(
                    label = stringResource(R.string.micro_short_median_drain),
                    value = String.format(Locale.getDefault(), "%.2f %%/h", report.medianHighSleepDrainPctPerHour ?: 0.0),
                    valueColor = riskColor
                )
                report.medianHighSleepCurrentMa?.let { ma ->
                    KeyValueRow(
                        label = stringResource(R.string.micro_short_median_current),
                        value = String.format(Locale.getDefault(), "%.0f mA", ma)
                    )
                }
                report.medianRestingVoltageDropMvPerHour?.let { mvH ->
                    KeyValueRow(
                        label = stringResource(R.string.micro_short_voltage_decay),
                        value = String.format(Locale.getDefault(), "%.1f mV/h", mvH)
                    )
                }
                KeyValueRow(
                    label = stringResource(R.string.micro_short_sessions_split),
                    value = stringResource(
                        R.string.micro_short_sessions_split_val,
                        report.evaluatedHighSleepSessions,
                        report.wakelockDominatedSessions
                    )
                )
            }
            Text(
                text = stringResource(R.string.micro_short_footnote),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// =================================================================================================
// Feature #3: Counterfeit / Faulty Charger & USB-C Cable Safety Guard Card
// =================================================================================================

@Composable
fun ChargerSafetyGuardCard(report: ChargerSafetyReport) {
    val semantic = LocalVoltLogColors.current
    val gradeColor = FormatUtils.chargerSafetyGradeColor(report.grade, semantic)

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
                        imageVector = Icons.Rounded.ElectricBolt,
                        contentDescription = null,
                        tint = gradeColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.charger_safety_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(
                    text = stringResource(R.string.charger_safety_grade_badge, report.grade.badge, report.safetyScore),
                    color = gradeColor
                )
            }

            if (report.evaluatedSamples == 0 && report.disconnectLoopCount == 0) {
                Text(
                    text = stringResource(R.string.charger_safety_empty_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                KeyValueRow(
                    label = stringResource(R.string.charger_safety_ripple),
                    value = report.ccCurrentRipplePercent?.let {
                        String.format(Locale.getDefault(), "%.1f%%", it)
                    } ?: "—",
                    valueColor = if ((report.ccCurrentRipplePercent ?: 0.0) >= 25.0) semantic.tempAmber else semantic.charging
                )
                KeyValueRow(
                    label = stringResource(R.string.charger_safety_overvoltage),
                    value = report.overVoltageEventCount.toString(),
                    valueColor = if (report.overVoltageEventCount > 0) semantic.tempHotRed else semantic.charging
                )
                KeyValueRow(
                    label = stringResource(R.string.charger_safety_brownouts),
                    value = report.pluggedBrownoutCount.toString(),
                    valueColor = if (report.pluggedBrownoutCount > 0) semantic.tempAmber else semantic.charging
                )
                KeyValueRow(
                    label = stringResource(R.string.charger_safety_disconnect_loops),
                    value = report.disconnectLoopCount.toString(),
                    valueColor = if (report.disconnectLoopCount > 0) semantic.tempHotRed else semantic.charging
                )
            }
            Text(
                text = stringResource(R.string.charger_safety_footnote),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// =================================================================================================
// Feature #4: USB Public-Port "Juice-Jacking" & ChoiCeJacking Security Audit Card
// =================================================================================================

@Composable
fun UsbSecurityAuditCard(report: UsbSecurityAuditReport) {
    val semantic = LocalVoltLogColors.current
    val (statusLabel, statusColor) = when (report.liveStatus.level) {
        UsbSecurityLevel.SAFE_UNPLUGGED_OR_POWER_ONLY ->
            stringResource(R.string.usb_sec_status_safe) to semantic.charging
        UsbSecurityLevel.USB_DATA_PORT_CAUTION ->
            stringResource(R.string.usb_sec_status_caution) to semantic.tempAmber
        UsbSecurityLevel.ACTIVE_HOST_OR_HID_ALERT ->
            stringResource(R.string.usb_sec_status_alert) to semantic.tempHotRed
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Usb,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.usb_sec_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(text = statusLabel, color = statusColor)
            }

            KeyValueRow(
                label = stringResource(R.string.usb_sec_usb_sessions),
                value = stringResource(
                    R.string.usb_sec_sessions_val,
                    report.usbChargingSessionCount,
                    report.safeAcOrWirelessSessionCount
                )
            )
            if (report.liveStatus.connectedUsbCount > 0 || report.liveStatus.externalHidCount > 0) {
                KeyValueRow(
                    label = stringResource(R.string.usb_sec_active_peripherals),
                    value = stringResource(
                        R.string.usb_sec_peripherals_val,
                        report.liveStatus.connectedUsbCount,
                        report.liveStatus.externalHidCount
                    ),
                    valueColor = semantic.tempHotRed
                )
            }
            Text(
                text = stringResource(R.string.usb_sec_footnote),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// =================================================================================================
// Feature #5: Deep-Discharge Copper Dissolution Guard Card
// =================================================================================================

@Composable
fun CopperDissolutionCard(report: CopperDissolutionReport) {
    val semantic = LocalVoltLogColors.current
    val (riskLabel, riskColor) = when (report.risk) {
        CopperDissolutionRisk.NONE -> stringResource(R.string.copper_risk_none) to semantic.charging
        CopperDissolutionRisk.LOW -> stringResource(R.string.copper_risk_low) to semantic.full
        CopperDissolutionRisk.MODERATE -> stringResource(R.string.copper_risk_moderate) to semantic.tempAmber
        CopperDissolutionRisk.HIGH -> stringResource(R.string.copper_risk_high) to semantic.tempHotRed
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = riskColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.copper_guard_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(text = riskLabel, color = riskColor)
            }

            report.lowestVoltageMv?.let { mv ->
                KeyValueRow(
                    label = stringResource(R.string.copper_lowest_voltage),
                    value = "${FormatUtils.formatVoltageV(mv)} ($mv mV)",
                    valueColor = if (mv <= CopperDissolutionGuard.ALERT_VOLTAGE_FLOOR_MV) semantic.tempHotRed else semantic.charging
                )
            }
            KeyValueRow(
                label = stringResource(R.string.copper_below_350v),
                value = "${report.below3500MvMinutes} min / ${report.below3350MvMinutes} min"
            )
            KeyValueRow(
                label = stringResource(R.string.copper_deep_sessions),
                value = "${report.deepBelow10PctSessions} (≤10%) • ${report.criticalBelow5PctSessions} (≤5%)",
                valueColor = if (report.criticalBelow5PctSessions > 0) semantic.tempHotRed else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.copper_guard_footnote),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// =================================================================================================
// Feature #6: Thermal Trap / Pillow-Charging & Cooling-Rate Diagnostic Card
// =================================================================================================

@Composable
fun ThermalTrapCoolingCard(
    report: ThermalTrapReport,
    temperatureUnit: TemperatureUnit
) {
    val semantic = LocalVoltLogColors.current
    val (statusLabel, statusColor) = when (report.status) {
        ThermalDissipationStatus.INSUFFICIENT_DATA ->
            stringResource(R.string.thermal_trap_no_heat) to semantic.charging
        ThermalDissipationStatus.GOOD_COOLING ->
            stringResource(R.string.thermal_trap_good) to semantic.charging
        ThermalDissipationStatus.INSULATED_SLOW_COOLING ->
            stringResource(R.string.thermal_trap_slow) to semantic.tempAmber
        ThermalDissipationStatus.EXTERNAL_HEAT_TRAP ->
            stringResource(R.string.thermal_trap_external) to semantic.tempHotRed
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LocalFireDepartment,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.thermal_trap_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(text = statusLabel, color = statusColor)
            }

            report.avgJouleHeatingMwAtPeak?.let { mw ->
                KeyValueRow(
                    label = stringResource(R.string.thermal_trap_joule_heat),
                    value = String.format(Locale.getDefault(), "%.0f mW (I²R)", mw)
                )
            }
            KeyValueRow(
                label = stringResource(R.string.thermal_trap_external_min),
                value = "${report.externalHeatTrapMinutes} min",
                valueColor = if (report.externalHeatTrapMinutes >= 5) semantic.tempHotRed else semantic.charging
            )
            report.avgCoolingRateCPerMin?.let { slope ->
                val coolText = FormatUtils.formatTempSlopePerMin(-slope, temperatureUnit)
                KeyValueRow(
                    label = stringResource(R.string.thermal_trap_cooling_rate),
                    value = coolText,
                    valueColor = if (slope < 0.25) semantic.tempAmber else semantic.charging
                )
            }
            Text(
                text = stringResource(R.string.thermal_trap_footnote),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// =================================================================================================
// Feature #7a: Interactive Battery Swelling Self-Check & Emergency Protocol Card
// =================================================================================================

@Composable
fun SwellingChecklistAndEmergencyCard(
    assessment: SwellingAssessment,
    checklist: SwellingChecklistInput,
    onUpdateChecklist: ((SwellingChecklistInput) -> SwellingChecklistInput) -> Unit
) {
    val semantic = LocalVoltLogColors.current
    val riskColor = FormatUtils.swellingRiskColor(assessment.riskLevel, semantic)
    val riskLabel = when (assessment.riskLevel) {
        SwellingRiskLevel.NONE -> stringResource(R.string.swelling_risk_none)
        SwellingRiskLevel.MONITOR -> stringResource(R.string.swelling_risk_monitor)
        SwellingRiskLevel.HIGH_INSPECT -> stringResource(R.string.swelling_risk_high)
        SwellingRiskLevel.CRITICAL_STOP_USING -> stringResource(R.string.swelling_risk_critical)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (assessment.riskLevel == SwellingRiskLevel.CRITICAL_STOP_USING) {
                semantic.tempHotRed.copy(alpha = 0.14f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            }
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
                        imageVector = Icons.Rounded.HealthAndSafety,
                        contentDescription = null,
                        tint = riskColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.swelling_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(text = riskLabel, color = riskColor)
            }

            Text(
                text = stringResource(
                    R.string.swelling_telemetry_precursors,
                    assessment.telemetryPrecursorCount
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SwellingCheckRow(
                label = stringResource(R.string.swelling_check_lift),
                checked = checklist.backCoverOrScreenLifting,
                onToggle = { v -> onUpdateChecklist { it.copy(backCoverOrScreenLifting = v) } }
            )
            SwellingCheckRow(
                label = stringResource(R.string.swelling_check_wobble),
                checked = checklist.flatTableWobble,
                onToggle = { v -> onUpdateChecklist { it.copy(flatTableWobble = v) } }
            )
            SwellingCheckRow(
                label = stringResource(R.string.swelling_check_odor),
                checked = checklist.sweetOrChemicalOdor,
                onToggle = { v -> onUpdateChecklist { it.copy(sweetOrChemicalOdor = v) } }
            )
            SwellingCheckRow(
                label = stringResource(R.string.swelling_check_hiss),
                checked = checklist.hissingOrCrackling,
                onToggle = { v -> onUpdateChecklist { it.copy(hissingOrCrackling = v) } }
            )
            SwellingCheckRow(
                label = stringResource(R.string.swelling_check_idle_hot),
                checked = checklist.unusuallyHotAtIdle,
                onToggle = { v -> onUpdateChecklist { it.copy(unusuallyHotAtIdle = v) } }
            )

            if (assessment.riskLevel == SwellingRiskLevel.HIGH_INSPECT ||
                assessment.riskLevel == SwellingRiskLevel.CRITICAL_STOP_USING
            ) {
                HorizontalDivider(color = riskColor.copy(alpha = 0.35f))
                Text(
                    text = stringResource(R.string.swelling_emergency_protocol),
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = riskColor
                )
            }
        }
    }
}

@Composable
private fun SwellingCheckRow(
    label: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onToggle)
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

// =================================================================================================
// Feature #7b: Offline Privacy & Database Integrity Security Audit Card
// =================================================================================================

@Composable
fun PrivacySecurityAuditCard(report: PrivacySecurityAuditReport) {
    val semantic = LocalVoltLogColors.current
    val okColor = if (report.securityScore >= 90) semantic.charging else semantic.tempAmber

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
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = okColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.privacy_audit_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(text = "${report.securityScore}/100", color = okColor)
            }

            KeyValueRow(
                label = stringResource(R.string.privacy_audit_internet),
                value = stringResource(
                    if (report.zeroInternetPermissionVerified) R.string.audit_verified_offline else R.string.audit_warning
                ),
                valueColor = if (report.zeroInternetPermissionVerified) semantic.charging else semantic.tempHotRed
            )
            KeyValueRow(
                label = stringResource(R.string.privacy_audit_cloud_backup),
                value = stringResource(
                    if (report.cloudBackupDisabledVerified) R.string.audit_local_only else R.string.audit_warning
                ),
                valueColor = if (report.cloudBackupDisabledVerified) semantic.charging else semantic.tempAmber
            )
            KeyValueRow(
                label = stringResource(R.string.privacy_audit_sqlite),
                value = "${report.databaseCheckMessage.uppercase(Locale.US)} • ${FormatUtils.formatBytesCompact(report.databaseSizeBytes)}",
                valueColor = if (report.databaseIntegrityOk) semantic.charging else semantic.tempHotRed
            )
            Text(
                text = stringResource(R.string.privacy_audit_sha256_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// =================================================================================================
// Feature #8: Differential Voltage Analysis (dV/dQ DVA) & LLI vs LAM Card
// =================================================================================================

@Composable
fun DifferentialVoltageCard(report: DifferentialVoltageReport) {
    val semantic = LocalVoltLogColors.current
    val (modeLabel, modeColor) = when (report.degradationMode) {
        DegradationMode.INSUFFICIENT_DATA -> stringResource(R.string.health_confidence_insufficient) to MaterialTheme.colorScheme.outline
        DegradationMode.HEALTHY_BALANCED -> stringResource(R.string.dvdq_mode_healthy) to semantic.charging
        DegradationMode.LLI_DOMINANT -> stringResource(R.string.dvdq_mode_lli) to semantic.tempAmber
        DegradationMode.LAM_DOMINANT -> stringResource(R.string.dvdq_mode_lam) to semantic.tempHotRed
        DegradationMode.MIXED_AGING -> stringResource(R.string.dvdq_mode_mixed) to semantic.tempHotRed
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Science,
                        contentDescription = null,
                        tint = modeColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.dvdq_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(text = modeLabel, color = modeColor)
            }

            if (report.points.size >= 3) {
                val lineColor = semantic.full
                val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(96.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.5f))
                        .padding(8.dp)
                ) {
                    val minSoc = report.points.minOf { it.capacityPercent }.toFloat()
                    val maxSoc = report.points.maxOf { it.capacityPercent }.toFloat().coerceAtLeast(minSoc + 1f)
                    val maxY = report.points.maxOf { it.dvDqMvPer100Mah }.toFloat().coerceAtLeast(10f)
                    val vPad = size.height * 0.10f
                    val usableH = (size.height - vPad * 2f).coerceAtLeast(1f)
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, size.height * 0.5f),
                        end = Offset(size.width, size.height * 0.5f),
                        strokeWidth = 1f
                    )
                    val path = Path()
                    var peakOffset: Offset? = null
                    report.points.forEachIndexed { i, pt ->
                        val x = ((pt.capacityPercent - minSoc) / (maxSoc - minSoc)) * size.width
                        val y = (size.height - vPad) - ((pt.dvDqMvPer100Mah.toFloat() / maxY) * usableH)
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        if (report.primaryPeakSocPercent == pt.capacityPercent) {
                            peakOffset = Offset(x, y)
                        }
                    }
                    drawPath(path = path, color = lineColor, style = Stroke(width = 3f, cap = StrokeCap.Round))
                    peakOffset?.let { center ->
                        drawCircle(color = modeColor, radius = 5f, center = center)
                    }
                }
                report.primaryPeakSocPercent?.let { soc ->
                    KeyValueRow(
                        label = stringResource(R.string.dvdq_primary_peak),
                        value = stringResource(
                            R.string.dvdq_peak_val,
                            soc,
                            report.primaryPeakDvDq ?: 0.0
                        ),
                        valueColor = modeColor
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.dvdq_insufficient_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = stringResource(R.string.dvdq_footnote),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// =================================================================================================
// Feature #9: Temperature-Compensated Internal Resistance (R_i at 25°C) Card
// =================================================================================================

@Composable
fun TempCompensatedResistanceCard(
    report: TempCompensatedResistanceReport,
    temperatureUnit: TemperatureUnit
) {
    val semantic = LocalVoltLogColors.current
    val (trendLabel, trendColor) = when (report.trend) {
        ImpedanceTrend.INSUFFICIENT_DATA -> stringResource(R.string.health_confidence_insufficient) to MaterialTheme.colorScheme.outline
        ImpedanceTrend.STABLE -> stringResource(R.string.ri_trend_stable) to semantic.charging
        ImpedanceTrend.RISING -> stringResource(R.string.ri_trend_rising) to semantic.tempAmber
        ImpedanceTrend.ACCELERATING -> stringResource(R.string.ri_trend_accelerating) to semantic.tempHotRed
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Thermostat,
                        contentDescription = null,
                        tint = trendColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.ri25_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(text = trendLabel, color = trendColor)
            }

            if (report.compensated25CMilliohms == null) {
                Text(
                    text = stringResource(R.string.ri25_insufficient_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                KeyValueRow(
                    label = stringResource(R.string.ri25_normalized),
                    value = "${report.compensated25CMilliohms.roundToInt()} mΩ",
                    valueColor = trendColor
                )
                KeyValueRow(
                    label = stringResource(R.string.ri25_raw_vs_temp),
                    value = "${report.rawMedianMilliohms?.roundToInt() ?: 0} mΩ @ ${FormatUtils.formatTemp(report.avgMeasurementTempC, temperatureUnit)}"
                )
                report.impedanceChangePercent?.let { delta ->
                    val prefix = if (delta > 0.0) "+" else ""
                    KeyValueRow(
                        label = stringResource(R.string.ri25_growth_trend),
                        value = stringResource(R.string.ri25_growth_trend_val, prefix, delta, report.pairCount),
                        valueColor = trendColor
                    )
                }
            }
            Text(
                text = stringResource(R.string.ri25_footnote),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// =================================================================================================
// Feature #10: OCV Charge-Discharge Hysteresis & Post-Charge Relaxation Card
// =================================================================================================

@Composable
fun VoltageHysteresisCard(report: VoltageHysteresisReport) {
    val semantic = LocalVoltLogColors.current
    val (label, color) = when (report.health) {
        PolarizationHealth.INSUFFICIENT_DATA -> stringResource(R.string.health_confidence_insufficient) to MaterialTheme.colorScheme.outline
        PolarizationHealth.LOW_POLARIZATION -> stringResource(R.string.hyst_low) to semantic.charging
        PolarizationHealth.NORMAL -> stringResource(R.string.hyst_normal) to semantic.full
        PolarizationHealth.ELEVATED_HYSTERESIS -> stringResource(R.string.hyst_elevated) to semantic.tempAmber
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.CompareArrows,
                        contentDescription = null,
                        tint = color,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.hyst_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(text = label, color = color)
            }

            if (report.health == PolarizationHealth.INSUFFICIENT_DATA) {
                Text(
                    text = stringResource(R.string.hyst_insufficient_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                report.meanHysteresisMv?.let { mv ->
                    KeyValueRow(
                        label = stringResource(R.string.hyst_mean_gap),
                        value = stringResource(R.string.hyst_mean_gap_val, mv.roundToInt(), report.pairedSocBins),
                        valueColor = color
                    )
                }
                report.avgPostChargeRelaxationDropMv?.let { drop ->
                    KeyValueRow(
                        label = stringResource(R.string.hyst_relaxation_drop),
                        value = "${drop.roundToInt()} mV (${report.relaxationEventCount}×)"
                    )
                }
            }
            Text(
                text = stringResource(R.string.hyst_footnote),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// =================================================================================================
// Feature #11: Cold-Weather Shutdown Margin & Peukert Effective Capacity Card
// =================================================================================================

@Composable
fun ColdShutdownPeukertCard(
    report: ColdShutdownPeukertReport,
    temperatureUnit: TemperatureUnit
) {
    val semantic = LocalVoltLogColors.current
    val riskColor = FormatUtils.shutdownRiskColor(report.liveShutdownRisk, semantic)
    val riskLabel = when (report.liveShutdownRisk) {
        ShutdownRiskLevel.SAFE -> stringResource(R.string.shutdown_risk_safe)
        ShutdownRiskLevel.CAUTION -> stringResource(R.string.shutdown_risk_caution)
        ShutdownRiskLevel.HIGH_SHUTDOWN_RISK -> stringResource(R.string.shutdown_risk_high)
    }
    val coldRiskLabel = when (report.coldZeroCShutdownRisk) {
        ShutdownRiskLevel.SAFE -> stringResource(R.string.shutdown_risk_safe)
        ShutdownRiskLevel.CAUTION -> stringResource(R.string.shutdown_risk_caution)
        ShutdownRiskLevel.HIGH_SHUTDOWN_RISK -> stringResource(R.string.shutdown_risk_high)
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AcUnit,
                        contentDescription = null,
                        tint = riskColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.peukert_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(text = riskLabel, color = riskColor)
            }

            KeyValueRow(
                label = stringResource(R.string.peukert_shutdown_margin),
                value = stringResource(
                    R.string.peukert_shutdown_margin_val,
                    report.shutdownMarginMv,
                    report.predictedBurstSagMv
                ),
                valueColor = riskColor
            )
            KeyValueRow(
                label = stringResource(R.string.peukert_cold_zero_risk, FormatUtils.formatTempThreshold(0, temperatureUnit)),
                value = coldRiskLabel,
                valueColor = FormatUtils.shutdownRiskColor(report.coldZeroCShutdownRisk, semantic)
            )
            KeyValueRow(
                label = stringResource(R.string.peukert_effective_cap),
                value = String.format(
                    Locale.getDefault(),
                    "%d mAh (%.1f%% • k=%.2f)",
                    report.peukertEffectiveCapacityMah,
                    report.peukertEffectiveCapacityPercent,
                    report.peukertExponent
                ),
                valueColor = semantic.full
            )
            Text(
                text = stringResource(R.string.peukert_footnote),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// =================================================================================================
// Feature #12: Week-over-Week Longitudinal Trend Comparator Card
// =================================================================================================

@Composable
fun WeeklyTrendComparisonCard(
    report: LongitudinalTrendReport,
    temperatureUnit: TemperatureUnit
) {
    val semantic = LocalVoltLogColors.current
    val verdictColor = FormatUtils.weeklyTrendColor(report.verdict, semantic)
    val verdictLabel = when (report.verdict) {
        WeeklyTrendVerdict.INSUFFICIENT_DATA -> stringResource(R.string.health_confidence_insufficient)
        WeeklyTrendVerdict.IMPROVING -> stringResource(R.string.wow_improving)
        WeeklyTrendVerdict.STABLE -> stringResource(R.string.wow_stable)
        WeeklyTrendVerdict.REGRESSING -> stringResource(R.string.wow_regressing)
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ShowChart,
                        contentDescription = null,
                        tint = verdictColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.wow_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(text = verdictLabel, color = verdictColor)
            }

            if (report.verdict == WeeklyTrendVerdict.INSUFFICIENT_DATA) {
                Text(
                    text = stringResource(R.string.wow_insufficient_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                report.activeDrainDeltaPercent?.let { d ->
                    val sign = if (d > 0.0) "+" else ""
                    KeyValueRow(
                        label = stringResource(R.string.wow_active_drain),
                        value = String.format(
                            Locale.getDefault(),
                            "%.1f %%/h (%s%.0f%%)",
                            report.currentWeek.activeDrainPctPerHour ?: 0.0,
                            sign,
                            d
                        ),
                        valueColor = if (d <= -5.0) semantic.charging else if (d >= 10.0) semantic.tempHotRed else MaterialTheme.colorScheme.onSurface
                    )
                }
                report.idleDrainDeltaPercent?.let { d ->
                    val sign = if (d > 0.0) "+" else ""
                    KeyValueRow(
                        label = stringResource(R.string.wow_idle_drain),
                        value = String.format(
                            Locale.getDefault(),
                            "%.2f %%/h (%s%.0f%%)",
                            report.currentWeek.idleDrainPctPerHour ?: 0.0,
                            sign,
                            d
                        ),
                        valueColor = if (d <= -8.0) semantic.charging else if (d >= 15.0) semantic.tempHotRed else MaterialTheme.colorScheme.onSurface
                    )
                }
                report.tempDeltaC?.let { dt ->
                    KeyValueRow(
                        label = stringResource(R.string.wow_avg_temp),
                        value = "${FormatUtils.formatTemp(report.currentWeek.avgTempC, temperatureUnit)} (${FormatUtils.formatSignedTempDelta(dt, temperatureUnit)})",
                        valueColor = if (dt <= -1.0) semantic.charging else if (dt >= 1.5) semantic.tempAmber else MaterialTheme.colorScheme.onSurface
                    )
                }
                KeyValueRow(
                    label = stringResource(R.string.wow_wear_cycles),
                    value = String.format(
                        Locale.getDefault(),
                        "%.2f vs %.2f",
                        report.currentWeek.wearCycles,
                        report.previousWeek.wearCycles
                    )
                )
            }
        }
    }
}

// =================================================================================================
// Feature #13: Session Anomaly & Parasitic Drain Spike Auditor Card
// =================================================================================================

@Composable
fun DrainAnomalyAuditorCard(
    report: DrainAnomalyReport,
    temperatureUnit: TemperatureUnit,
    onOpenSession: (Long) -> Unit = {}
) {
    val semantic = LocalVoltLogColors.current
    val hasAnomalies = report.anomalies.isNotEmpty()
    val badgeColor = if (hasAnomalies) semantic.tempAmber else semantic.charging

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
                        imageVector = Icons.Rounded.BugReport,
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.anomaly_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(
                    text = if (hasAnomalies) {
                        pluralStringResource(R.plurals.anomaly_count, report.anomalies.size, report.anomalies.size)
                    } else {
                        stringResource(R.string.anomaly_none_badge)
                    },
                    color = badgeColor
                )
            }

            if (!hasAnomalies) {
                Text(
                    text = stringResource(R.string.anomaly_clean_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                report.anomalies.take(4).forEachIndexed { idx, a ->
                    val kindLabel = when (a.kind) {
                        SessionAnomalyKind.HIGH_ACTIVE_DRAIN -> stringResource(R.string.anomaly_kind_active)
                        SessionAnomalyKind.PARASITIC_IDLE_DRAIN -> stringResource(R.string.anomaly_kind_idle)
                        SessionAnomalyKind.THERMAL_SPIKE_SESSION -> stringResource(R.string.anomaly_kind_thermal)
                    }
                    val detailText = when (a.kind) {
                        SessionAnomalyKind.THERMAL_SPIKE_SESSION ->
                            "${FormatUtils.formatTemp(a.observedValue, temperatureUnit)} vs ${FormatUtils.formatTemp(a.baselineValue, temperatureUnit)}"
                        else ->
                            String.format(
                                Locale.getDefault(),
                                "%.1f %%/h (%.1f× vs %.1f %%/h)",
                                a.observedValue,
                                a.multiplier,
                                a.baselineValue
                            )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onOpenSession(a.sessionId) }
                            .padding(vertical = 6.dp, horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "$kindLabel • ${FormatUtils.formatDateTime(a.startTimeMs)}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = detailText,
                                style = MaterialTheme.typography.labelMedium,
                                color = semantic.tempHotRed
                            )
                        }
                        Text(
                            text = FormatUtils.formatDurationMs(a.durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (idx < report.anomalies.take(4).lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
                    }
                }
            }
        }
    }
}

// =================================================================================================
// Feature #15: Adaptive Smart-Charging Target & Cooling-Break Card
// =================================================================================================

@Composable
fun AdaptiveChargeTargetCard(
    advice: AdaptiveChargeTargetAdvice,
    temperatureUnit: TemperatureUnit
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
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = semantic.charging,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.adaptive_cap_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                StatusPillBadge(
                    text = "${advice.recommendedCapPercent}%",
                    color = semantic.charging
                )
            }

            KeyValueRow(
                label = stringResource(R.string.adaptive_cap_wear_saved),
                value = "~${advice.estimatedWearSavingsPercent}%",
                valueColor = semantic.charging
            )
            advice.avgDailyUsagePercent?.let { avg ->
                KeyValueRow(
                    label = stringResource(R.string.adaptive_cap_daily_usage),
                    value = stringResource(
                        R.string.adaptive_cap_daily_usage_val,
                        avg,
                        advice.peakDailyUsagePercent ?: avg
                    )
                )
            }
            if (advice.coolingBreakRecommended) {
                Text(
                    text = stringResource(
                        R.string.adaptive_cap_cooling_break,
                        advice.coolingBreakMinutes,
                        FormatUtils.formatTemp(advice.currentTempC, temperatureUnit)
                    ),
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = semantic.tempAmber
                )
            } else {
                Text(
                    text = stringResource(R.string.adaptive_cap_footnote, advice.recommendedCapPercent),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

// =================================================================================================
// Feature #18: Grid-to-Battery Charging Efficiency & CO2 Carbon Footprint Card
// =================================================================================================

@Composable
fun ChargingEfficiencyCarbonCard(report: ChargingEfficiencyReport) {
    val semantic = LocalVoltLogColors.current
    val effColor = when {
        report.weightedEfficiencyPercent >= 82.0 -> semantic.charging
        report.weightedEfficiencyPercent >= 74.0 -> semantic.full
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.EnergySavingsLeaf,
                        contentDescription = null,
                        tint = effColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.charge_eff_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (report.sessionCount > 0) {
                    StatusPillBadge(
                        text = String.format(Locale.getDefault(), "%.0f%%", report.weightedEfficiencyPercent),
                        color = effColor
                    )
                }
            }

            if (report.sessionCount == 0) {
                Text(
                    text = stringResource(R.string.charge_eff_empty_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                KeyValueRow(
                    label = stringResource(R.string.charge_eff_wall_vs_cell),
                    value = "${FormatUtils.formatWh(report.estimatedWallEnergyWh)} → ${FormatUtils.formatWh(report.batteryEnergyStoredWh)}"
                )
                KeyValueRow(
                    label = stringResource(R.string.charge_eff_wasted_heat),
                    value = FormatUtils.formatWh(report.wastedHeatEnergyWh),
                    valueColor = semantic.tempAmber
                )
                KeyValueRow(
                    label = stringResource(R.string.charge_eff_annual_co2),
                    value = stringResource(R.string.charge_eff_annual_co2_val, report.projectedAnnualCo2Kg)
                )
                if (report.potentialAnnualCo2SavedGramsIfWired >= 50.0) {
                    Text(
                        text = stringResource(
                            R.string.charge_eff_wired_savings,
                            report.potentialAnnualSavingsKwhIfWired,
                            FormatUtils.formatCo2Grams(report.potentialAnnualCo2SavedGramsIfWired)
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.charging
                    )
                }
            }
        }
    }
}
