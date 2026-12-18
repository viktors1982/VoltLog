package com.voltlog.battery.data.local

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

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

    @Test
    fun migration1To2To3_chainedMigrationPreservesDataAndAddsNetworkTypeColumn() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            createV1Schema(conn)

            conn.createStatement().use { stmt ->
                stmt.execute(
                    """
                    INSERT INTO `battery_samples` (
                        `sessionId`, `timestampMs`, `elapsedRealtimeMs`, `uptimeMs`, `mode`,
                        `levelPercent`, `currentNowMa`, `currentAvgMa`, `powerMw`, `voltageMv`,
                        `temperatureTenthsC`, `chargeCounterUah`, `plugType`, `chargeStatus`,
                        `health`, `isScreenOn`, `isPowerSaveMode`, `cycleCount`, `rawCurrentNow`
                    ) VALUES (
                        1, 1750000005000, 6000, 6000, 'DISCHARGING_ACTIVE',
                        78, -420.0, -410.0, -1650.0, 3930,
                        310, 4050000, 'NONE', 'DISCHARGING',
                        'GOOD', 1, 0, 14, 420000
                    )
                    """.trimIndent()
                )
            }

            val supportDb = createSupportDbProxy(conn)
            // Full chained upgrade: v1 -> v2 -> v3 + idempotent replay of v2 -> v3
            VoltLogDatabase.MIGRATION_1_2.migrate(supportDb)
            VoltLogDatabase.MIGRATION_2_3.migrate(supportDb)
            VoltLogDatabase.MIGRATION_2_3.migrate(supportDb)

            // Verify networkType column metadata matches Room v3 schema
            var foundCol = false
            conn.createStatement().use { stmt ->
                stmt.executeQuery("PRAGMA table_info(`battery_samples`)").use { rs ->
                    while (rs.next()) {
                        if (rs.getString("name") == "networkType") {
                            foundCol = true
                            assertEquals("TEXT", rs.getString("type"))
                            assertEquals(1, rs.getInt("notnull"))
                            assertEquals("'UNKNOWN'", rs.getString("dflt_value"))
                        }
                    }
                }
            }
            assertTrue("Expected networkType column on battery_samples", foundCol)

            // Existing pre-migration sample preserved with default 'UNKNOWN'
            conn.createStatement().use { stmt ->
                stmt.executeQuery("SELECT levelPercent, networkType FROM `battery_samples` WHERE id = 1").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(78, rs.getInt(1))
                    assertEquals("UNKNOWN", rs.getString(2))
                }
            }

            // Inserting a new v3 row with MOBILE_5G succeeds
            conn.createStatement().use { stmt ->
                stmt.execute(
                    """
                    INSERT INTO `battery_samples` (
                        `sessionId`, `timestampMs`, `elapsedRealtimeMs`, `uptimeMs`, `mode`,
                        `levelPercent`, `currentNowMa`, `currentAvgMa`, `powerMw`, `voltageMv`,
                        `temperatureTenthsC`, `chargeCounterUah`, `plugType`, `chargeStatus`,
                        `health`, `isScreenOn`, `isPowerSaveMode`, `cycleCount`, `rawCurrentNow`,
                        `networkType`
                    ) VALUES (
                        1, 1750000010000, 11000, 11000, 'DISCHARGING_ACTIVE',
                        78, -540.0, -520.0, -2120.0, 3920,
                        320, 4045000, 'NONE', 'DISCHARGING',
                        'GOOD', 1, 0, 14, 540000,
                        'MOBILE_5G'
                    )
                    """.trimIndent()
                )
                stmt.executeQuery("SELECT COUNT(*), networkType FROM `battery_samples` WHERE id = 2").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(1, rs.getInt(1))
                    assertEquals("MOBILE_5G", rs.getString(2))
                }
            }
        }
    }

    @Test
    fun migration1To2To3To4_chainedMigrationPreservesDataAndAddsNoteAndTagColumns() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            createV1Schema(conn)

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
                        'DISCHARGING_ACTIVE', 'NONE', 0, 1750000000000, 1750003600000,
                        1000, 3601000, 1000, 3601000,
                        85, 72, 4420000, 3744000,
                        -650.0, 1400.0, -2.5, 5.4,
                        33.0, 36.5, 3850, 4120,
                        120, 120, 120
                    )
                    """.trimIndent()
                )
            }

            val supportDb = createSupportDbProxy(conn)
            VoltLogDatabase.MIGRATION_1_2.migrate(supportDb)
            VoltLogDatabase.MIGRATION_2_3.migrate(supportDb)
            VoltLogDatabase.MIGRATION_3_4.migrate(supportDb)
            // Idempotent replay must not fail
            VoltLogDatabase.MIGRATION_3_4.migrate(supportDb)

            var foundNote = false
            var foundTag = false
            conn.createStatement().use { stmt ->
                stmt.executeQuery("PRAGMA table_info(`battery_sessions`)").use { rs ->
                    while (rs.next()) {
                        when (rs.getString("name")) {
                            "note" -> {
                                foundNote = true
                                assertEquals("TEXT", rs.getString("type"))
                                assertEquals(1, rs.getInt("notnull"))
                                assertEquals("''", rs.getString("dflt_value"))
                            }
                            "tag" -> {
                                foundTag = true
                                assertEquals("TEXT", rs.getString("type"))
                                assertEquals(1, rs.getInt("notnull"))
                                assertEquals("''", rs.getString("dflt_value"))
                            }
                        }
                    }
                }
            }
            assertTrue("Expected note column on battery_sessions", foundNote)
            assertTrue("Expected tag column on battery_sessions", foundTag)

            // Existing row preserved with empty defaults and supports updating annotation
            conn.createStatement().use { stmt ->
                stmt.executeQuery("SELECT startLevel, note, tag FROM `battery_sessions` WHERE id = 1").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(85, rs.getInt(1))
                    assertEquals("", rs.getString(2))
                    assertEquals("", rs.getString(3))
                }
                stmt.execute("UPDATE `battery_sessions` SET note = 'Pixel 45W test', tag = 'FAST_CHARGE' WHERE id = 1")
                stmt.executeQuery("SELECT note, tag FROM `battery_sessions` WHERE id = 1").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("Pixel 45W test", rs.getString(1))
                    assertEquals("FAST_CHARGE", rs.getString(2))
                }
            }
        }
    }

    @Test
    fun migration1To5_fullChainedUpgradePreservesDataAndAddsDisplayAndEnergyColumns() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            createV1Schema(conn)

            conn.createStatement().use { stmt ->
                stmt.execute(
                    """
                    INSERT INTO `battery_samples` (
                        `sessionId`, `timestampMs`, `elapsedRealtimeMs`, `uptimeMs`, `mode`,
                        `levelPercent`, `currentNowMa`, `currentAvgMa`, `powerMw`, `voltageMv`,
                        `temperatureTenthsC`, `chargeCounterUah`, `plugType`, `chargeStatus`,
                        `health`, `isScreenOn`, `isPowerSaveMode`, `cycleCount`, `rawCurrentNow`
                    ) VALUES (
                        1, 1750000005000, 6000, 6000, 'DISCHARGING_ACTIVE',
                        75, -520.0, -500.0, -2050.0, 3950,
                        320, 3900000, 'NONE', 'DISCHARGING',
                        'GOOD', 1, 0, 18, 520000
                    )
                    """.trimIndent()
                )
            }

            val supportDb = createSupportDbProxy(conn)
            VoltLogDatabase.MIGRATION_1_2.migrate(supportDb)
            VoltLogDatabase.MIGRATION_2_3.migrate(supportDb)
            VoltLogDatabase.MIGRATION_3_4.migrate(supportDb)
            VoltLogDatabase.MIGRATION_4_5.migrate(supportDb)
            // Idempotent replay must not fail
            VoltLogDatabase.MIGRATION_4_5.migrate(supportDb)

            val newCols = mutableMapOf<String, Pair<String, Int>>() // name -> (type, notnull)
            conn.createStatement().use { stmt ->
                stmt.executeQuery("PRAGMA table_info(`battery_samples`)").use { rs ->
                    while (rs.next()) {
                        val name = rs.getString("name")
                        if (name in setOf("brightnessPercent", "refreshRateHz", "energyCounterNwh")) {
                            newCols[name] = rs.getString("type") to rs.getInt("notnull")
                        }
                    }
                }
            }
            assertEquals(
                mapOf(
                    "brightnessPercent" to ("INTEGER" to 0),
                    "refreshRateHz" to ("INTEGER" to 0),
                    "energyCounterNwh" to ("INTEGER" to 0)
                ),
                newCols
            )

            // Existing v1 row preserved with NULL defaults for new v5 telemetry columns
            conn.createStatement().use { stmt ->
                stmt.executeQuery(
                    "SELECT levelPercent, networkType, brightnessPercent, refreshRateHz, energyCounterNwh FROM `battery_samples` WHERE id = 1"
                ).use { rs ->
                    assertTrue(rs.next())
                    assertEquals(75, rs.getInt(1))
                    assertEquals("UNKNOWN", rs.getString(2))
                    assertEquals(null, rs.getObject(3))
                    assertEquals(null, rs.getObject(4))
                    assertEquals(null, rs.getObject(5))
                }

                // Inserting a new v5 sample row with brightness, 120Hz, and energyCounter succeeds
                stmt.execute(
                    """
                    INSERT INTO `battery_samples` (
                        `sessionId`, `timestampMs`, `elapsedRealtimeMs`, `uptimeMs`, `mode`,
                        `levelPercent`, `currentNowMa`, `currentAvgMa`, `powerMw`, `voltageMv`,
                        `temperatureTenthsC`, `chargeCounterUah`, `plugType`, `chargeStatus`,
                        `health`, `isScreenOn`, `isPowerSaveMode`, `cycleCount`, `rawCurrentNow`,
                        `networkType`, `brightnessPercent`, `refreshRateHz`, `energyCounterNwh`
                    ) VALUES (
                        1, 1750000010000, 11000, 11000, 'DISCHARGING_ACTIVE',
                        75, -640.0, -610.0, -2520.0, 3940,
                        325, 3895000, 'NONE', 'DISCHARGING',
                        'GOOD', 1, 0, 18, 640000,
                        'MOBILE_5G', 82, 120, 15200000000
                    )
                    """.trimIndent()
                )
                stmt.executeQuery(
                    "SELECT brightnessPercent, refreshRateHz, energyCounterNwh FROM `battery_samples` WHERE id = 2"
                ).use { rs ->
                    assertTrue(rs.next())
                    assertEquals(82, rs.getInt(1))
                    assertEquals(120, rs.getInt(2))
                    assertEquals(15_200_000_000L, rs.getLong(3))
                }
            }
        }
    }

    @Test
    fun migration1To6_fullChainedUpgradePreservesDataAndAddsExcludeFromHealthColumn() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            createV1Schema(conn)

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
            }

            val supportDb = createSupportDbProxy(conn)
            VoltLogDatabase.MIGRATION_1_2.migrate(supportDb)
            VoltLogDatabase.MIGRATION_2_3.migrate(supportDb)
            VoltLogDatabase.MIGRATION_3_4.migrate(supportDb)
            VoltLogDatabase.MIGRATION_4_5.migrate(supportDb)
            VoltLogDatabase.MIGRATION_5_6.migrate(supportDb)
            // Idempotent replay must not fail
            VoltLogDatabase.MIGRATION_5_6.migrate(supportDb)

            var foundExclude = false
            conn.createStatement().use { stmt ->
                stmt.executeQuery("PRAGMA table_info(`battery_sessions`)").use { rs ->
                    while (rs.next()) {
                        if (rs.getString("name") == "excludeFromHealth") {
                            foundExclude = true
                            assertEquals("INTEGER", rs.getString("type"))
                            assertEquals(1, rs.getInt("notnull"))
                            assertEquals("0", rs.getString("dflt_value"))
                        }
                    }
                }
            }
            assertTrue("Expected excludeFromHealth column on battery_sessions", foundExclude)

            conn.createStatement().use { stmt ->
                stmt.executeQuery("SELECT startLevel, excludeFromHealth FROM `battery_sessions` WHERE id = 1").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(20, rs.getInt(1))
                    assertEquals(0, rs.getInt(2))
                }
                stmt.execute("UPDATE `battery_sessions` SET excludeFromHealth = 1 WHERE id = 1")
                stmt.executeQuery("SELECT excludeFromHealth FROM `battery_sessions` WHERE id = 1").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(1, rs.getInt(1))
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
                "query" -> {
                    val sql = args?.getOrNull(0) as? String
                        ?: error("query requires a non-null SQL string argument")
                    val stmt = conn.createStatement()
                    val rs = stmt.executeQuery(sql)
                    createCursorProxy(rs) { stmt.close() }
                }
                "isOpen" -> !conn.isClosed
                "toString" -> "SqliteJdbcSupportSQLiteDatabase"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> throw UnsupportedOperationException("Unexpected method: ${method.name}")
            }
        } as SupportSQLiteDatabase
    }

    private fun createCursorProxy(rs: ResultSet, onClose: () -> Unit): Cursor {
        val meta = rs.metaData
        val columnCount = meta.columnCount
        val columnIndices = (1..columnCount).associate { i ->
            meta.getColumnName(i) to (i - 1)
        }
        return Proxy.newProxyInstance(
            Cursor::class.java.classLoader,
            arrayOf(Cursor::class.java)
        ) { _, method, args ->
            when (method.name) {
                "moveToNext" -> rs.next()
                "getColumnIndex" -> {
                    val name = args?.getOrNull(0) as? String
                    columnIndices[name] ?: -1
                }
                "getString" -> {
                    val idx = (args?.getOrNull(0) as Int) + 1
                    rs.getString(idx)
                }
                "getInt" -> {
                    val idx = (args?.getOrNull(0) as Int) + 1
                    rs.getInt(idx)
                }
                "close" -> {
                    runCatching { rs.close() }
                    runCatching { onClose() }
                    null
                }
                else -> throw UnsupportedOperationException("Unexpected Cursor method: ${method.name}")
            }
        } as Cursor
    }
}
