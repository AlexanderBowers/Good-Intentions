package com.example.goodintentions.domain

import com.example.goodintentions.config.RoutineSchedule
import com.example.goodintentions.config.RoutineTime

data class ResolvedRoutine(
    val id: Long,
    val name: String,
    val emoji: String,
    val startHour: Int,
    val endHour: Int,
    val alertThresholdMinutes: Int,
    val excludedApps: Set<String>,
    val onOpenPromptPackages: Set<String>,
    val schedule: RoutineSchedule,
    val isManuallyActive: Boolean,
    val inheritanceChain: List<String>,
    val locationName: String? = null,
    /** Where it runs (inherited through parents); null means anywhere. */
    val placeId: Long? = null,
    /** Extra check-ins, from the routine itself (see [com.example.goodintentions.config.Routine]). */
    val dailyLimitMinutes: Int? = null,
    val pickupLimit: Int? = null,
    val checkInHours: Set<Int> = emptySet()
) {
    /** Runs the whole day on its days (no hours set). */
    val isAllDay: Boolean get() = RoutineTime.isAllDay(startHour, endHour)

    /** No days or hours set: runs every day, all day. */
    val runsAnyTime: Boolean get() = RoutineTime.isAnyTime(startHour, endHour, schedule)
}