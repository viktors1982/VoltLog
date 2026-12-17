package com.voltlog.battery.domain

/**
 * Pure, respectful policy governing when VoltLog may show a one-time non-intrusive
 * "Enjoying VoltLog?" Play Store feedback card on the Dashboard.
 *
 * Never interrupts onboarding, never appears on day 1, never blocks usage, and never
 * re-appears once dismissed or acted upon.
 */
object ReviewPromptPolicy {

    const val MIN_INSTALL_AGE_MS = 48L * 3_600_000L // 2 days
    const val MIN_COMPLETED_SESSIONS = 3
    const val MIN_SAVED_BENCHMARKS = 1

    fun shouldShow(
        onboardingCompleted: Boolean,
        alreadyDismissed: Boolean,
        firstLaunchTimestampMs: Long,
        nowMs: Long,
        completedSessionCount: Int,
        savedBenchmarkCount: Int
    ): Boolean {
        if (!onboardingCompleted || alreadyDismissed) return false
        if (firstLaunchTimestampMs <= 0L || nowMs < firstLaunchTimestampMs) return false
        val elapsedMs = nowMs - firstLaunchTimestampMs
        if (elapsedMs < MIN_INSTALL_AGE_MS) return false

        val hasDeliveredValue = completedSessionCount >= MIN_COMPLETED_SESSIONS ||
            savedBenchmarkCount >= MIN_SAVED_BENCHMARKS
        return hasDeliveredValue
    }
}
