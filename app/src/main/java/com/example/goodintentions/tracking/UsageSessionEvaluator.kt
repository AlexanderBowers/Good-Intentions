package com.example.goodintentions.tracking

/**
 * File: app/src/main/java/com/example/goodintentions/tracking/UsageSessionEvaluator.kt
 *
 * The decision logic behind each tracking tick, kept free of Android types so it can
 * be unit tested. UsageTrackingService calls [evaluate] every tick with the current
 * foreground app and the rules from the active routine(s).
 *
 * It counts a *sitting*: time in any apps that count, switching between them
 * included, until a real break. Hopping YouTube → Instagram → TikTok is one sitting.
 *
 *   - Break: screen off / idle (no foreground app), the home screen, or an allowed
 *     app. Back within [gracePeriodMs] and the sitting goes on (the break itself
 *     isn't counted); a longer break ends it and the next app starts a new one.
 *   - This app (e.g. the check-in screen itself): the clock stops and the sitting is
 *     kept, so reading a check-in doesn't count toward the next one.
 *   - Every [Rules.thresholdMs] of the sitting: check in, reporting the sitting's
 *     whole length so far (5 min, then 10, 15…).
 *   - Opening an app in [Rules.onOpenPackages] checks in right away, unless it's
 *     the app the user was just in (back within the grace period).
 */
class UsageSessionEvaluator(private val gracePeriodMs: Long = DEFAULT_GRACE_PERIOD_MS) {

    companion object {
        const val DEFAULT_GRACE_PERIOD_MS = 90_000L
    }

    data class Rules(
        val thresholdMs: Long,
        val onOpenPackages: Set<String> = emptySet(),
        /** Apps that don't count and are a break: user exclusions, the launcher. */
        val ignoredPackages: Set<String> = emptySet(),
        /** Apps that stop the clock without being a break: this app's own screens. */
        val transparentPackages: Set<String> = emptySet()
    )

    enum class Trigger { ON_OPEN, THRESHOLD }

    sealed class Decision {
        object None : Decision()
        /** [durationMs]: the sitting so far (0 for an on-open check-in). */
        data class Alert(val packageName: String, val durationMs: Long, val trigger: Trigger) : Decision()
    }

    /** The counted app in front, or null on a break or before any sitting. */
    var currentPackage: String? = null
        private set

    /** When the current sitting began (moved later by short breaks); null when there is none. */
    private var sittingStartMs: Long? = null
    /** The interval counts from here: the sitting's start, then each threshold check-in. */
    private var countFromMs = 0L
    /** When the current break began; null while an app is in use. */
    private var breakStartMs: Long? = null
    /** When one of this app's screens came in front (the clock is stopped). */
    private var frozenAtMs: Long? = null
    /** When each app was last left, so coming straight back isn't a new "open". */
    private val leftAtMs = HashMap<String, Long>()

    fun evaluate(nowMs: Long, foregroundPackage: String?, rules: Rules): Decision {
        if (foregroundPackage != null && foregroundPackage in rules.transparentPackages) {
            if (sittingStartMs != null && breakStartMs == null && frozenAtMs == null) frozenAtMs = nowMs
            return Decision.None
        }
        unfreeze(nowMs)

        if (foregroundPackage == null || foregroundPackage in rules.ignoredPackages) {
            startBreak(nowMs)
            return Decision.None
        }

        // A counted app is in front: continue the sitting or start a new one
        val start = sittingStartMs
        val breakStart = breakStartMs
        if (start == null || (breakStart != null && nowMs - breakStart >= gracePeriodMs)) {
            sittingStartMs = nowMs
            countFromMs = nowMs
        } else if (breakStart != null) {
            val gap = nowMs - breakStart          // a short break doesn't count
            sittingStartMs = start + gap
            countFromMs += gap
        }
        breakStartMs = null

        if (foregroundPackage != currentPackage) {
            currentPackage?.let { leftAtMs[it] = nowMs }
            currentPackage = foregroundPackage
            val returning = leftAtMs[foregroundPackage]?.let { nowMs - it < gracePeriodMs } == true
            leftAtMs.entries.removeAll { nowMs - it.value >= gracePeriodMs }
            if (!returning && foregroundPackage in rules.onOpenPackages) {
                return Decision.Alert(foregroundPackage, 0L, Trigger.ON_OPEN)
            }
        }

        if (nowMs - countFromMs >= rules.thresholdMs) {
            countFromMs = nowMs
            return Decision.Alert(foregroundPackage, nowMs - (sittingStartMs ?: nowMs), Trigger.THRESHOLD)
        }
        return Decision.None
    }

    /** Forget everything: the sitting, any break, and recently left apps. */
    fun reset() {
        currentPackage = null
        sittingStartMs = null
        countFromMs    = 0L
        breakStartMs   = null
        frozenAtMs     = null
        leftAtMs.clear()
    }

    private fun startBreak(nowMs: Long) {
        currentPackage?.let { leftAtMs[it] = nowMs }
        currentPackage = null
        if (sittingStartMs != null && breakStartMs == null) breakStartMs = nowMs
    }

    /** Restart the clock after this app's screens, leaving out the time it was stopped. */
    private fun unfreeze(nowMs: Long) {
        val frozenAt = frozenAtMs ?: return
        frozenAtMs = null
        val stopped = (nowMs - frozenAt).coerceAtLeast(0L)
        sittingStartMs = sittingStartMs?.plus(stopped)
        countFromMs += stopped
    }
}
