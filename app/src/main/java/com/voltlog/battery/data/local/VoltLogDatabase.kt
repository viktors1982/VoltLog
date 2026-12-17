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
    version = 2,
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

        @Volatile
        private var instance: VoltLogDatabase? = null

        fun getInstance(context: Context): VoltLogDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VoltLogDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
