package com.voltlog.battery

import android.app.Application
import com.voltlog.battery.data.local.VoltLogDatabase
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.data.repository.BatteryRepository
import com.voltlog.battery.monitor.AppUsageReader
import com.voltlog.battery.monitor.BatteryHardwareReader
import com.voltlog.battery.monitor.BatteryMaintenanceWorker
import com.voltlog.battery.monitor.DisplayTelemetryReader
import com.voltlog.battery.monitor.NetworkTypeMonitor
import com.voltlog.battery.monitor.UsbSecurityMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class VoltLogContainer(app: Application) {
    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val database: VoltLogDatabase = VoltLogDatabase.getInstance(app)
    val settingsRepository: SettingsRepository = SettingsRepository(app)
    val networkTypeMonitor: NetworkTypeMonitor = NetworkTypeMonitor(app)
    val displayTelemetryReader: DisplayTelemetryReader = DisplayTelemetryReader(app)
    val usbSecurityMonitor: UsbSecurityMonitor = UsbSecurityMonitor(app)
    val hardwareReader: BatteryHardwareReader = BatteryHardwareReader(
        context = app,
        networkTypeMonitor = networkTypeMonitor,
        displayTelemetryReader = displayTelemetryReader,
        usbSecurityMonitor = usbSecurityMonitor
    )
    val appUsageReader: AppUsageReader = AppUsageReader(app)
    val batteryRepository: BatteryRepository = BatteryRepository(
        context = app,
        database = database,
        batteryDao = database.batteryDao(),
        chargerBenchmarkDao = database.chargerBenchmarkDao(),
        settingsRepository = settingsRepository,
        hardwareReader = hardwareReader
    )
}

class VoltLogApp : Application() {

    lateinit var container: VoltLogContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = VoltLogContainer(this)
        BatteryMaintenanceWorker.schedule(this)
    }
}
