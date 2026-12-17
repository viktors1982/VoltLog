package com.voltlog.battery.ui.onboarding

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.voltlog.battery.R
import com.voltlog.battery.VoltLogContainer
import com.voltlog.battery.data.model.AppThemeMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.data.prefs.VoltLogSettings
import com.voltlog.battery.monitor.BatteryMonitorService
import com.voltlog.battery.monitor.VoltLogTileService
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.KeyValueRow
import com.voltlog.battery.ui.components.StatusPillBadge
import com.voltlog.battery.ui.components.temperatureUnitLabel
import com.voltlog.battery.ui.components.themeModeLabel
import com.voltlog.battery.ui.theme.LocalVoltLogColors
import com.voltlog.battery.util.AppLanguage
import com.voltlog.battery.util.AppLocaleManager
import com.voltlog.battery.util.OemBatteryGuide
import com.voltlog.battery.widget.VoltLogGlanceWidget
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OnboardingSheet(
    container: VoltLogContainer,
    settings: VoltLogSettings,
    onDismiss: () -> Unit
) {
    val semantic = LocalVoltLogColors.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var step by rememberSaveable { mutableIntStateOf(1) }
    var selectedLanguage by remember { mutableStateOf(AppLocaleManager.getCurrentLanguage(context)) }
    val defaultAlarmToggle = if (settings.onboardingCompleted) settings.chargeAlarmEnabled else true
    var enable80Alarm by rememberSaveable { mutableStateOf(defaultAlarmToggle) }
    var alarmToggledByUser by rememberSaveable { mutableStateOf(false) }

    var hasNotifPerm by remember { mutableStateOf(checkNotificationPermission(context)) }
    var isUnrestricted by remember { mutableStateOf(checkUnrestrictedBattery(context)) }
    var pendingFinishAndStart by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotifPerm = checkNotificationPermission(context)
                isUnrestricted = checkUnrestrictedBattery(context)
                selectedLanguage = AppLocaleManager.getCurrentLanguage(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun finalizeStep3(startMonitoringNow: Boolean) {
        scope.launch {
            if (!settings.onboardingCompleted || alarmToggledByUser) {
                container.settingsRepository.setChargeAlarmEnabled(enable80Alarm)
                if (enable80Alarm && !settings.chargeAlarmEnabled) {
                    container.settingsRepository.setChargeTargetPercent(80)
                }
            }
            container.settingsRepository.setOnboardingCompleted(true)
            if (startMonitoringNow) {
                BatteryMonitorService.start(context)
            }
            onDismiss()
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPerm = granted || checkNotificationPermission(context)
        if (pendingFinishAndStart) {
            pendingFinishAndStart = false
            finalizeStep3(startMonitoringNow = true)
        }
    }

    fun dismissWithoutMutatingAlerts() {
        scope.launch {
            container.settingsRepository.setOnboardingCompleted(true)
            onDismiss()
        }
    }

    fun completeStep3(startMonitoringNow: Boolean) {
        val status = BatteryMonitorService.checkAlertDeliveryStatus(context)
        if (startMonitoringNow &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            status == BatteryMonitorService.AlertDeliveryStatus.PERMISSION_DENIED
        ) {
            pendingFinishAndStart = true
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        finalizeStep3(startMonitoringNow = startMonitoringNow)
    }

    ModalBottomSheet(
        onDismissRequest = { dismissWithoutMutatingAlerts() },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPillBadge(
                    text = stringResource(R.string.onboarding_step_format, step),
                    color = semantic.full
                )
                TextButton(onClick = { dismissWithoutMutatingAlerts() }) {
                    Text(text = stringResource(R.string.onboarding_skip))
                }
            }

            LinearProgressIndicator(
                progress = { step / 3f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = semantic.charging
            )

            when (step) {
                1 -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = semantic.charging,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = stringResource(R.string.onboarding_step1_title),
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                    Text(
                        text = stringResource(R.string.onboarding_step1_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Text(
                        text = stringResource(R.string.setting_app_language),
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(
                            AppLanguage.SYSTEM to R.string.language_system,
                            AppLanguage.ENGLISH to R.string.language_english,
                            AppLanguage.LATVIAN to R.string.language_latvian
                        ).forEach { (lang, resId) ->
                            FilterChip(
                                selected = selectedLanguage == lang,
                                onClick = {
                                    if (selectedLanguage != lang) {
                                        selectedLanguage = lang
                                        AppLocaleManager.setLanguage(context, lang)
                                        val appCtx = context.applicationContext
                                        BatteryMonitorService.refreshLocaleIfRunning(
                                            appCtx,
                                            container.batteryRepository.isServiceRunning.value
                                        )
                                        VoltLogTileService.requestRefresh(appCtx)
                                        container.applicationScope.launch {
                                            VoltLogGlanceWidget.updateIfPlaced(appCtx)
                                        }
                                    }
                                },
                                label = { Text(stringResource(resId)) }
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.setting_theme_mode),
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = {
                                    scope.launch { container.settingsRepository.setThemeMode(mode) }
                                },
                                label = { Text(themeModeLabel(mode)) }
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.setting_temperature_unit),
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TemperatureUnit.entries.forEach { unit ->
                            FilterChip(
                                selected = settings.temperatureUnit == unit,
                                onClick = {
                                    val appCtx = context.applicationContext
                                    scope.launch {
                                        container.settingsRepository.setTemperatureUnit(unit)
                                        VoltLogTileService.requestRefresh(appCtx)
                                        container.applicationScope.launch {
                                            VoltLogGlanceWidget.updateIfPlaced(appCtx)
                                        }
                                    }
                                },
                                label = { Text(temperatureUnitLabel(unit)) }
                            )
                        }
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            KeyValueRow(
                                label = stringResource(R.string.diag_device),
                                value = FormatUtils.formatDeviceName(Build.MANUFACTURER, Build.MODEL)
                            )
                            KeyValueRow(
                                label = stringResource(R.string.setting_design_capacity),
                                value = "${settings.designCapacityMah} mAh"
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.setting_dual_cell_mode),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        text = stringResource(R.string.setting_dual_cell_desc),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Switch(
                                    checked = settings.dualCellMode,
                                    onCheckedChange = { enabled ->
                                        scope.launch { container.settingsRepository.setDualCellMode(enabled) }
                                    }
                                )
                            }
                        }
                    }
                }

                2 -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = semantic.full,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = stringResource(R.string.onboarding_step2_title),
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                    Text(
                        text = stringResource(R.string.onboarding_step2_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (hasNotifPerm) {
                                StatusPillBadge(
                                    text = stringResource(R.string.onboarding_notif_granted),
                                    color = semantic.charging
                                )
                            } else {
                                FilledTonalButton(
                                    onClick = {
                                        val status = BatteryMonitorService.checkAlertDeliveryStatus(context)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                            status == BatteryMonitorService.AlertDeliveryStatus.PERMISSION_DENIED
                                        ) {
                                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        } else {
                                            OemBatteryGuide.openAppNotificationSettings(
                                                context,
                                                channelId = if (status == BatteryMonitorService.AlertDeliveryStatus.ALERT_CHANNEL_BLOCKED) {
                                                    BatteryMonitorService.ALERT_CHANNEL_ID
                                                } else {
                                                    null
                                                }
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(stringResource(R.string.onboarding_grant_notif))
                                }
                            }

                            if (isUnrestricted) {
                                StatusPillBadge(
                                    text = stringResource(R.string.onboarding_battery_unrestricted),
                                    color = semantic.charging
                                )
                            } else {
                                OutlinedButton(
                                    onClick = { OemBatteryGuide.openAppBatterySettings(context) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(stringResource(R.string.banner_battery_opt_title))
                                }
                                Text(
                                    text = stringResource(OemBatteryGuide.guidanceStringRes()),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                else -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BatteryChargingFull,
                            contentDescription = null,
                            tint = semantic.charging,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = stringResource(R.string.onboarding_step3_title),
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                    Text(
                        text = stringResource(R.string.onboarding_step3_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.onboarding_enable_80_alarm),
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Text(
                                    text = stringResource(R.string.health_80_tip),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = enable80Alarm,
                                onCheckedChange = {
                                    enable80Alarm = it
                                    alarmToggledByUser = true
                                }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (step > 1) {
                    OutlinedButton(
                        onClick = { step-- },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.onboarding_back))
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                if (step < 3) {
                    Button(
                        onClick = { step++ },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.onboarding_next))
                    }
                } else {
                    Button(
                        onClick = { completeStep3(startMonitoringNow = true) },
                        modifier = Modifier.weight(1.4f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.onboarding_start_and_finish))
                    }
                }
            }

            if (step == 3) {
                TextButton(
                    onClick = { completeStep3(startMonitoringNow = false) },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = semantic.tempAmber,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.onboarding_finish_later))
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

private fun checkNotificationPermission(context: Context): Boolean {
    return BatteryMonitorService.checkAlertDeliveryStatus(context) ==
        BatteryMonitorService.AlertDeliveryStatus.READY
}

private fun checkUnrestrictedBattery(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}
