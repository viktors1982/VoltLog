package com.voltlog.battery.util

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.voltlog.battery.MainActivity
import com.voltlog.battery.R

enum class ShortcutAction(val id: String, val extraValue: String) {
    CHARGER_BENCHMARK("shortcut_benchmark", "benchmark"),
    ANALYTICS("shortcut_analytics", "analytics"),
    SESSIONS("shortcut_sessions", "sessions"),
    CALCULATOR("shortcut_calculator", "calculator");

    companion object {
        fun fromExtra(value: String?): ShortcutAction? {
            if (value.isNullOrBlank()) return null
            return entries.firstOrNull { it.extraValue.equals(value.trim(), ignoreCase = true) }
        }
    }
}

/**
 * Registers dynamic launcher shortcuts (long-press app icon) localized to the active in-app
 * language and bound to `context.packageName` so both debug and release builds work seamlessly.
 */
object AppShortcutsManager {

    const val ACTION_SHORTCUT_NAVIGATE = "com.voltlog.battery.action.SHORTCUT_NAVIGATE"
    const val EXTRA_SHORTCUT_TARGET = "com.voltlog.battery.extra.SHORTCUT_TARGET"

    fun parseShortcutAction(intent: Intent?): ShortcutAction? {
        if (intent == null) return null
        return ShortcutAction.fromExtra(intent.getStringExtra(EXTRA_SHORTCUT_TARGET))
    }

    fun reportUsed(context: Context, action: ShortcutAction) {
        runCatching {
            ShortcutManagerCompat.reportShortcutUsed(context.applicationContext, action.id)
        }
    }

    fun refreshShortcuts(context: Context) {
        val localized = AppLocaleManager.wrapContext(context)
        val appCtx = context.applicationContext
        val icon = IconCompat.createWithResource(appCtx, R.drawable.ic_stat_battery_monitor)

        val specs = listOf(
            Triple(ShortcutAction.CHARGER_BENCHMARK, R.string.shortcut_benchmark_short, R.string.shortcut_benchmark_long),
            Triple(ShortcutAction.CALCULATOR, R.string.shortcut_calculator_short, R.string.shortcut_calculator_long),
            Triple(ShortcutAction.ANALYTICS, R.string.shortcut_analytics_short, R.string.shortcut_analytics_long),
            Triple(ShortcutAction.SESSIONS, R.string.shortcut_sessions_short, R.string.shortcut_sessions_long)
        )

        val shortcuts = specs.mapIndexed { idx, (action, shortRes, longRes) ->
            val launchIntent = Intent(appCtx, MainActivity::class.java).apply {
                this.action = ACTION_SHORTCUT_NAVIGATE
                putExtra(EXTRA_SHORTCUT_TARGET, action.extraValue)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            ShortcutInfoCompat.Builder(appCtx, action.id)
                .setShortLabel(localized.getString(shortRes))
                .setLongLabel(localized.getString(longRes))
                .setIcon(icon)
                .setRank(idx)
                .setIntent(launchIntent)
                .build()
        }

        runCatching {
            ShortcutManagerCompat.setDynamicShortcuts(appCtx, shortcuts)
        }
    }
}
