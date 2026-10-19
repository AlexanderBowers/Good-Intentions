package com.example.goodintentions.domain

import com.example.goodintentions.config.Routine
import java.util.Calendar
import java.util.TimeZone

/**
 * File: app/src/main/java/com/example/goodintentions/domain/RoutineTimeAutomation.kt
 *
 * Notes automations for routines without a place: they happen when the routine's
 * time window starts (show last notes) and ends (ask to fill them in). Routines with
 * a place use arriving and leaving instead (see [PlaceAutomation]).
 *
 * Routine windows are whole hours, so start/end boundaries fall on the hour.
 */
object RoutineTimeAutomation {

    private const val HOUR = 60 * 60_000L
    private const val LOOKAHEAD_HOURS = 8 * 24

    data class Boundary(val atMs: Long, val starts: List<Routine>, val ends: List<Routine>) {
        val isEmpty get() = starts.isEmpty() && ends.isEmpty()
    }

    /** Routines with notes automations switched on and no place (own or inherited). */
    fun candidates(all: List<Routine>): List<Routine> = all.filter { r ->
        val form = r.form
        r.hasForm && form != null && (form.showLastOnArrive || form.askOnLeave) &&
            RoutineResolver.resolve(r, all)?.placeId == null
    }

    /** What starts and ends at [atMs] (a top of the hour). */
    fun at(all: List<Routine>, atMs: Long, zone: TimeZone = TimeZone.getDefault()): Boundary {
        val cands = candidates(all)
        if (cands.isEmpty()) return Boundary(atMs, emptyList(), emptyList())
        val now  = activeIds(all, atMs, zone)
        val prev = activeIds(all, atMs - HOUR, zone)
        return Boundary(
            atMs,
            starts = cands.filter { it.id in now && it.id !in prev && it.form?.showLastOnArrive == true },
            ends   = cands.filter { it.id in prev && it.id !in now && it.form?.askOnLeave == true }
        )
    }

    /** The next boundary after [afterMs] where something happens, within a week. */
    fun next(all: List<Routine>, afterMs: Long, zone: TimeZone = TimeZone.getDefault()): Boundary? {
        if (candidates(all).isEmpty()) return null
        var t = topOfNextHour(afterMs, zone)
        repeat(LOOKAHEAD_HOURS) {
            val b = at(all, t, zone)
            if (!b.isEmpty) return b
            t += HOUR
        }
        return null
    }

    private fun topOfNextHour(ms: Long, zone: TimeZone): Long = Calendar.getInstance(zone).apply {
        timeInMillis = ms
        set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.HOUR_OF_DAY, 1)
    }.timeInMillis

    private fun activeIds(all: List<Routine>, ms: Long, zone: TimeZone): Set<Long> {
        val c = Calendar.getInstance(zone).apply { timeInMillis = ms }
        return ActiveRoutineSelector.activeRoutines(all, c.get(Calendar.DAY_OF_WEEK), c.get(Calendar.HOUR_OF_DAY), null)
            .map { it.id }.toSet()
    }
}
