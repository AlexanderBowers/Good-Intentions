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
    val defaultIntentions: List<String> = emptyList()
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

// ─── Schedule ─────────────────────────────────────────────────────────────────

@Serializable
sealed class RoutineSchedule {
    @Serializable object Manual : RoutineSchedule()
    @Serializable data class DaysOfWeek(val days: Set<Int>) : RoutineSchedule()
    @Serializable data class TimedDays(val days: Set<Int>, val activateHour: Int) : RoutineSchedule()
}