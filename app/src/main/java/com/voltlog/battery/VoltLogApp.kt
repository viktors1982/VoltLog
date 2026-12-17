package com.voltlog.battery

import android.app.Application
import com.voltlog.battery.data.local.VoltLogDatabase
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.data.repository.BatteryRepository
import com.voltlog.battery.monitor.BatteryHardwareReader
import com.voltlog.battery.monitor.BatteryMaintenanceWorker

class VoltLogContainer(app: Application) {
    val database: VoltLogDatabase = VoltLogDatabase.getInstance(app)
    val settingsRepository: SettingsRepository = SettingsRepository(app)
    val hardwareReader: BatteryHardwareReader = BatteryHardwareReader(app)
    val batteryRepository: BatteryRepository = BatteryRepository(
        context = app,
        database = database,
        batteryDao = database.batteryDao(),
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
