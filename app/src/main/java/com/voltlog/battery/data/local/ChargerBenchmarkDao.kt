package com.voltlog.battery.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ChargerBenchmarkDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(benchmark: ChargerBenchmarkEntity): Long

    @Query("SELECT * FROM charger_benchmarks ORDER BY timestampMs DESC LIMIT :limit")
    fun observeAll(limit: Int = 100): Flow<List<ChargerBenchmarkEntity>>

    @Query("SELECT * FROM charger_benchmarks WHERE id > :afterId ORDER BY id ASC LIMIT :limit")
    suspend fun getBenchmarksPage(afterId: Long, limit: Int): List<ChargerBenchmarkEntity>

    @Query("SELECT COUNT(*) FROM charger_benchmarks")
    fun observeCount(): Flow<Int>

    @Query("SELECT * FROM charger_benchmarks WHERE timestampMs = :timestampMs AND label = :label LIMIT 1")
    suspend fun findDuplicate(timestampMs: Long, label: String): ChargerBenchmarkEntity?

    @Query("DELETE FROM charger_benchmarks WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM charger_benchmarks")
    suspend fun clearAll()
}
