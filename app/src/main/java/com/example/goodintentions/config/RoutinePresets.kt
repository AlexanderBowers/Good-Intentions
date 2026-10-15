package com.example.goodintentions.config

/**
 * Ready-made routines shown during onboarding and the "Add Routine" screen.
 * Uses Routine + RoutineSchedule throughout.
 *
 * File location: app/src/main/java/com/example/goodintentions/config/RoutinePresets.kt
 */
object RoutinePresets {

    val EVERYDAY = Routine(
        id = 100L, name = "Every Day", emoji = "📅",
        startHour = 8, endHour = 22, alertThresholdMinutes = 5,
        schedule = RoutineSchedule.DaysOfWeek(setOf(1, 2, 3, 4, 5, 6, 7))
    )

    val WEEKDAY = Routine(
        id = 101L, name = "Weekday", emoji = "💼",
        startHour = 8, endHour = 22, alertThresholdMinutes = 5,
        schedule = RoutineSchedule.DaysOfWeek(setOf(2, 3, 4, 5, 6))
    )

    val WEEKEND = Routine(
        id = 102L, name = "Weekend", emoji = "🌅",
        startHour = 9, endHour = 23, alertThresholdMinutes = 10,
        schedule = RoutineSchedule.DaysOfWeek(setOf(1, 7))
    )

    val WORK = Routine(
        id = 103L, name = "Work Hours", emoji = "🖥️",
        startHour = 9, endHour = 17, alertThresholdMinutes = 3,
        schedule = RoutineSchedule.TimedDays(setOf(2, 3, 4, 5, 6), activateHour = 9)
    )

    val GYM = Routine(
        id = 104L, name = "Gym", emoji = "🏋️",
        startHour = 5, endHour = 9, alertThresholdMinutes = 3,
        schedule = RoutineSchedule.Manual
    )

    val EVENING = Routine(
        id = 105L, name = "Evening Wind-down", emoji = "🌙",
        startHour = 20, endHour = 23, alertThresholdMinutes = 5,
        schedule = RoutineSchedule.DaysOfWeek(setOf(1, 2, 3, 4, 5, 6, 7))
    )

    /** Root (parentless) routines shown as preset chips during onboarding. */
    val rootRoutines = listOf(EVERYDAY, WEEKDAY, WEEKEND, WORK, GYM, EVENING)

    /** All presets — used to look up a preset by ID after the user selects one. */
    val all = rootRoutines
}