package com.voltlog.battery.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.voltlog.battery.R
import com.voltlog.battery.data.local.BatterySampleEntity
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.domain.HealthTrendPoint
import com.voltlog.battery.ui.theme.ChargingGreen
import com.voltlog.battery.ui.theme.DischargingCoral
import com.voltlog.battery.ui.theme.FullTeal
import com.voltlog.battery.ui.theme.IdleIndigo
import com.voltlog.battery.ui.theme.TempAmber
import com.voltlog.battery.ui.theme.TempHotRed
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MAX_RENDER_POINTS = 180

private fun mapTimeX(
    timestampMs: Long,
    index: Int,
    totalCount: Int,
    minTs: Long,
    maxTs: Long,
    width: Float
): Float {
    val span = maxTs - minTs
    return if (span > 0L) {
        ((timestampMs - minTs).toDouble() / span.toDouble()).toFloat().coerceIn(0f, 1f) * width
    } else {
        val denom = (totalCount - 1).coerceAtLeast(1)
        (index.toFloat() / denom.toFloat()).coerceIn(0f, 1f) * width
    }
}

private fun <T> downsampleEvenly(items: List<T>, maxPoints: Int = MAX_RENDER_POINTS): List<T> {
    if (items.size <= maxPoints || maxPoints < 2) return items
    val result = ArrayList<T>(maxPoints)
    val step = (items.size - 1).toDouble() / (maxPoints - 1).toDouble()
    for (i in 0 until maxPoints) {
        val idx = (i * step).roundToInt().coerceIn(0, items.lastIndex)
        result.add(items[idx])
    }
    return result
}

@Composable
fun LiveCurrentWaveformChart(
    readings: List<LiveBatteryReading>,
    modifier: Modifier = Modifier
) {
    val values = remember(readings) {
        readings.mapNotNull { it.currentNowMa?.takeIf(Double::isFinite) }
    }
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    if (values.size < 2) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(140.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "…",
                style = MaterialTheme.typography.bodyMedium,
                color = labelColor
            )
        }
        return
    }

    val rawMin = values.minOrNull() ?: 0.0
    val rawMax = values.maxOrNull() ?: 0.0
    val yMin = min(rawMin, 0.0) - max(abs(rawMin) * 0.12, 80.0)
    val yMax = max(rawMax, 0.0) + max(abs(rawMax) * 0.12, 80.0)
    val yRange = (yMax - yMin).coerceAtLeast(100.0)
    val segFill = remember { Path() }
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Max ${FormatUtils.formatSignedMa(rawMax)}",
                style = MaterialTheme.typography.labelMedium,
                color = if (rawMax >= 0) ChargingGreen else DischargingCoral
            )
            Text(
                text = "Min ${FormatUtils.formatSignedMa(rawMin)}",
                style = MaterialTheme.typography.labelMedium,
                color = if (rawMin >= 0) ChargingGreen else DischargingCoral
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp)
        ) {
            val w = size.width
            val h = size.height

            fun mapY(v: Double): Float {
                val frac = ((v - yMin) / yRange).toFloat().coerceIn(0f, 1f)
                return h - (frac * h)
            }

            // Gridlines
            val zeroY = mapY(0.0)
            drawLine(
                color = gridColor.copy(alpha = 0.7f),
                start = Offset(0f, zeroY),
                end = Offset(w, zeroY),
                strokeWidth = 1.5f,
                pathEffect = dash
            )
            drawLine(
                color = gridColor,
                start = Offset(0f, h * 0.25f),
                end = Offset(w, h * 0.25f),
                strokeWidth = 1f
            )
            drawLine(
                color = gridColor,
                start = Offset(0f, h * 0.75f),
                end = Offset(w, h * 0.75f),
                strokeWidth = 1f
            )

            val stepX = w / (values.size - 1).coerceAtLeast(1)

            fun drawFilledSubSegment(
                sx1: Float,
                sy1: Float,
                sx2: Float,
                sy2: Float,
                color: Color
            ) {
                segFill.reset()
                segFill.moveTo(sx1, zeroY)
                segFill.lineTo(sx1, sy1)
                segFill.lineTo(sx2, sy2)
                segFill.lineTo(sx2, zeroY)
                segFill.close()
                drawPath(
                    path = segFill,
                    color = color.copy(alpha = 0.14f)
                )
                drawLine(
                    color = color,
                    start = Offset(sx1, sy1),
                    end = Offset(sx2, sy2),
                    strokeWidth = 3.5f,
                    cap = StrokeCap.Round
                )
            }

            // Draw per-segment filled area and color-coded line; split segments that cross 0 mA
            // right at the zero axis so filled polygons stay convex (never self-intersecting bowties).
            for (i in 0 until values.lastIndex) {
                val v1 = values[i]
                val v2 = values[i + 1]
                val x1 = i * stepX
                val y1 = mapY(v1)
                val x2 = (i + 1) * stepX
                val y2 = mapY(v2)
                val crossesZero = (v1 > 0.0 && v2 < 0.0) || (v1 < 0.0 && v2 > 0.0)

                if (crossesZero) {
                    val t = (v1 / (v1 - v2)).toFloat().coerceIn(0f, 1f)
                    val xCross = x1 + (x2 - x1) * t
                    val color1 = if (v1 >= 0.0) ChargingGreen else DischargingCoral
                    val color2 = if (v2 >= 0.0) ChargingGreen else DischargingCoral
                    drawFilledSubSegment(x1, y1, xCross, zeroY, color1)
                    drawFilledSubSegment(xCross, zeroY, x2, y2, color2)
                } else {
                    val segColor = if (v1 < 0.0 || v2 < 0.0) DischargingCoral else ChargingGreen
                    drawFilledSubSegment(x1, y1, x2, y2, segColor)
                }
            }

            // Latest reading dot
            val dominantColor = if (values.last() >= 0.0) ChargingGreen else DischargingCoral
            val lastX = (values.size - 1) * stepX
            val lastY = mapY(values.last())
            drawCircle(
                color = dominantColor,
                radius = 5.5f,
                center = Offset(lastX, lastY)
            )
        }
    }
}

@Composable
fun BatteryLevelTimelineChart(
    samples: List<BatterySampleEntity>,
    modifier: Modifier = Modifier
) {
    val points = remember(samples) { downsampleEvenly(samples) }
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    if (points.size < 2) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(100.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.chart_insufficient_data),
                style = MaterialTheme.typography.bodyMedium,
                color = labelColor
            )
        }
        return
    }

    val minTs = points.first().timestampMs
    val maxTs = points.last().timestampMs
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) }

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(155.dp)
        ) {
            val w = size.width
            val h = size.height

            listOf(20, 50, 80).forEach { pct ->
                val y = h - (pct / 100f) * h
                drawLine(
                    color = gridColor,
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1f,
                    pathEffect = dash
                )
            }

            for (i in 0 until points.lastIndex) {
                val p1 = points[i]
                val p2 = points[i + 1]
                val x1 = mapTimeX(p1.timestampMs, i, points.size, minTs, maxTs, w)
                val y1 = h - (p1.levelPercent.coerceIn(0, 100) / 100f) * h
                val x2 = mapTimeX(p2.timestampMs, i + 1, points.size, minTs, maxTs, w)
                val y2 = h - (p2.levelPercent.coerceIn(0, 100) / 100f) * h

                drawLine(
                    color = FormatUtils.modeColor(p2.mode),
                    start = Offset(x1, y1),
                    end = Offset(x2, y2),
                    strokeWidth = 4f,
                    cap = StrokeCap.Round
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = FormatUtils.formatDateTime(minTs),
                style = MaterialTheme.typography.labelMedium,
                color = labelColor
            )
            Text(
                text = "0% – 100%",
                style = MaterialTheme.typography.labelMedium,
                color = labelColor
            )
            Text(
                text = FormatUtils.formatDateTime(maxTs),
                style = MaterialTheme.typography.labelMedium,
                color = labelColor
            )
        }
    }
}

@Composable
fun CurrentOrPowerHistoryChart(
    samples: List<BatterySampleEntity>,
    showWatts: Boolean,
    modifier: Modifier = Modifier
) {
    val validSamples = remember(samples, showWatts) {
        val filtered = samples.filter { s ->
            if (showWatts) s.powerW?.isFinite() == true else s.currentNowMa?.isFinite() == true
        }
        downsampleEvenly(filtered)
    }
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    if (validSamples.size < 2) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(100.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.chart_insufficient_data),
                style = MaterialTheme.typography.bodyMedium,
                color = labelColor
            )
        }
        return
    }

    val values = remember(validSamples, showWatts) {
        validSamples.map { s ->
            if (showWatts) (s.powerW ?: 0.0) else (s.currentNowMa ?: 0.0)
        }
    }
    val rawMin = values.minOrNull() ?: 0.0
    val rawMax = values.maxOrNull() ?: 0.0
    val padding = if (showWatts) 1.0 else 100.0
    val yMin = min(rawMin, 0.0) - max(abs(rawMin) * 0.1, padding)
    val yMax = max(rawMax, 0.0) + max(abs(rawMax) * 0.1, padding)
    val yRange = (yMax - yMin).coerceAtLeast(if (showWatts) 2.0 else 200.0)

    val minTs = validSamples.first().timestampMs
    val maxTs = validSamples.last().timestampMs
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val maxStr = if (showWatts) FormatUtils.formatSignedWatts(rawMax) else FormatUtils.formatSignedMa(rawMax)
            val minStr = if (showWatts) FormatUtils.formatSignedWatts(rawMin) else FormatUtils.formatSignedMa(rawMin)
            Text(
                text = "Max $maxStr",
                style = MaterialTheme.typography.labelMedium,
                color = if (rawMax >= 0) ChargingGreen else DischargingCoral
            )
            Text(
                text = "Min $minStr",
                style = MaterialTheme.typography.labelMedium,
                color = if (rawMin >= 0) ChargingGreen else DischargingCoral
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(155.dp)
        ) {
            val w = size.width
            val h = size.height

            fun mapY(v: Double): Float {
                val frac = ((v - yMin) / yRange).toFloat().coerceIn(0f, 1f)
                return h - (frac * h)
            }

            val zeroY = mapY(0.0)
            drawLine(
                color = gridColor.copy(alpha = 0.8f),
                start = Offset(0f, zeroY),
                end = Offset(w, zeroY),
                strokeWidth = 1.5f,
                pathEffect = dash
            )

            for (i in 0 until validSamples.lastIndex) {
                val v1 = values[i]
                val v2 = values[i + 1]
                val x1 = mapTimeX(validSamples[i].timestampMs, i, validSamples.size, minTs, maxTs, w)
                val y1 = mapY(v1)
                val x2 = mapTimeX(validSamples[i + 1].timestampMs, i + 1, validSamples.size, minTs, maxTs, w)
                val y2 = mapY(v2)
                val crossesZero = (v1 > 0.0 && v2 < 0.0) || (v1 < 0.0 && v2 > 0.0)
                if (crossesZero) {
                    val t = (v1 / (v1 - v2)).toFloat().coerceIn(0f, 1f)
                    val xCross = x1 + (x2 - x1) * t
                    drawLine(
                        color = if (v1 >= 0.0) ChargingGreen else DischargingCoral,
                        start = Offset(x1, y1),
                        end = Offset(xCross, zeroY),
                        strokeWidth = 3.5f,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = if (v2 >= 0.0) ChargingGreen else DischargingCoral,
                        start = Offset(xCross, zeroY),
                        end = Offset(x2, y2),
                        strokeWidth = 3.5f,
                        cap = StrokeCap.Round
                    )
                } else {
                    val color = if (v1 < 0.0 || v2 < 0.0) DischargingCoral else ChargingGreen
                    drawLine(
                        color = color,
                        start = Offset(x1, y1),
                        end = Offset(x2, y2),
                        strokeWidth = 3.5f,
                        cap = StrokeCap.Round
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = FormatUtils.formatDateTime(minTs),
                style = MaterialTheme.typography.labelMedium,
                color = labelColor
            )
            Text(
                text = FormatUtils.formatDateTime(maxTs),
                style = MaterialTheme.typography.labelMedium,
                color = labelColor
            )
        }
    }
}

@Composable
fun TemperatureHistoryChart(
    samples: List<BatterySampleEntity>,
    modifier: Modifier = Modifier
) {
    val points = remember(samples) { downsampleEvenly(samples) }
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    if (points.size < 2) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(100.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.chart_insufficient_data),
                style = MaterialTheme.typography.bodyMedium,
                color = labelColor
            )
        }
        return
    }

    val temps = remember(points) { points.map { it.temperatureC } }
    val minT = min(temps.minOrNull() ?: 20.0, 20.0) - 2.0
    val maxT = max(temps.maxOrNull() ?: 40.0, 42.0) + 2.0
    val tRange = (maxT - minT).coerceAtLeast(10.0)

    val minTs = points.first().timestampMs
    val maxTs = points.last().timestampMs
    val tempPath = remember { Path() }
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Min ${String.format(Locale.getDefault(), "%.1f °C", temps.minOrNull() ?: 0.0)}",
                style = MaterialTheme.typography.labelMedium,
                color = labelColor
            )
            val peakT = temps.maxOrNull() ?: 0.0
            Text(
                text = "Max ${String.format(Locale.getDefault(), "%.1f °C", peakT)}",
                style = MaterialTheme.typography.labelMedium,
                color = if (peakT >= 40.0) TempHotRed else TempAmber
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(125.dp)
        ) {
            val w = size.width
            val h = size.height

            fun mapY(t: Double): Float {
                val frac = ((t - minT) / tRange).toFloat().coerceIn(0f, 1f)
                return h - (frac * h)
            }

            // 40°C thermal caution line
            val y40 = mapY(40.0)
            drawLine(
                color = TempHotRed.copy(alpha = 0.45f),
                start = Offset(0f, y40),
                end = Offset(w, y40),
                strokeWidth = 1.5f,
                pathEffect = dash
            )

            // 30°C reference line
            val y30 = mapY(30.0)
            drawLine(
                color = gridColor,
                start = Offset(0f, y30),
                end = Offset(w, y30),
                strokeWidth = 1f,
                pathEffect = dash
            )

            tempPath.reset()
            points.forEachIndexed { i, p ->
                val x = mapTimeX(p.timestampMs, i, points.size, minTs, maxTs, w)
                val y = mapY(p.temperatureC)
                if (i == 0) tempPath.moveTo(x, y) else tempPath.lineTo(x, y)
            }
            drawPath(
                path = tempPath,
                color = TempAmber,
                style = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = FormatUtils.formatDateTime(minTs),
                style = MaterialTheme.typography.labelMedium,
                color = labelColor
            )
            Text(
                text = FormatUtils.formatDateTime(maxTs),
                style = MaterialTheme.typography.labelMedium,
                color = labelColor
            )
        }
    }
}

@Composable
fun ModeBreakdownBar(
    dischargeMs: Long,
    idleMs: Long,
    chargingMs: Long,
    fullPluggedMs: Long,
    modifier: Modifier = Modifier
) {
    val total = (dischargeMs + idleMs + chargingMs + fullPluggedMs).coerceAtLeast(1L)
    val segments = listOf(
        Triple(stringResource(R.string.mode_discharging), dischargeMs, DischargingCoral),
        Triple(stringResource(R.string.mode_idle), idleMs, IdleIndigo),
        Triple(stringResource(R.string.mode_charging), chargingMs, ChargingGreen),
        Triple(stringResource(R.string.mode_full_plugged), fullPluggedMs, FullTeal)
    )

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
        ) {
            segments.forEach { (_, duration, color) ->
                val weight = duration.toFloat() / total.toFloat()
                if (weight > 0.005f) {
                    Box(
                        modifier = Modifier
                            .weight(weight)
                            .height(14.dp)
                            .background(color)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            segments.forEach { (label, duration, color) ->
                if (duration > 0L) {
                    val pct = (duration * 100.0 / total)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(color)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Text(
                            text = "${FormatUtils.formatDurationMs(duration)} (${String.format(Locale.getDefault(), "%.0f%%", pct)})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun BatteryHealthTrendChart(
    points: List<HealthTrendPoint>,
    designCapacityMah: Int,
    modifier: Modifier = Modifier
) {
    val displayPoints = remember(points) { downsampleEvenly(points, maxPoints = 40) }
    if (displayPoints.size < 2) return
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val linePath = remember { Path() }
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) }

    val capacities = remember(displayPoints) { displayPoints.map { it.estimatedCapacityMah } }
    val designDouble = designCapacityMah.coerceAtLeast(500).toDouble()
    val rawMin = min(capacities.minOrNull() ?: designDouble, designDouble * 0.85)
    val rawMax = max(capacities.maxOrNull() ?: designDouble, designDouble * 1.02)
    val yMin = rawMin - 120.0
    val yMax = rawMax + 120.0
    val yRange = (yMax - yMin).coerceAtLeast(300.0)
    val minTs = displayPoints.first().timestampMs
    val maxTs = displayPoints.last().timestampMs

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.health_trend_title),
                style = MaterialTheme.typography.labelMedium,
                color = labelColor
            )
            Text(
                text = "${FormatUtils.formatMah(capacities.minOrNull())} – ${FormatUtils.formatMah(capacities.maxOrNull())}",
                style = MaterialTheme.typography.labelMedium,
                color = FullTeal
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(105.dp)
        ) {
            val w = size.width
            val h = size.height

            fun mapY(v: Double): Float {
                val frac = ((v - yMin) / yRange).toFloat().coerceIn(0f, 1f)
                return h - (frac * h)
            }

            // Nominal design capacity reference line
            val designY = mapY(designDouble)
            drawLine(
                color = gridColor.copy(alpha = 0.8f),
                start = Offset(0f, designY),
                end = Offset(w, designY),
                strokeWidth = 1.5f,
                pathEffect = dash
            )

            linePath.reset()
            displayPoints.forEachIndexed { idx, pt ->
                val x = mapTimeX(pt.timestampMs, idx, displayPoints.size, minTs, maxTs, w)
                val y = mapY(pt.estimatedCapacityMah)
                if (idx == 0) linePath.moveTo(x, y) else linePath.lineTo(x, y)
            }
            drawPath(
                path = linePath,
                color = FullTeal,
                style = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            displayPoints.forEachIndexed { idx, pt ->
                val x = mapTimeX(pt.timestampMs, idx, displayPoints.size, minTs, maxTs, w)
                val y = mapY(pt.estimatedCapacityMah)
                drawCircle(
                    color = FullTeal,
                    radius = 4.5f,
                    center = Offset(x, y)
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = FormatUtils.formatDateOnly(minTs),
                style = MaterialTheme.typography.labelMedium,
                color = labelColor
            )
            Text(
                text = FormatUtils.formatDateOnly(maxTs),
                style = MaterialTheme.typography.labelMedium,
                color = labelColor
            )
        }
    }
}

data class ChargingCurvePoint(
    val levelPercent: Int,
    val avgPowerW: Double,
    val avgTempC: Double
)

internal fun buildChargingCurvePoints(samples: List<BatterySampleEntity>): List<ChargingCurvePoint> {
    return samples
        .asSequence()
        .filter { s ->
            val p = s.powerW
            p != null && p.isFinite() && p > 0.0 && s.levelPercent in 0..100
        }
        .groupBy { it.levelPercent }
        .entries
        .sortedBy { it.key }
        .map { (level, bucket) ->
            ChargingCurvePoint(
                levelPercent = level,
                avgPowerW = bucket.mapNotNull { it.powerW }.average(),
                avgTempC = bucket.map { it.temperatureC }.average()
            )
        }
}

@Composable
fun ChargingCurveChart(
    samples: List<BatterySampleEntity>,
    modifier: Modifier = Modifier
) {
    val curvePoints = remember(samples) { buildChargingCurvePoints(samples) }
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    if (curvePoints.size < 2) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(100.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.chart_insufficient_data),
                style = MaterialTheme.typography.bodyMedium,
                color = labelColor
            )
        }
        return
    }

    val minLevel = curvePoints.first().levelPercent
    val maxLevel = curvePoints.last().levelPercent
    val levelSpan = (maxLevel - minLevel).coerceAtLeast(1)

    val peakPowerW = curvePoints.maxOf { it.avgPowerW }
    val maxPowerY = max(peakPowerW * 1.15, 5.0)

    val minTemp = min(curvePoints.minOf { it.avgTempC }, 22.0) - 2.0
    val maxTemp = max(curvePoints.maxOf { it.avgTempC }, 42.0) + 2.0
    val tempRange = (maxTemp - minTemp).coerceAtLeast(10.0)

    val powerPath = remember { Path() }
    val powerFillPath = remember { Path() }
    val tempPath = remember { Path() }
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val maxShort = stringResource(R.string.label_max_short)
            Text(
                text = "$maxShort ${FormatUtils.formatAbsWatts(peakPowerW)}",
                style = MaterialTheme.typography.labelMedium,
                color = ChargingGreen
            )
            Text(
                text = "$maxShort ${FormatUtils.formatTempC(curvePoints.maxOf { it.avgTempC })}",
                style = MaterialTheme.typography.labelMedium,
                color = TempAmber
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
        ) {
            val w = size.width
            val h = size.height

            fun mapX(level: Int): Float =
                ((level - minLevel).toFloat() / levelSpan.toFloat()).coerceIn(0f, 1f) * w

            fun mapPowerY(watts: Double): Float {
                val frac = (watts / maxPowerY).toFloat().coerceIn(0f, 1f)
                return h - frac * h
            }

            fun mapTempY(tempC: Double): Float {
                val frac = ((tempC - minTemp) / tempRange).toFloat().coerceIn(0f, 1f)
                return h - frac * h
            }

            // Horizontal reference gridlines
            listOf(0.25f, 0.5f, 0.75f).forEach { f ->
                drawLine(
                    color = gridColor,
                    start = Offset(0f, h * f),
                    end = Offset(w, h * f),
                    strokeWidth = 1f
                )
            }

            // 80% CC -> CV taper milestone vertical marker
            if (80 in minLevel..maxLevel) {
                val x80 = mapX(80)
                drawLine(
                    color = FullTeal.copy(alpha = 0.7f),
                    start = Offset(x80, 0f),
                    end = Offset(x80, h),
                    strokeWidth = 2f,
                    pathEffect = dash
                )
            }

            powerPath.reset()
            powerFillPath.reset()
            tempPath.reset()

            curvePoints.forEachIndexed { idx, pt ->
                val x = mapX(pt.levelPercent)
                val py = mapPowerY(pt.avgPowerW)
                val ty = mapTempY(pt.avgTempC)
                if (idx == 0) {
                    powerPath.moveTo(x, py)
                    powerFillPath.moveTo(x, h)
                    powerFillPath.lineTo(x, py)
                    tempPath.moveTo(x, ty)
                } else {
                    powerPath.lineTo(x, py)
                    powerFillPath.lineTo(x, py)
                    tempPath.lineTo(x, ty)
                }
            }
            val lastX = mapX(curvePoints.last().levelPercent)
            powerFillPath.lineTo(lastX, h)
            powerFillPath.close()

            drawPath(
                path = powerFillPath,
                color = ChargingGreen.copy(alpha = 0.14f)
            )
            drawPath(
                path = powerPath,
                color = ChargingGreen,
                style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawPath(
                path = tempPath,
                color = TempAmber,
                style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "$minLevel%",
                style = MaterialTheme.typography.labelMedium,
                color = labelColor
            )
            if (80 in (minLevel + 1) until maxLevel) {
                Text(
                    text = "80% CC/CV",
                    style = MaterialTheme.typography.labelMedium,
                    color = FullTeal
                )
            }
            Text(
                text = "$maxLevel%",
                style = MaterialTheme.typography.labelMedium,
                color = labelColor
            )
        }
    }
}
