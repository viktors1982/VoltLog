package com.voltlog.battery

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.voltlog.battery.monitor.BatteryMonitorService
import com.voltlog.battery.ui.navigation.VoltLogNavHost
import com.voltlog.battery.ui.theme.VoltLogTheme
import com.voltlog.battery.util.AppLocaleManager
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val container = (application as VoltLogApp).container

        setContent {
            VoltLogTheme {
                VoltLogNavHost(container = container)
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
                BatteryMonitorService.start(this@MainActivity)
            }
        }
    }
}
