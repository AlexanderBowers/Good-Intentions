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
    object AwayFromHome : TrackingStatus()
    /** Nothing on the task list: check-ins only remind you of a task, so none run. */
    object NoTasks : TrackingStatus()
    object NoRoutineNow : TrackingStatus()
    data class Active(
        val emoji: String,
        val name: String,
        val thresholdMinutes: Int,
        val endHour: Int,
        val onOpenAppCount: Int
    ) : TrackingStatus()

    companion object {
        fun of(
            hasUsageAccess: Boolean,
            paused: Boolean,
            nowMs: Long,
            snoozedUntilMs: Long,
            homeSet: Boolean,
            atHome: Boolean,
            hasTasks: Boolean,
            enforced: ResolvedRoutine?
        ): TrackingStatus = when {
            !hasUsageAccess         -> NoUsageAccess
            paused                  -> Paused
            nowMs < snoozedUntilMs  -> Snoozed(snoozedUntilMs)
            homeSet && !atHome      -> AwayFromHome
            !hasTasks               -> NoTasks
            enforced == null        -> NoRoutineNow
            else -> Active(
                emoji            = enforced.emoji,
                name             = enforced.name,
                thresholdMinutes = enforced.alertThresholdMinutes,
                endHour          = enforced.endHour,
                onOpenAppCount   = enforced.onOpenPromptPackages.size
            )
        }
    }
}
