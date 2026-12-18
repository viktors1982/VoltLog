package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.local.ChargerBenchmarkEntity
import com.voltlog.battery.data.model.BatteryChargeStatus
import com.voltlog.battery.data.model.BatteryHealthState
import com.voltlog.battery.data.model.NetworkTransportType
import com.voltlog.battery.data.model.PlugType
import com.voltlog.battery.data.model.SessionMode
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class ParsedVoltLogArchive(
    val schemaVersion: Int,
    val sessions: List<ImportedSessionRecord>,
    val samples: List<ImportedSampleRecord>,
    val benchmarks: List<ChargerBenchmarkEntity>
)

data class ImportedSessionRecord(
    val originalId: Long,
    val entity: BatterySessionEntity
)

data class ImportedSampleRecord(
    val originalSessionId: Long,
    val entity: BatterySampleEntity
)

data class ArchiveImportResult(
    val importedSessions: Int,
    val skippedDuplicateSessions: Int,
    val importedSamples: Int,
    val skippedDuplicateSamples: Int,
    val importedBenchmarks: Int,
    val skippedDuplicateBenchmarks: Int
)

/**
 * Pure Kotlin, zero-dependency RFC-8259 JSON parser & importer for VoltLog archives produced by
 * [BatteryDataExporter.exportJson] / [BatteryDataExporter.writeJsonPaged].
 *
 * Works identically on Android runtime and pure JVM unit tests (no Android org.json stub issues).
 */
object BatteryDataImporter {

    fun parseArchiveJson(jsonText: String): ParsedVoltLogArchive {
        val reader = JsonReader(jsonText)
        val root = reader.parseRootValue() as? Map<*, *>
            ?: throw IllegalArgumentException("Invalid VoltLog JSON root object")

        val hasArchiveKeys = "sessions" in root || "samples" in root || "benchmarks" in root
        if (!hasArchiveKeys) {
            throw IllegalArgumentException("JSON does not contain VoltLog archive sections (sessions/samples/benchmarks)")
        }

        val rawSchemaVersion = root["schemaVersion"]
        val schemaVersion = when (rawSchemaVersion) {
            null -> 1
            is Number -> rawSchemaVersion.toInt()
            else -> throw IllegalArgumentException("Invalid archive schemaVersion")
        }
        if (schemaVersion !in 1..5) {
            throw IllegalArgumentException("Unsupported archive schemaVersion: $schemaVersion")
        }

        val rawSessions = root.listOrEmpty("sessions")
        val rawSamples = root.listOrEmpty("samples")
        val rawBenchmarks = root.listOrEmpty("benchmarks")

        val sessions = rawSessions.mapNotNull { item ->
            val obj = item as? Map<*, *> ?: return@mapNotNull null
            parseSession(obj)
        }
        val samples = rawSamples.mapNotNull { item ->
            val obj = item as? Map<*, *> ?: return@mapNotNull null
            parseSample(obj)
        }
        val benchmarks = rawBenchmarks.mapNotNull { item ->
            val obj = item as? Map<*, *> ?: return@mapNotNull null
            parseBenchmark(obj)
        }

        return ParsedVoltLogArchive(
            schemaVersion = schemaVersion,
            sessions = sessions,
            samples = samples,
            benchmarks = benchmarks
        )
    }

    private fun parseSession(obj: Map<*, *>): ImportedSessionRecord? {
        val startTimeMs = obj.longVal("startTimeMs") ?: return null
        val endTimeMs = obj.longVal("endTimeMs") ?: startTimeMs
        val durationMs = (obj.longVal("durationMs") ?: (endTimeMs - startTimeMs)).coerceAtLeast(0L)
        val awakeMs = (obj.longVal("awakeMs") ?: durationMs).coerceIn(0L, durationMs)
        val mode = obj.stringVal("mode")?.let { runCatching { SessionMode.valueOf(it) }.getOrNull() }
            ?: SessionMode.DISCHARGING_ACTIVE
        val plugType = obj.stringVal("plugType")?.let { runCatching { PlugType.valueOf(it) }.getOrNull() }
            ?: PlugType.NONE
        val startLevel = (obj.intVal("startLevel") ?: 0).coerceIn(0, 100)
        val endLevel = (obj.intVal("endLevel") ?: startLevel).coerceIn(0, 100)
        val avgCurrent = obj.doubleVal("avgCurrentMa") ?: 0.0
        val peakCurrent = obj.doubleVal("peakAbsCurrentMa") ?: abs(avgCurrent)
        val avgPower = obj.doubleVal("avgPowerW") ?: 0.0
        val peakPower = obj.doubleVal("peakAbsPowerW") ?: abs(avgPower)
        val avgTemp = obj.doubleVal("avgTempC") ?: 25.0
        val maxTemp = obj.doubleVal("maxTempC") ?: avgTemp
        val minVolt = obj.intVal("minVoltageMv") ?: 3800
        val maxVolt = obj.intVal("maxVoltageMv") ?: minVolt
        val sampleCount = (obj.intVal("sampleCount") ?: 1).coerceAtLeast(1)
        val chargeDeltaMah = obj.doubleVal("chargeDeltaMah")
        val (startUah, endUah) = when {
            chargeDeltaMah == null -> null to null
            chargeDeltaMah >= 0.0 -> {
                val deltaUah = (chargeDeltaMah * 1000.0).roundToLong()
                1_000_000L to (1_000_000L + deltaUah)
            }
            else -> {
                val absDeltaUah = (abs(chargeDeltaMah) * 1000.0).roundToLong()
                (1_000_000L + absDeltaUah) to 1_000_000L
            }
        }
        val origId = obj.longVal("id") ?: 0L
        val note = obj.stringVal("note").orEmpty().take(240)
        val tag = obj.stringVal("tag").orEmpty().take(48)
        val excludeFromHealth = obj.boolVal("excludeFromHealth") ?: false

        return ImportedSessionRecord(
            originalId = origId,
            entity = BatterySessionEntity(
                id = 0L,
                mode = mode,
                plugType = plugType,
                isActive = false, // Imported sessions are always archived/completed
                startTimeMs = startTimeMs,
                endTimeMs = maxOf(startTimeMs, endTimeMs),
                startElapsedRealtimeMs = 0L,
                endElapsedRealtimeMs = durationMs,
                startUptimeMs = 0L,
                endUptimeMs = awakeMs,
                startLevel = startLevel,
                endLevel = endLevel,
                startChargeCounterUah = startUah,
                endChargeCounterUah = endUah,
                avgCurrentMa = avgCurrent,
                peakAbsCurrentMa = peakCurrent,
                avgPowerW = avgPower,
                peakAbsPowerW = peakPower,
                avgTempC = avgTemp,
                maxTempC = maxTemp,
                minVoltageMv = minVolt,
                maxVoltageMv = maxVolt,
                sampleCount = sampleCount,
                currentSampleCount = if (obj.doubleVal("avgCurrentMa") != null) sampleCount else 0,
                powerSampleCount = if (obj.doubleVal("avgPowerW") != null) sampleCount else 0,
                note = note,
                tag = tag,
                excludeFromHealth = excludeFromHealth
            )
        )
    }

    private fun parseSample(obj: Map<*, *>): ImportedSampleRecord? {
        val ts = obj.longVal("ts") ?: return null
        val origSessionId = obj.longVal("sessionId") ?: return null
        val mode = obj.stringVal("mode")?.let { runCatching { SessionMode.valueOf(it) }.getOrNull() }
            ?: SessionMode.DISCHARGING_ACTIVE
        val plug = obj.stringVal("plug")?.let { runCatching { PlugType.valueOf(it) }.getOrNull() }
            ?: PlugType.NONE
        val net = obj.stringVal("networkType")?.let { runCatching { NetworkTransportType.valueOf(it) }.getOrNull() }
            ?: NetworkTransportType.UNKNOWN
        val level = (obj.intVal("level") ?: 0).coerceIn(0, 100)
        val tempC = obj.doubleVal("tempC") ?: 25.0
        val screenOn = obj.boolVal("screenOn") ?: (mode == SessionMode.DISCHARGING_ACTIVE)
        val chargeStatus = when (mode) {
            SessionMode.CHARGING -> BatteryChargeStatus.CHARGING
            SessionMode.FULL_PLUGGED -> BatteryChargeStatus.FULL
            else -> BatteryChargeStatus.DISCHARGING
        }

        return ImportedSampleRecord(
            originalSessionId = origSessionId,
            entity = BatterySampleEntity(
                id = 0L,
                sessionId = 0L, // remapped to persisted sessionId during DB transaction
                timestampMs = ts,
                elapsedRealtimeMs = ts,
                uptimeMs = ts,
                mode = mode,
                levelPercent = level,
                currentNowMa = obj.doubleVal("currentMa"),
                currentAvgMa = obj.doubleVal("avgCurrentMa"),
                powerMw = obj.doubleVal("powerMw"),
                voltageMv = obj.intVal("voltageMv") ?: 3800,
                temperatureTenthsC = (tempC * 10.0).roundToInt(),
                chargeCounterUah = obj.longVal("chargeCounterUah"),
                plugType = plug,
                chargeStatus = chargeStatus,
                health = BatteryHealthState.GOOD,
                isScreenOn = screenOn,
                isPowerSaveMode = obj.boolVal("powerSave") ?: false,
                cycleCount = null,
                rawCurrentNow = obj.intVal("rawCurrent"),
                networkType = net,
                brightnessPercent = obj.intVal("brightnessPct")?.coerceIn(0, 100),
                refreshRateHz = obj.intVal("refreshHz")?.takeIf { it in 1..480 },
                energyCounterNwh = obj.longVal("energyCounterNwh")?.takeIf { it > 0L }
            )
        )
    }

    private fun parseBenchmark(obj: Map<*, *>): ChargerBenchmarkEntity? {
        val label = obj.stringVal("label")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val ts = obj.longVal("timestampMs") ?: return null
        val plug = obj.stringVal("plugType")?.let { runCatching { PlugType.valueOf(it) }.getOrNull() }
            ?: PlugType.AC

        return ChargerBenchmarkEntity(
            id = 0L,
            label = label.take(80),
            plugType = plug,
            timestampMs = ts,
            durationSec = (obj.intVal("durationSec") ?: 60).coerceAtLeast(1),
            startLevelPercent = (obj.intVal("startLevel") ?: 0).coerceIn(0, 100),
            endLevelPercent = (obj.intVal("endLevel") ?: 0).coerceIn(0, 100),
            avgCurrentMa = obj.doubleVal("avgCurrentMa") ?: 0.0,
            peakCurrentMa = obj.doubleVal("peakCurrentMa") ?: 0.0,
            avgPowerW = obj.doubleVal("avgPowerW") ?: 0.0,
            peakPowerW = obj.doubleVal("peakPowerW") ?: 0.0,
            minVoltageMv = obj.intVal("minVoltageMv") ?: 3800,
            maxVoltageMv = obj.intVal("maxVoltageMv") ?: 3800,
            startTempC = obj.doubleVal("startTempC") ?: 25.0,
            endTempC = obj.doubleVal("endTempC") ?: 25.0,
            tempDeltaC = obj.doubleVal("tempDeltaC") ?: 0.0,
            stabilityPercent = (obj.doubleVal("stabilityPct") ?: 0.0).coerceIn(0.0, 100.0),
            sampleCount = (obj.intVal("sampleCount") ?: 1).coerceAtLeast(1)
        )
    }

    private fun Map<*, *>.listOrEmpty(key: String): List<*> {
        val raw = this[key] ?: return emptyList<Any>()
        return raw as? List<*>
            ?: throw IllegalArgumentException("Expected JSON array for '$key'")
    }

    private fun Map<*, *>.stringVal(key: String): String? = this[key] as? String
    private fun Map<*, *>.longVal(key: String): Long? = (this[key] as? Number)?.toLong()
    private fun Map<*, *>.intVal(key: String): Int? = (this[key] as? Number)?.toInt()
    private fun Map<*, *>.doubleVal(key: String): Double? = (this[key] as? Number)?.toDouble()?.takeIf { it.isFinite() }
    private fun Map<*, *>.boolVal(key: String): Boolean? = this[key] as? Boolean

    /**
     * Minimal RFC-8259 compliant recursive-descent JSON reader with depth guard & EOF validation.
     */
    private class JsonReader(private val text: String) {
        private var pos = 0
        private var depth = 0

        fun parseRootValue(): Any? {
            if (pos == 0 && text.startsWith('\uFEFF')) pos = 1
            val value = parseValue()
            skipWhitespace()
            if (pos != text.length) {
                throw IllegalArgumentException("Unexpected trailing JSON content at $pos")
            }
            return value
        }

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= text.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (val c = text[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected JSON char '$c' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            if (++depth > MAX_JSON_DEPTH) throw IllegalArgumentException("JSON nesting exceeds maximum depth")
            try {
                expect('{')
                val map = LinkedHashMap<String, Any?>()
                skipWhitespace()
                if (peek() == '}') {
                    pos++
                    return map
                }
                while (true) {
                    skipWhitespace()
                    val key = parseString()
                    skipWhitespace()
                    expect(':')
                    val value = parseValue()
                    map[key] = value
                    skipWhitespace()
                    when (peek()) {
                        ',' -> pos++
                        '}' -> {
                            pos++
                            return map
                        }
                        else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                    }
                }
            } finally {
                depth--
            }
        }

        private fun parseArray(): List<Any?> {
            if (++depth > MAX_JSON_DEPTH) throw IllegalArgumentException("JSON nesting exceeds maximum depth")
            try {
                expect('[')
                val list = ArrayList<Any?>()
                skipWhitespace()
                if (peek() == ']') {
                    pos++
                    return list
                }
                while (true) {
                    list.add(parseValue())
                    skipWhitespace()
                    when (peek()) {
                        ',' -> pos++
                        ']' -> {
                            pos++
                            return list
                        }
                        else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                    }
                }
            } finally {
                depth--
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < text.length) {
                val c = text[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= text.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = text[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) throw IllegalArgumentException("Bad unicode escape")
                                val hex = text.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw IllegalArgumentException("Invalid unicode escape '\\u$hex'")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Bad escape '\\$esc'")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek() == '-') pos++
            val intStart = pos
            while (pos < text.length && text[pos] in '0'..'9') pos++
            if (pos == intStart) {
                throw IllegalArgumentException("Invalid JSON number at $start")
            }
            var isFloat = false
            if (peek() == '.') {
                isFloat = true
                pos++
                val fracStart = pos
                while (pos < text.length && text[pos] in '0'..'9') pos++
                if (pos == fracStart) {
                    throw IllegalArgumentException("Invalid JSON fraction at $start")
                }
            }
            if (peek() == 'e' || peek() == 'E') {
                isFloat = true
                pos++
                if (peek() == '+' || peek() == '-') pos++
                val expStart = pos
                while (pos < text.length && text[pos] in '0'..'9') pos++
                if (pos == expStart) {
                    throw IllegalArgumentException("Invalid JSON exponent at $start")
                }
            }
            val token = text.substring(start, pos)
            return if (isFloat) {
                val d = token.toDoubleOrNull()
                    ?.takeIf { it.isFinite() }
                    ?: throw IllegalArgumentException("Non-finite JSON number '$token'")
                d
            } else {
                token.toLongOrNull()
                    ?: token.toDoubleOrNull()?.takeIf { it.isFinite() }
                    ?: throw IllegalArgumentException("Invalid JSON integer '$token'")
            }
        }

        companion object {
            private const val MAX_JSON_DEPTH = 64
        }

        private fun parseLiteral(expected: String, result: Any?): Any? {
            if (text.regionMatches(pos, expected, 0, expected.length)) {
                pos += expected.length
                return result
            }
            throw IllegalArgumentException("Expected '$expected' at $pos")
        }

        private fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        private fun peek(): Char? = if (pos < text.length) text[pos] else null

        private fun expect(ch: Char) {
            if (pos >= text.length || text[pos] != ch) {
                throw IllegalArgumentException("Expected '$ch' at $pos")
            }
            pos++
        }
    }
}
