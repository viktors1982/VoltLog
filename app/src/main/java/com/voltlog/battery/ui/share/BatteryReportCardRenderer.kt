package com.voltlog.battery.ui.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import com.voltlog.battery.R
import com.voltlog.battery.domain.BatteryHealthReport
import com.voltlog.battery.domain.NetworkDrainComparison
import com.voltlog.battery.domain.OvernightScorecard
import com.voltlog.battery.domain.SinceLastChargeStats
import com.voltlog.battery.ui.components.FormatUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow

data class ReportCardLabels(
    val badge: String,
    val sotHeader: String,
    val screenOffLabel: String,
    val activeDrainLabel: String,
    val overnightHeader: String,
    val deepSleepLabel: String,
    val healthHeader: String,
    val cyclesLabel: String,
    val networkHeader: String,
    val wifiLabel: String,
    val fiveGLabel: String,
    val fourGLabel: String,
    val footer: String
)

data class BatteryReportCardData(
    val deviceName: String,
    val androidVersion: String,
    val generatedAtText: String,
    val sotFormatted: String,
    val screenOffFormatted: String,
    val cycleRangeText: String?,
    val activeDrainRateText: String,
    val overnightGradeBadge: String?,
    val overnightDrainText: String?,
    val overnightDeepSleepText: String?,
    val healthPercentText: String?,
    val healthCapacityText: String?,
    val cycleCountText: String?,
    val wifiDrainText: String?,
    val fiveGDrainText: String?,
    val fourGDrainText: String?,
    val wifiBarFraction: Float,
    val fiveGBarFraction: Float,
    val fourGBarFraction: Float,
    val networkDeltaHighlight: String?,
    val labels: ReportCardLabels
)

/**
 * Pure Android [Canvas] renderer producing a crisp 1080×1350 (4:5) OLED pure-black battery report
 * card PNG ready for sharing to Reddit, X, Telegram, or Photos via [FileProvider].
 */
object BatteryReportCardRenderer {

    const val CARD_WIDTH_PX = 1080
    const val CARD_HEIGHT_PX = 1350

    private const val COLOR_BG = 0xFF000000.toInt()
    private const val COLOR_CARD = 0xFF0D141C.toInt()
    private const val COLOR_CARD_BORDER = 0xFF1F2D3B.toInt()
    private const val COLOR_TEXT_PRIMARY = 0xFFF2F6FA.toInt()
    private const val COLOR_TEXT_MUTED = 0xFF95A7B8.toInt()
    private const val COLOR_GREEN = 0xFF2EE59D.toInt()
    private const val COLOR_CORAL = 0xFFFF7A59.toInt()
    private const val COLOR_INDIGO = 0xFF7B9CFF.toInt()
    private const val COLOR_TEAL = 0xFF38BDF8.toInt()
    private const val COLOR_AMBER = 0xFFFFB74D.toInt()
    private const val COLOR_TRACK = 0xFF1D2834.toInt()
    private const val CARD_CACHE_MAX_AGE_MS = 24L * 3_600_000L

    fun buildData(
        context: Context,
        sinceLastCharge: SinceLastChargeStats?,
        overnight: OvernightScorecard?,
        healthReport: BatteryHealthReport?,
        networkComparison: NetworkDrainComparison?,
        designCapacityMah: Int,
        hardwareCycleCount: Int?
    ): BatteryReportCardData {
        val deviceName = FormatUtils.formatDeviceName(Build.MANUFACTURER, Build.MODEL)

        val sotStr = sinceLastCharge?.let { FormatUtils.formatDurationMs(it.screenOnDurationMs) } ?: "—"
        val screenOffStr = sinceLastCharge?.let { FormatUtils.formatDurationMs(it.screenOffDurationMs) } ?: "—"
        val cycleRange = sinceLastCharge?.let {
            "${it.startLevelPercent}% → ${it.currentLevelPercent}% (-${it.usedPercent}%)"
        }
        val activeDrainStr = sinceLastCharge?.avgScreenOnDrainPctPerHour?.let { rate ->
            formatNegativeRate(rate, decimals = 1)
        } ?: "—"

        val overnightDrain = overnight?.let {
            formatNegativeRate(it.drainPercentPerHour, decimals = 2)
        }
        val overnightDeepSleep = overnight?.deepSleepPercent?.let { FormatUtils.formatPercent(it) }

        val healthPct = healthReport?.healthPercent?.let { FormatUtils.formatPercent(it) }
        val healthCap = healthReport?.measuredFullCapacityMah?.let {
            "${FormatUtils.formatMah(it)} / $designCapacityMah mAh"
        }

        val wifiBucket = networkComparison?.wifiBucket
        val fiveGBucket = networkComparison?.mobile5gBucket
        val fourGBucket = networkComparison?.mobile4gBucket
        val maxNetMa = listOfNotNull(wifiBucket, fiveGBucket, fourGBucket)
            .maxOfOrNull { abs(it.avgCurrentMa) }
            ?.coerceAtLeast(1.0) ?: 1.0

        val deltaHighlight = when {
            networkComparison?.fiveGVsWifiDeltaPercent != null -> {
                val d = networkComparison.fiveGVsWifiDeltaPercent
                if (d >= 0.0) context.getString(R.string.network_5g_vs_wifi_more, d)
                else context.getString(R.string.network_5g_vs_wifi_less, abs(d))
            }
            networkComparison?.fiveGVsFourGDeltaPercent != null -> {
                val d = networkComparison.fiveGVsFourGDeltaPercent
                if (d >= 0.0) context.getString(R.string.network_5g_vs_4g_more, d)
                else context.getString(R.string.network_5g_vs_4g_less, abs(d))
            }
            networkComparison?.fourGVsWifiDeltaPercent != null -> {
                val d = networkComparison.fourGVsWifiDeltaPercent
                if (d >= 0.0) context.getString(R.string.network_4g_vs_wifi_more, d)
                else context.getString(R.string.network_4g_vs_wifi_less, abs(d))
            }
            else -> null
        }

        return BatteryReportCardData(
            deviceName = deviceName.ifEmpty { "Android Device" },
            androidVersion = "Android ${Build.VERSION.RELEASE.orEmpty()}",
            generatedAtText = FormatUtils.formatDateTime(System.currentTimeMillis()),
            sotFormatted = sotStr,
            screenOffFormatted = screenOffStr,
            cycleRangeText = cycleRange,
            activeDrainRateText = activeDrainStr,
            overnightGradeBadge = overnight?.grade?.badge,
            overnightDrainText = overnightDrain,
            overnightDeepSleepText = overnightDeepSleep,
            healthPercentText = healthPct,
            healthCapacityText = healthCap,
            cycleCountText = hardwareCycleCount?.toString(),
            wifiDrainText = wifiBucket?.let { FormatUtils.formatSignedMa(it.avgCurrentMa) },
            fiveGDrainText = fiveGBucket?.let { FormatUtils.formatSignedMa(it.avgCurrentMa) },
            fourGDrainText = fourGBucket?.let { FormatUtils.formatSignedMa(it.avgCurrentMa) },
            wifiBarFraction = wifiBucket?.let { (abs(it.avgCurrentMa) / maxNetMa).toFloat().coerceIn(0.08f, 1f) } ?: 0f,
            fiveGBarFraction = fiveGBucket?.let { (abs(it.avgCurrentMa) / maxNetMa).toFloat().coerceIn(0.08f, 1f) } ?: 0f,
            fourGBarFraction = fourGBucket?.let { (abs(it.avgCurrentMa) / maxNetMa).toFloat().coerceIn(0.08f, 1f) } ?: 0f,
            networkDeltaHighlight = deltaHighlight,
            labels = ReportCardLabels(
                badge = context.getString(R.string.report_card_badge),
                sotHeader = context.getString(R.string.report_card_sot),
                screenOffLabel = context.getString(R.string.report_card_screen_off),
                activeDrainLabel = context.getString(R.string.report_card_active_drain),
                overnightHeader = context.getString(R.string.report_card_overnight),
                deepSleepLabel = context.getString(R.string.label_deep_sleep),
                healthHeader = context.getString(R.string.report_card_health),
                cyclesLabel = context.getString(R.string.report_card_cycles),
                networkHeader = context.getString(R.string.report_card_network),
                wifiLabel = context.getString(R.string.network_wifi),
                fiveGLabel = context.getString(R.string.network_5g),
                fourGLabel = context.getString(R.string.network_4g),
                footer = context.getString(R.string.report_card_footer)
            )
        )
    }

    suspend fun renderAndSavePng(context: Context, data: BatteryReportCardData): File =
        withContext(Dispatchers.IO) {
            val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val expiryCutoff = System.currentTimeMillis() - CARD_CACHE_MAX_AGE_MS
            exportsDir.listFiles()?.forEach { existing ->
                if (existing.isFile &&
                    existing.name.startsWith("voltlog_card_") &&
                    existing.lastModified() < expiryCutoff
                ) {
                    runCatching { existing.delete() }
                }
            }
            val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.US)
                .withZone(ZoneId.systemDefault())
                .format(Instant.now())
            val outFile = File(exportsDir, "voltlog_card_$stamp.png")

            val bitmap = renderBitmap(data)
            try {
                outFile.outputStream().buffered().use { os ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, os)
                }
            } catch (t: Throwable) {
                runCatching { outFile.delete() }
                throw t
            } finally {
                bitmap.recycle()
            }
            outFile
        }

    fun createShareIntent(context: Context, pngFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            pngFile
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.report_card_share_title))
            clipData = ClipData.newUri(context.contentResolver, pngFile.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(shareIntent, context.getString(R.string.report_card_share_title)).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun renderBitmap(data: BatteryReportCardData): Bitmap {
        val bitmap = createBitmap(CARD_WIDTH_PX, CARD_HEIGHT_PX)
        val canvas = Canvas(bitmap)

        // Pure OLED black background
        canvas.drawColor(COLOR_BG)

        // Subtle top gradient accent strip
        val topBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, CARD_WIDTH_PX.toFloat(), 0f,
                intArrayOf(COLOR_GREEN, COLOR_TEAL, COLOR_INDIGO),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, CARD_WIDTH_PX.toFloat(), 12f, topBarPaint)

        val margin = 56f
        val contentWidth = CARD_WIDTH_PX - margin * 2f

        val boldSans = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val normalSans = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)

        // Header: VoltLog brand + badge pill
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 54f
            typeface = boldSans
        }
        canvas.drawText("VoltLog", margin, 108f, brandPaint)

        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_GREEN
            textSize = 24f
            typeface = boldSans
        }
        val badgeText = data.labels.badge
        val badgeMaxTextW = contentWidth - 260f
        val origBadgeSize = badgePaint.textSize
        val rawBadgeW = badgePaint.measureText(badgeText)
        if (rawBadgeW > badgeMaxTextW && rawBadgeW > 0f) {
            badgePaint.textSize = (origBadgeSize * (badgeMaxTextW / rawBadgeW)).coerceAtLeast(16f)
        }
        val badgeTextW = badgePaint.measureText(badgeText)
        val badgeRect = RectF(
            CARD_WIDTH_PX - margin - badgeTextW - 44f,
            64f,
            CARD_WIDTH_PX - margin,
            114f
        )
        val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x292EE59D
        }
        canvas.drawRoundRect(badgeRect, 25f, 25f, badgeBgPaint)
        canvas.drawText(badgeText, badgeRect.left + 22f, badgeRect.top + 34f, badgePaint)
        badgePaint.textSize = origBadgeSize

        // Device subtitle
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_MUTED
            textSize = 28f
            typeface = normalSans
        }
        drawFittedText(
            canvas = canvas,
            text = "${data.deviceName}  •  ${data.androidVersion}  •  ${data.generatedAtText}",
            x = margin,
            y = 156f,
            maxWidth = contentWidth,
            paint = subPaint
        )

        val cardFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CARD
            style = Paint.Style.FILL
        }
        val cardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CARD_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_MUTED
            textSize = 24f
            typeface = boldSans
            letterSpacing = 0.06f
        }
        val metricValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 36f
            typeface = boldSans
        }
        val metricSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_MUTED
            textSize = 26f
            typeface = normalSans
        }

        fun drawCard(rect: RectF) {
            canvas.drawRoundRect(rect, 32f, 32f, cardFillPaint)
            canvas.drawRoundRect(rect, 32f, 32f, cardBorderPaint)
        }

        // 1. Hero Screen-On Time card
        val heroRect = RectF(margin, 200f, margin + contentWidth, 510f)
        drawCard(heroRect)

        val heroInnerW = heroRect.width() - 76f
        val sotHeaderMaxW = if (data.cycleRangeText != null) heroInnerW * 0.56f else heroInnerW
        drawFittedText(
            canvas = canvas,
            text = data.labels.sotHeader,
            x = heroRect.left + 38f,
            y = heroRect.top + 56f,
            maxWidth = sotHeaderMaxW,
            paint = labelPaint
        )

        val heroValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_GREEN
            textSize = 104f
            typeface = boldSans
        }
        drawFittedText(
            canvas = canvas,
            text = data.sotFormatted,
            x = heroRect.left + 38f,
            y = heroRect.top + 178f,
            maxWidth = heroInnerW,
            paint = heroValuePaint
        )

        if (data.cycleRangeText != null) {
            val rangePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_TEAL
                textSize = 32f
                typeface = boldSans
                textAlign = Paint.Align.RIGHT
            }
            drawFittedText(
                canvas = canvas,
                text = data.cycleRangeText,
                x = heroRect.right - 38f,
                y = heroRect.top + 58f,
                maxWidth = heroInnerW * 0.42f,
                paint = rangePaint
            )
        }

        // Hero footer metrics (Screen Off & Active Drain)
        drawFittedText(
            canvas = canvas,
            text = "${data.labels.screenOffLabel}: ${data.screenOffFormatted}",
            x = heroRect.left + 38f,
            y = heroRect.bottom - 44f,
            maxWidth = heroInnerW * 0.48f,
            paint = metricSubPaint
        )
        val activeRightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CORAL
            textSize = 28f
            typeface = boldSans
            textAlign = Paint.Align.RIGHT
        }
        drawFittedText(
            canvas = canvas,
            text = "${data.labels.activeDrainLabel}: ${data.activeDrainRateText}",
            x = heroRect.right - 38f,
            y = heroRect.bottom - 44f,
            maxWidth = heroInnerW * 0.48f,
            paint = activeRightPaint
        )

        // 2. Two-column middle cards: Overnight Standby & Battery Health
        val midTop = 544f
        val midBottom = 874f
        val colGap = 28f
        val colW = (contentWidth - colGap) / 2f

        val leftRect = RectF(margin, midTop, margin + colW, midBottom)
        val rightRect = RectF(margin + colW + colGap, midTop, margin + contentWidth, midBottom)
        drawCard(leftRect)
        drawCard(rightRect)

        // Left: Overnight Standby
        val leftInnerW = leftRect.width() - 64f
        drawFittedText(
            canvas = canvas,
            text = data.labels.overnightHeader,
            x = leftRect.left + 32f,
            y = leftRect.top + 54f,
            maxWidth = leftInnerW,
            paint = labelPaint
        )
        val gradeText = data.overnightGradeBadge ?: "—"
        val gradeColor = when (gradeText) {
            "A+" -> COLOR_GREEN
            "A" -> COLOR_TEAL
            "B" -> COLOR_INDIGO
            "C" -> COLOR_AMBER
            "D" -> COLOR_CORAL
            else -> COLOR_TEXT_MUTED
        }
        val gradePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = gradeColor
            textSize = 86f
            typeface = boldSans
        }
        canvas.drawText(gradeText, leftRect.left + 32f, leftRect.top + 160f, gradePaint)

        drawFittedText(
            canvas = canvas,
            text = data.overnightDrainText ?: "—",
            x = leftRect.left + 32f,
            y = leftRect.bottom - 88f,
            maxWidth = leftInnerW,
            paint = metricValuePaint
        )
        drawFittedText(
            canvas = canvas,
            text = "${data.labels.deepSleepLabel}: ${data.overnightDeepSleepText ?: "—"}",
            x = leftRect.left + 32f,
            y = leftRect.bottom - 40f,
            maxWidth = leftInnerW,
            paint = metricSubPaint
        )

        // Right: Battery Health
        val rightInnerW = rightRect.width() - 64f
        drawFittedText(
            canvas = canvas,
            text = data.labels.healthHeader,
            x = rightRect.left + 32f,
            y = rightRect.top + 54f,
            maxWidth = rightInnerW,
            paint = labelPaint
        )
        val healthBigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEAL
            textSize = 86f
            typeface = boldSans
        }
        drawFittedText(
            canvas = canvas,
            text = data.healthPercentText ?: "—",
            x = rightRect.left + 32f,
            y = rightRect.top + 160f,
            maxWidth = rightInnerW,
            paint = healthBigPaint
        )

        drawFittedText(
            canvas = canvas,
            text = data.healthCapacityText ?: "—",
            x = rightRect.left + 32f,
            y = rightRect.bottom - 88f,
            maxWidth = rightInnerW,
            paint = Paint(metricSubPaint).apply {
                color = COLOR_TEXT_PRIMARY
                typeface = boldSans
            }
        )
        drawFittedText(
            canvas = canvas,
            text = "${data.labels.cyclesLabel}: ${data.cycleCountText ?: "—"}",
            x = rightRect.left + 32f,
            y = rightRect.bottom - 40f,
            maxWidth = rightInnerW,
            paint = metricSubPaint
        )

        // 3. Lower Card: Wi-Fi vs 5G vs 4G Radio Drain
        val netRect = RectF(margin, 908f, margin + contentWidth, 1210f)
        drawCard(netRect)
        drawFittedText(
            canvas = canvas,
            text = data.labels.networkHeader,
            x = netRect.left + 38f,
            y = netRect.top + 56f,
            maxWidth = netRect.width() - 76f,
            paint = labelPaint
        )

        val rows = buildList {
            if (data.wifiDrainText != null) add(Triple(data.labels.wifiLabel, data.wifiDrainText, Pair(data.wifiBarFraction, COLOR_GREEN)))
            if (data.fiveGDrainText != null) add(Triple(data.labels.fiveGLabel, data.fiveGDrainText, Pair(data.fiveGBarFraction, COLOR_CORAL)))
            if (data.fourGDrainText != null) add(Triple(data.labels.fourGLabel, data.fourGDrainText, Pair(data.fourGBarFraction, COLOR_INDIGO)))
        }

        if (rows.isEmpty()) {
            canvas.drawText(
                "—",
                netRect.left + 38f,
                netRect.top + 150f,
                metricSubPaint
            )
        } else {
            val barTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_TRACK }
            val barFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            var rowY = netRect.top + 108f
            val barStartX = netRect.left + 216f
            val barMaxW = netRect.width() - 440f
            val rowNamePaint = Paint(metricSubPaint).apply {
                color = COLOR_TEXT_PRIMARY
                typeface = boldSans
            }
            val rightValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_TEXT_PRIMARY
                textSize = 28f
                typeface = boldSans
                textAlign = Paint.Align.RIGHT
            }
            rows.forEach { (name, valStr, barSpec) ->
                drawFittedText(
                    canvas = canvas,
                    text = name,
                    x = netRect.left + 38f,
                    y = rowY,
                    maxWidth = 166f,
                    paint = rowNamePaint
                )
                val trackRect = RectF(barStartX, rowY - 22f, barStartX + barMaxW, rowY - 2f)
                canvas.drawRoundRect(trackRect, 10f, 10f, barTrackPaint)
                barFillPaint.color = barSpec.second
                val fillW = (barMaxW * barSpec.first).coerceAtLeast(16f)
                val fillRect = RectF(barStartX, rowY - 22f, barStartX + fillW, rowY - 2f)
                canvas.drawRoundRect(fillRect, 10f, 10f, barFillPaint)

                drawFittedText(
                    canvas = canvas,
                    text = valStr,
                    x = netRect.right - 38f,
                    y = rowY,
                    maxWidth = 172f,
                    paint = rightValPaint
                )
                rowY += 54f
            }

            if (data.networkDeltaHighlight != null) {
                val hlPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = COLOR_AMBER
                    textSize = 27f
                    typeface = boldSans
                }
                drawFittedText(
                    canvas = canvas,
                    text = data.networkDeltaHighlight,
                    x = netRect.left + 38f,
                    y = netRect.bottom - 32f,
                    maxWidth = netRect.width() - 76f,
                    paint = hlPaint
                )
            }
        }

        // Footer
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CARD_BORDER
            strokeWidth = 2f
        }
        canvas.drawLine(margin, 1252f, margin + contentWidth, 1252f, dividerPaint)

        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_MUTED
            textSize = 24f
            typeface = normalSans
            textAlign = Paint.Align.CENTER
        }
        drawFittedText(
            canvas = canvas,
            text = data.labels.footer,
            x = CARD_WIDTH_PX / 2f,
            y = 1304f,
            maxWidth = contentWidth,
            paint = footerPaint
        )

        return bitmap
    }

    private fun drawFittedText(
        canvas: Canvas,
        text: String,
        x: Float,
        y: Float,
        maxWidth: Float,
        paint: Paint
    ) {
        val originalSize = paint.textSize
        val measured = paint.measureText(text)
        if (measured > maxWidth && measured > 0f && maxWidth > 0f) {
            paint.textSize = (originalSize * (maxWidth / measured)).coerceAtLeast(16f)
        }
        canvas.drawText(text, x, y, paint)
        paint.textSize = originalSize
    }

    internal fun formatNegativeRate(
        ratePctPerHour: Double,
        decimals: Int,
        locale: Locale = Locale.getDefault()
    ): String {
        if (!ratePctPerHour.isFinite()) return "—"
        val safeDecimals = decimals.coerceIn(0, 6)
        val epsilon = 0.5 * 10.0.pow(-safeDecimals)
        val clean = abs(ratePctPerHour)
        return if (clean < epsilon) {
            String.format(locale, "%.${safeDecimals}f %%/h", 0.0)
        } else {
            String.format(locale, "-%.${safeDecimals}f %%/h", clean)
        }
    }
}
