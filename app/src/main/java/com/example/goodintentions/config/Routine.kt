package com.example.goodintentions.config

import kotlinx.serialization.Serializable

// ─── Excluded App Delta ───────────────────────────────────────────────────────

@Serializable
data class ExcludedAppOverrides(
    val add: Set<String> = emptySet(),
    val remove: Set<String> = emptySet()
) {
    val isEmpty: Boolean get() = add.isEmpty() && remove.isEmpty()

    companion object {
        fun adding(vararg packages: String) = ExcludedAppOverrides(add = setOf(*packages))
        fun removing(vararg packages: String) = ExcludedAppOverrides(remove = setOf(*packages))
    }
}

// ─── Routine ──────────────────────────────────────────────────────────────────

@Serializable
data class Routine(
    val id: Long = System.currentTimeMillis(),
    val name: String,
    val emoji: String = "🧠",
    val parentId: Long? = null,

    // ── Nullable — null means inherit from parent ────────────────────────────
    val startHour: Int? = null,
    val endHour: Int? = null,
    val alertThresholdMinutes: Int? = null,
    val schedule: RoutineSchedule? = null,

    val excludedAppOverrides: ExcludedAppOverrides? = null,
    val onOpenPromptOverrides: ExcludedAppOverrides? = null,

    // ── Not inherited — each routine's manual toggle is independent ──────────
    val isManuallyActive: Boolean = false,

    val locationName: String? = null,

    /** Only runs while the user is at this [Place]. Null: anywhere (top level) or the parent's place. */
    val placeId: Long? = null,

    /** Notes form filled in for this routine (not inherited). Null: no form. */
    val form: RoutineForm? = null,

    /** A picture shown instead of [emoji] where there's room for one (file in RoutineIcons). */
    val iconImage: String? = null,

    /** Tasks put at the top of the list each time this routine starts (not inherited). */
    val defaultIntentions: List<String> = emptyList(),

    // ── Extra check-ins (not inherited; null or empty = off) ─────────────────
    /** Check in when today's total time in apps passes this, and again each time it doubles, triples… */
    val dailyLimitMinutes: Int? = null,
    /** Check in after this many app opens within [ExtraCheckInRules.PICKUP_WINDOW_MINUTES]. */
    val pickupLimit: Int? = null,
    /** Check in once at each of these hours (0–23) while the phone is in use. */
    val checkInHours: Set<Int> = emptySet()
) {
    val hasForm: Boolean get() = form != null && !form.isEmpty

    val isRoot: Boolean get() = parentId == null

    fun overrides(field: RoutineField): Boolean = when (field) {
        RoutineField.START_HOUR      -> startHour != null
        RoutineField.END_HOUR        -> endHour != null
        RoutineField.THRESHOLD       -> alertThresholdMinutes != null
        RoutineField.SCHEDULE        -> schedule != null
        RoutineField.EXCLUDED_APPS   -> excludedAppOverrides != null && !excludedAppOverrides.isEmpty
        RoutineField.ON_OPEN_PROMPTS -> onOpenPromptOverrides != null && !onOpenPromptOverrides.isEmpty
    }
}

enum class RoutineField { START_HOUR, END_HOUR, THRESHOLD, EXCLUDED_APPS, SCHEDULE, ON_OPEN_PROMPTS }

// ─── Any time ─────────────────────────────────────────────────────────────────

/**
 * Days and hours are optional. A routine without them runs around the clock: every
 * day, from [DAY_START] to [DAY_END] (stored as 0–24 so the hour check needs no
 * special case). Equal start and end hours also mean the whole day.
 */
object RoutineTime {
    const val DAY_START = 0
    const val DAY_END = 24
    val EVERY_DAY: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7)

    fun isAllDay(startHour: Int, endHour: Int): Boolean = startHour % 24 == endHour % 24

    /** Every day, all day: what a routine with no days or hours set does. */
    fun isAnyTime(startHour: Int, endHour: Int, schedule: RoutineSchedule?): Boolean =
        isAllDay(startHour, endHour) &&
            schedule is RoutineSchedule.DaysOfWeek && schedule.days.containsAll(EVERY_DAY)
}

// ─── Schedule ─────────────────────────────────────────────────────────────────

@Serializable
sealed class RoutineSchedule {
    @Serializable object Manual : RoutineSchedule()
    @Serializable data class DaysOfWeek(val days: Set<Int>) : RoutineSchedule()
    @Serializable data class TimedDays(val days: Set<Int>, val activateHour: Int) : RoutineSchedule()
}