package com.voltlog.battery.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import com.voltlog.battery.data.model.AppThemeMode

private val FallbackDarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    secondary = DarkSecondary,
    background = DarkBackground,
    surface = DarkSurface,
    surfaceVariant = DarkSurfaceVariant,
    onBackground = DarkOnBackground,
    onSurface = DarkOnBackground,
    onSurfaceVariant = DarkOnSurfaceVariant,
    outline = DarkOutline
)

private val OledPureBlackColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    secondary = DarkSecondary,
    background = OledBackground,
    surface = OledSurface,
    surfaceDim = OledBackground,
    surfaceBright = OledSurfaceContainerHigh,
    surfaceContainerLowest = OledBackground,
    surfaceContainerLow = OledSurfaceContainerLow,
    surfaceContainer = OledSurfaceContainer,
    surfaceContainerHigh = OledSurfaceContainerHigh,
    surfaceContainerHighest = OledSurfaceVariant,
    surfaceVariant = OledSurfaceVariant,
    onBackground = OledOnBackground,
    onSurface = OledOnBackground,
    onSurfaceVariant = OledOnSurfaceVariant,
    outline = OledOutline
)

private val FallbackLightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    secondary = LightSecondary,
    background = LightBackground,
    surface = LightSurface,
    surfaceVariant = LightSurfaceVariant,
    onBackground = LightOnBackground,
    onSurface = LightOnBackground,
    onSurfaceVariant = LightOnSurfaceVariant,
    outline = LightOutline
)

@Composable
fun VoltLogTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val context = LocalContext.current

    val isDark = when (themeMode) {
        AppThemeMode.OLED_BLACK, AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> systemDark
    }

    val colorScheme = when (themeMode) {
        AppThemeMode.OLED_BLACK -> OledPureBlackColorScheme
        AppThemeMode.DARK -> {
            if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                dynamicDarkColorScheme(context)
            } else {
                FallbackDarkColorScheme
            }
        }
        AppThemeMode.LIGHT -> {
            if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                dynamicLightColorScheme(context)
            } else {
                FallbackLightColorScheme
            }
        }
        AppThemeMode.SYSTEM -> {
            when {
                dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    if (systemDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                }
                systemDark -> FallbackDarkColorScheme
                else -> FallbackLightColorScheme
            }
        }
    }

    val semanticColors = if (isDark) DarkVoltLogSemanticColors else LightVoltLogSemanticColors

    CompositionLocalProvider(LocalVoltLogColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = VoltLogTypography,
            content = content
        )
    }
}
