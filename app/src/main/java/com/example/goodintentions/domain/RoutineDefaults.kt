package com.example.goodintentions.domain

import com.example.goodintentions.config.IntentionItem
import com.example.goodintentions.config.Routine

/**
 * File: app/src/main/java/com/example/goodintentions/domain/RoutineDefaults.kt
 *
 * Default intentions: tasks a routine puts on the list each time it starts.
 *
 * A routine "starts" when it goes from not applying to applying, whatever caused it
 * (its hours, arriving at its place, or being switched on). The tracking service keeps
 * the set of routines that applied last time it looked; [started] compares the two.
 *
 * Defaults go to the top of the list, in the order the routine lists them, so the next
 * check-in reminds the user of them. One already on the list (same text, ignoring case
 * and spaces) is left where it is rather than added twice.
 */
object RoutineDefaults {

    /** Routines that apply now but didn't before. Null [previous]: nothing recorded yet. */
    fun started(previous: Set<Long>?, now: Set<Long>): Set<Long> =
        if (previous == null) emptySet() else now - previous

    /** The default intentions of [startedIds], in routine order, without repeats. */
    fun defaultsFor(all: List<Routine>, startedIds: Set<Long>): List<String> =
        all.filter { it.id in startedIds }
            .flatMap { it.defaultIntentions }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { key(it) }

    /** [list] with [defaults] that aren't already on it added at the top. */
    fun addTo(list: List<IntentionItem>, defaults: List<String>, nowMs: Long): List<IntentionItem> {
        val present = list.map { key(it.text) }.toSet()
        val added = defaults.map { it.trim() }
            .filter { it.isNotEmpty() && key(it) !in present }
            .distinctBy { key(it) }
            .map { IntentionItem(text = it, createdAtMs = nowMs) }
        return if (added.isEmpty()) list else added + list
    }

    private fun key(text: String) = text.trim().lowercase().replace(Regex("\\s+"), " ")
}
