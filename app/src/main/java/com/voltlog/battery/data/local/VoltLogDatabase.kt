package com.voltlog.battery.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        BatterySampleEntity::class,
        BatterySessionEntity::class,
        ChargerBenchmarkEntity::class
    ],
    version = 6,
    exportSchema = true
)
@TypeConverters(BatteryTypeConverters::class)
abstract class VoltLogDatabase : RoomDatabase() {

    abstract fun batteryDao(): BatteryDao
    abstract fun chargerBenchmarkDao(): ChargerBenchmarkDao

    companion object {
        private const val DATABASE_NAME = "voltlog_battery.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `charger_benchmarks` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `label` TEXT NOT NULL,
                        `plugType` TEXT NOT NULL,
                        `timestampMs` INTEGER NOT NULL,
                        `durationSec` INTEGER NOT NULL,
                        `startLevelPercent` INTEGER NOT NULL,
                        `endLevelPercent` INTEGER NOT NULL,
                        `avgCurrentMa` REAL NOT NULL,
                        `peakCurrentMa` REAL NOT NULL,
                        `avgPowerW` REAL NOT NULL,
                        `peakPowerW` REAL NOT NULL,
                        `minVoltageMv` INTEGER NOT NULL,
                        `maxVoltageMv` INTEGER NOT NULL,
                        `startTempC` REAL NOT NULL,
                        `endTempC` REAL NOT NULL,
                        `tempDeltaC` REAL NOT NULL,
                        `stabilityPercent` REAL NOT NULL,
                        `sampleCount` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_charger_benchmarks_timestampMs` " +
                        "ON `charger_benchmarks` (`timestampMs`)"
                )
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val hasNetworkTypeColumn = db.query("PRAGMA table_info(`battery_samples`)").use { cursor ->
                    var found = false
                    val nameIdx = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIdx >= 0 && cursor.getString(nameIdx) == "networkType") {
                            found = true
                            break
                        }
                    }
                    found
                }
                if (!hasNetworkTypeColumn) {
                    db.execSQL(
                        "ALTER TABLE `battery_samples` ADD COLUMN `networkType` TEXT NOT NULL DEFAULT 'UNKNOWN'"
                    )
                }
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val existingColumns = mutableSetOf<String>()
                db.query("PRAGMA table_info(`battery_sessions`)").use { cursor ->
                    val nameIdx = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIdx >= 0) {
                            existingColumns.add(cursor.getString(nameIdx))
                        }
                    }
                }
                if ("note" !in existingColumns) {
                    db.execSQL(
                        "ALTER TABLE `battery_sessions` ADD COLUMN `note` TEXT NOT NULL DEFAULT ''"
                    )
                }
                if ("tag" !in existingColumns) {
                    db.execSQL(
                        "ALTER TABLE `battery_sessions` ADD COLUMN `tag` TEXT NOT NULL DEFAULT ''"
                    )
                }
            }
        }

        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val existingColumns = mutableSetOf<String>()
                db.query("PRAGMA table_info(`battery_samples`)").use { cursor ->
                    val nameIdx = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIdx >= 0) {
                            existingColumns.add(cursor.getString(nameIdx))
                        }
                    }
                }
                if ("brightnessPercent" !in existingColumns) {
                    db.execSQL(
                        "ALTER TABLE `battery_samples` ADD COLUMN `brightnessPercent` INTEGER DEFAULT NULL"
                    )
                }
                if ("refreshRateHz" !in existingColumns) {
                    db.execSQL(
                        "ALTER TABLE `battery_samples` ADD COLUMN `refreshRateHz` INTEGER DEFAULT NULL"
                    )
                }
                if ("energyCounterNwh" !in existingColumns) {
                    db.execSQL(
                        "ALTER TABLE `battery_samples` ADD COLUMN `energyCounterNwh` INTEGER DEFAULT NULL"
                    )
                }
            }
        }

        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val existingColumns = mutableSetOf<String>()
                db.query("PRAGMA table_info(`battery_sessions`)").use { cursor ->
                    val nameIdx = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIdx >= 0) {
                            existingColumns.add(cursor.getString(nameIdx))
                        }
                    }
                }
                if ("excludeFromHealth" !in existingColumns) {
                    db.execSQL(
                        "ALTER TABLE `battery_sessions` ADD COLUMN `excludeFromHealth` INTEGER NOT NULL DEFAULT 0"
                    )
                }
            }
        }

        @Volatile
        private var instance: VoltLogDatabase? = null

        fun getInstance(context: Context): VoltLogDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VoltLogDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6
                    )
                    .build()
                    .also { instance = it }
            }
        }
    }
}
