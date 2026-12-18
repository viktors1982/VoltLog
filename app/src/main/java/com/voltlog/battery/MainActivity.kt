package com.voltlog.battery

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.voltlog.battery.data.model.AppThemeMode
import com.voltlog.battery.data.prefs.VoltLogSettings
import com.voltlog.battery.monitor.BatteryMonitorService
import com.voltlog.battery.ui.navigation.VoltLogNavHost
import com.voltlog.battery.ui.theme.VoltLogTheme
import com.voltlog.battery.util.AppLocaleManager
import com.voltlog.battery.util.AppShortcutsManager
import com.voltlog.battery.util.ShortcutAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val pendingShortcutAction = MutableStateFlow<ShortcutAction?>(null)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        AppShortcutsManager.parseShortcutAction(intent)?.let {
            intent.removeExtra(AppShortcutsManager.EXTRA_SHORTCUT_TARGET)
            AppShortcutsManager.reportUsed(this, it)
            pendingShortcutAction.value = it
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        if (savedInstanceState == null) {
            AppShortcutsManager.parseShortcutAction(intent)?.let {
                intent.removeExtra(AppShortcutsManager.EXTRA_SHORTCUT_TARGET)
                AppShortcutsManager.reportUsed(this, it)
                pendingShortcutAction.value = it
            }
        }
        AppShortcutsManager.refreshShortcuts(this)

        val container = (application as VoltLogApp).container
        lifecycleScope.launch {
            runCatching { container.settingsRepository.recordFirstLaunchIfNeeded() }
        }

        val initialThemeMode = container.settingsRepository.getCachedThemeMode()

        setContent {
            val settings by container.settingsRepository.settingsFlow.collectAsStateWithLifecycle(
                initialValue = VoltLogSettings(themeMode = initialThemeMode)
            )
            val shortcutAction by pendingShortcutAction.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val useDarkBars = when (settings.themeMode) {
                AppThemeMode.DARK, AppThemeMode.OLED_BLACK -> true
                AppThemeMode.LIGHT -> false
                AppThemeMode.SYSTEM -> systemDark
            }

            DisposableEffect(useDarkBars) {
                val style = if (useDarkBars) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }

            VoltLogTheme(themeMode = settings.themeMode) {
                VoltLogNavHost(
                    container = container,
                    shortcutAction = shortcutAction,
                    onConsumeShortcutAction = { pendingShortcutAction.value = null }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val container = (application as VoltLogApp).container
        lifecycleScope.launch {
            // Seamlessly resume foreground monitoring when opening the app after a reboot
            // on Android 15/16 (where BOOT_COMPLETED cannot launch specialUse FGS directly).
            val settings = container.settingsRepository.getCurrentSettings()
            if (settings.monitoringEnabled && !container.batteryRepository.isServiceRunning.value) {
                BatteryMonitorService.start(this@MainActivity, autoResumed = true)
            }
        }
    }
}
