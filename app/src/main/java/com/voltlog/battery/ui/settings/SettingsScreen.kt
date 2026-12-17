package com.voltlog.battery.ui.settings

import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltlog.battery.R
import com.voltlog.battery.data.model.AppThemeMode
import com.voltlog.battery.data.model.CurrentSignMode
import com.voltlog.battery.data.model.CurrentUnitMode
import com.voltlog.battery.data.model.StatusIconMode
import com.voltlog.battery.monitor.FloatingHudOverlay
import com.voltlog.battery.ui.components.FormatUtils
import com.voltlog.battery.ui.components.KeyValueRow
import com.voltlog.battery.ui.components.SectionHeader
import com.voltlog.battery.ui.components.detectedPolarityLabel
import com.voltlog.battery.ui.components.healthStateLabel
import com.voltlog.battery.ui.components.themeModeLabel
import com.voltlog.battery.ui.theme.ChargingGreen
import com.voltlog.battery.ui.theme.DischargingCoral
import com.voltlog.battery.util.AppLanguage
import com.voltlog.battery.util.AppLocaleManager
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    modifier: Modifier = Modifier,
    onReplayOnboarding: () -> Unit = {}
) {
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
    var pendingEnableHudAfterPermission by remember { mutableStateOf(false) }
    var canPostLiveUpdates by remember {
        mutableStateOf(checkCanPostPromotedNotifications(context))
    }
    var capacityInput by remember(state.settings.designCapacityMah) {
        mutableStateOf(state.settings.designCapacityMah.toString())
    }
    var showClearDialog by remember { mutableStateOf(false) }

    val successMsg = stringResource(R.string.export_success)
    val emptyMsg = stringResource(R.string.export_empty)
    val errorPrefix = stringResource(R.string.export_error)
    val savedMsg = stringResource(R.string.setting_saved)
    val clearedMsg = stringResource(R.string.data_cleared)
    val copiedMsg = stringResource(R.string.copied_to_clipboard)

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                selectedLanguage = AppLocaleManager.getCurrentLanguage(context)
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
                        color = DischargingCoral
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

            // 0b. Appearance & Theme (OLED Pure Black / Material You / Dark / Light)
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
                }
            }

            // 1. Smart Alerts & Protection (Phase 1A)
            item {
                SectionHeader(title = stringResource(R.string.section_alerts))
                SettingsCard {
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
                                    label = { Text("$tempC °C") }
                                )
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )

                    AlertSwitchRow(
                        title = stringResource(R.string.setting_cold_charge_warning),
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
                }
            }

            // 2. Dynamic Status Bar Icon (Phase 2E)
            item {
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
                            StatusIconMode.BATTERY to R.string.status_icon_battery,
                            StatusIconMode.CURRENT_MA to R.string.status_icon_current,
                            StatusIconMode.POWER_W to R.string.status_icon_power,
                            StatusIconMode.TEMPERATURE_C to R.string.status_icon_temp
                        )
                        iconModes.forEach { (mode, resId) ->
                            FilterChip(
                                selected = state.settings.statusIconMode == mode,
                                onClick = { viewModel.setStatusIconMode(mode) },
                                label = { Text(text = stringResource(resId)) }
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
                        subtitle = stringResource(R.string.setting_floating_hud_desc),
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
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = { viewModel.export(context, ExportType.SAMPLES_CSV) },
                        enabled = !state.isExporting,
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
                        enabled = !state.isExporting,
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
                        enabled = !state.isExporting,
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
                        enabled = !state.isExporting,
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
                                label = { Text(text = stringResource(R.string.interval_seconds, sec)) }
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
                                label = { Text(text = stringResource(R.string.retention_days, days)) }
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
                        onClick = { openAppBatteryUsageSettings(context) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(text = stringResource(R.string.banner_battery_opt_title))
                    }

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
                            containerColor = DischargingCoral.copy(alpha = 0.18f),
                            contentColor = DischargingCoral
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
                                valueColor = ChargingGreen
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

private fun openAppBatteryUsageSettings(context: Context) {
    val appDetailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
    }
    runCatching {
        context.startActivity(appDetailsIntent)
    }.onFailure {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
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
