package com.example.goodintentions.domain

import com.example.goodintentions.config.Routine
import java.util.Calendar
import java.util.TimeZone

/**
 * File: app/src/main/java/com/example/goodintentions/domain/PlaceAutomation.kt
 *
 * Notes automations, part 1: arriving at and leaving a place.
 *
 * A routine is "on" while it is inside its hours AND (if it has a place) the user is
 * there. It starts and ends whenever that changes, which can be caused by moving
 * (handled here) or by the clock (see [RoutineTimeAutomation]). So, for a gym routine
 * 6–8 PM:
 *   - arriving at 6:30 starts it here; arriving at 5:50 starts it at 6:00 (by the clock),
 *   - leaving at 7:30 ends it here; still there at 8:00, it ends by the clock.
 *
 * Leaving only counts after a visit of at least [MIN_STAY_MS] (driving past isn't a visit).
 */
object PlaceAutomation {

    const val MIN_STAY_MS = 10 * 60_000L

    /** Routines at [placeId] that start because the user arrived, inside their hours. */
    fun onArrive(all: List<Routine>, placeId: Long, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): List<Routine> =
        inHoursAt(all, placeId, nowMs, zone).filter { it.form?.showLastOnArrive == true }

    /** Routines at [placeId] that end because the user left, inside their hours. */
    fun onLeave(
        all: List<Routine>, placeId: Long, enteredAtMs: Long?, nowMs: Long,
        zone: TimeZone = TimeZone.getDefault(), ignoreMinStay: Boolean = false
    ): List<Routine> {
        if (!ignoreMinStay && (enteredAtMs == null || nowMs - enteredAtMs < MIN_STAY_MS)) return emptyList()
        return inHoursAt(all, placeId, nowMs, zone).filter { it.form?.askOnLeave == true }
    }

    private fun inHoursAt(all: List<Routine>, placeId: Long, ms: Long, zone: TimeZone): List<Routine> {
        val c = Calendar.getInstance(zone).apply { timeInMillis = ms }
        val ids = ActiveRoutineSelector.activeRoutines(all, c.get(Calendar.DAY_OF_WEEK), c.get(Calendar.HOUR_OF_DAY), null)
            .filter { it.placeId == placeId }
            .map { it.id }.toSet()
        return all.filter { it.id in ids && it.hasForm }
    }
}
