package com.example.goodintentions.domain

import com.example.goodintentions.config.Routine

/**
 * File: app/src/main/java/com/example/goodintentions/domain/ActiveRoutineSelector.kt
 *
 * Decides what the tracking service enforces at a given day and hour. Pure Kotlin,
 * so the scheduling rules are unit tested (ConfigRepository just supplies the data).
 *
 *   - A routine applies when its (possibly inherited) schedule matches today, or it
 *     is a manual routine switched on, AND the hour is inside its active hours.
 *     Overnight hours (e.g. 23 → 2) wrap past midnight.
 *   - Broken routines (missing parent, incomplete root) are skipped.
 *   - When several apply, the strictest (lowest) threshold wins and the excluded
 *     apps / on-open prompts of all of them are combined, plus [globalExcludedApps].
 */
object ActiveRoutineSelector {

    /**
     * Routines that apply now. With [insidePlaces] (the places the user is in), a
     * routine tied to a place only counts while the user is there; null skips the
     * place check entirely.
     */
    fun activeRoutines(
        all: List<Routine>, dayOfWeek: Int, hour: Int, insidePlaces: Set<Long>? = null
    ): List<ResolvedRoutine> =
        inTimeWindow(all, dayOfWeek, hour).filter { atPlace(it, insidePlaces) }

    /** In their time window right now, but the user isn't at their place. */
    fun waitingForPlace(all: List<Routine>, dayOfWeek: Int, hour: Int, insidePlaces: Set<Long>): List<ResolvedRoutine> =
        inTimeWindow(all, dayOfWeek, hour).filterNot { atPlace(it, insidePlaces) }

    private fun inTimeWindow(all: List<Routine>, dayOfWeek: Int, hour: Int): List<ResolvedRoutine> {
        val errors = mutableListOf<RoutineError>()
        return RoutineResolver.resolveCurrentlyActive(all, dayOfWeek, hour)
            .mapNotNull { RoutineResolver.resolve(it, all, errors) }
            .filter { RoutineMerger.HourRange(it.startHour, it.endHour).contains(hour) }
    }

    private fun atPlace(r: ResolvedRoutine, insidePlaces: Set<Long>?): Boolean =
        insidePlaces == null || r.placeId == null || r.placeId in insidePlaces

    fun enforced(
        all: List<Routine>,
        dayOfWeek: Int,
        hour: Int,
        globalExcludedApps: Set<String> = emptySet(),
        insidePlaces: Set<Long>? = null
    ): ResolvedRoutine? {
        val active    = activeRoutines(all, dayOfWeek, hour, insidePlaces)
        val strictest = active.minByOrNull { it.alertThresholdMinutes } ?: return null
        return strictest.copy(
            excludedApps         = active.flatMap { it.excludedApps }.toSet() + globalExcludedApps,
            onOpenPromptPackages = active.flatMap { it.onOpenPromptPackages }.toSet(),
            // Extra check-ins of every active routine: the strictest limits, all the set times
            dailyLimitMinutes    = active.mapNotNull { it.dailyLimitMinutes }.minOrNull(),
            pickupLimit          = active.mapNotNull { it.pickupLimit }.minOrNull(),
            checkInHours         = active.flatMap { it.checkInHours }.toSet()
        )
    }

    /** When the next routine starts: [hoursAhead] from the current hour, on [dayOfWeek] at [hour]. */
    data class NextStart(val routine: ResolvedRoutine, val hoursAhead: Int, val dayOfWeek: Int, val hour: Int)

    /**
     * The first hour after the current one (within a week) when a routine would be
     * enforced, so the main screen can say "Critical Count starts at 11 PM" instead
     * of a vague "until the next one". [dayOfWeek] uses Calendar.DAY_OF_WEEK (1 = Sunday).
     */
    fun nextStart(all: List<Routine>, dayOfWeek: Int, hour: Int): NextStart? {
        for (ahead in 1..7 * 24) {
            val total = hour + ahead
            val day   = (dayOfWeek - 1 + total / 24) % 7 + 1
            val h     = total % 24
            // Time only: "starts at …" is about the schedule, not where the user will be
            enforced(all, day, h)?.let { return NextStart(it, ahead, day, h) }
        }
        return null
    }
}
