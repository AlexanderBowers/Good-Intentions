package com.example.goodintentions.dev

import com.example.goodintentions.config.ExcludedAppOverrides
import com.example.goodintentions.config.Routine
import com.example.goodintentions.config.RoutineSchedule

/**
 * File: app/src/debug/java/com/example/goodintentions/dev/DevRoutines.kt
 *
 * Alexander's personal placeholder routines, for dogfooding. Debug source set
 * only, so none of this ships to the public. IDs 200+ stay clear of presets (100+).
 */
object DevRoutines {

    const val YOUTUBE = "com.google.android.youtube"

    const val CRITICAL_COUNT_INTENTION = "Work on Critical Count"

    /** 11 PM – 2 AM every night: opening YouTube prompts immediately; anything else after 2 min. */
    val CRITICAL_COUNT = Routine(
        id                    = 200L,
        name                  = "Critical Count",
        emoji                 = "🎮",
        startHour             = 23,
        endHour               = 2,
        alertThresholdMinutes = 2,
        schedule              = RoutineSchedule.DaysOfWeek(setOf(1, 2, 3, 4, 5, 6, 7)),
        onOpenPromptOverrides = ExcludedAppOverrides.adding(YOUTUBE)
    )

    val all = listOf(CRITICAL_COUNT)
}
