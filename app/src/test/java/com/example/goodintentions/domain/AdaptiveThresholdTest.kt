package com.example.goodintentions.domain

import com.example.goodintentions.domain.AdaptiveThresholdManager.Companion.CONSECUTIVE_THRESHOLD
import com.example.goodintentions.domain.AdaptiveThresholdManager.Companion.evaluate
import com.example.goodintentions.domain.AdaptiveThresholdManager.RoutineAdaptState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** "Learns your rhythm": when the timing suggestion appears. */
class AdaptiveThresholdTest {

    private val now = 1_000_000L

    /** Applies [actions] in order; returns the final state and the last suggestion. */
    private fun run(vararg actions: String, threshold: Int = 5, start: RoutineAdaptState = RoutineAdaptState()) =
        actions.fold(start to (null as AdaptiveThresholdManager.AdjustmentSuggestion?)) { (state, _), action ->
            evaluate(state, action, 1L, "Default", threshold, now)
        }

    @Test fun `no suggestion before the streak`() {
        val keepGoing = Array(CONSECUTIVE_THRESHOLD - 1) { "IGNORED" }
        assertNull(run(*keepGoing).second)
    }

    @Test fun `suggestion after five keep-goings in a row`() {
        val (_, s) = run("IGNORED", "IGNORED", "IGNORED", "IGNORED", "IGNORED")
        assertNotNull(s)
        assertEquals(5, s!!.currentMinutes)
        assertEquals(7, s.suggestedMinutes)
    }

    @Test fun `putting the phone down resets the streak`() {
        assertNull(run("IGNORED", "IGNORED", "IGNORED", "IGNORED", "MOVED", "IGNORED").second)
        assertEquals(0, run("IGNORED", "MOVED").first.consecutiveContinues)
    }

    @Test fun `snoozed suggestions stay quiet`() {
        val snoozed = RoutineAdaptState(consecutiveContinues = 10, suggestionSnoozedUntilMs = now + 1)
        assertNull(run("IGNORED", start = snoozed).second)
    }

    @Test fun `never suggests past the maximum`() {
        val (_, atMax) = run("IGNORED", threshold = AdaptiveThresholdManager.MAX_THRESHOLD_MINUTES,
            start = RoutineAdaptState(consecutiveContinues = 9))
        assertNull(atMax)
        val (_, nearMax) = run("IGNORED", threshold = 29, start = RoutineAdaptState(consecutiveContinues = 9))
        assertEquals(30, nearMax!!.suggestedMinutes)
    }

    @Test fun `on purpose neither counts toward nor resets the streak`() {
        assertEquals(2, run("IGNORED", "USEFUL", "IGNORED").first.consecutiveContinues)
        assertNull(run("IGNORED", "IGNORED", "USEFUL", "IGNORED", "IGNORED").second)
    }
}
