package com.example.goodintentions.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RhythmInsightTest {

    private val min = 60_000L

    /** One sitting with check-ins at 5, 10, 15 min (interval 5), starting at [startMin]. */
    private fun sitting(routine: Long, startMin: Long, vararg sessionMins: Long) =
        sessionMins.map { RhythmInsight.CheckIn(routine, (startMin + it) * min, it * min) }

    @Test fun `growing durations are one sitting, a reset starts another`() {
        val list = sitting(1, 0, 5, 10, 15) + sitting(1, 100, 5, 10)
        assertEquals(listOf(15 * min, 10 * min), RhythmInsight.sittings(list))
    }

    @Test fun `a long gap starts a new sitting even if the duration grows`() {
        val list = listOf(
            RhythmInsight.CheckIn(1, 0, 5 * min),
            RhythmInsight.CheckIn(1, 60 * min, 9 * min)
        )
        assertEquals(2, RhythmInsight.sittings(list).size)
    }

    @Test fun `suggests the typical sitting length when check-ins pile up`() {
        val list = (0 until 5).flatMap { sitting(7, it * 200L, 5, 10, 15) }
        val s = RhythmInsight.suggest(list, mapOf(7L to 5))
        assertNotNull(s)
        assertEquals(15, s!!.suggestedMinutes)
        assertEquals(3.0, s.checkInsPerSitting, 0.001)
    }

    @Test fun `no suggestion when sittings get one check-in`() {
        val list = (0 until 6).flatMap { sitting(7, it * 200L, 5) }
        assertNull(RhythmInsight.suggest(list, mapOf(7L to 5)))
    }

    @Test fun `no suggestion with too little data`() {
        val list = (0 until 2).flatMap { sitting(7, it * 200L, 5, 10, 15) }
        assertNull(RhythmInsight.suggest(list, mapOf(7L to 5)))
    }

    @Test fun `on-open check-ins without a session are ignored`() {
        val list = (0 until 5).flatMap { sitting(7, it * 200L, 5, 10, 15) } +
            (0 until 20).map { RhythmInsight.CheckIn(7, it * 10 * min, 0L) }
        assertEquals(15, RhythmInsight.suggest(list, mapOf(7L to 5))!!.suggestedMinutes)
    }
}
