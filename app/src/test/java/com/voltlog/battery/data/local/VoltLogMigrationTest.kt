package com.voltlog.battery.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager

/**
 * Verifies VoltLogDatabase.MIGRATION_1_2 against a real in-memory SQLite engine:
 *  - Preserves existing v1 battery_samples and battery_sessions rows with zero data loss
 *  - Creates charger_benchmarks with exact Room column names, SQLite types, NOT NULL constraints,
 *    primary key, and timestampMs index
 *  - Supports inserting/reading charger benchmarks and idempotent re-execution
 */
class VoltLogMigrationTest {

    @Test
    fun migration1To2_preservesExistingDataAndCreatesChargerBenchmarksSchema() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            createV1Schema(conn)

            // Seed realistic v1 session & sample rows
            conn.createStatement().use { stmt ->
                stmt.execute(
                    """
                    INSERT INTO `battery_sessions` (
                        `mode`, `plugType`, `isActive`, `startTimeMs`, `endTimeMs`,
                        `startElapsedRealtimeMs`, `endElapsedRealtimeMs`, `startUptimeMs`, `endUptimeMs`,
                        `startLevel`, `endLevel`, `startChargeCounterUah`, `endChargeCounterUah`,
                        `avgCurrentMa`, `peakAbsCurrentMa`, `avgPowerW`, `peakAbsPowerW`,
                        `avgTempC`, `maxTempC`, `minVoltageMv`, `maxVoltageMv`,
                        `sampleCount`, `currentSampleCount`, `powerSampleCount`
                    ) VALUES (
                        'CHARGING', 'AC', 0, 1750000000000, 1750003600000,
                        1000, 3601000, 1000, 3601000,
                        20, 80, 1040000, 4160000,
                        4200.0, 6200.0, 18.2, 27.3,
                        34.5, 38.0, 4050, 4420,
                        720, 720, 720
                    )
                    """.trimIndent()
                )
                stmt.execute(
                    """
                    INSERT INTO `battery_samples` (
                        `sessionId`, `timestampMs`, `elapsedRealtimeMs`, `uptimeMs`, `mode`,
                        `levelPercent`, `currentNowMa`, `currentAvgMa`, `powerMw`, `voltageMv`,
                        `temperatureTenthsC`, `chargeCounterUah`, `plugType`, `chargeStatus`,
                        `health`, `isScreenOn`, `isPowerSaveMode`, `cycleCount`, `rawCurrentNow`
                    ) VALUES (
                        1, 1750000005000, 6000, 6000, 'CHARGING',
                        21, 5200.0, 5100.0, 22620.0, 4350,
                        345, 1092000, 'AC', 'CHARGING',
                        'GOOD', 1, 0, 14, -5200000
                    )
                    """.trimIndent()
                )
            }

            // Execute production Room Migration(1, 2) against real SQLite
            val supportDb = createSupportDbProxy(conn)
            VoltLogDatabase.MIGRATION_1_2.migrate(supportDb)

            // Idempotency check: re-running must not throw
            VoltLogDatabase.MIGRATION_1_2.migrate(supportDb)

            // 1. Existing v1 rows preserved intact
            conn.createStatement().use { stmt ->
                stmt.executeQuery("SELECT COUNT(*), startLevel, endLevel FROM `battery_sessions`").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(1, rs.getInt(1))
                    assertEquals(20, rs.getInt(2))
                    assertEquals(80, rs.getInt(3))
                }
                stmt.executeQuery("SELECT COUNT(*), levelPercent, voltageMv FROM `battery_samples`").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(1, rs.getInt(1))
                    assertEquals(21, rs.getInt(2))
                    assertEquals(4350, rs.getInt(3))
                }
            }

            // 2. Verify exact Room table_info for charger_benchmarks
            val actualColumns = mutableMapOf<String, Triple<String, Int, Int>>() // name -> (type, notnull, pk)
            conn.createStatement().use { stmt ->
                stmt.executeQuery("PRAGMA table_info(`charger_benchmarks`)").use { rs ->
                    while (rs.next()) {
                        val name = rs.getString("name")
                        val type = rs.getString("type")
                        val notNull = rs.getInt("notnull")
                        val pk = rs.getInt("pk")
                        actualColumns[name] = Triple(type, notNull, pk)
                    }
                }
            }

            val expectedColumns = mapOf(
                "id" to Triple("INTEGER", 1, 1),
                "label" to Triple("TEXT", 1, 0),
                "plugType" to Triple("TEXT", 1, 0),
                "timestampMs" to Triple("INTEGER", 1, 0),
                "durationSec" to Triple("INTEGER", 1, 0),
                "startLevelPercent" to Triple("INTEGER", 1, 0),
                "endLevelPercent" to Triple("INTEGER", 1, 0),
                "avgCurrentMa" to Triple("REAL", 1, 0),
                "peakCurrentMa" to Triple("REAL", 1, 0),
                "avgPowerW" to Triple("REAL", 1, 0),
                "peakPowerW" to Triple("REAL", 1, 0),
                "minVoltageMv" to Triple("INTEGER", 1, 0),
                "maxVoltageMv" to Triple("INTEGER", 1, 0),
                "startTempC" to Triple("REAL", 1, 0),
                "endTempC" to Triple("REAL", 1, 0),
                "tempDeltaC" to Triple("REAL", 1, 0),
                "stabilityPercent" to Triple("REAL", 1, 0),
                "sampleCount" to Triple("INTEGER", 1, 0)
            )
            assertEquals(expectedColumns, actualColumns)

            // 3. Verify Room expected index name exists
            val indices = mutableListOf<String>()
            conn.createStatement().use { stmt ->
                stmt.executeQuery("PRAGMA index_list(`charger_benchmarks`)").use { rs ->
                    while (rs.next()) {
                        indices.add(rs.getString("name"))
                    }
                }
            }
            assertTrue(indices.contains("index_charger_benchmarks_timestampMs"))

            // 4. Verify inserting and querying into new table succeeds
            conn.createStatement().use { stmt ->
                stmt.execute(
                    """
                    INSERT INTO `charger_benchmarks` (
                        `label`, `plugType`, `timestampMs`, `durationSec`,
                        `startLevelPercent`, `endLevelPercent`, `avgCurrentMa`, `peakCurrentMa`,
                        `avgPowerW`, `peakPowerW`, `minVoltageMv`, `maxVoltageMv`,
                        `startTempC`, `endTempC`, `tempDeltaC`, `stabilityPercent`, `sampleCount`
                    ) VALUES (
                        'Google 45W PPS', 'AC', 1750004000000, 60,
                        30, 33, 5800.0, 6200.0,
                        25.5, 27.3, 4350, 4420,
                        31.0, 33.4, 2.4, 96.5, 61
                    )
                    """.trimIndent()
                )
                stmt.executeQuery("SELECT label, peakPowerW, stabilityPercent FROM `charger_benchmarks`").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("Google 45W PPS", rs.getString(1))
                    assertEquals(27.3, rs.getDouble(2), 0.01)
                    assertEquals(96.5, rs.getDouble(3), 0.01)
                }
            }
        }
    }

    private fun createV1Schema(conn: Connection) {
        conn.createStatement().use { stmt ->
            stmt.execute(
                """
                CREATE TABLE IF NOT EXISTS `battery_samples` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `sessionId` INTEGER NOT NULL,
                    `timestampMs` INTEGER NOT NULL,
                    `elapsedRealtimeMs` INTEGER NOT NULL,
                    `uptimeMs` INTEGER NOT NULL,
                    `mode` TEXT NOT NULL,
                    `levelPercent` INTEGER NOT NULL,
                    `currentNowMa` REAL,
                    `currentAvgMa` REAL,
                    `powerMw` REAL,
                    `voltageMv` INTEGER NOT NULL,
                    `temperatureTenthsC` INTEGER NOT NULL,
                    `chargeCounterUah` INTEGER,
                    `plugType` TEXT NOT NULL,
                    `chargeStatus` TEXT NOT NULL,
                    `health` TEXT NOT NULL,
                    `isScreenOn` INTEGER NOT NULL,
                    `isPowerSaveMode` INTEGER NOT NULL,
                    `cycleCount` INTEGER,
                    `rawCurrentNow` INTEGER
                )
                """.trimIndent()
            )
            stmt.execute(
                """
                CREATE TABLE IF NOT EXISTS `battery_sessions` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `mode` TEXT NOT NULL,
                    `plugType` TEXT NOT NULL,
                    `isActive` INTEGER NOT NULL,
                    `startTimeMs` INTEGER NOT NULL,
                    `endTimeMs` INTEGER NOT NULL,
                    `startElapsedRealtimeMs` INTEGER NOT NULL,
                    `endElapsedRealtimeMs` INTEGER NOT NULL,
                    `startUptimeMs` INTEGER NOT NULL,
                    `endUptimeMs` INTEGER NOT NULL,
                    `startLevel` INTEGER NOT NULL,
                    `endLevel` INTEGER NOT NULL,
                    `startChargeCounterUah` INTEGER,
                    `endChargeCounterUah` INTEGER,
                    `avgCurrentMa` REAL NOT NULL,
                    `peakAbsCurrentMa` REAL NOT NULL,
                    `avgPowerW` REAL NOT NULL,
                    `peakAbsPowerW` REAL NOT NULL,
                    `avgTempC` REAL NOT NULL,
                    `maxTempC` REAL NOT NULL,
                    `minVoltageMv` INTEGER NOT NULL,
                    `maxVoltageMv` INTEGER NOT NULL,
                    `sampleCount` INTEGER NOT NULL,
                    `currentSampleCount` INTEGER NOT NULL,
                    `powerSampleCount` INTEGER NOT NULL
                )
                """.trimIndent()
            )
        }
    }

    private fun createSupportDbProxy(conn: Connection): SupportSQLiteDatabase {
        return Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { proxy, method, args ->
            when (method.name) {
                "execSQL" -> {
                    val sql = args?.getOrNull(0) as? String
                        ?: error("execSQL requires a non-null SQL string argument")
                    conn.createStatement().use { it.execute(sql) }
                    null
                }
                "isOpen" -> !conn.isClosed
                "toString" -> "SqliteJdbcSupportSQLiteDatabase"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> throw UnsupportedOperationException("Unexpected method: ${method.name}")
            }
        } as SupportSQLiteDatabase
    }
}
