package com.example.goodintentions.tracking

/**
 * File: app/src/main/java/com/example/goodintentions/tracking/ExtraCheckIns.kt
 *
 * The optional check-ins a routine can add on top of its interval, kept free of
 * Android types so the rules are unit tested. UsageTrackingService feeds it every tick
 * while a routine is active and the phone is on.
 *
 *   - Daily limit: once today's total time in apps reaches the limit, check in; again
 *     at twice the limit, three times, and so on. Starts over each day.
 *   - Lots of opens: [Rules.pickupLimit] app opens within [ExtraCheckInRules.PICKUP_WINDOW_MINUTES]
 *     checks in, then the count starts over.
 *   - Set times: once in each chosen hour, the first time the phone is in use during it.
 *     An hour the phone isn't used is skipped, not saved for later.
 */
class ExtraCheckIns {

    data class Rules(
        val dailyLimitMinutes: Int? = null,
        val pickupLimit: Int? = null,
        val checkInHours: Set<Int> = emptySet()
    ) {
        val isEmpty get() = dailyLimitMinutes == null && pickupLimit == null && checkInHours.isEmpty()
    }

    sealed class Decision {
        object None : Decision()
        data class DailyLimit(val limitMinutes: Int, val usedMinutes: Int) : Decision()
        data class Opens(val opens: Int, val windowMinutes: Int) : Decision()
        data class SetTime(val hour: Int) : Decision()
    }

    private var day = -1
    private var dailyLevelFired = 0
    private val firedHours = mutableSetOf<Int>()
    private val opens = ArrayDeque<Long>()

    /** Record [count] app opens at [nowMs]. */
    fun onAppsOpened(nowMs: Long, count: Int) {
        repeat(count.coerceAtLeast(0)) { opens.addLast(nowMs) }
    }

    /**
     * What to do this tick. [dayKey] changes once a day (e.g. year * 1000 + day of year);
     * [todayUsageMs] is null when it wasn't measured; [inUse] is true while an app is
     * in front. At most one check-in per tick: set times, then opens, then the daily limit.
     */
    fun evaluate(nowMs: Long, dayKey: Int, hour: Int, todayUsageMs: Long?, inUse: Boolean, rules: Rules): Decision {
        if (dayKey != day) {
            day = dayKey
            dailyLevelFired = 0
            firedHours.clear()
        }
        val windowMs = ExtraCheckInRules.PICKUP_WINDOW_MINUTES * 60_000L
        while (opens.isNotEmpty() && nowMs - opens.first() >= windowMs) opens.removeFirst()

        if (!inUse) return Decision.None

        if (hour in rules.checkInHours && hour !in firedHours) {
            firedHours += hour
            return Decision.SetTime(hour)
        }

        val pickups = rules.pickupLimit
        if (pickups != null && pickups > 0 && opens.size >= pickups) {
            val count = opens.size
            opens.clear()
            return Decision.Opens(count, ExtraCheckInRules.PICKUP_WINDOW_MINUTES)
        }

        val limit = rules.dailyLimitMinutes
        if (limit != null && limit > 0 && todayUsageMs != null) {
            val usedMinutes = (todayUsageMs / 60_000L).toInt()
            val level = usedMinutes / limit
            if (level > dailyLevelFired) {
                dailyLevelFired = level
                return Decision.DailyLimit(limit, usedMinutes)
            }
        }
        return Decision.None
    }

    /** Forget the open count (e.g. while check-ins are paused or no routine runs). */
    fun clearOpens() = opens.clear()
}

/**
 * Today's total time in apps, rebuilt from usage events (resumed / paused per app).
 * An app with several activities counts once while any of them is in front.
 */
class DailyUsageCounter(private val notCounted: Set<String>) {
    private val openCount = HashMap<String, Int>()
    private val openSince = HashMap<String, Long>()
    var totalMs = 0L
        private set

    fun onResumed(pkg: String, atMs: Long) {
        if (pkg in notCounted) return
        val n = openCount[pkg] ?: 0
        if (n == 0) openSince[pkg] = atMs
        openCount[pkg] = n + 1
    }

    fun onPaused(pkg: String, atMs: Long) {
        val n = openCount[pkg] ?: return
        if (n <= 1) {
            openCount.remove(pkg)
            openSince.remove(pkg)?.let { totalMs += (atMs - it).coerceAtLeast(0L) }
        } else openCount[pkg] = n - 1
    }

    /** Total so far, counting the app still in front (only the latest, in case a pause was missed). */
    fun totalAt(nowMs: Long): Long = totalMs + (openSince.values.maxOrNull()?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L)
}

/**
 * Counts app opens from the stream of resumed apps: a different app coming to the
 * front, or any app after the screen comes on. Ignored apps (home screen, allowed
 * apps, this app) don't count but do end the run, so going back to an app counts.
 */
class OpenCounter {
    private var last: String? = null

    /** Returns 1 when this resume is an app open, else 0. */
    fun onResumed(pkg: String, ignored: Set<String>): Int {
        if (pkg in ignored) { last = null; return 0 }
        if (pkg == last) return 0
        last = pkg
        return 1
    }

    /** Screen off: the next app in front counts as an open (a pickup). */
    fun screenOff() { last = null }
}

/** Shared numbers for the extra check-ins, used by the service and the routine editor. */
object ExtraCheckInRules {
    const val PICKUP_WINDOW_MINUTES = 30
    const val DAILY_LIMIT_MIN = 15
    const val DAILY_LIMIT_MAX = 480
    const val DAILY_LIMIT_STEP = 15
    const val DAILY_LIMIT_DEFAULT = 120
    const val PICKUP_MIN = 3
    const val PICKUP_MAX = 40
    const val PICKUP_DEFAULT = 10
}
