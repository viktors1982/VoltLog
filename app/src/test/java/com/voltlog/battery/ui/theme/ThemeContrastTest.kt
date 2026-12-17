package com.voltlog.battery.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class ThemeContrastTest {

    private fun linearize(channel: Float): Double {
        val c = channel.toDouble()
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun relativeLuminance(color: Color): Double {
        return 0.2126 * linearize(color.red) +
            0.7152 * linearize(color.green) +
            0.0722 * linearize(color.blue)
    }

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    private fun blendOver(fg: Color, bg: Color, alpha: Float): Color {
        val inv = 1f - alpha
        return Color(
            red = fg.red * alpha + bg.red * inv,
            green = fg.green * alpha + bg.green * inv,
            blue = fg.blue * alpha + bg.blue * inv,
            alpha = 1f
        )
    }

    private fun namedPalette(palette: VoltLogSemanticColors): List<Pair<String, Color>> = listOf(
        "charging" to palette.charging,
        "discharging" to palette.discharging,
        "idle" to palette.idle,
        "full" to palette.full,
        "tempAmber" to palette.tempAmber,
        "tempHotRed" to palette.tempHotRed
    )

    @Test
    fun lightSemanticColors_meetWcagAaOnCardsAndTintedBadges() {
        val lightCard = blendOver(LightSurfaceVariant, LightBackground, 0.55f)
        for ((name, color) in namedPalette(LightVoltLogSemanticColors)) {
            val onWhite = contrastRatio(color, LightSurface)
            val onCard = contrastRatio(color, lightCard)
            val onPill = contrastRatio(color, blendOver(color, lightCard, 0.16f))
            assertTrue("Light $name vs white ($onWhite) < 4.5", onWhite >= 4.5)
            assertTrue("Light $name vs card ($onCard) < 4.5", onCard >= 4.5)
            assertTrue("Light $name vs 16% pill ($onPill) < 4.5", onPill >= 4.5)
        }
    }

    @Test
    fun darkAndOledSemanticColors_meetWcagAaOnCardsAndTintedBadges() {
        val darkCard = blendOver(DarkSurfaceVariant, DarkBackground, 0.55f)
        val oledCard = blendOver(OledSurfaceVariant, OledBackground, 0.55f)
        for ((name, color) in namedPalette(DarkVoltLogSemanticColors)) {
            val onDarkCard = contrastRatio(color, darkCard)
            val onDarkPill = contrastRatio(color, blendOver(color, darkCard, 0.16f))
            val onOledCard = contrastRatio(color, oledCard)
            val onOledPill = contrastRatio(color, blendOver(color, oledCard, 0.16f))
            assertTrue("Dark $name vs dark card ($onDarkCard) < 4.5", onDarkCard >= 4.5)
            assertTrue("Dark $name vs dark 16% pill ($onDarkPill) < 4.5", onDarkPill >= 4.5)
            assertTrue("OLED $name vs oled card ($onOledCard) < 4.5", onOledCard >= 4.5)
            assertTrue("OLED $name vs oled 16% pill ($onOledPill) < 4.5", onOledPill >= 4.5)
        }
    }
}
