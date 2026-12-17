package com.voltlog.battery.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        BatterySampleEntity::class,
        BatterySessionEntity::class
    ],
    version = 1,
    exportSchema = false
)
@TypeConverters(BatteryTypeConverters::class)
abstract class VoltLogDatabase : RoomDatabase() {

    abstract fun batteryDao(): BatteryDao

    companion object {
        private const val DATABASE_NAME = "voltlog_battery.db"

        @Volatile
        private var instance: VoltLogDatabase? = null

        fun getInstance(context: Context): VoltLogDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    VoltLogDatabase::class.java,
                    DATABASE_NAME
                ).build().also { instance = it }
            }
        }
    }
}
