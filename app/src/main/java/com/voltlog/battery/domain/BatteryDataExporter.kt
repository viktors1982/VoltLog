package com.voltlog.battery.domain

import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.local.BatterySessionEntity
import com.voltlog.battery.data.local.ChargerBenchmarkEntity
import com.voltlog.battery.data.model.SessionMode
import java.time.Instant
import java.util.Locale

data class ExportDeviceInfo(
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdkInt: Int,
    val designCapacityMah: Int
)

/**
 * Exports recorded battery telemetry into RFC-4180 CSV (always using Locale.US decimal dots
 * so spreadsheets and Python/Pandas parse reliably on Latvian/European locales) and JSON.
 *
 * Provides both streaming [Appendable]/[java.io.Writer] paged APIs for constant-memory exports
 * on multi-week logs and convenience in-memory [String] helpers.
 */
object BatteryDataExporter {

    private const val SAMPLES_CSV_HEADER =
        "timestamp_iso,timestamp_ms,elapsed_realtime_ms,uptime_ms,session_id,mode,level_pct," +
            "current_now_ma,current_avg_ma,power_mw,voltage_mv,temp_c,charge_counter_mah," +
            "plug_type,charge_status,health,screen_on,power_save,cycle_count,raw_current_now,network_type," +
            "brightness_pct,refresh_hz,energy_counter_nwh"

    private const val SESSIONS_CSV_HEADER =
        "session_id,mode,plug_type,is_active,start_iso,end_iso,duration_sec,awake_sec," +
            "deep_sleep_sec,deep_sleep_pct,start_level_pct,end_level_pct,level_delta_pct," +
            "charge_delta_mah,rate_pct_per_hour,avg_current_ma,peak_abs_current_ma," +
            "avg_power_w,peak_abs_power_w,avg_temp_c,max_temp_c,min_voltage_mv,max_voltage_mv,sample_count,tag,note,exclude_from_health"

    private const val BENCHMARKS_CSV_HEADER =
        "benchmark_id,label,plug_type,timestamp_iso,timestamp_ms,duration_sec," +
            "start_level_pct,end_level_pct,avg_current_ma,peak_current_ma," +
            "avg_power_w,peak_power_w,min_voltage_mv,max_voltage_mv," +
            "start_temp_c,end_temp_c,temp_delta_c,stability_pct,grade,sample_count"

    fun writeSamplesCsvHeader(out: Appendable) {
        out.append(SAMPLES_CSV_HEADER).append('\n')
    }

    fun writeSamplesCsvRows(out: Appendable, samples: Iterable<BatterySampleEntity>) {
        for (s in samples) {
            out.append(csvField(Instant.ofEpochMilli(s.timestampMs).toString())).append(',')
            out.append(s.timestampMs.toString()).append(',')
            out.append(s.elapsedRealtimeMs.toString()).append(',')
            out.append(s.uptimeMs.toString()).append(',')
            out.append(s.sessionId.toString()).append(',')
            out.append(csvField(s.mode.name)).append(',')
            out.append(s.levelPercent.toString()).append(',')
            out.append(fmtDouble(s.currentNowMa, 2)).append(',')
            out.append(fmtDouble(s.currentAvgMa, 2)).append(',')
            out.append(fmtDouble(s.powerMw, 1)).append(',')
            out.append(s.voltageMv.toString()).append(',')
            out.append(String.format(Locale.US, "%.1f", s.temperatureTenthsC / 10.0)).append(',')
            out.append(fmtDouble(s.chargeCounterUah?.div(1000.0), 2)).append(',')
            out.append(csvField(s.plugType.name)).append(',')
            out.append(csvField(s.chargeStatus.name)).append(',')
            out.append(csvField(s.health.name)).append(',')
            out.append(s.isScreenOn.toString()).append(',')
            out.append(s.isPowerSaveMode.toString()).append(',')
            out.append(s.cycleCount?.toString().orEmpty()).append(',')
            out.append(s.rawCurrentNow?.toString().orEmpty()).append(',')
            out.append(csvField(s.networkType.name)).append(',')
            out.append(s.brightnessPercent?.toString().orEmpty()).append(',')
            out.append(s.refreshRateHz?.toString().orEmpty()).append(',')
            out.append(s.energyCounterNwh?.toString().orEmpty())
            out.append('\n')
        }
    }

    suspend fun writeSamplesCsvPaged(
        out: Appendable,
        fetchNextPage: suspend (afterId: Long) -> List<BatterySampleEntity>
    ): Int {
        writeSamplesCsvHeader(out)
        var afterId = 0L
        var total = 0
        while (true) {
            val page = fetchNextPage(afterId)
            if (page.isEmpty()) break
            writeSamplesCsvRows(out, page)
            total += page.size
            val nextAfterId = page.last().id
            if (nextAfterId <= afterId) break
            afterId = nextAfterId
        }
        return total
    }

    fun exportSamplesCsv(samples: List<BatterySampleEntity>): String {
        val sb = StringBuilder(samples.size * 140 + 256)
        writeSamplesCsvHeader(sb)
        writeSamplesCsvRows(sb, samples)
        return sb.toString()
    }

    fun writeSessionsCsvHeader(out: Appendable) {
        out.append(SESSIONS_CSV_HEADER).append('\n')
    }

    fun writeSessionsCsvRows(
        out: Appendable,
        sessions: Iterable<BatterySessionEntity>,
        designCapacityMah: Int
    ) {
        for (session in sessions) {
            val m = BatteryAnalyticsEngine.computeSessionMetrics(session, designCapacityMah)
            out.append(session.id.toString()).append(',')
            out.append(csvField(session.mode.name)).append(',')
            out.append(csvField(session.plugType.name)).append(',')
            out.append(session.isActive.toString()).append(',')
            out.append(csvField(Instant.ofEpochMilli(session.startTimeMs).toString())).append(',')
            out.append(csvField(Instant.ofEpochMilli(session.endTimeMs).toString())).append(',')
            out.append((m.durationMs / 1000L).toString()).append(',')
            out.append(m.awakeDurationMs?.div(1000L)?.toString().orEmpty()).append(',')
            out.append(m.deepSleepDurationMs?.div(1000L)?.toString().orEmpty()).append(',')
            out.append(fmtDouble(m.deepSleepPercent, 2)).append(',')
            out.append(session.startLevel.toString()).append(',')
            out.append(session.endLevel.toString()).append(',')
            out.append(m.levelDelta.toString()).append(',')
            out.append(fmtDouble(m.chargeDeltaMah, 2)).append(',')
            out.append(fmtDouble(m.ratePercentPerHour, 3)).append(',')
            out.append(fmtDouble(m.effectiveAvgCurrentMa, 2)).append(',')
            out.append(fmtDouble(exportedPeakAbsCurrentMa(session), 2)).append(',')
            out.append(fmtDouble(m.effectiveAvgPowerW, 3)).append(',')
            out.append(fmtDouble(exportedPeakAbsPowerW(session), 3)).append(',')
            out.append(fmtDouble(session.avgTempC, 1)).append(',')
            out.append(fmtDouble(session.maxTempC, 1)).append(',')
            out.append(session.minVoltageMv.toString()).append(',')
            out.append(session.maxVoltageMv.toString()).append(',')
            out.append(session.sampleCount.toString()).append(',')
            out.append(csvField(session.tag)).append(',')
            out.append(csvField(session.note)).append(',')
            out.append(session.excludeFromHealth.toString())
            out.append('\n')
        }
    }

    suspend fun writeSessionsCsvPaged(
        out: Appendable,
        designCapacityMah: Int,
        fetchNextPage: suspend (afterId: Long) -> List<BatterySessionEntity>
    ): Int {
        writeSessionsCsvHeader(out)
        var afterId = 0L
        var total = 0
        while (true) {
            val page = fetchNextPage(afterId)
            if (page.isEmpty()) break
            writeSessionsCsvRows(out, page, designCapacityMah)
            total += page.size
            val nextAfterId = page.last().id
            if (nextAfterId <= afterId) break
            afterId = nextAfterId
        }
        return total
    }

    fun exportSessionsCsv(
        sessions: List<BatterySessionEntity>,
        designCapacityMah: Int
    ): String {
        val sb = StringBuilder(sessions.size * 180 + 256)
        writeSessionsCsvHeader(sb)
        writeSessionsCsvRows(sb, sessions, designCapacityMah)
        return sb.toString()
    }

    fun writeBenchmarksCsvHeader(out: Appendable) {
        out.append(BENCHMARKS_CSV_HEADER).append('\n')
    }

    fun writeBenchmarksCsvRows(out: Appendable, benchmarks: Iterable<ChargerBenchmarkEntity>) {
        for (b in benchmarks) {
            val grade = ChargerBenchmarkEngine.computeGrade(b)
            out.append(b.id.toString()).append(',')
            out.append(csvField(b.label)).append(',')
            out.append(csvField(b.plugType.name)).append(',')
            out.append(csvField(Instant.ofEpochMilli(b.timestampMs).toString())).append(',')
            out.append(b.timestampMs.toString()).append(',')
            out.append(b.durationSec.toString()).append(',')
            out.append(b.startLevelPercent.toString()).append(',')
            out.append(b.endLevelPercent.toString()).append(',')
            out.append(fmtDouble(b.avgCurrentMa, 2)).append(',')
            out.append(fmtDouble(b.peakCurrentMa, 2)).append(',')
            out.append(fmtDouble(b.avgPowerW, 3)).append(',')
            out.append(fmtDouble(b.peakPowerW, 3)).append(',')
            out.append(b.minVoltageMv.toString()).append(',')
            out.append(b.maxVoltageMv.toString()).append(',')
            out.append(fmtDouble(b.startTempC, 1)).append(',')
            out.append(fmtDouble(b.endTempC, 1)).append(',')
            out.append(fmtDouble(b.tempDeltaC, 2)).append(',')
            out.append(fmtDouble(b.stabilityPercent, 2)).append(',')
            out.append(csvField(grade.badge)).append(',')
            out.append(b.sampleCount.toString())
            out.append('\n')
        }
    }

    suspend fun writeBenchmarksCsvPaged(
        out: Appendable,
        fetchNextPage: suspend (afterId: Long) -> List<ChargerBenchmarkEntity>
    ): Int {
        writeBenchmarksCsvHeader(out)
        var afterId = 0L
        var total = 0
        while (true) {
            val page = fetchNextPage(afterId)
            if (page.isEmpty()) break
            writeBenchmarksCsvRows(out, page)
            total += page.size
            val nextAfterId = page.last().id
            if (nextAfterId <= afterId) break
            afterId = nextAfterId
        }
        return total
    }

    fun exportBenchmarksCsv(benchmarks: List<ChargerBenchmarkEntity>): String {
        val sb = StringBuilder(benchmarks.size * 160 + 256)
        writeBenchmarksCsvHeader(sb)
        writeBenchmarksCsvRows(sb, benchmarks)
        return sb.toString()
    }

    fun writeJson(
        out: Appendable,
        sessions: Iterable<BatterySessionEntity>,
        samples: Iterable<BatterySampleEntity>,
        deviceInfo: ExportDeviceInfo,
        benchmarks: Iterable<ChargerBenchmarkEntity> = emptyList()
    ) {
        writeJsonHeader(out, deviceInfo)

        var firstSession = true
        for (session in sessions) {
            if (!firstSession) {
                out.append(",\n")
            }
            firstSession = false
            writeSessionJsonObject(out, session, deviceInfo.designCapacityMah)
        }
        if (!firstSession) {
            out.append('\n')
        }

        writeJsonMiddle(out)

        var firstSample = true
        for (sample in samples) {
            if (!firstSample) {
                out.append(",\n")
            }
            firstSample = false
            writeSampleJsonObject(out, sample)
        }
        if (!firstSample) {
            out.append('\n')
        }

        writeJsonBenchmarksStart(out)

        var firstBenchmark = true
        for (benchmark in benchmarks) {
            if (!firstBenchmark) {
                out.append(",\n")
            }
            firstBenchmark = false
            writeBenchmarkJsonObject(out, benchmark)
        }
        if (!firstBenchmark) {
            out.append('\n')
        }

        writeJsonFooter(out)
    }

    suspend fun writeJsonPaged(
        out: Appendable,
        deviceInfo: ExportDeviceInfo,
        fetchNextSessionPage: suspend (afterId: Long) -> List<BatterySessionEntity>,
        fetchNextSamplePage: suspend (afterId: Long) -> List<BatterySampleEntity>,
        fetchNextBenchmarkPage: (suspend (afterId: Long) -> List<ChargerBenchmarkEntity>)? = null
    ) {
        writeJsonHeader(out, deviceInfo)

        var sessionAfterId = 0L
        var firstSession = true
        while (true) {
            val page = fetchNextSessionPage(sessionAfterId)
            if (page.isEmpty()) break
            for (session in page) {
                if (!firstSession) {
                    out.append(",\n")
                }
                firstSession = false
                writeSessionJsonObject(out, session, deviceInfo.designCapacityMah)
            }
            val nextAfterId = page.last().id
            if (nextAfterId <= sessionAfterId) break
            sessionAfterId = nextAfterId
        }
        if (!firstSession) {
            out.append('\n')
        }

        writeJsonMiddle(out)

        var sampleAfterId = 0L
        var firstSample = true
        while (true) {
            val page = fetchNextSamplePage(sampleAfterId)
            if (page.isEmpty()) break
            for (sample in page) {
                if (!firstSample) {
                    out.append(",\n")
                }
                firstSample = false
                writeSampleJsonObject(out, sample)
            }
            val nextAfterId = page.last().id
            if (nextAfterId <= sampleAfterId) break
            sampleAfterId = nextAfterId
        }
        if (!firstSample) {
            out.append('\n')
        }

        writeJsonBenchmarksStart(out)

        if (fetchNextBenchmarkPage != null) {
            var benchmarkAfterId = 0L
            var firstBenchmark = true
            while (true) {
                val page = fetchNextBenchmarkPage(benchmarkAfterId)
                if (page.isEmpty()) break
                for (benchmark in page) {
                    if (!firstBenchmark) {
                        out.append(",\n")
                    }
                    firstBenchmark = false
                    writeBenchmarkJsonObject(out, benchmark)
                }
                val nextAfterId = page.last().id
                if (nextAfterId <= benchmarkAfterId) break
                benchmarkAfterId = nextAfterId
            }
            if (!firstBenchmark) {
                out.append('\n')
            }
        }

        writeJsonFooter(out)
    }

    fun exportJson(
        sessions: List<BatterySessionEntity>,
        samples: List<BatterySampleEntity>,
        deviceInfo: ExportDeviceInfo,
        benchmarks: List<ChargerBenchmarkEntity> = emptyList()
    ): String {
        val sb = StringBuilder(sessions.size * 256 + samples.size * 220 + benchmarks.size * 220 + 512)
        writeJson(sb, sessions, samples, deviceInfo, benchmarks)
        return sb.toString()
    }

    private fun writeJsonHeader(out: Appendable, deviceInfo: ExportDeviceInfo) {
        out.append("{\n")
        out.append("  \"schemaVersion\": 1,\n")
        out.append("  \"exportedAt\": ").append(jsonString(Instant.now().toString())).append(",\n")
        out.append("  \"device\": {\n")
        out.append("    \"manufacturer\": ").append(jsonString(deviceInfo.manufacturer)).append(",\n")
        out.append("    \"model\": ").append(jsonString(deviceInfo.model)).append(",\n")
        out.append("    \"androidRelease\": ").append(jsonString(deviceInfo.androidRelease)).append(",\n")
        out.append("    \"sdkInt\": ").append(deviceInfo.sdkInt.toString()).append(",\n")
        out.append("    \"designCapacityMah\": ").append(deviceInfo.designCapacityMah.toString()).append("\n")
        out.append("  },\n")
        out.append("  \"sessions\": [\n")
    }

    private fun writeSessionJsonObject(
        out: Appendable,
        session: BatterySessionEntity,
        designCapacityMah: Int
    ) {
        val m = BatteryAnalyticsEngine.computeSessionMetrics(session, designCapacityMah)
        out.append("    {")
        out.append("\"id\":").append(session.id.toString()).append(',')
        out.append("\"mode\":").append(jsonString(session.mode.name)).append(',')
        out.append("\"plugType\":").append(jsonString(session.plugType.name)).append(',')
        out.append("\"isActive\":").append(session.isActive.toString()).append(',')
        out.append("\"startTimeMs\":").append(session.startTimeMs.toString()).append(',')
        out.append("\"endTimeMs\":").append(session.endTimeMs.toString()).append(',')
        out.append("\"durationMs\":").append(m.durationMs.toString()).append(',')
        out.append("\"awakeMs\":").append(jsonNumber(m.awakeDurationMs)).append(',')
        out.append("\"deepSleepMs\":").append(jsonNumber(m.deepSleepDurationMs)).append(',')
        out.append("\"deepSleepPct\":").append(jsonDouble(m.deepSleepPercent, 2)).append(',')
        out.append("\"startLevel\":").append(session.startLevel.toString()).append(',')
        out.append("\"endLevel\":").append(session.endLevel.toString()).append(',')
        out.append("\"chargeDeltaMah\":").append(jsonDouble(m.chargeDeltaMah, 2)).append(',')
        out.append("\"ratePctPerHour\":").append(jsonDouble(m.ratePercentPerHour, 3)).append(',')
        out.append("\"avgCurrentMa\":").append(jsonDouble(m.effectiveAvgCurrentMa, 2)).append(',')
        out.append("\"peakAbsCurrentMa\":").append(jsonDouble(exportedPeakAbsCurrentMa(session), 2)).append(',')
        out.append("\"avgPowerW\":").append(jsonDouble(m.effectiveAvgPowerW, 3)).append(',')
        out.append("\"peakAbsPowerW\":").append(jsonDouble(exportedPeakAbsPowerW(session), 3)).append(',')
        out.append("\"avgTempC\":").append(jsonDouble(session.avgTempC, 1)).append(',')
        out.append("\"maxTempC\":").append(jsonDouble(session.maxTempC, 1)).append(',')
        out.append("\"minVoltageMv\":").append(session.minVoltageMv.toString()).append(',')
        out.append("\"maxVoltageMv\":").append(session.maxVoltageMv.toString()).append(',')
        out.append("\"sampleCount\":").append(session.sampleCount.toString()).append(',')
        out.append("\"tag\":").append(jsonString(session.tag)).append(',')
        out.append("\"note\":").append(jsonString(session.note)).append(',')
        out.append("\"excludeFromHealth\":").append(session.excludeFromHealth.toString())
        out.append("}")
    }

    private fun writeJsonMiddle(out: Appendable) {
        out.append("  ],\n")
        out.append("  \"samples\": [\n")
    }

    private fun writeSampleJsonObject(out: Appendable, s: BatterySampleEntity) {
        out.append("    {")
        out.append("\"ts\":").append(s.timestampMs.toString()).append(',')
        out.append("\"sessionId\":").append(s.sessionId.toString()).append(',')
        out.append("\"mode\":").append(jsonString(s.mode.name)).append(',')
        out.append("\"level\":").append(s.levelPercent.toString()).append(',')
        out.append("\"currentMa\":").append(jsonDouble(s.currentNowMa, 2)).append(',')
        out.append("\"avgCurrentMa\":").append(jsonDouble(s.currentAvgMa, 2)).append(',')
        out.append("\"powerMw\":").append(jsonDouble(s.powerMw, 1)).append(',')
        out.append("\"voltageMv\":").append(s.voltageMv.toString()).append(',')
        out.append("\"tempC\":").append(jsonDouble(s.temperatureTenthsC / 10.0, 1)).append(',')
        out.append("\"chargeCounterUah\":").append(jsonNumber(s.chargeCounterUah)).append(',')
        out.append("\"plug\":").append(jsonString(s.plugType.name)).append(',')
        out.append("\"screenOn\":").append(s.isScreenOn.toString()).append(',')
        out.append("\"powerSave\":").append(s.isPowerSaveMode.toString()).append(',')
        out.append("\"rawCurrent\":").append(jsonNumber(s.rawCurrentNow?.toLong())).append(',')
        out.append("\"networkType\":").append(jsonString(s.networkType.name)).append(',')
        out.append("\"brightnessPct\":").append(jsonNumber(s.brightnessPercent?.toLong())).append(',')
        out.append("\"refreshHz\":").append(jsonNumber(s.refreshRateHz?.toLong())).append(',')
        out.append("\"energyCounterNwh\":").append(jsonNumber(s.energyCounterNwh))
        out.append("}")
    }

    private fun writeJsonBenchmarksStart(out: Appendable) {
        out.append("  ],\n")
        out.append("  \"benchmarks\": [\n")
    }

    private fun writeBenchmarkJsonObject(out: Appendable, b: ChargerBenchmarkEntity) {
        val grade = ChargerBenchmarkEngine.computeGrade(b)
        out.append("    {")
        out.append("\"id\":").append(b.id.toString()).append(',')
        out.append("\"label\":").append(jsonString(b.label)).append(',')
        out.append("\"plugType\":").append(jsonString(b.plugType.name)).append(',')
        out.append("\"timestampMs\":").append(b.timestampMs.toString()).append(',')
        out.append("\"durationSec\":").append(b.durationSec.toString()).append(',')
        out.append("\"startLevel\":").append(b.startLevelPercent.toString()).append(',')
        out.append("\"endLevel\":").append(b.endLevelPercent.toString()).append(',')
        out.append("\"avgCurrentMa\":").append(jsonDouble(b.avgCurrentMa, 2)).append(',')
        out.append("\"peakCurrentMa\":").append(jsonDouble(b.peakCurrentMa, 2)).append(',')
        out.append("\"avgPowerW\":").append(jsonDouble(b.avgPowerW, 3)).append(',')
        out.append("\"peakPowerW\":").append(jsonDouble(b.peakPowerW, 3)).append(',')
        out.append("\"minVoltageMv\":").append(b.minVoltageMv.toString()).append(',')
        out.append("\"maxVoltageMv\":").append(b.maxVoltageMv.toString()).append(',')
        out.append("\"startTempC\":").append(jsonDouble(b.startTempC, 1)).append(',')
        out.append("\"endTempC\":").append(jsonDouble(b.endTempC, 1)).append(',')
        out.append("\"tempDeltaC\":").append(jsonDouble(b.tempDeltaC, 2)).append(',')
        out.append("\"stabilityPct\":").append(jsonDouble(b.stabilityPercent, 2)).append(',')
        out.append("\"grade\":").append(jsonString(grade.badge)).append(',')
        out.append("\"sampleCount\":").append(b.sampleCount.toString())
        out.append("}")
    }

    private fun writeJsonFooter(out: Appendable) {
        out.append("  ]\n")
        out.append("}\n")
    }

    private fun exportedPeakAbsCurrentMa(session: BatterySessionEntity): Double? {
        if (session.mode == SessionMode.IDLE_SCREEN_OFF) return null
        if (session.currentSampleCount <= 0) return null
        return session.peakAbsCurrentMa
    }

    private fun exportedPeakAbsPowerW(session: BatterySessionEntity): Double? {
        if (session.mode == SessionMode.IDLE_SCREEN_OFF) return null
        if (session.powerSampleCount <= 0) return null
        return session.peakAbsPowerW
    }

    internal fun csvField(value: String): String {
        val needsQuoting = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (!needsQuoting) {
            value
        } else {
            val escaped = value.replace("\"", "\"\"")
            "\"$escaped\""
        }
    }

    internal fun jsonString(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append(String.format(Locale.US, "\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun fmtDouble(value: Double?, decimals: Int): String {
        if (value == null || !value.isFinite()) return ""
        return String.format(Locale.US, "%.${decimals}f", value)
    }

    private fun jsonDouble(value: Double?, decimals: Int): String {
        if (value == null || !value.isFinite()) return "null"
        return String.format(Locale.US, "%.${decimals}f", value)
    }

    private fun jsonNumber(value: Long?): String = value?.toString() ?: "null"
}
