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

    fun activeRoutines(all: List<Routine>, dayOfWeek: Int, hour: Int): List<ResolvedRoutine> {
        val errors = mutableListOf<RoutineError>()
        return RoutineResolver.resolveCurrentlyActive(all, dayOfWeek, hour)
            .mapNotNull { RoutineResolver.resolve(it, all, errors) }
            .filter { RoutineMerger.HourRange(it.startHour, it.endHour).contains(hour) }
    }

    fun enforced(
        all: List<Routine>,
        dayOfWeek: Int,
        hour: Int,
        globalExcludedApps: Set<String> = emptySet()
    ): ResolvedRoutine? {
        val active    = activeRoutines(all, dayOfWeek, hour)
        val strictest = active.minByOrNull { it.alertThresholdMinutes } ?: return null
        return strictest.copy(
            excludedApps         = active.flatMap { it.excludedApps }.toSet() + globalExcludedApps,
            onOpenPromptPackages = active.flatMap { it.onOpenPromptPackages }.toSet()
        )
    }
}
