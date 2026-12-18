package com.voltlog.battery.data.repository

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.room.withTransaction
import com.voltlog.battery.data.local.BatteryDao
import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.local.ChargerBenchmarkDao
import com.voltlog.battery.data.local.ChargerBenchmarkEntity
import com.voltlog.battery.data.local.SampleRangeStats
import com.voltlog.battery.data.local.VoltLogDatabase
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.prefs.SettingsRepository
import com.voltlog.battery.domain.ArchiveImportResult
import com.voltlog.battery.domain.BatteryAnalyticsEngine
import com.voltlog.battery.domain.BatteryDataExporter
import com.voltlog.battery.domain.BatteryDataImporter
import com.voltlog.battery.domain.ExportDeviceInfo
import com.voltlog.battery.domain.OvernightStandbyEvaluator
import com.voltlog.battery.domain.SessionClassifier
import com.voltlog.battery.monitor.BatteryHardwareReader
import com.voltlog.battery.monitor.DatabaseIntegrityStatus
import com.voltlog.battery.monitor.PrivacySecurityAuditReport
import com.voltlog.battery.monitor.PrivacySecurityAuditor
import com.voltlog.battery.monitor.PrivilegedBatteryInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.Writer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class BatteryRepository(
    private val context: Context,
    private val database: VoltLogDatabase,
    private val batteryDao: BatteryDao,
    private val chargerBenchmarkDao: ChargerBenchmarkDao,
    private val settingsRepository: SettingsRepository,
    private val hardwareReader: BatteryHardwareReader
) {
    private val recordMutex = Mutex()
    private val liveStateLock = Any()

    private val _liveReading = MutableStateFlow<LiveBatteryReading?>(null)
    val liveReading: StateFlow<LiveBatteryReading?> = _liveReading.asStateFlow()

    private val _liveBuffer = MutableStateFlow<List<LiveBatteryReading>>(emptyList())
    val liveBuffer: StateFlow<List<LiveBatteryReading>> = _liveBuffer.asStateFlow()

    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    fun setServiceRunning(running: Boolean) {
        _isServiceRunning.value = running
    }

    /**
     * Reads current hardware sensors without writing to SQLite. Used when the UI is open
     * so the user immediately sees live mA / W / V / °C even if background logging is off.
     */
    suspend fun captureLivePreview(): LiveBatteryReading = withContext(Dispatchers.Default) {
        val settings = settingsRepository.getCurrentSettings()
        val reading = hardwareReader.readSnapshot(settings)
        if (reading.detectedPolarity != settings.detectedPolarity) {
            settingsRepository.setDetectedPolarity(reading.detectedPolarity)
        }
        publishLiveReading(reading)
        reading
    }

    /**
     * Reads hardware telemetry, updates live state, persists the sample, and advances or
     * transitions the active Room session atomically.
     */
    suspend fun recordSample(
        batteryIntentOverride: Intent? = null,
        screenOnOverride: Boolean? = null
    ): LiveBatteryReading = withContext(Dispatchers.IO) {
        recordMutex.withLock {
            val settings = settingsRepository.getCurrentSettings()
            val reading = hardwareReader.readSnapshot(
                settings = settings,
                batteryIntentOverride = batteryIntentOverride,
                screenOnOverride = screenOnOverride
            )

            if (reading.detectedPolarity != settings.detectedPolarity) {
                settingsRepository.setDetectedPolarity(reading.detectedPolarity)
            }

            publishLiveReading(reading)

            database.withTransaction {
                val activeSession = batteryDao.getActiveSession()
                val sessionId = if (SessionClassifier.shouldStartNewSession(activeSession, reading)) {
                    if (activeSession != null) {
                        val closed = SessionClassifier.closeSession(activeSession, reading)
                        batteryDao.updateSession(closed)
                    }
                    batteryDao.deactivateAllActiveSessions()
                    val created = SessionClassifier.createNewSession(reading)
                    batteryDao.insertSession(created)
                } else {
                    val updated = SessionClassifier.updateSessionWithReading(activeSession!!, reading)
                    batteryDao.updateSession(updated)
                    updated.id
                }

                val sampleEntity = SessionClassifier.toSampleEntity(sessionId, reading)
                batteryDao.insertSample(sampleEntity)
            }

            reading
        }
    }

    suspend fun closeActiveSession() = withContext(Dispatchers.IO) {
        recordMutex.withLock {
            val settings = settingsRepository.getCurrentSettings()
            val closingReading = runCatching { hardwareReader.readSnapshot(settings) }.getOrNull()
            database.withTransaction {
                val active = batteryDao.getActiveSession() ?: return@withTransaction
                val closed = SessionClassifier.closeSession(active, closingReading)
                batteryDao.updateSession(closed)
                batteryDao.deactivateAllActiveSessions()
            }
        }
    }

    suspend fun pruneOldData(): Int = withContext(Dispatchers.IO) {
        val settings = settingsRepository.getCurrentSettings()
        val cutoffMs = System.currentTimeMillis() - (settings.retentionDays.toLong() * 24L * 3_600_000L)
        database.withTransaction {
            val deletedSamples = batteryDao.deleteSamplesOlderThan(cutoffMs)
            batteryDao.deleteSessionsOlderThan(cutoffMs)
            deletedSamples
        }
    }

    suspend fun clearAllData() = withContext(Dispatchers.IO) {
        recordMutex.withLock {
            database.withTransaction {
                batteryDao.clearAllSamples()
                batteryDao.clearAllSessions()
            }
        }
    }

    suspend fun updateSessionAnnotation(
        sessionId: Long,
        note: String,
        tag: String
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanNote = note.trim().take(240)
        val cleanTag = tag.trim().take(48)
        batteryDao.updateSessionAnnotation(sessionId, cleanNote, cleanTag) > 0
    }

    suspend fun updateSessionExcludeFromHealth(
        sessionId: Long,
        excluded: Boolean
    ): Boolean = withContext(Dispatchers.IO) {
        batteryDao.updateSessionExcludeFromHealth(sessionId, excluded) > 0
    }

    suspend fun runPrivacySecurityAudit(): PrivacySecurityAuditReport = withContext(Dispatchers.IO) {
        val dbIntegrity = runCatching {
            val db = database.openHelper.readableDatabase
            val message = db.query("PRAGMA quick_check").use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) ?: "unknown" else "empty"
            }
            val sizeBytes = PrivacySecurityAuditor.measureDatabaseSizeBytes(context)
            DatabaseIntegrityStatus(
                isHealthy = message.equals("ok", ignoreCase = true),
                checkMessage = message,
                databaseSizeBytes = sizeBytes
            )
        }.getOrElse { err ->
            DatabaseIntegrityStatus(
                isHealthy = false,
                checkMessage = err.message ?: "error",
                databaseSizeBytes = PrivacySecurityAuditor.measureDatabaseSizeBytes(context)
            )
        }
        PrivacySecurityAuditor.audit(context, dbIntegrity)
    }

    suspend fun getSamplesWindowChronological(
        sinceMs: Long,
        limit: Int = 15_000
    ): List<BatterySampleEntity> = withContext(Dispatchers.IO) {
        batteryDao.getSamplesWindowChronological(sinceMs, limit)
    }

    suspend fun getSamplesForSession(
        sessionId: Long,
        limit: Int = 2_000
    ): List<BatterySampleEntity> = withContext(Dispatchers.IO) {
        batteryDao.getSamplesForSession(sessionId, limit)
    }

    suspend fun importJsonArchive(jsonText: String): ArchiveImportResult = withContext(Dispatchers.IO) {
        val parsed = BatteryDataImporter.parseArchiveJson(jsonText)
        recordMutex.withLock {
            database.withTransaction {
                importParsedArchive(
                    parsed = parsed,
                    findDuplicateSession = { startMs, endMs, mode ->
                        batteryDao.findDuplicateSession(startMs, endMs, mode)
                    },
                    insertSession = { session -> batteryDao.insertSession(session) },
                    getSampleTimestampsForSession = { sessionId ->
                        batteryDao.getSampleTimestampsForSession(sessionId)
                    },
                    insertSamples = { batch -> batteryDao.insertSamples(batch) },
                    findDuplicateBenchmark = { ts, label ->
                        chargerBenchmarkDao.findDuplicate(ts, label)
                    },
                    insertBenchmark = { benchmark -> chargerBenchmarkDao.insert(benchmark) }
                )
            }
        }
    }

    suspend fun deleteCompletedSession(sessionId: Long): Boolean = withContext(Dispatchers.IO) {
        recordMutex.withLock {
            database.withTransaction {
                val deleted = batteryDao.deleteCompletedSessionById(sessionId)
                if (deleted > 0) {
                    batteryDao.deleteSamplesForSession(sessionId)
                    true
                } else {
                    false
                }
            }
        }
    }

    fun observeSessions(limit: Int = 200): Flow<List<BatterySessionEntity>> =
        batteryDao.observeSessions(limit)

    fun observeChargingSessions(limit: Int = 500): Flow<List<BatterySessionEntity>> =
        batteryDao.observeChargingSessions(limit)

    fun observeRecentCompletedIdleSessions(limit: Int = 20): Flow<List<BatterySessionEntity>> =
        batteryDao.observeRecentCompletedIdleSessions(limit)

    fun observeSessionsSince(sinceMs: Long): Flow<List<BatterySessionEntity>> =
        batteryDao.observeSessionsSince(sinceMs)

    fun observeSessionById(sessionId: Long): Flow<BatterySessionEntity?> =
        batteryDao.observeSessionById(sessionId)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeChartSamplesSince(
        sinceMs: Long,
        maxPoints: Int = DEFAULT_CHART_MAX_POINTS
    ): Flow<List<BatterySampleEntity>> {
        val safeMaxPoints = maxPoints.coerceAtLeast(2)
        return batteryDao.observeSampleStatsSince(sinceMs)
            .distinctUntilChanged()
            .mapLatest { stats ->
                loadChartSamplesForStats(
                    stats = stats,
                    maxPoints = safeMaxPoints,
                    loadExact = { limit -> batteryDao.getSamplesSince(sinceMs, limit) },
                    loadByTime = { minTs, bucketMs, lastId ->
                        batteryDao.getDownsampledSamplesSince(sinceMs, minTs, bucketMs, lastId)
                    },
                    loadById = { minId, idBucket, lastId ->
                        batteryDao.getDownsampledSamplesByIdSince(sinceMs, minId, idBucket, lastId)
                    }
                )
            }
            .flowOn(Dispatchers.IO)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeChartSamplesForSession(
        sessionId: Long,
        maxPoints: Int = DEFAULT_CHART_MAX_POINTS
    ): Flow<List<BatterySampleEntity>> {
        val safeMaxPoints = maxPoints.coerceAtLeast(2)
        return batteryDao.observeSampleStatsForSession(sessionId)
            .distinctUntilChanged()
            .mapLatest { stats ->
                loadChartSamplesForStats(
                    stats = stats,
                    maxPoints = safeMaxPoints,
                    loadExact = { limit -> batteryDao.getSamplesForSession(sessionId, limit) },
                    loadByTime = { minTs, bucketMs, lastId ->
                        batteryDao.getDownsampledSamplesForSession(sessionId, minTs, bucketMs, lastId)
                    },
                    loadById = { minId, idBucket, lastId ->
                        batteryDao.getDownsampledSamplesByIdForSession(sessionId, minId, idBucket, lastId)
                    }
                )
            }
            .flowOn(Dispatchers.IO)
    }

    fun observeRecentSamplesForSession(
        sessionId: Long,
        limit: Int = DEFAULT_RECENT_SAMPLES_LIMIT
    ): Flow<List<BatterySampleEntity>> =
        batteryDao.observeRecentSamplesForSession(sessionId, limit)

    fun observeSampleCount(): Flow<Int> = batteryDao.observeSampleCount()

    fun observeSessionCount(): Flow<Int> = batteryDao.observeSessionCount()

    fun observeCompletedSessionCount(): Flow<Int> = batteryDao.observeCompletedSessionCount()

    fun observeBenchmarkCount(): Flow<Int> = chargerBenchmarkDao.observeCount()

    fun observeChargerBenchmarks(limit: Int = 100): Flow<List<ChargerBenchmarkEntity>> =
        chargerBenchmarkDao.observeAll(limit)

    suspend fun saveChargerBenchmark(benchmark: ChargerBenchmarkEntity): Long =
        withContext(Dispatchers.IO) {
            chargerBenchmarkDao.insert(benchmark)
        }

    suspend fun deleteChargerBenchmark(id: Long) = withContext(Dispatchers.IO) {
        chargerBenchmarkDao.deleteById(id)
    }

    suspend fun getLatestOvernightDeepSleepPercent(): Double? = withContext(Dispatchers.IO) {
        val settings = settingsRepository.getCurrentSettings()
        val recentIdle = batteryDao.getRecentCompletedIdleSessions(limit = 15)
        OvernightStandbyEvaluator.findLatestScorecard(recentIdle, settings.designCapacityMah)
            ?.deepSleepPercent
            ?: recentIdle.firstOrNull()?.let { session ->
                BatteryAnalyticsEngine.computeSessionMetrics(session, settings.designCapacityMah)
                    .deepSleepPercent
            }
    }

    suspend fun getRecentActiveDischargeSamplesSince(
        sinceMs: Long,
        limit: Int = 10_000
    ): List<BatterySampleEntity> = withContext(Dispatchers.IO) {
        batteryDao.getRecentActiveDischargeSamplesSince(sinceMs, limit)
    }

    suspend fun getNetworkDischargeSamplesSince(
        sinceMs: Long,
        limit: Int = 12_000
    ): List<BatterySampleEntity> = withContext(Dispatchers.IO) {
        batteryDao.getNetworkDischargeSamplesSince(sinceMs, limit)
    }

    fun readPrivilegedBatteryInfo(): PrivilegedBatteryInfo =
        hardwareReader.readPrivilegedBatteryInfo()

    suspend fun exportSamplesCsvToCache(): File? = withContext(Dispatchers.IO) {
        if (batteryDao.getSamplesPage(afterId = 0L, limit = 1).isEmpty()) {
            return@withContext null
        }
        writeStreamingExportFile("voltlog_samples_${exportTimestamp()}.csv") { writer ->
            BatteryDataExporter.writeSamplesCsvPaged(writer) { afterId ->
                batteryDao.getSamplesPage(afterId = afterId, limit = EXPORT_PAGE_SIZE)
            }
        }
    }

    suspend fun exportSessionsCsvToCache(): File? = withContext(Dispatchers.IO) {
        if (batteryDao.getSessionsPage(afterId = 0L, limit = 1).isEmpty()) {
            return@withContext null
        }
        val settings = settingsRepository.getCurrentSettings()
        writeStreamingExportFile("voltlog_sessions_${exportTimestamp()}.csv") { writer ->
            BatteryDataExporter.writeSessionsCsvPaged(
                out = writer,
                designCapacityMah = settings.designCapacityMah
            ) { afterId ->
                batteryDao.getSessionsPage(afterId = afterId, limit = EXPORT_PAGE_SIZE)
            }
        }
    }

    suspend fun exportBenchmarksCsvToCache(): File? = withContext(Dispatchers.IO) {
        if (chargerBenchmarkDao.getBenchmarksPage(afterId = 0L, limit = 1).isEmpty()) {
            return@withContext null
        }
        writeStreamingExportFile("voltlog_benchmarks_${exportTimestamp()}.csv") { writer ->
            BatteryDataExporter.writeBenchmarksCsvPaged(writer) { afterId ->
                chargerBenchmarkDao.getBenchmarksPage(afterId = afterId, limit = EXPORT_PAGE_SIZE)
            }
        }
    }

    suspend fun exportJsonToCache(): File? = withContext(Dispatchers.IO) {
        val hasSessions = batteryDao.getSessionsPage(afterId = 0L, limit = 1).isNotEmpty()
        val hasSamples = batteryDao.getSamplesPage(afterId = 0L, limit = 1).isNotEmpty()
        val hasBenchmarks = chargerBenchmarkDao.getBenchmarksPage(afterId = 0L, limit = 1).isNotEmpty()
        if (!hasSessions && !hasSamples && !hasBenchmarks) return@withContext null
        val settings = settingsRepository.getCurrentSettings()
        val deviceInfo = ExportDeviceInfo(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            designCapacityMah = settings.designCapacityMah
        )
        writeStreamingExportFile("voltlog_archive_${exportTimestamp()}.json") { writer ->
            BatteryDataExporter.writeJsonPaged(
                out = writer,
                deviceInfo = deviceInfo,
                fetchNextSessionPage = { afterId ->
                    batteryDao.getSessionsPage(afterId = afterId, limit = EXPORT_PAGE_SIZE)
                },
                fetchNextSamplePage = { afterId ->
                    batteryDao.getSamplesPage(afterId = afterId, limit = EXPORT_PAGE_SIZE)
                },
                fetchNextBenchmarkPage = { afterId ->
                    chargerBenchmarkDao.getBenchmarksPage(afterId = afterId, limit = EXPORT_PAGE_SIZE)
                }
            )
        }
    }

    private suspend fun loadChartSamplesForStats(
        stats: SampleRangeStats,
        maxPoints: Int,
        loadExact: suspend (limit: Int) -> List<BatterySampleEntity>,
        loadByTime: suspend (minTs: Long, bucketMs: Long, lastId: Long) -> List<BatterySampleEntity>,
        loadById: suspend (minId: Long, idBucket: Long, lastId: Long) -> List<BatterySampleEntity>
    ): List<BatterySampleEntity> {
        val minTs = stats.minTs
        val maxTs = stats.maxTs
        val minId = stats.minId
        val maxId = stats.maxId
        if (stats.count <= 0 || minTs == null || maxTs == null || minId == null || maxId == null) {
            return emptyList()
        }
        if (stats.count <= maxPoints) {
            return loadExact(maxPoints)
        }
        val spanMs = if (maxTs > minTs && (maxTs - minTs) > 0L) maxTs - minTs else 0L
        return if (spanMs > 0L) {
            val bucketMs = computeBucketSize(span = spanMs, maxPoints = maxPoints)
            loadByTime(minTs, bucketMs, maxId)
        } else {
            val idSpan = (maxId - minId).coerceAtLeast(1L)
            val idBucket = computeBucketSize(span = idSpan, maxPoints = maxPoints)
            loadById(minId, idBucket, maxId)
        }
    }

    private suspend fun writeStreamingExportFile(
        fileName: String,
        writeBlock: suspend (Writer) -> Unit
    ): File {
        val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val expiryCutoff = System.currentTimeMillis() - EXPORT_CACHE_MAX_AGE_MS
        exportsDir.listFiles()?.forEach { existing ->
            if (existing.isFile && existing.lastModified() < expiryCutoff) {
                runCatching { existing.delete() }
            }
        }
        val file = File(exportsDir, fileName)
        try {
            file.bufferedWriter(Charsets.UTF_8, bufferSize = EXPORT_BUFFER_BYTES).use { writer ->
                writeBlock(writer)
            }
            return file
        } catch (t: Throwable) {
            runCatching { file.delete() }
            throw t
        }
    }

    private fun exportTimestamp(): String {
        return DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS")
            .withZone(ZoneId.systemDefault())
            .format(Instant.now())
    }

    private fun publishLiveReading(reading: LiveBatteryReading) {
        synchronized(liveStateLock) {
            val (nextLatest, nextBuffer) = appendLiveReadingIfNewer(
                currentLatest = _liveReading.value,
                currentBuffer = _liveBuffer.value,
                candidate = reading,
                maxSize = MAX_LIVE_BUFFER_SIZE
            )
            _liveReading.value = nextLatest
            _liveBuffer.value = nextBuffer
        }
    }

    companion object {
        private const val MAX_LIVE_BUFFER_SIZE = 60
        private const val DEFAULT_CHART_MAX_POINTS = 360
        private const val DEFAULT_RECENT_SAMPLES_LIMIT = 80
        private const val EXPORT_PAGE_SIZE = 1_000
        private const val EXPORT_BUFFER_BYTES = 16 * 1024
        private const val EXPORT_CACHE_MAX_AGE_MS = 24L * 3_600_000L

        internal suspend fun importParsedArchive(
            parsed: com.voltlog.battery.domain.ParsedVoltLogArchive,
            findDuplicateSession: suspend (Long, Long, com.voltlog.battery.data.model.SessionMode) -> BatterySessionEntity?,
            insertSession: suspend (BatterySessionEntity) -> Long,
            getSampleTimestampsForSession: suspend (Long) -> List<Long>,
            insertSamples: suspend (List<BatterySampleEntity>) -> Unit,
            findDuplicateBenchmark: suspend (Long, String) -> ChargerBenchmarkEntity?,
            insertBenchmark: suspend (ChargerBenchmarkEntity) -> Long
        ): ArchiveImportResult {
            var importedSessions = 0
            var skippedSessions = 0
            var importedSamples = 0
            var skippedSamples = 0
            var importedBenchmarks = 0
            var skippedBenchmarks = 0

            val sessionIdMap = HashMap<Long, Long>(parsed.sessions.size)

            for (record in parsed.sessions) {
                val entity = record.entity
                val existing = findDuplicateSession(entity.startTimeMs, entity.endTimeMs, entity.mode)
                if (existing != null) {
                    skippedSessions += 1
                    if (record.originalId > 0L) {
                        sessionIdMap[record.originalId] = existing.id
                    }
                } else {
                    val newId = insertSession(entity)
                    importedSessions += 1
                    if (record.originalId > 0L) {
                        sessionIdMap[record.originalId] = newId
                    }
                }
            }

            // Load existing sample timestamps per mapped session ONCE (O(sessions) instead of O(samples)),
            // and mutate each set in-place so intra-file duplicates are also deduplicated cleanly.
            val seenTimestampsBySession = HashMap<Long, MutableSet<Long>>()
            val samplesToInsert = ArrayList<BatterySampleEntity>(parsed.samples.size)
            for (sampleRecord in parsed.samples) {
                val mappedSessionId = sessionIdMap[sampleRecord.originalSessionId] ?: continue
                val seenTimestamps = seenTimestampsBySession.getOrPut(mappedSessionId) {
                    getSampleTimestampsForSession(mappedSessionId).toHashSet()
                }
                if (!seenTimestamps.add(sampleRecord.entity.timestampMs)) {
                    skippedSamples += 1
                } else {
                    samplesToInsert.add(sampleRecord.entity.copy(sessionId = mappedSessionId))
                    importedSamples += 1
                }
            }
            if (samplesToInsert.isNotEmpty()) {
                samplesToInsert.chunked(500).forEach { chunk ->
                    insertSamples(chunk)
                }
            }

            for (benchmark in parsed.benchmarks) {
                val existing = findDuplicateBenchmark(benchmark.timestampMs, benchmark.label)
                if (existing != null) {
                    skippedBenchmarks += 1
                } else {
                    insertBenchmark(benchmark)
                    importedBenchmarks += 1
                }
            }

            return ArchiveImportResult(
                importedSessions = importedSessions,
                skippedDuplicateSessions = skippedSessions,
                importedSamples = importedSamples,
                skippedDuplicateSamples = skippedSamples,
                importedBenchmarks = importedBenchmarks,
                skippedDuplicateBenchmarks = skippedBenchmarks
            )
        }

        internal fun computeBucketSize(span: Long, maxPoints: Int): Long {
            val targetBuckets = (maxPoints - 1).coerceAtLeast(1).toLong()
            val safeSpan = span.coerceAtLeast(1L)
            return ((safeSpan / targetBuckets) + if (safeSpan % targetBuckets != 0L) 1L else 0L)
                .coerceAtLeast(1L)
        }

        internal fun isOlderReading(
            candidate: LiveBatteryReading,
            latest: LiveBatteryReading
        ): Boolean {
            return when {
                candidate.elapsedRealtimeMs < latest.elapsedRealtimeMs -> true
                candidate.elapsedRealtimeMs > latest.elapsedRealtimeMs -> false
                else -> candidate.timestampMs < latest.timestampMs
            }
        }

        internal fun appendLiveReadingIfNewer(
            currentLatest: LiveBatteryReading?,
            currentBuffer: List<LiveBatteryReading>,
            candidate: LiveBatteryReading,
            maxSize: Int = MAX_LIVE_BUFFER_SIZE
        ): Pair<LiveBatteryReading, List<LiveBatteryReading>> {
            if (currentLatest != null && isOlderReading(candidate, currentLatest)) {
                return currentLatest to currentBuffer
            }
            val cap = maxSize.coerceAtLeast(1)
            val nextBuffer = if (currentBuffer.size >= cap) {
                currentBuffer.drop(currentBuffer.size - cap + 1) + candidate
            } else {
                currentBuffer + candidate
            }
            return candidate to nextBuffer
        }
    }
}
