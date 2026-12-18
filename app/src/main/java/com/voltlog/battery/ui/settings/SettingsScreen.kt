package com.voltlog.battery.ui.settings

import android.Manifest
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltlog.battery.BuildConfig
import com.voltlog.battery.R
import com.voltlog.battery.data.model.AppThemeMode
import com.voltlog.battery.data.model.BatteryChargingPolicy
import com.voltlog.battery.data.model.BatteryPartStatus
import com.voltlog.battery.data.model.CurrentSignMode
import com.voltlog.battery.data.model.CurrentUnitMode
import com.voltlog.battery.data.model.EnergyCurrency
import com.voltlog.battery.data.model.HudMetricMode
import com.voltlog.battery.data.model.HudSizeMode
import com.voltlog.battery.data.model.StatusIconMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.monitor.AutomationBroadcastEmitter
import com.voltlog.battery.monitor.BatteryMonitorService
import com.voltlog.battery.monitor.FloatingHudOverlay
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.KeyValueRow
import com.voltlog.battery.ui.components.SectionHeader
import com.voltlog.battery.ui.components.StatusPillBadge
import com.voltlog.battery.ui.components.chargingPolicyLabel
import com.voltlog.battery.ui.components.detectedPolarityLabel
import com.voltlog.battery.ui.components.healthStateLabel
import com.voltlog.battery.ui.components.hudMetricModeLabel
import com.voltlog.battery.ui.components.hudSizeModeLabel
import com.voltlog.battery.ui.components.partStatusLabel
import com.voltlog.battery.ui.components.temperatureUnitLabel
import com.voltlog.battery.ui.components.themeModeLabel
import com.voltlog.battery.ui.theme.LocalVoltLogColors
import com.voltlog.battery.util.AppLanguage
import com.voltlog.battery.util.AppLocaleManager
import com.voltlog.battery.util.OemBatteryGuide
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    modifier: Modifier = Modifier,
    onReplayOnboarding: () -> Unit = {}
) {
    val semantic = LocalVoltLogColors.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var selectedLanguage by remember {
        mutableStateOf(AppLocaleManager.getCurrentLanguage(context))
    }
    var canDrawOverlays by remember {
        mutableStateOf(FloatingHudOverlay.canDrawOverlays(context))
    }
    var pendingEnableHudAfterPermission by rememberSaveable { mutableStateOf(false) }
    var canPostLiveUpdates by remember {
        mutableStateOf(checkCanPostPromotedNotifications(context))
    }
    var alertDeliveryStatus by remember {
        mutableStateOf(BatteryMonitorService.checkAlertDeliveryStatus(context))
    }
    var pendingTestAlertAfterPermission by rememberSaveable { mutableStateOf(false) }
    var capacityInput by remember(state.settings.designCapacityMah) {
        mutableStateOf(state.settings.designCapacityMah.toString())
    }
    var priceInput by remember(state.settings.electricityPriceCentsPerKwh) {
        mutableStateOf(
            String.format(java.util.Locale.US, "%.2f", state.settings.electricityPricePerKwh)
        )
    }
    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    var showPrivacyDialog by rememberSaveable { mutableStateOf(false) }

    val successMsg = stringResource(R.string.export_success)
    val emptyMsg = stringResource(R.string.export_empty)
    val errorPrefix = stringResource(R.string.export_error)
    val importErrorPrefix = stringResource(R.string.import_error_prefix)
    val savedMsg = stringResource(R.string.setting_saved)
    val clearedMsg = stringResource(R.string.data_cleared)
    val copiedMsg = stringResource(R.string.copied_to_clipboard)
    val diagnosticsCopiedMsg = stringResource(R.string.about_diagnostics_copied)
    val testAlertSentMsg = stringResource(R.string.alert_test_sent)
    val testAlertBlockedMsg = stringResource(R.string.alert_test_blocked)
    val openSettingsLabel = stringResource(R.string.action_open_settings)
    val openLinkFailedMsg = stringResource(R.string.action_open_link_failed)

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importJsonBackup(context, uri)
        }
    }

    fun showBlockedAlertSnackbar(status: BatteryMonitorService.AlertDeliveryStatus) {
        coroutineScope.launch {
            val result = snackbarHostState.showSnackbar(
                message = testAlertBlockedMsg,
                actionLabel = openSettingsLabel
            )
            if (result == SnackbarResult.ActionPerformed) {
                OemBatteryGuide.openAppNotificationSettings(
                    context = context,
                    channelId = if (status == BatteryMonitorService.AlertDeliveryStatus.ALERT_CHANNEL_BLOCKED) {
                        BatteryMonitorService.ALERT_CHANNEL_ID
                    } else {
                        null
                    }
                )
            }
        }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        val updatedStatus = BatteryMonitorService.checkAlertDeliveryStatus(context)
        alertDeliveryStatus = updatedStatus
        val wasTesting = pendingTestAlertAfterPermission
        pendingTestAlertAfterPermission = false
        if (updatedStatus == BatteryMonitorService.AlertDeliveryStatus.READY) {
            if (wasTesting) {
                val sendResult = BatteryMonitorService.sendTestAlertNotification(context)
                alertDeliveryStatus = sendResult
                if (sendResult == BatteryMonitorService.AlertDeliveryStatus.READY) {
                    coroutineScope.launch { snackbarHostState.showSnackbar(testAlertSentMsg) }
                } else {
                    showBlockedAlertSnackbar(sendResult)
                }
            }
        } else {
            // Permission remained denied (including permanent Android 13+ "Don't ask again")
            // or OS/channel notifications are disabled — guide directly to System Settings.
            showBlockedAlertSnackbar(updatedStatus)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                selectedLanguage = AppLocaleManager.getCurrentLanguage(context)
                alertDeliveryStatus = BatteryMonitorService.checkAlertDeliveryStatus(context)
                val nowCanDraw = FloatingHudOverlay.canDrawOverlays(context)
                canDrawOverlays = nowCanDraw
                if (pendingEnableHudAfterPermission && nowCanDraw) {
                    pendingEnableHudAfterPermission = false
                    viewModel.setFloatingHudEnabled(context, true)
                } else if (!nowCanDraw) {
                    pendingEnableHudAfterPermission = false
                }
                canPostLiveUpdates = checkCanPostPromotedNotifications(context)
                viewModel.refreshDiagnostics()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshDiagnostics()
    }

    LaunchedEffect(Unit) {
        viewModel.exportEvents.collect { event ->
            when (event) {
                is ExportEvent.ShareFile -> {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = event.mimeType
                        putExtra(Intent.EXTRA_STREAM, event.uri)
                        putExtra(Intent.EXTRA_SUBJECT, event.fileName)
                        // Required on Android 14/15/16 so Sharesheet & receiving apps receive URI read permission
                        clipData = ClipData.newUri(context.contentResolver, event.fileName, event.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(shareIntent, event.fileName).apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching {
                        context.startActivity(chooser)
                    }.onSuccess {
                        snackbarHostState.showSnackbar(successMsg)
                    }.onFailure { err ->
                        snackbarHostState.showSnackbar("$errorPrefix: ${err.message}")
                    }
                }

                ExportEvent.EmptyData -> {
                    snackbarHostState.showSnackbar(emptyMsg)
                }

                is ExportEvent.Error -> {
                    snackbarHostState.showSnackbar("$errorPrefix: ${event.message}")
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.importEvents.collect { event ->
            when (event) {
                is ImportEvent.Success -> {
                    val r = event.result
                    val skipped = r.skippedDuplicateSessions + r.skippedDuplicateSamples + r.skippedDuplicateBenchmarks
                    val res = context.resources
                    val sessionsStr = res.getQuantityString(R.plurals.import_sessions_count, r.importedSessions, r.importedSessions)
                    val samplesStr = res.getQuantityString(R.plurals.import_samples_count, r.importedSamples, r.importedSamples)
                    val benchmarksStr = res.getQuantityString(R.plurals.import_benchmarks_count, r.importedBenchmarks, r.importedBenchmarks)
                    val skippedStr = res.getQuantityString(R.plurals.import_skipped_count, skipped, skipped)
                    snackbarHostState.showSnackbar(
                        context.getString(
                            R.string.import_success_summary,
                            sessionsStr,
                            samplesStr,
                            benchmarksStr,
                            skippedStr
                        )
                    )
                }
                is ImportEvent.Error -> {
                    snackbarHostState.showSnackbar("$importErrorPrefix: ${event.message}")
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(text = stringResource(R.string.dialog_clear_title)) },
            text = { Text(text = stringResource(R.string.dialog_clear_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearAllData()
                        showClearDialog = false
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar(clearedMsg)
                        }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = semantic.discharging
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(text = stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.VerifiedUser,
                    contentDescription = null,
                    tint = semantic.charging
                )
            },
            title = { Text(text = stringResource(R.string.about_privacy_title)) },
            text = {
                Text(
                    text = stringResource(R.string.about_privacy_body),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(onClick = { showPrivacyDialog = false }) {
                    Text(text = stringResource(R.string.action_dismiss))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showPrivacyDialog = false
                        if (!OemBatteryGuide.openExternalUrl(context, OemBatteryGuide.PRIVACY_POLICY_URL)) {
                            coroutineScope.launch { snackbarHostState.showSnackbar(openLinkFailedMsg) }
                        }
                    }
                ) {
                    Text(text = stringResource(R.string.about_privacy_web))
                }
            }
        )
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
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 0. Language selector
            item {
                SectionHeader(title = stringResource(R.string.section_language))
                SettingsCard {
                    Text(
                        text = stringResource(R.string.setting_app_language),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val languages = listOf(
                            AppLanguage.SYSTEM to R.string.language_system,
                            AppLanguage.ENGLISH to R.string.language_english,
                            AppLanguage.LATVIAN to R.string.language_latvian
                        )
                        languages.forEach { (language, resId) ->
                            FilterChip(
                                selected = selectedLanguage == language,
                                onClick = {
                                    if (selectedLanguage != language) {
                                        selectedLanguage = language
                                        AppLocaleManager.setLanguage(context, language)
                                        viewModel.onLanguageChanged(context)
                                    }
                                },
                                label = { Text(text = stringResource(resId)) }
                            )
                        }
                    }
                }
            }

            // 0b. Appearance, Theme & Temperature Unit
            item {
                SectionHeader(title = stringResource(R.string.section_appearance))
                SettingsCard {
                    Text(
                        text = stringResource(R.string.setting_theme_mode),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = state.settings.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                label = { Text(text = themeModeLabel(mode)) }
                            )
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    Text(
                        text = stringResource(R.string.setting_temperature_unit),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TemperatureUnit.entries.forEach { unit ->
                            FilterChip(
                                selected = state.settings.temperatureUnit == unit,
                                onClick = { viewModel.setTemperatureUnit(context, unit) },
                                label = { Text(text = temperatureUnitLabel(unit)) }
                            )
                        }
                    }
                }
            }

            // 1. Smart Alerts & Protection (Phase 1A + v2.2 Quiet Hours & Slow/Full Alerts)
            item {
                val anyAlertEnabled = state.settings.chargeAlarmEnabled ||
                    state.settings.lowBatteryAlarmEnabled ||
                    state.settings.highTempAlarmEnabled ||
                    state.settings.coldChargeWarningEnabled ||
                    state.settings.thermalThrottleAlertEnabled ||
                    state.settings.fullChargeAlertEnabled ||
                    state.settings.slowChargerAlertEnabled ||
                    state.settings.lithiumPlatingAlertEnabled ||
                    state.settings.trickleSoakAlertEnabled ||
                    state.settings.rapidHeatingAlertEnabled
                val tempUnit = state.settings.temperatureUnit

                SectionHeader(title = stringResource(R.string.section_alerts))
                SettingsCard {
                    if (anyAlertEnabled && alertDeliveryStatus == BatteryMonitorService.AlertDeliveryStatus.PERMISSION_DENIED) {
                        AlertPrereqCallout(
                            title = stringResource(R.string.alert_prereq_notif_title),
                            description = stringResource(R.string.alert_prereq_notif_desc),
                            actionLabel = stringResource(R.string.onboarding_grant_notif),
                            accentColor = semantic.tempAmber,
                            onAction = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    OemBatteryGuide.openAppNotificationSettings(context)
                                }
                            }
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    } else if (anyAlertEnabled && alertDeliveryStatus == BatteryMonitorService.AlertDeliveryStatus.NOTIFICATIONS_DISABLED) {
                        AlertPrereqCallout(
                            title = stringResource(R.string.alert_prereq_notif_title),
                            description = stringResource(R.string.alert_prereq_notif_desc),
                            actionLabel = stringResource(R.string.action_open_settings),
                            accentColor = semantic.tempAmber,
                            onAction = { OemBatteryGuide.openAppNotificationSettings(context) }
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    } else if (anyAlertEnabled && alertDeliveryStatus == BatteryMonitorService.AlertDeliveryStatus.ALERT_CHANNEL_BLOCKED) {
                        AlertPrereqCallout(
                            title = stringResource(R.string.alert_prereq_channel_title),
                            description = stringResource(R.string.alert_prereq_channel_desc),
                            actionLabel = stringResource(R.string.action_open_settings),
                            accentColor = semantic.tempAmber,
                            onAction = {
                                OemBatteryGuide.openAppNotificationSettings(
                                    context = context,
                                    channelId = BatteryMonitorService.ALERT_CHANNEL_ID
                                )
                            }
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    } else if (anyAlertEnabled && !state.isServiceRunning) {
                        AlertPrereqCallout(
                            title = stringResource(R.string.alert_prereq_service_title),
                            description = stringResource(R.string.alert_prereq_service_desc),
                            actionLabel = stringResource(R.string.action_start),
                            accentColor = semantic.tempAmber,
                            onAction = { BatteryMonitorService.start(context) }
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    AlertSwitchRow(
                        title = stringResource(R.string.setting_charge_alarm),
                        subtitle = stringResource(R.string.setting_charge_alarm_desc),
                        checked = state.settings.chargeAlarmEnabled,
                        onCheckedChange = { viewModel.setChargeAlarmEnabled(it) }
                    )
                    if (state.settings.chargeAlarmEnabled) {
                        Spacer(modifier = Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(75, 80, 85, 90, 95).forEach { pct ->
                                FilterChip(
                                    selected = state.settings.chargeTargetPercent == pct,
                                    onClick = { viewModel.setChargeTargetPercent(pct) },
                                    label = { Text("$pct%") }
                                )
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    AlertSwitchRow(
                        title = stringResource(R.string.setting_low_battery_alarm),
                        subtitle = null,
                        checked = state.settings.lowBatteryAlarmEnabled,
                        onCheckedChange = { viewModel.setLowBatteryAlarmEnabled(it) }
                    )
                    if (state.settings.lowBatteryAlarmEnabled) {
                        Spacer(modifier = Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(10, 15, 20, 25).forEach { pct ->
                                FilterChip(
                                    selected = state.settings.lowBatteryPercent == pct,
                                    onClick = { viewModel.setLowBatteryPercent(pct) },
                                    label = { Text("$pct%") }
                                )
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    AlertSwitchRow(
                        title = stringResource(R.string.setting_high_temp_alarm),
                        subtitle = null,
                        checked = state.settings.highTempAlarmEnabled,
                        onCheckedChange = { viewModel.setHighTempAlarmEnabled(it) }
                    )
                    if (state.settings.highTempAlarmEnabled) {
                        Spacer(modifier = Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(38, 40, 42, 45).forEach { tempC ->
                                FilterChip(
                                    selected = state.settings.highTempCelsius == tempC,
                                    onClick = { viewModel.setHighTempCelsius(tempC) },
                                    label = { Text(FormatUtils.formatTempThreshold(tempC, tempUnit)) }
                                )
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    AlertSwitchRow(
                        title = stringResource(
                            R.string.setting_cold_charge_warning,
                            FormatUtils.formatTempThreshold(5, tempUnit)
                        ),
                        subtitle = stringResource(R.string.setting_cold_charge_desc),
                        checked = state.settings.coldChargeWarningEnabled,
                        onCheckedChange = { viewModel.setColdChargeWarningEnabled(it) }
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    AlertSwitchRow(
                        title = stringResource(R.string.setting_thermal_throttle_alert),
                        subtitle = stringResource(R.string.setting_thermal_throttle_desc),
                        checked = state.settings.thermalThrottleAlertEnabled,
                        onCheckedChange = { viewModel.setThermalThrottleAlertEnabled(it) }
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    AlertSwitchRow(
                        title = stringResource(R.string.setting_full_charge_alert),
                        subtitle = stringResource(R.string.setting_full_charge_alert_desc),
                        checked = state.settings.fullChargeAlertEnabled,
                        onCheckedChange = { viewModel.setFullChargeAlertEnabled(it) }
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    AlertSwitchRow(
                        title = stringResource(R.string.setting_slow_charger_alert),
                        subtitle = stringResource(R.string.setting_slow_charger_alert_desc),
                        checked = state.settings.slowChargerAlertEnabled,
                        onCheckedChange = { viewModel.setSlowChargerAlertEnabled(it) }
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    AlertSwitchRow(
                        title = stringResource(R.string.setting_lithium_plating_alert),
                        subtitle = stringResource(
                            R.string.setting_lithium_plating_desc,
                            FormatUtils.formatTempThreshold(12, tempUnit)
                        ),
                        checked = state.settings.lithiumPlatingAlertEnabled,
                        onCheckedChange = { viewModel.setLithiumPlatingAlertEnabled(it) }
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    AlertSwitchRow(
                        title = stringResource(R.string.setting_trickle_soak_alert),
                        subtitle = stringResource(R.string.setting_trickle_soak_desc),
                        checked = state.settings.trickleSoakAlertEnabled,
                        onCheckedChange = { viewModel.setTrickleSoakAlertEnabled(it) }
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    AlertSwitchRow(
                        title = stringResource(R.string.setting_rapid_heating_alert),
                        subtitle = stringResource(
                            R.string.setting_rapid_heating_desc,
                            FormatUtils.formatSignedTempDelta(3.0, tempUnit).removePrefix("+")
                        ),
                        checked = state.settings.rapidHeatingAlertEnabled,
                        onCheckedChange = { viewModel.setRapidHeatingAlertEnabled(it) }
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    AlertSwitchRow(
                        title = stringResource(R.string.setting_unstable_charger_alert),
                        subtitle = stringResource(R.string.setting_unstable_charger_desc),
                        checked = state.settings.unstableChargerAlertEnabled,
                        onCheckedChange = { viewModel.setUnstableChargerAlertEnabled(it) }
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    AlertSwitchRow(
                        title = stringResource(R.string.setting_usb_security_alert),
                        subtitle = stringResource(R.string.setting_usb_security_desc),
                        checked = state.settings.usbSecurityAlertEnabled,
                        onCheckedChange = { viewModel.setUsbSecurityAlertEnabled(it) }
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    AlertSwitchRow(
                        title = stringResource(R.string.setting_deep_discharge_alert),
                        subtitle = stringResource(R.string.setting_deep_discharge_desc),
                        checked = state.settings.deepDischargeAlertEnabled,
                        onCheckedChange = { viewModel.setDeepDischargeAlertEnabled(it) }
                    )

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    AlertSwitchRow(
                        title = stringResource(R.string.setting_quiet_hours),
                        subtitle = stringResource(R.string.setting_quiet_hours_desc),
                        checked = state.settings.quietHoursEnabled,
                        onCheckedChange = { viewModel.setQuietHoursEnabled(it) }
                    )
                    if (state.settings.quietHoursEnabled) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.setting_quiet_hours_start),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(21, 22, 23, 0).forEach { h ->
                                FilterChip(
                                    selected = state.settings.quietHoursStartHour == h,
                                    onClick = { viewModel.setQuietHoursStartHour(h) },
                                    label = { Text(String.format(java.util.Locale.US, "%02d:00", h)) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.setting_quiet_hours_end),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(6, 7, 8, 9).forEach { h ->
                                FilterChip(
                                    selected = state.settings.quietHoursEndHour == h,
                                    onClick = { viewModel.setQuietHoursEndHour(h) },
                                    label = { Text(String.format(java.util.Locale.US, "%02d:00", h)) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        AlertSwitchRow(
                            title = stringResource(R.string.setting_quiet_hours_bypass_temp),
                            subtitle = stringResource(R.string.setting_quiet_hours_bypass_temp_desc),
                            checked = state.settings.quietHoursBypassCriticalTemp,
                            onCheckedChange = { viewModel.setQuietHoursBypassCriticalTemp(it) }
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            val currentStatus = BatteryMonitorService.checkAlertDeliveryStatus(context)
                            alertDeliveryStatus = currentStatus
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                currentStatus == BatteryMonitorService.AlertDeliveryStatus.PERMISSION_DENIED
                            ) {
                                pendingTestAlertAfterPermission = true
                                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                val sendResult = BatteryMonitorService.sendTestAlertNotification(context)
                                alertDeliveryStatus = sendResult
                                if (sendResult == BatteryMonitorService.AlertDeliveryStatus.READY) {
                                    coroutineScope.launch { snackbarHostState.showSnackbar(testAlertSentMsg) }
                                } else {
                                    showBlockedAlertSnackbar(sendResult)
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.alert_test_button))
                    }
                }
            }

            // 2. Dynamic Status Bar Icon (Phase 2E)
            item {
                val tempSym = if (state.settings.temperatureUnit == TemperatureUnit.FAHRENHEIT) "°F" else "°C"
                SectionHeader(title = stringResource(R.string.section_status_bar))
                SettingsCard {
                    Text(
                        text = stringResource(R.string.setting_status_icon_mode),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val iconModes = listOf(
                            StatusIconMode.BATTERY to stringResource(R.string.status_icon_battery),
                            StatusIconMode.CURRENT_MA to stringResource(R.string.status_icon_current),
                            StatusIconMode.POWER_W to stringResource(R.string.status_icon_power),
                            StatusIconMode.TEMPERATURE_C to stringResource(R.string.status_icon_temp, tempSym)
                        )
                        iconModes.forEach { (mode, label) ->
                            FilterChip(
                                selected = state.settings.statusIconMode == mode,
                                onClick = { viewModel.setStatusIconMode(mode) },
                                label = { Text(text = label) }
                            )
                        }
                    }

                    if (Build.VERSION.SDK_INT >= 36) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 10.dp),
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                        )
                        AlertSwitchRow(
                            title = stringResource(R.string.setting_live_charging_updates),
                            subtitle = stringResource(R.string.setting_live_charging_desc),
                            checked = state.settings.liveChargingUpdatesEnabled,
                            onCheckedChange = { viewModel.setLiveChargingUpdatesEnabled(it) }
                        )
                        if (state.settings.liveChargingUpdatesEnabled && !canPostLiveUpdates) {
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = { openPromotedNotificationSettings(context) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(text = stringResource(R.string.setting_live_charging_promo_settings))
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )
                    AlertSwitchRow(
                        title = stringResource(R.string.setting_floating_hud),
                        subtitle = stringResource(R.string.setting_floating_hud_desc, tempSym),
                        checked = state.settings.floatingHudEnabled && canDrawOverlays,
                        onCheckedChange = { enabled ->
                            if (enabled && !FloatingHudOverlay.canDrawOverlays(context)) {
                                pendingEnableHudAfterPermission = true
                                openOverlayPermissionSettings(context)
                            } else {
                                pendingEnableHudAfterPermission = false
                                viewModel.setFloatingHudEnabled(context, enabled)
                            }
                        }
                    )
                    if (!canDrawOverlays) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = {
                                pendingEnableHudAfterPermission = true
                                openOverlayPermissionSettings(context)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(text = stringResource(R.string.setting_floating_hud_permission))
                        }
                    } else if (state.settings.floatingHudEnabled) {
                        Spacer(modifier = Modifier.height(8.dp))
                        AlertSwitchRow(
                            title = stringResource(R.string.setting_floating_hud_passthrough),
                            subtitle = stringResource(R.string.setting_floating_hud_passthrough_desc),
                            checked = state.settings.floatingHudPassThrough,
                            onCheckedChange = { viewModel.setFloatingHudPassThrough(it) }
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.setting_hud_metric_mode),
                            style = MaterialTheme.typography.labelLarge
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            HudMetricMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = state.settings.floatingHudMetricMode == mode,
                                    onClick = { viewModel.setFloatingHudMetricMode(mode) },
                                    label = { Text(hudMetricModeLabel(mode)) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.setting_hud_size_mode),
                            style = MaterialTheme.typography.labelLarge
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            HudSizeMode.entries.forEach { size ->
                                FilterChip(
                                    selected = state.settings.floatingHudSizeMode == size,
                                    onClick = { viewModel.setFloatingHudSizeMode(size) },
                                    label = { Text(hudSizeModeLabel(size)) }
                                )
                            }
                        }
                    }
                }
            }

            // 3. Export section
            item {
                SectionHeader(title = stringResource(R.string.section_export))
                SettingsCard {
                    Text(
                        text = stringResource(R.string.export_share_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (state.isExporting || state.isImporting) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = stringResource(
                                    if (state.isImporting) R.string.import_in_progress else R.string.export_in_progress
                                ),
                                style = MaterialTheme.typography.labelLarge,
                                color = semantic.charging
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = { viewModel.export(context, ExportType.SAMPLES_CSV) },
                        enabled = !state.isExporting && !state.isImporting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.export_samples_csv))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    FilledTonalButton(
                        onClick = { viewModel.export(context, ExportType.SESSIONS_CSV) },
                        enabled = !state.isExporting && !state.isImporting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.export_sessions_csv))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    FilledTonalButton(
                        onClick = { viewModel.export(context, ExportType.BENCHMARKS_CSV) },
                        enabled = !state.isExporting && !state.isImporting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.benchmark_export_csv))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { viewModel.export(context, ExportType.JSON_ARCHIVE) },
                        enabled = !state.isExporting && !state.isImporting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.export_json))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
                        enabled = !state.isExporting && !state.isImporting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.UploadFile,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(
                                if (state.isImporting) R.string.import_in_progress else R.string.import_json_button
                            )
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    AlertSwitchRow(
                        title = stringResource(R.string.setting_redact_device_reports),
                        subtitle = stringResource(R.string.setting_redact_device_reports_desc),
                        checked = state.settings.redactDeviceInReports,
                        onCheckedChange = { viewModel.setRedactDeviceInReports(it) }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FilledTonalButton(
                        onClick = { viewModel.exportDiagnosticReport(context) },
                        enabled = !state.isExporting && !state.isImporting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.export_diagnostic_report))
                    }
                }
            }

            // 3b. Energy Tariff & Longevity Goal (v2.2) + Offline Automation (v3.0)
            item {
                val automationTestSentMsg = stringResource(R.string.automation_test_sent)
                SectionHeader(title = stringResource(R.string.section_automation))
                SettingsCard {
                    AlertSwitchRow(
                        title = stringResource(R.string.setting_automation_broadcasts),
                        subtitle = stringResource(R.string.setting_automation_broadcasts_desc),
                        checked = state.settings.automationBroadcastsEnabled,
                        onCheckedChange = { viewModel.setAutomationBroadcastsEnabled(it) }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(
                                    ClipData.newPlainText(
                                        "VoltLog Automation",
                                        AutomationBroadcastEmitter.formatIntentReference()
                                    )
                                )
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar(copiedMsg)
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = stringResource(R.string.automation_copy_spec))
                        }
                        FilledTonalButton(
                            onClick = {
                                viewModel.sendTestAutomationBroadcast(context)
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar(automationTestSentMsg)
                                }
                            }
                        ) {
                            Text(text = stringResource(R.string.automation_test_button))
                        }
                    }
                }
            }

            item {
                SectionHeader(title = stringResource(R.string.section_energy_longevity_prefs))
                SettingsCard {
                    Text(
                        text = stringResource(R.string.setting_currency),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        EnergyCurrency.entries.forEach { cur ->
                            FilterChip(
                                selected = state.settings.energyCurrency == cur,
                                onClick = { viewModel.setEnergyCurrency(cur) },
                                label = { Text("${cur.symbol} ${cur.code}") }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.setting_electricity_price),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = priceInput,
                            onValueChange = { input ->
                                priceInput = input.filter { it.isDigit() || it == '.' || it == ',' }.take(6)
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                            prefix = { Text(state.settings.energyCurrency.symbol) },
                            suffix = { Text("/kWh") }
                        )
                        FilledTonalButton(
                            onClick = {
                                val parsed = priceInput.replace(',', '.').toDoubleOrNull()
                                if (parsed != null && parsed.isFinite()) {
                                    val cents = kotlin.math.round(parsed * 100.0).toInt().coerceIn(1, 500)
                                    priceInput = String.format(java.util.Locale.US, "%.2f", cents / 100.0)
                                    viewModel.setElectricityPriceCentsPerKwh(cents)
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(savedMsg)
                                    }
                                }
                            }
                        ) {
                            Text(text = stringResource(R.string.action_save))
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    Text(
                        text = stringResource(R.string.setting_longevity_goal),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(75, 80, 85, 90).forEach { goal ->
                            FilterChip(
                                selected = state.settings.longevityGoalPercent == goal,
                                onClick = { viewModel.setLongevityGoalPercent(goal) },
                                label = { Text("$goal%") }
                            )
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    Text(
                        text = stringResource(R.string.setting_daily_budget_bedtime),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(21, 22, 23).forEach { hr ->
                            FilterChip(
                                selected = state.settings.dailyBudgetTargetHour == hr,
                                onClick = { viewModel.setDailyBudgetTargetHour(hr) },
                                label = { Text(String.format(java.util.Locale.US, "%02d:00", hr)) }
                            )
                        }
                    }
                }
            }

            // 4. Sensor calibration
            item {
                SectionHeader(title = stringResource(R.string.section_calibration))
                SettingsCard {
                    Text(
                        text = stringResource(R.string.setting_sign_mode),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val signModes = listOf(
                            CurrentSignMode.AUTO to R.string.sign_auto,
                            CurrentSignMode.STANDARD to R.string.sign_standard,
                            CurrentSignMode.INVERTED to R.string.sign_inverted
                        )
                        signModes.forEach { (mode, resId) ->
                            FilterChip(
                                selected = state.settings.signMode == mode,
                                onClick = { viewModel.setSignMode(mode) },
                                label = { Text(text = stringResource(resId)) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.setting_unit_mode),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val unitModes = listOf(
                            CurrentUnitMode.MICROAMPS to R.string.unit_microamps,
                            CurrentUnitMode.MILLIAMPS to R.string.unit_milliamps
                        )
                        unitModes.forEach { (mode, resId) ->
                            FilterChip(
                                selected = state.settings.unitMode == mode,
                                onClick = { viewModel.setUnitMode(mode) },
                                label = { Text(text = stringResource(resId)) }
                            )
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 10.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )
                    AlertSwitchRow(
                        title = stringResource(R.string.setting_dual_cell_mode),
                        subtitle = stringResource(R.string.setting_dual_cell_desc),
                        checked = state.settings.dualCellMode,
                        onCheckedChange = { viewModel.setDualCellMode(it) }
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.setting_design_capacity),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = capacityInput,
                            onValueChange = { input ->
                                capacityInput = input.filter { it.isDigit() }.take(5)
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            suffix = { Text("mAh") }
                        )
                        FilledTonalButton(
                            onClick = {
                                val parsed = capacityInput.toIntOrNull()
                                if (parsed != null) {
                                    val clamped = parsed.coerceIn(500, 25_000)
                                    capacityInput = clamped.toString()
                                    viewModel.setDesignCapacityMah(clamped)
                                    coroutineScope.launch {
                                        snackbarHostState.showSnackbar(savedMsg)
                                    }
                                }
                            }
                        ) {
                            Text(text = stringResource(R.string.action_save))
                        }
                    }
                }
            }

            // 5. Logging preferences
            item {
                SectionHeader(title = stringResource(R.string.section_logging))
                SettingsCard {
                    Text(
                        text = stringResource(R.string.setting_interval),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(2, 5, 10, 30, 60).forEach { sec ->
                            FilterChip(
                                selected = state.settings.samplingIntervalSeconds == sec,
                                onClick = { viewModel.setSamplingIntervalSeconds(sec) },
                                label = { Text(text = pluralStringResource(R.plurals.interval_seconds, sec, sec)) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.setting_retention),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(7, 14, 30, 90).forEach { days ->
                            FilterChip(
                                selected = state.settings.retentionDays == days,
                                onClick = { viewModel.setRetentionDays(days) },
                                label = { Text(text = pluralStringResource(R.plurals.retention_days, days, days)) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.setting_sot_reset_threshold),
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = stringResource(R.string.setting_sot_reset_desc),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val anyLabel = stringResource(R.string.sot_threshold_any_charge)
                        listOf(70, 80, 85, 90, 95, 0).forEach { threshold ->
                            FilterChip(
                                selected = state.settings.sotResetThresholdPercent == threshold,
                                onClick = { viewModel.setSotResetThresholdPercent(threshold) },
                                label = {
                                    Text(text = if (threshold == 0) anyLabel else "$threshold%")
                                }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { OemBatteryGuide.openAppBatterySettings(context) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(text = stringResource(R.string.banner_battery_opt_title))
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(OemBatteryGuide.guidanceStringRes()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onReplayOnboarding,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(text = stringResource(R.string.setting_replay_onboarding))
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    FilledTonalButton(
                        onClick = { showClearDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = semantic.discharging.copy(alpha = 0.16f),
                            contentColor = semantic.discharging
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.setting_clear_data))
                    }
                }
            }

            // 6. Device diagnostics + Optional ADB HAL Health (Phase 3H)
            item {
                SectionHeader(
                    title = stringResource(R.string.section_diagnostics),
                    trailing = {
                        IconButton(onClick = { viewModel.refreshDiagnostics() }) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.action_refresh)
                            )
                        }
                    }
                )
                SettingsCard {
                    KeyValueRow(
                        label = stringResource(R.string.diag_device),
                        value = FormatUtils.formatDeviceName(Build.MANUFACTURER, Build.MODEL)
                    )
                    KeyValueRow(
                        label = stringResource(R.string.diag_android),
                        value = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
                    )
                    val liveReading = state.liveReading
                    val liveHealthLabel = if (liveReading != null) {
                        healthStateLabel(liveReading.health)
                    } else {
                        "—"
                    }
                    KeyValueRow(
                        label = stringResource(R.string.metric_health),
                        value = liveHealthLabel
                    )
                    KeyValueRow(
                        label = stringResource(R.string.diag_detected_polarity),
                        value = detectedPolarityLabel(state.settings.detectedPolarity)
                    )
                    KeyValueRow(
                        label = stringResource(R.string.diag_raw_current),
                        value = state.liveReading?.rawCurrentNow?.toString() ?: "—"
                    )
                    val counterVal = state.liveReading?.let { live ->
                        val raw = live.rawChargeCounterUah ?: live.chargeCounterUah
                        when {
                            raw == null -> "—"
                            state.settings.dualCellMode && live.chargeCounterUah != null ->
                                "$raw μAh (×2 → ${live.chargeCounterUah})"
                            else -> "$raw μAh"
                        }
                    } ?: "—"
                    KeyValueRow(
                        label = stringResource(R.string.diag_raw_counter),
                        value = counterVal
                    )
                    KeyValueRow(
                        label = stringResource(R.string.diag_db_stats),
                        value = "${state.sampleCount} / ${state.sessionCount}"
                    )

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 10.dp),
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                        )
                        Text(
                            text = stringResource(R.string.diag_adb_section),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        val priv = state.privilegedBatteryInfo
                        if (priv.hasBatteryStatsPermission || priv.stateOfHealthPercent != null) {
                            KeyValueRow(
                                label = stringResource(R.string.diag_soh),
                                value = priv.stateOfHealthPercent?.let { "$it%" } ?: "—",
                                valueColor = semantic.charging
                            )
                        }
                        if (priv.chargingPolicy != BatteryChargingPolicy.UNKNOWN) {
                            KeyValueRow(
                                label = stringResource(R.string.diag_charging_policy),
                                value = chargingPolicyLabel(priv.chargingPolicy),
                                valueColor = semantic.full
                            )
                        }
                        if (priv.partStatus != BatteryPartStatus.UNKNOWN) {
                            KeyValueRow(
                                label = stringResource(R.string.diag_part_status),
                                value = partStatusLabel(priv.partStatus),
                                valueColor = if (priv.partStatus == BatteryPartStatus.ORIGINAL) semantic.charging else semantic.tempAmber
                            )
                        }
                        if (priv.hasBatteryStatsPermission) {
                            KeyValueRow(
                                label = stringResource(R.string.diag_mfg_date),
                                value = priv.manufacturingDateMs?.let { FormatUtils.formatDateOnly(it) } ?: "—"
                            )
                            KeyValueRow(
                                label = stringResource(R.string.diag_first_usage),
                                value = priv.firstUsageDateMs?.let { FormatUtils.formatDateOnly(it) } ?: "—"
                            )
                        } else {
                            val adbCmd = "adb shell pm grant ${context.packageName} android.permission.BATTERY_STATS"
                            Text(
                                text = stringResource(R.string.diag_adb_hint),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = adbCmd,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        clipboard?.setPrimaryClip(ClipData.newPlainText("VoltLog ADB", adbCmd))
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar(copiedMsg)
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = stringResource(R.string.action_copy),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            val summary = OemBatteryGuide.buildDiagnosticsSummary(
                                settings = state.settings,
                                reading = state.liveReading,
                                sampleCount = state.sampleCount,
                                sessionCount = state.sessionCount
                            )
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("VoltLog Diagnostics", summary))
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar(diagnosticsCopiedMsg)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.about_copy_diagnostics))
                    }
                }
            }

            // 7. About, Privacy & Support
            item {
                SectionHeader(title = stringResource(R.string.section_about))
                SettingsCard {
                    Text(
                        text = stringResource(
                            R.string.about_version_format,
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    StatusPillBadge(
                        text = stringResource(R.string.about_offline_badge),
                        color = semantic.charging
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    FilledTonalButton(
                        onClick = {
                            val hubIntent = Intent("com.loghub.suite.ACTION_CHECK_UPDATES").apply {
                                putExtra("extra_package_id", context.packageName)
                                putExtra("extra_auto_check", true)
                            }
                            val launched = runCatching {
                                if (hubIntent.resolveActivity(context.packageManager) != null) {
                                    context.startActivity(hubIntent)
                                    true
                                } else {
                                    false
                                }
                            }.getOrDefault(false)
                            if (!launched && !OemBatteryGuide.openExternalUrl(context, "https://github.com/viktors1982/LogHub/releases")) {
                                coroutineScope.launch { snackbarHostState.showSnackbar(openLinkFailedMsg) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.about_check_updates_loghub))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { showPrivacyDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Policy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.about_privacy_button))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    FilledTonalButton(
                        onClick = {
                            if (!OemBatteryGuide.openPlayStoreListing(context)) {
                                coroutineScope.launch { snackbarHostState.showSnackbar(openLinkFailedMsg) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.about_rate_play))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            if (!OemBatteryGuide.openExternalUrl(context, OemBatteryGuide.FEEDBACK_ISSUES_URL)) {
                                coroutineScope.launch { snackbarHostState.showSnackbar(openLinkFailedMsg) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BugReport,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = stringResource(R.string.about_send_feedback))
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertPrereqCallout(
    title: String,
    description: String,
    actionLabel: String,
    accentColor: androidx.compose.ui.graphics.Color,
    onAction: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = accentColor.copy(alpha = 0.14f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = description,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                FilledTonalButton(onClick = onAction) {
                    Text(text = actionLabel)
                }
            }
        }
    }
}

@Composable
private fun AlertSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            content()
        }
    }
}

private fun openOverlayPermissionSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        "package:${context.packageName}".toUri()
    )
    runCatching { context.startActivity(intent) }
}

private fun checkCanPostPromotedNotifications(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 36) return true
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        ?: return false
    return runCatching { nm.canPostPromotedNotifications() }.getOrDefault(false)
}

private fun openPromotedNotificationSettings(context: Context) {
    if (Build.VERSION.SDK_INT < 36) return
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
    runCatching {
        context.startActivity(intent)
    }.onFailure {
        runCatching {
            val fallback = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            context.startActivity(fallback)
        }
    }
}
