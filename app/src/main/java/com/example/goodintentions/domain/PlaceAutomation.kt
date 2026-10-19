package com.example.goodintentions.domain

import com.example.goodintentions.config.Routine
import java.util.Calendar
import java.util.TimeZone

/**
 * File: app/src/main/java/com/example/goodintentions/domain/PlaceAutomation.kt
 *
 * Which routines' notes to bring up when the user arrives at or leaves a place.
 * A routine qualifies when it runs at that place (its own or inherited), has a notes
 * form with that automation switched on, and its schedule covers the visit:
 *
 *   - Arriving: the routine is on now, or starts within [ARRIVE_EARLY_MS]
 *     (people get to class a bit early).
 *   - Leaving: the visit lasted at least [MIN_STAY_MS] (driving past isn't a visit),
 *     and the routine was on at some point during it.
 */
object PlaceAutomation {

    const val ARRIVE_EARLY_MS = 30 * 60_000L
    const val MIN_STAY_MS     = 10 * 60_000L

    fun onArrive(all: List<Routine>, placeId: Long, nowMs: Long, zone: TimeZone = TimeZone.getDefault()): List<Routine> =
        matching(all, placeId, listOf(nowMs, nowMs + ARRIVE_EARLY_MS), zone)
            .filter { it.form?.showLastOnArrive == true }

    fun onLeave(
        all: List<Routine>, placeId: Long, enteredAtMs: Long?, nowMs: Long,
        zone: TimeZone = TimeZone.getDefault(), ignoreMinStay: Boolean = false
    ): List<Routine> {
        if (enteredAtMs == null && !ignoreMinStay) return emptyList()
        val start = enteredAtMs ?: nowMs
        if (!ignoreMinStay && nowMs - start < MIN_STAY_MS) return emptyList()
        // Every hour the visit touched (covers a class that ran over its end time)
        val times = buildList {
            var t = start
            while (t <= nowMs) { add(t); t += 60 * 60_000L }
            add(nowMs)
        }
        return matching(all, placeId, times, zone).filter { it.form?.askOnLeave == true }
    }

    private fun matching(all: List<Routine>, placeId: Long, times: List<Long>, zone: TimeZone): List<Routine> {
        val ids = times.flatMap { t ->
            val c = Calendar.getInstance(zone).apply { timeInMillis = t }
            ActiveRoutineSelector.activeRoutines(all, c.get(Calendar.DAY_OF_WEEK), c.get(Calendar.HOUR_OF_DAY), null)
                .filter { it.placeId == placeId }
                .map { it.id }
        }.toSet()
        return all.filter { it.id in ids && it.hasForm }
    }
}
