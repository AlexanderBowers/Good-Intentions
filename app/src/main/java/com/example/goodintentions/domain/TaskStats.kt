package com.example.goodintentions.domain

/**
 * The weekly overview's headline number: how many check-ins a task took before
 * it was done, on average. Pure Kotlin for unit testing.
 */
object TaskStats {
    /** Mean of [checkInCounts], or null when nothing was finished. */
    fun averageCheckIns(checkInCounts: List<Int>): Double? =
        if (checkInCounts.isEmpty()) null else checkInCounts.sum().toDouble() / checkInCounts.size

    /** "2.5", or "3" when it's a whole number. */
    fun format(average: Double): String =
        if (average % 1.0 == 0.0) average.toInt().toString()
        else String.format(java.util.Locale.getDefault(), "%.1f", average)
}
