package com.voltlog.battery.monitor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.voltlog.battery.R
import com.voltlog.battery.data.model.HudMetricMode
import com.voltlog.battery.data.model.HudSizeMode
import com.voltlog.battery.data.model.LiveBatteryReading
import com.voltlog.battery.data.model.SessionMode
import com.voltlog.battery.data.model.TemperatureUnit
import com.voltlog.battery.data.model.ThermalState
import com.voltlog.battery.ui.components.FormatUtils
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Lightweight, strictly opt-in system overlay displaying real-time battery power (W), temperature
 * (°C), and thermal indicator over games, camera, or benchmarks.
 *
 * Designed for minimal overhead:
 *  - Pure native [LinearLayout] + [TextView] (zero ComposeView allocation).
 *  - Automatically detaches while screen is OFF (`IDLE_SCREEN_OFF`) or monitoring stops.
 *  - Supports click-through mode (`FLAG_NOT_TOUCHABLE`) or draggable positioning.
 */
class FloatingHudOverlay(
    private val context: Context,
    private val onPositionChanged: (x: Int, y: Int) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager: WindowManager? =
        context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val inputManager: InputManager? =
        context.getSystemService(Context.INPUT_SERVICE) as? InputManager

    private var rootView: LinearLayout? = null
    private var dotView: View? = null
    private var labelView: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var currentPassThrough: Boolean = false
    private var currentTempUnit: TemperatureUnit = TemperatureUnit.CELSIUS
    private var currentMetricMode: HudMetricMode = HudMetricMode.POWER_TEMP
    private var currentSizeMode: HudSizeMode = HudSizeMode.NORMAL
    private var currentX: Int = 24
    private var currentY: Int = 140
    private var lastReading: LiveBatteryReading? = null

    fun syncState(
        enabled: Boolean,
        passThrough: Boolean,
        posX: Int,
        posY: Int,
        reading: LiveBatteryReading?,
        temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
        metricMode: HudMetricMode = HudMetricMode.POWER_TEMP,
        sizeMode: HudSizeMode = HudSizeMode.NORMAL
    ) {
        mainHandler.post {
            if (!enabled || !canDrawOverlays(context)) {
                detachLocked()
                return@post
            }
            if (reading != null && reading.mode == SessionMode.IDLE_SCREEN_OFF) {
                detachLocked()
                return@post
            }
            lastReading = reading ?: lastReading
            currentTempUnit = temperatureUnit
            val metricChanged = currentMetricMode != metricMode
            currentMetricMode = metricMode
            val sizeChanged = currentSizeMode != sizeMode
            currentSizeMode = sizeMode
            currentX = posX
            currentY = posY

            val needsAttach = rootView == null
            val passThroughChanged = !needsAttach && currentPassThrough != passThrough
            currentPassThrough = passThrough

            if (needsAttach) {
                attachLocked(posX, posY, passThrough)
            } else {
                if (passThroughChanged) {
                    updateFlagsLocked(passThrough)
                }
                if (sizeChanged) {
                    applySizeLocked(sizeMode)
                }
            }
            updateContentLocked(lastReading)
            if (!needsAttach && (sizeChanged || metricChanged)) {
                rootView?.post { onDisplayBoundsChanged() }
            }
        }
    }

    fun hide() {
        mainHandler.post {
            detachLocked()
        }
    }

    /**
     * Re-clamps the floating overlay into current display bounds after portrait <-> landscape
     * rotation or display size changes so the pill can never end up stranded off-screen.
     */
    fun onDisplayBoundsChanged() {
        mainHandler.post {
            val wm = windowManager ?: return@post
            val view = rootView ?: return@post
            val lp = layoutParams ?: return@post
            val bounds = readDisplayBounds()
            val (clampedX, clampedY) = clampPosition(
                x = lp.x,
                y = lp.y,
                viewWidth = view.width.coerceAtLeast(bounds.estimatedViewWidth),
                viewHeight = view.height.coerceAtLeast(bounds.estimatedViewHeight),
                screenWidth = bounds.width,
                screenHeight = bounds.height,
                topInset = bounds.topInset,
                bottomInset = bounds.bottomInset
            )
            if (clampedX != lp.x || clampedY != lp.y) {
                lp.x = clampedX
                lp.y = clampedY
                currentX = clampedX
                currentY = clampedY
                runCatching { wm.updateViewLayout(view, lp) }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility", "RtlHardcoded")
    private fun attachLocked(posX: Int, posY: Int, passThrough: Boolean) {
        val wm = windowManager ?: return
        if (rootView != null || !canDrawOverlays(context)) return

        val density = context.resources.displayMetrics.density
        val padH = (10f * density).roundToInt()
        val padV = (5f * density).roundToInt()
        val dotSize = (7f * density).roundToInt()
        val dotGap = (6f * density).roundToInt()

        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f * density
            setColor(COLOR_PILL_BG)
            setStroke((1f * density).roundToInt().coerceAtLeast(1), COLOR_PILL_BORDER)
        }

        val dotBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(COLOR_GREEN)
        }

        val dot = View(context).apply {
            background = dotBg
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                marginEnd = dotGap
            }
        }

        val text = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSpFor(currentSizeMode))
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            maxLines = 1
            text = context.getString(R.string.app_name)
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            setPadding(padH, padV, padH, padV)
            addView(dot)
            addView(text)
        }

        val bounds = readDisplayBounds()
        val (safeX, safeY) = clampPosition(
            x = posX,
            y = posY,
            viewWidth = bounds.estimatedViewWidth,
            viewHeight = bounds.estimatedViewHeight,
            screenWidth = bounds.width,
            screenHeight = bounds.height,
            topInset = bounds.topInset,
            bottomInset = bounds.bottomInset
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            buildWindowFlags(passThrough),
            PixelFormat.TRANSLUCENT
        ).apply {
            // Use physical LEFT (not START) because MotionEvent.rawX is always physical left-to-right.
            gravity = Gravity.TOP or Gravity.LEFT
            x = safeX
            y = safeY
            alpha = resolveWindowAlpha(passThrough, readMaxObscuringOpacity())
        }

        var dragStartX = 0
        var dragStartY = 0
        var touchStartRawX = 0f
        var touchStartRawY = 0f

        container.setOnTouchListener { _, event ->
            if (currentPassThrough) return@setOnTouchListener false
            val lp = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartX = lp.x
                    dragStartY = lp.y
                    touchStartRawX = event.rawX
                    touchStartRawY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val liveBounds = readDisplayBounds()
                    val rawX = (dragStartX + (event.rawX - touchStartRawX)).roundToInt()
                    val rawY = (dragStartY + (event.rawY - touchStartRawY)).roundToInt()
                    val (clampedX, clampedY) = clampPosition(
                        x = rawX,
                        y = rawY,
                        viewWidth = container.width.coerceAtLeast(liveBounds.estimatedViewWidth),
                        viewHeight = container.height.coerceAtLeast(liveBounds.estimatedViewHeight),
                        screenWidth = liveBounds.width,
                        screenHeight = liveBounds.height,
                        topInset = liveBounds.topInset,
                        bottomInset = liveBounds.bottomInset
                    )
                    lp.x = clampedX
                    lp.y = clampedY
                    runCatching { wm.updateViewLayout(container, lp) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val liveBounds = readDisplayBounds()
                    val (clampedX, clampedY) = clampPosition(
                        x = lp.x,
                        y = lp.y,
                        viewWidth = container.width.coerceAtLeast(liveBounds.estimatedViewWidth),
                        viewHeight = container.height.coerceAtLeast(liveBounds.estimatedViewHeight),
                        screenWidth = liveBounds.width,
                        screenHeight = liveBounds.height,
                        topInset = liveBounds.topInset,
                        bottomInset = liveBounds.bottomInset
                    )
                    lp.x = clampedX
                    lp.y = clampedY
                    currentX = clampedX
                    currentY = clampedY
                    runCatching { wm.updateViewLayout(container, lp) }
                    onPositionChanged(clampedX, clampedY)
                    true
                }
                else -> false
            }
        }

        runCatching {
            wm.addView(container, params)
            rootView = container
            dotView = dot
            labelView = text
            layoutParams = params
        }
    }

    private fun updateFlagsLocked(passThrough: Boolean) {
        val wm = windowManager ?: return
        val view = rootView ?: return
        val lp = layoutParams ?: return
        lp.flags = buildWindowFlags(passThrough)
        lp.alpha = resolveWindowAlpha(passThrough, readMaxObscuringOpacity())
        runCatching { wm.updateViewLayout(view, lp) }
    }

    private fun applySizeLocked(sizeMode: HudSizeMode) {
        val text = labelView ?: return
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSpFor(sizeMode))
    }

    private data class DisplayBounds(
        val width: Int,
        val height: Int,
        val topInset: Int,
        val bottomInset: Int,
        val estimatedViewWidth: Int,
        val estimatedViewHeight: Int
    )

    private fun readDisplayBounds(): DisplayBounds {
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val estW = (160f * density).roundToInt()
        val estH = (32f * density).roundToInt()
        val wm = windowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            return runCatching {
                val metrics = wm.currentWindowMetrics
                val rect = metrics.bounds
                val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                DisplayBounds(
                    width = rect.width().coerceAtLeast(estW),
                    height = rect.height().coerceAtLeast(estH),
                    topInset = insets.top.coerceAtLeast(0),
                    bottomInset = insets.bottom.coerceAtLeast(0),
                    estimatedViewWidth = estW,
                    estimatedViewHeight = estH
                )
            }.getOrElse { fallbackDisplayBounds(density, estW, estH) }
        }
        return fallbackDisplayBounds(density, estW, estH)
    }

    private fun fallbackDisplayBounds(density: Float, estW: Int, estH: Int): DisplayBounds {
        val dm = context.resources.displayMetrics
        val statusBarPx = (28f * density).roundToInt()
        return DisplayBounds(
            width = dm.widthPixels.coerceAtLeast(estW),
            height = dm.heightPixels.coerceAtLeast(estH),
            topInset = statusBarPx,
            bottomInset = (24f * density).roundToInt(),
            estimatedViewWidth = estW,
            estimatedViewHeight = estH
        )
    }

    private fun readMaxObscuringOpacity(): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return DEFAULT_MAX_OBSCURING_OPACITY
        return runCatching {
            inputManager?.maximumObscuringOpacityForTouch
        }.getOrNull()
            ?.takeIf { it.isFinite() && it > 0.05f }
            ?: DEFAULT_MAX_OBSCURING_OPACITY
    }

    private fun updateContentLocked(reading: LiveBatteryReading?) {
        val text = labelView ?: return
        val dot = dotView
        if (reading == null) {
            text.text = context.getString(R.string.app_name)
            return
        }
        text.text = formatHudText(reading, currentTempUnit, currentMetricMode)
        val dotColor = when {
            reading.thermalState.isThrottling || reading.temperatureC >= 41.0 -> COLOR_RED
            reading.thermalState.isElevated || reading.temperatureC >= 37.5 -> COLOR_AMBER
            reading.mode == SessionMode.CHARGING -> COLOR_GREEN
            else -> COLOR_CORAL
        }
        (dot?.background as? GradientDrawable)?.setColor(dotColor)
    }

    private fun detachLocked() {
        val view = rootView ?: return
        rootView = null
        dotView = null
        labelView = null
        layoutParams = null
        runCatching { windowManager?.removeViewImmediate(view) }
    }

    private fun buildWindowFlags(passThrough: Boolean): Int {
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        return if (passThrough) {
            base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            base
        }
    }

    companion object {
        private const val COLOR_PILL_BG = 0xCC090D12.toInt()
        private const val COLOR_PILL_BORDER = 0x4DFFFFFF
        private const val COLOR_GREEN = 0xFF2EE59D.toInt()
        private const val COLOR_CORAL = 0xFFFF7A59.toInt()
        private const val COLOR_AMBER = 0xFFFFB74D.toInt()
        private const val COLOR_RED = 0xFFEF5350.toInt()
        private const val DEFAULT_MAX_OBSCURING_OPACITY = 0.8f

        fun canDrawOverlays(context: Context): Boolean {
            return runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)
        }

        /**
         * On Android 12+ (API 31+), InputDispatcher blocks touches passing through
         * `TYPE_APPLICATION_OVERLAY` windows unless `WindowManager.LayoutParams.alpha` is at or
         * below `InputManager.getMaximumObscuringOpacityForTouch()` (typically 0.8f).
         */
        internal fun resolveWindowAlpha(
            passThrough: Boolean,
            maxObscuringOpacity: Float = DEFAULT_MAX_OBSCURING_OPACITY
        ): Float {
            if (!passThrough) return 1.0f
            val limit = maxObscuringOpacity.takeIf { it.isFinite() && it > 0.05f }
                ?: DEFAULT_MAX_OBSCURING_OPACITY
            return minOf(0.78f, limit).coerceIn(0.1f, 0.8f)
        }

        internal fun clampPosition(
            x: Int,
            y: Int,
            viewWidth: Int,
            viewHeight: Int,
            screenWidth: Int,
            screenHeight: Int,
            topInset: Int = 0,
            bottomInset: Int = 0
        ): Pair<Int, Int> {
            val safeW = viewWidth.coerceAtLeast(0)
            val safeH = viewHeight.coerceAtLeast(0)
            val maxX = (screenWidth - safeW).coerceAtLeast(0)
            val minY = topInset.coerceAtLeast(0)
            val maxY = (screenHeight - bottomInset - safeH).coerceAtLeast(minY)
            return x.coerceIn(0, maxX) to y.coerceIn(minY, maxY)
        }

        internal fun textSizeSpFor(sizeMode: HudSizeMode): Float = when (sizeMode) {
            HudSizeMode.COMPACT -> 10.5f
            HudSizeMode.NORMAL -> 12f
            HudSizeMode.LARGE -> 14f
        }

        internal fun formatHudText(
            reading: LiveBatteryReading,
            temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
            metricMode: HudMetricMode = HudMetricMode.POWER_TEMP
        ): String {
            val powerPart = reading.powerW?.takeIf(Double::isFinite)?.let { w ->
                val clean = if (abs(w) < 0.05) 0.0 else w
                val sign = if (clean > 0.0) "+" else ""
                String.format(Locale.US, "%s%.1fW", sign, clean)
            }
            val currentPart = reading.currentNowMa?.takeIf(Double::isFinite)?.let { ma ->
                val rounded = ma.roundToInt()
                val sign = if (rounded > 0) "+" else ""
                "$sign${rounded}mA"
            }
            val voltPart = if (reading.voltageMv > 0) {
                String.format(Locale.US, "%.2fV", reading.voltageV)
            } else {
                null
            }
            val tempPart = FormatUtils.formatTempCompact(
                tempC = reading.temperatureC,
                unit = temperatureUnit,
                locale = Locale.US
            )
            val tempIntPart = FormatUtils.formatTempThreshold(
                thresholdC = reading.temperatureC.roundToInt(),
                unit = temperatureUnit
            ).replace(" ", "")
            val thermalBadge = when (reading.thermalState) {
                ThermalState.SEVERE -> "THROT"
                ThermalState.CRITICAL, ThermalState.EMERGENCY, ThermalState.SHUTDOWN -> "CRIT"
                else -> null
            }

            return when (metricMode) {
                HudMetricMode.POWER_TEMP -> {
                    val lead = powerPart ?: currentPart ?: "${reading.levelPercent}%"
                    val tail = thermalBadge ?: if (powerPart != null || currentPart != null) "${reading.levelPercent}%" else null
                    listOfNotNull(lead, tempPart, tail).joinToString(" • ")
                }
                HudMetricMode.CURRENT_VOLT -> {
                    val lead = currentPart ?: powerPart ?: "${reading.levelPercent}%"
                    val tail = thermalBadge ?: "${reading.levelPercent}%"
                    listOfNotNull(lead, voltPart, tail).joinToString(" • ")
                }
                HudMetricMode.COMPACT_WATTS -> {
                    val lead = powerPart ?: currentPart ?: "${reading.levelPercent}%"
                    listOfNotNull(lead, tempIntPart, thermalBadge).joinToString(" • ")
                }
                HudMetricMode.FULL_TELEMETRY -> {
                    listOfNotNull(
                        powerPart,
                        currentPart,
                        tempPart,
                        thermalBadge ?: "${reading.levelPercent}%"
                    ).joinToString(" • ")
                }
            }
        }
    }
}
