package com.voltlog.battery.ui.settings

import android.content.ClipData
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voltlog.battery.R
import com.voltlog.battery.data.model.CurrentSignMode
import com.voltlog.battery.data.model.CurrentUnitMode
import com.voltlog.battery.ui.components.KeyValueRow
import com.voltlog.battery.ui.components.SectionHeader
import com.voltlog.battery.ui.components.detectedPolarityLabel
import com.voltlog.battery.ui.components.healthStateLabel
import com.voltlog.battery.ui.theme.DischargingCoral
import com.voltlog.battery.util.AppLanguage
import com.voltlog.battery.util.AppLocaleManager
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var selectedLanguage by remember {
        mutableStateOf(AppLocaleManager.getCurrentLanguage(context))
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

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                selectedLanguage = AppLocaleManager.getCurrentLanguage(context)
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
                                    }
                                },
                                label = { Text(text = stringResource(resId)) }
                            )
                        }
                    }
                }
            }

            // 1. Export section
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

            // 2. Sensor calibration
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

            // 3. Logging preferences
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
                    OutlinedButton(
                        onClick = { openAppBatteryUsageSettings(context) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(text = stringResource(R.string.banner_battery_opt_title))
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

            // 4. Device diagnostics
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
                        value = "${Build.MANUFACTURER} ${Build.MODEL}"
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
                    KeyValueRow(
                        label = stringResource(R.string.diag_raw_counter),
                        value = state.liveReading?.chargeCounterUah?.let { "$it μAh" } ?: "—"
                    )
                    KeyValueRow(
                        label = stringResource(R.string.diag_db_stats),
                        value = "${state.sampleCount} / ${state.sessionCount}"
                    )
                }
            }
        }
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
