package com.example.goodintentions.domain

/**
 * File: app/src/main/java/com/example/goodintentions/domain/TrackingStatus.kt
 *
 * What the main screen tells the user about check-ins right now. Mirrors the order
 * of checks in UsageTrackingService.tick(), so the status always matches what the
 * service will actually do. Pure Kotlin for unit testing.
 */
sealed class TrackingStatus {
    object NoUsageAccess : TrackingStatus()
    object Paused : TrackingStatus()
    data class Snoozed(val untilMs: Long) : TrackingStatus()
    /** A routine's hours are now, but the user isn't at its place (e.g. "Not at Home"). */
    data class NotAtPlace(val placeLabel: String, val routineLabel: String) : TrackingStatus()
    /** Nothing on the task list: check-ins only remind you of a task, so none run. */
    object NoTasks : TrackingStatus()
    object NoRoutineNow : TrackingStatus()
    data class Active(
        val emoji: String,
        val name: String,
        val thresholdMinutes: Int,
        val endHour: Int,
        val onOpenAppCount: Int,
        /** No days or hours set, so there is no end time to show. */
        val anyTime: Boolean = false
    ) : TrackingStatus()

    companion object {
        fun of(
            hasUsageAccess: Boolean,
            paused: Boolean,
            nowMs: Long,
            snoozedUntilMs: Long,
            hasTasks: Boolean,
            enforced: ResolvedRoutine?,
            /** Set when routines are waiting for the user to reach their place. */
            waitingAt: NotAtPlace? = null
        ): TrackingStatus = when {
            !hasUsageAccess         -> NoUsageAccess
            paused                  -> Paused
            nowMs < snoozedUntilMs  -> Snoozed(snoozedUntilMs)
            !hasTasks               -> NoTasks
            enforced == null && waitingAt != null -> waitingAt
            enforced == null        -> NoRoutineNow
            else -> Active(
                emoji            = enforced.emoji,
                name             = enforced.name,
                thresholdMinutes = enforced.alertThresholdMinutes,
                endHour          = enforced.endHour,
                onOpenAppCount   = enforced.onOpenPromptPackages.size,
                anyTime          = enforced.runsAnyTime
            )
        }
    }
}
