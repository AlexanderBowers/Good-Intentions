package com.example.goodintentions.tracking

/**
 * File: app/src/main/java/com/example/goodintentions/tracking/UsageSessionEvaluator.kt
 *
 * The decision logic behind each tracking tick, kept free of Android types so it can
 * be unit tested. UsageTrackingService calls [evaluate] every tick with the current
 * foreground app and the rules from the active routine(s).
 *
 * Behaviour:
 *   - No foreground app (screen off / idle): pause the session but remember it, so
 *     coming back to the same app within [gracePeriodMs] continues the count.
 *   - This app (e.g. the check-in screen itself): ignored with no state change, so
 *     "Keep going" returns to the same session instead of starting a new one.
 *   - Excluded apps and the home screen: reset the session.
 *   - Switching to a new app starts a fresh session (or resumes within the grace period).
 *     Opening an app in [Rules.onOpenPackages] alerts immediately (not when resuming).
 *   - Staying in the same app past [Rules.thresholdMs] alerts, then resets.
 *   - [quietUntilLeaving] ("I'm here on purpose"): no check-ins in that app until the
 *     user leaves it (a brief screen-off within the grace period doesn't count as
 *     leaving), capped at [MAX_QUIET_MS] so "on purpose" can't silently become hours.
 */
class UsageSessionEvaluator(private val gracePeriodMs: Long = DEFAULT_GRACE_PERIOD_MS) {

    companion object {
        const val DEFAULT_GRACE_PERIOD_MS = 90_000L
        const val MAX_QUIET_MS = 60 * 60_000L
    }

    data class Rules(
        val thresholdMs: Long,
        val onOpenPackages: Set<String> = emptySet(),
        /** Apps that never count and end the session: user exclusions, the launcher. */
        val ignoredPackages: Set<String> = emptySet(),
        /** Apps that are skipped without touching the session: this app's own screens. */
        val transparentPackages: Set<String> = emptySet()
    )

    enum class Trigger { ON_OPEN, THRESHOLD }

    sealed class Decision {
        object None : Decision()
        data class Alert(val packageName: String, val durationMs: Long, val trigger: Trigger) : Decision()
    }

    // Current session
    var currentPackage: String? = null
        private set
    private var sessionStartMs = 0L

    // Last session, kept for the grace period
    private var savedPackage: String? = null
    private var savedStartMs = 0L
    private var savedEndMs = 0L

    // "I'm here on purpose"
    var quietPackage: String? = null
        private set
    private var quietUntilMs    = 0L
    private var quietOffSinceMs = 0L   // when the screen went off while quiet, else 0

    /** No check-ins in [pkg] until the user leaves it, or [maxMs] passes. */
    fun quietUntilLeaving(pkg: String, nowMs: Long, maxMs: Long = MAX_QUIET_MS) {
        quietPackage    = pkg
        quietUntilMs    = nowMs + maxMs
        quietOffSinceMs = 0L
    }

    private fun clearQuiet() {
        quietPackage    = null
        quietUntilMs    = 0L
        quietOffSinceMs = 0L
    }

    /** True while [pkg] is quieted (clears an expired quiet). */
    private fun isQuiet(pkg: String, nowMs: Long): Boolean {
        if (pkg != quietPackage) return false
        if (nowMs >= quietUntilMs) { clearQuiet(); return false }
        return true
    }

    fun evaluate(nowMs: Long, foregroundPackage: String?, rules: Rules): Decision {
        if (foregroundPackage == null) {
            pause(nowMs)
            if (quietPackage != null && quietOffSinceMs == 0L) quietOffSinceMs = nowMs
            return Decision.None
        }
        // Screen back on: a long screen-off counts as leaving.
        if (quietOffSinceMs != 0L) {
            if (nowMs - quietOffSinceMs >= gracePeriodMs) clearQuiet()
            quietOffSinceMs = 0L
        }
        if (foregroundPackage in rules.transparentPackages) return Decision.None
        if (foregroundPackage in rules.ignoredPackages) {
            reset()
            return Decision.None
        }

        if (foregroundPackage != currentPackage) {
            // Check for a resume *before* pausing the app we're leaving, or that pause
            // would overwrite the saved session we want to return to (A -> B -> A).
            val resuming    = foregroundPackage == savedPackage && (nowMs - savedEndMs) < gracePeriodMs
            val resumedMs   = savedEndMs - savedStartMs
            pause(nowMs)
            sessionStartMs = if (resuming) nowMs - resumedMs else nowMs
            currentPackage = foregroundPackage

            // Opening any other app ends the quiet; coming back to the quieted app
            // (from the check-in screen, or after a brief screen-off) does not.
            if (quietPackage != null && foregroundPackage != quietPackage) clearQuiet()
            if (isQuiet(foregroundPackage, nowMs)) return Decision.None

            if (!resuming && foregroundPackage in rules.onOpenPackages) {
                return Decision.Alert(foregroundPackage, 0L, Trigger.ON_OPEN)
            }
            return Decision.None
        }

        if (isQuiet(foregroundPackage, nowMs)) return Decision.None

        val durationMs = nowMs - sessionStartMs
        if (durationMs >= rules.thresholdMs) {
            reset()
            return Decision.Alert(foregroundPackage, durationMs, Trigger.THRESHOLD)
        }
        return Decision.None
    }

    /** Forget everything, including the grace-period session and any quiet. */
    fun reset() {
        clearQuiet()
        currentPackage = null
        sessionStartMs = 0L
        savedPackage   = null
        savedStartMs   = 0L
        savedEndMs     = 0L
    }

    /** End the current session but keep it resumable for the grace period. */
    private fun pause(nowMs: Long) {
        val pkg = currentPackage ?: return
        savedPackage   = pkg
        savedStartMs   = sessionStartMs
        savedEndMs     = nowMs
        currentPackage = null
        sessionStartMs = 0L
    }
}
