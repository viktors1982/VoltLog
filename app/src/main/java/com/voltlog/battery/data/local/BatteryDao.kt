package com.voltlog.battery.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class SampleRangeStats(
    val count: Int,
    val minTs: Long?,
    val maxTs: Long?,
    val minId: Long?,
    val maxId: Long?
)

@Dao
interface BatteryDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSample(sample: BatterySampleEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSamples(samples: List<BatterySampleEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: BatterySessionEntity): Long

    @Update
    suspend fun updateSession(session: BatterySessionEntity)

    @Query("UPDATE battery_sessions SET note = :note, tag = :tag WHERE id = :sessionId")
    suspend fun updateSessionAnnotation(sessionId: Long, note: String, tag: String): Int

    @Query("UPDATE battery_sessions SET excludeFromHealth = :excluded WHERE id = :sessionId")
    suspend fun updateSessionExcludeFromHealth(sessionId: Long, excluded: Boolean): Int

    @Query(
        """
        SELECT * FROM battery_sessions
        WHERE startTimeMs = :startTimeMs AND endTimeMs = :endTimeMs AND mode = :mode
        LIMIT 1
        """
    )
    suspend fun findDuplicateSession(
        startTimeMs: Long,
        endTimeMs: Long,
        mode: com.voltlog.battery.data.model.SessionMode
    ): BatterySessionEntity?

    @Query("SELECT timestampMs FROM battery_samples WHERE sessionId = :sessionId")
    suspend fun getSampleTimestampsForSession(sessionId: Long): List<Long>

    @Query(
        """
        SELECT * FROM (
            SELECT * FROM battery_samples
            WHERE timestampMs >= :sinceMs
            ORDER BY timestampMs DESC, id DESC
            LIMIT :limit
        )
        ORDER BY timestampMs ASC, id ASC
        """
    )
    suspend fun getSamplesWindowChronological(
        sinceMs: Long,
        limit: Int = 15_000
    ): List<BatterySampleEntity>

    @Query("SELECT * FROM battery_sessions WHERE isActive = 1 ORDER BY id DESC LIMIT 1")
    suspend fun getActiveSession(): BatterySessionEntity?

    @Query("UPDATE battery_sessions SET isActive = 0 WHERE isActive = 1")
    suspend fun deactivateAllActiveSessions()

    @Query("SELECT * FROM battery_sessions ORDER BY startTimeMs DESC LIMIT :limit")
    fun observeSessions(limit: Int = 200): Flow<List<BatterySessionEntity>>

    @Query("SELECT * FROM battery_sessions WHERE endTimeMs >= :sinceMs ORDER BY startTimeMs ASC")
    fun observeSessionsSince(sinceMs: Long): Flow<List<BatterySessionEntity>>

    @Query("SELECT * FROM battery_sessions WHERE id = :sessionId LIMIT 1")
    fun observeSessionById(sessionId: Long): Flow<BatterySessionEntity?>

    @Query(
        """
        SELECT * FROM battery_sessions
        WHERE mode = 'CHARGING'
        ORDER BY endTimeMs DESC
        LIMIT :limit
        """
    )
    fun observeChargingSessions(limit: Int = 500): Flow<List<BatterySessionEntity>>

    @Query(
        """
        SELECT * FROM battery_sessions
        WHERE mode = 'IDLE_SCREEN_OFF' AND isActive = 0
        ORDER BY endTimeMs DESC
        LIMIT :limit
        """
    )
    fun observeRecentCompletedIdleSessions(limit: Int = 20): Flow<List<BatterySessionEntity>>

    @Query(
        """
        SELECT * FROM battery_sessions
        WHERE mode = 'IDLE_SCREEN_OFF' AND isActive = 0
        ORDER BY endTimeMs DESC
        LIMIT :limit
        """
    )
    suspend fun getRecentCompletedIdleSessions(limit: Int = 15): List<BatterySessionEntity>

    @Query(
        """
        SELECT * FROM (
            SELECT * FROM battery_samples
            WHERE timestampMs >= :sinceMs AND mode = 'DISCHARGING_ACTIVE' AND isScreenOn = 1
            ORDER BY timestampMs DESC, id DESC
            LIMIT :limit
        )
        ORDER BY timestampMs ASC, id ASC
        """
    )
    suspend fun getRecentActiveDischargeSamplesSince(
        sinceMs: Long,
        limit: Int = 10_000
    ): List<BatterySampleEntity>

    @Query(
        """
        SELECT * FROM (
            SELECT * FROM battery_samples
            WHERE timestampMs >= :sinceMs AND mode = 'DISCHARGING_ACTIVE' AND isScreenOn = 1 AND networkType != 'UNKNOWN'
            ORDER BY timestampMs DESC, id DESC
            LIMIT :limit
        )
        ORDER BY timestampMs ASC, id ASC
        """
    )
    suspend fun getNetworkDischargeSamplesSince(
        sinceMs: Long,
        limit: Int = 12_000
    ): List<BatterySampleEntity>

    @Query(
        """
        SELECT COUNT(*) AS count,
               MIN(timestampMs) AS minTs,
               MAX(timestampMs) AS maxTs,
               MIN(id) AS minId,
               MAX(id) AS maxId
        FROM battery_samples
        WHERE timestampMs >= :sinceMs
        """
    )
    fun observeSampleStatsSince(sinceMs: Long): Flow<SampleRangeStats>

    @Query(
        """
        SELECT * FROM battery_samples
        WHERE timestampMs >= :sinceMs
        ORDER BY timestampMs ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getSamplesSince(sinceMs: Long, limit: Int): List<BatterySampleEntity>

    @Query(
        """
        SELECT * FROM battery_samples
        WHERE id IN (
              SELECT MIN(id) FROM battery_samples
              WHERE timestampMs >= :sinceMs
              GROUP BY (timestampMs - :minTs) / :bucketMs
              UNION
              SELECT id FROM battery_samples
              WHERE id = :lastId AND timestampMs >= :sinceMs
          )
        ORDER BY timestampMs ASC, id ASC
        """
    )
    suspend fun getDownsampledSamplesSince(
        sinceMs: Long,
        minTs: Long,
        bucketMs: Long,
        lastId: Long
    ): List<BatterySampleEntity>

    @Query(
        """
        SELECT * FROM battery_samples
        WHERE id IN (
              SELECT MIN(id) FROM battery_samples
              WHERE timestampMs >= :sinceMs
              GROUP BY (id - :minId) / :idBucket
              UNION
              SELECT id FROM battery_samples
              WHERE id = :lastId AND timestampMs >= :sinceMs
          )
        ORDER BY timestampMs ASC, id ASC
        """
    )
    suspend fun getDownsampledSamplesByIdSince(
        sinceMs: Long,
        minId: Long,
        idBucket: Long,
        lastId: Long
    ): List<BatterySampleEntity>

    @Query(
        """
        SELECT COUNT(*) AS count,
               MIN(timestampMs) AS minTs,
               MAX(timestampMs) AS maxTs,
               MIN(id) AS minId,
               MAX(id) AS maxId
        FROM battery_samples
        WHERE sessionId = :sessionId
        """
    )
    fun observeSampleStatsForSession(sessionId: Long): Flow<SampleRangeStats>

    @Query(
        """
        SELECT * FROM battery_samples
        WHERE sessionId = :sessionId
        ORDER BY timestampMs ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getSamplesForSession(sessionId: Long, limit: Int): List<BatterySampleEntity>

    @Query(
        """
        SELECT * FROM battery_samples
        WHERE id IN (
              SELECT MIN(id) FROM battery_samples
              WHERE sessionId = :sessionId
              GROUP BY (timestampMs - :minTs) / :bucketMs
              UNION
              SELECT id FROM battery_samples
              WHERE id = :lastId AND sessionId = :sessionId
          )
        ORDER BY timestampMs ASC, id ASC
        """
    )
    suspend fun getDownsampledSamplesForSession(
        sessionId: Long,
        minTs: Long,
        bucketMs: Long,
        lastId: Long
    ): List<BatterySampleEntity>

    @Query(
        """
        SELECT * FROM battery_samples
        WHERE id IN (
              SELECT MIN(id) FROM battery_samples
              WHERE sessionId = :sessionId
              GROUP BY (id - :minId) / :idBucket
              UNION
              SELECT id FROM battery_samples
              WHERE id = :lastId AND sessionId = :sessionId
          )
        ORDER BY timestampMs ASC, id ASC
        """
    )
    suspend fun getDownsampledSamplesByIdForSession(
        sessionId: Long,
        minId: Long,
        idBucket: Long,
        lastId: Long
    ): List<BatterySampleEntity>

    @Query(
        """
        SELECT * FROM battery_samples
        WHERE sessionId = :sessionId
        ORDER BY timestampMs DESC, id DESC
        LIMIT :limit
        """
    )
    fun observeRecentSamplesForSession(
        sessionId: Long,
        limit: Int = 80
    ): Flow<List<BatterySampleEntity>>

    @Query("SELECT * FROM battery_samples WHERE id > :afterId ORDER BY id ASC LIMIT :limit")
    suspend fun getSamplesPage(afterId: Long, limit: Int): List<BatterySampleEntity>

    @Query("SELECT * FROM battery_sessions WHERE id > :afterId ORDER BY id ASC LIMIT :limit")
    suspend fun getSessionsPage(afterId: Long, limit: Int): List<BatterySessionEntity>

    @Query("SELECT COUNT(*) FROM battery_samples")
    fun observeSampleCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM battery_sessions")
    fun observeSessionCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM battery_sessions WHERE isActive = 0")
    fun observeCompletedSessionCount(): Flow<Int>

    @Query("DELETE FROM battery_samples WHERE sessionId = :sessionId")
    suspend fun deleteSamplesForSession(sessionId: Long): Int

    @Query("DELETE FROM battery_sessions WHERE id = :sessionId AND isActive = 0")
    suspend fun deleteCompletedSessionById(sessionId: Long): Int

    @Query("DELETE FROM battery_samples WHERE timestampMs < :cutoffMs")
    suspend fun deleteSamplesOlderThan(cutoffMs: Long): Int

    @Query("DELETE FROM battery_sessions WHERE isActive = 0 AND endTimeMs < :cutoffMs")
    suspend fun deleteSessionsOlderThan(cutoffMs: Long): Int

    @Query("DELETE FROM battery_samples")
    suspend fun clearAllSamples()

    @Query("DELETE FROM battery_sessions")
    suspend fun clearAllSessions()
}
