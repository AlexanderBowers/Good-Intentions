package com.example.goodintentions.domain

import com.example.goodintentions.config.Routine
import java.util.Calendar
import java.util.TimeZone

/**
 * File: app/src/main/java/com/example/goodintentions/domain/RoutineTimeAutomation.kt
 *
 * Notes automations, part 2: the clock. When a routine's hours begin or end, it starts
 * or ends, as long as the user is at its place (or it has none). Arriving and leaving
 * are handled by [PlaceAutomation].
 *
 * Routine hours are whole hours, so these boundaries fall on the hour. Which places the
 * user will be at isn't known in advance, so [next] finds every boundary of a routine
 * with automations, and [at] checks the place when the time comes.
 */
object RoutineTimeAutomation {

    private const val HOUR = 60 * 60_000L
    private const val LOOKAHEAD_HOURS = 8 * 24

    data class Boundary(val atMs: Long, val starts: List<Routine>, val ends: List<Routine>) {
        val isEmpty get() = starts.isEmpty() && ends.isEmpty()
    }

    /** Routines with a notes automation switched on. */
    fun candidates(all: List<Routine>): List<Routine> = all.filter { r ->
        val form = r.form
        r.hasForm && form != null && (form.showLastOnArrive || form.askOnLeave)
    }

    /** The routine's place, own or inherited; null means anywhere. */
    fun placeOf(routine: Routine, all: List<Routine>): Long? = RoutineResolver.resolve(routine, all)?.placeId

    /**
     * What starts and ends at [atMs] (a top of the hour). With [insidePlaces], routines
     * tied to a place the user isn't at are left out; null leaves them all in.
     */
    fun at(all: List<Routine>, atMs: Long, insidePlaces: Set<Long>? = null, zone: TimeZone = TimeZone.getDefault()): Boundary {
        val cands = candidates(all).filter { r ->
            insidePlaces == null || placeOf(r, all).let { it == null || it in insidePlaces }
        }
        if (cands.isEmpty()) return Boundary(atMs, emptyList(), emptyList())
        val now  = activeIds(all, atMs, zone)
        val prev = activeIds(all, atMs - HOUR, zone)
        return Boundary(
            atMs,
            starts = cands.filter { it.id in now && it.id !in prev && it.form?.showLastOnArrive == true },
            ends   = cands.filter { it.id in prev && it.id !in now && it.form?.askOnLeave == true }
        )
    }

    /** The next boundary after [afterMs] where some routine's hours begin or end, within a week. */
    fun next(all: List<Routine>, afterMs: Long, zone: TimeZone = TimeZone.getDefault()): Boundary? {
        if (candidates(all).isEmpty()) return null
        var t = topOfNextHour(afterMs, zone)
        repeat(LOOKAHEAD_HOURS) {
            val b = at(all, t, null, zone)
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
