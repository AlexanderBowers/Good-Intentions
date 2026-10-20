package com.example.goodintentions.domain

/**
 * File: app/src/main/java/com/example/goodintentions/domain/RhythmInsight.kt
 *
 * The Insights tab's "Rhythm insight": for each routine, how long a sitting
 * usually lasts and how many check-ins one sitting gets. When a routine
 * regularly checks in two or more times per sitting, it suggests an interval
 * near the typical sitting length, so one check-in lands around when the user
 * usually wraps up. Only a suggestion: the user taps to try it (and can undo).
 *
 * Sittings are rebuilt from check-in events: within one sitting each check-in's
 * session duration grows; a shorter (or equal) duration, or a long gap, starts
 * a new one. Pure Kotlin for unit testing.
 */
object RhythmInsight {

    data class CheckIn(val routineId: Long, val timestampMs: Long, val sessionMs: Long)

    data class Suggestion(
        val routineId: Long,
        val sittings: Int,
        val typicalMinutes: Int,
        val checkInsPerSitting: Double,
        val currentMinutes: Int,
        val suggestedMinutes: Int
    )

    private const val MIN_SESSION_MS = 60_000L
    private const val NEW_SITTING_GAP_MS = 30 * 60_000L

    /** Length (ms) of each sitting, in order, from one routine's check-ins. */
    fun sittings(checkIns: List<CheckIn>): List<Long> {
        val lengths = mutableListOf<Long>()
        var prev: CheckIn? = null
        for (c in checkIns.filter { it.sessionMs >= MIN_SESSION_MS }.sortedBy { it.timestampMs }) {
            val p = prev
            val continues = p != null && c.sessionMs > p.sessionMs && c.timestampMs - p.timestampMs < NEW_SITTING_GAP_MS
            if (continues) lengths[lengths.lastIndex] = c.sessionMs else lengths += c.sessionMs
            prev = c
        }
        return lengths
    }

    /**
     * The routine that most needs a longer interval, or null when none does.
     * [currentMinutes]: each routine's effective interval.
     */
    fun suggest(checkIns: List<CheckIn>, currentMinutes: Map<Long, Int>, minSittings: Int = 4): Suggestion? =
        checkIns.groupBy { it.routineId }.mapNotNull { (routineId, list) ->
            val current = currentMinutes[routineId] ?: return@mapNotNull null
            val lengths = sittings(list)
            if (lengths.size < minSittings) return@mapNotNull null
            val counted = list.count { it.sessionMs >= MIN_SESSION_MS }
            val perSitting = counted.toDouble() / lengths.size
            val typical = (median(lengths) / 60_000.0).let { kotlin.math.round(it).toInt() }
            val suggested = typical.coerceIn(1, 60)
            if (perSitting < 2.0 || suggested <= current) return@mapNotNull null
            Suggestion(routineId, lengths.size, typical, perSitting, current, suggested)
        }.maxByOrNull { it.checkInsPerSitting }

    private fun median(values: List<Long>): Double {
        val s = values.sorted()
        return if (s.size % 2 == 1) s[s.size / 2].toDouble() else (s[s.size / 2 - 1] + s[s.size / 2]) / 2.0
    }
}
