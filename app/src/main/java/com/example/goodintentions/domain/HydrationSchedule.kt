package com.example.goodintentions.domain

import java.util.Calendar
import java.util.TimeZone

/**
 * File: app/src/main/java/com/example/goodintentions/domain/HydrationSchedule.kt
 *
 * When the next "time for some water" reminder is due. Plain Kotlin, unit tested.
 *
 *   - One reminder every [Settings.intervalMinutes] after the last drink or the last
 *     reminder, whichever is later, so logging a drink pushes the next reminder back.
 *   - Only during the active hours ([Settings.startHour] up to, not including,
 *     [Settings.endHour]); a time outside them moves to the next start. Equal hours
 *     mean all day; a start after the end runs overnight (e.g. 10 to 2).
 *   - A snooze wins while it's in the future.
 */
object HydrationSchedule {

    const val DEFAULT_INTERVAL_MINUTES = 60
    const val DEFAULT_START_HOUR = 8
    const val DEFAULT_END_HOUR = 22
    const val SNOOZE_MINUTES = 15
    /** Never schedule closer than this, so a process start can't fire one instantly. */
    const val MIN_GAP_MS = 60_000L

    val INTERVAL_OPTIONS = listOf(30, 45, 60, 90, 120)
    /** Active-hours presets offered in Settings: start to end. (0, 0) is all day. */
    val HOURS_OPTIONS = listOf(6 to 20, 7 to 21, 8 to 22, 9 to 23, 10 to 0, 0 to 0)

    data class Settings(
        val enabled: Boolean = false,
        val intervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
        val startHour: Int = DEFAULT_START_HOUR,
        val endHour: Int = DEFAULT_END_HOUR
    )

    /** True when [hour] (0–23) is inside the active hours. */
    fun isActiveHour(hour: Int, settings: Settings): Boolean = when {
        settings.startHour == settings.endHour -> true
        settings.startHour < settings.endHour  -> hour >= settings.startHour && hour < settings.endHour
        else                                    -> hour >= settings.startHour || hour < settings.endHour
    }

    fun isActive(ms: Long, settings: Settings, tz: TimeZone = TimeZone.getDefault()): Boolean =
        isActiveHour(Calendar.getInstance(tz).apply { timeInMillis = ms }.get(Calendar.HOUR_OF_DAY), settings)

    /**
     * The next reminder, or null when reminders are off. [lastMs] is the later of the
     * last drink and the last reminder (null if neither yet: the first one comes one
     * interval from now).
     */
    fun next(
        settings: Settings,
        lastMs: Long?,
        nowMs: Long,
        snoozedUntilMs: Long = 0L,
        tz: TimeZone = TimeZone.getDefault()
    ): Long? {
        if (!settings.enabled) return null
        if (snoozedUntilMs > nowMs) return intoActiveHours(snoozedUntilMs, settings, tz)
        val interval = settings.intervalMinutes.coerceAtLeast(1) * 60_000L
        val due = maxOf((lastMs ?: nowMs) + interval, nowMs + MIN_GAP_MS)
        return intoActiveHours(due, settings, tz)
    }

    /** [ms] if it falls in the active hours, else the next start hour on the hour. */
    private fun intoActiveHours(ms: Long, settings: Settings, tz: TimeZone): Long {
        if (isActive(ms, settings, tz)) return ms
        val c = Calendar.getInstance(tz).apply {
            timeInMillis = ms
            set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        repeat(25) {
            c.add(Calendar.HOUR_OF_DAY, 1)
            if (c.get(Calendar.HOUR_OF_DAY) == settings.startHour) return c.timeInMillis
        }
        return ms
    }

    /** Changes once a day: drinks are counted per day. */
    fun dayKey(ms: Long, tz: TimeZone = TimeZone.getDefault()): Int {
        val c = Calendar.getInstance(tz).apply { timeInMillis = ms }
        return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
    }
}
