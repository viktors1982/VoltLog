package com.voltlog.battery.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Semantic telemetry palette for Dark / OLED Black themes (WCAG AA >= 4.5:1 on dark cards & pills)
val ChargingGreen = Color(0xFF2EE59D)
val DischargingCoral = Color(0xFFFF7A59)
val IdleIndigo = Color(0xFF7B9CFF)
val FullTeal = Color(0xFF38BDF8)
val TempAmber = Color(0xFFFFB74D)
val TempHotRed = Color(0xFFFF6B6B)

// Semantic telemetry palette for Light theme (WCAG AA >= 4.5:1 on light cards & 16%-tinted pills)
val ChargingGreenLight = Color(0xFF006140)
val DischargingCoralLight = Color(0xFFA62B0E)
val IdleIndigoLight = Color(0xFF2D46A3)
val FullTealLight = Color(0xFF00558E)
val TempAmberLight = Color(0xFF854500)
val TempHotRedLight = Color(0xFFA81919)

@Immutable
data class VoltLogSemanticColors(
    val charging: Color,
    val discharging: Color,
    val idle: Color,
    val full: Color,
    val tempAmber: Color,
    val tempHotRed: Color
)

val DarkVoltLogSemanticColors = VoltLogSemanticColors(
    charging = ChargingGreen,
    discharging = DischargingCoral,
    idle = IdleIndigo,
    full = FullTeal,
    tempAmber = TempAmber,
    tempHotRed = TempHotRed
)

val LightVoltLogSemanticColors = VoltLogSemanticColors(
    charging = ChargingGreenLight,
    discharging = DischargingCoralLight,
    idle = IdleIndigoLight,
    full = FullTealLight,
    tempAmber = TempAmberLight,
    tempHotRed = TempHotRedLight
)

val LocalVoltLogColors = staticCompositionLocalOf { DarkVoltLogSemanticColors }

// Dark fallback Material 3 palette (OLED-friendly deep slate)
val DarkBackground = Color(0xFF0B1117)
val DarkSurface = Color(0xFF121A22)
val DarkSurfaceVariant = Color(0xFF1A2530)
val DarkPrimary = Color(0xFF38D39F)
val DarkOnPrimary = Color(0xFF003825)
val DarkSecondary = Color(0xFF7B9CFF)
val DarkOnBackground = Color(0xFFE6EDF3)
val DarkOnSurfaceVariant = Color(0xFF9FB0C0)
val DarkOutline = Color(0xFF2D3C4B)

// OLED Pure Black Material 3 palette (#000000 true black canvas)
val OledBackground = Color(0xFF000000)
val OledSurface = Color(0xFF000000)
val OledSurfaceContainerLow = Color(0xFF06090D)
val OledSurfaceContainer = Color(0xFF0B1016)
val OledSurfaceContainerHigh = Color(0xFF111820)
val OledSurfaceVariant = Color(0xFF131B24)
val OledOnBackground = Color(0xFFF0F4F8)
val OledOnSurfaceVariant = Color(0xFF9EB0C2)
val OledOutline = Color(0xFF24313E)

// Light fallback Material 3 palette
val LightBackground = Color(0xFFF5F8FA)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFE9F0F5)
val LightPrimary = Color(0xFF006C4C)
val LightOnPrimary = Color(0xFFFFFFFF)
val LightSecondary = Color(0xFF3755B3)
val LightOnBackground = Color(0xFF111921)
val LightOnSurfaceVariant = Color(0xFF4B5B6B)
val LightOutline = Color(0xFFCBD5DF)
