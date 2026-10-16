package com.example.goodintentions.tracking

import com.example.goodintentions.tracking.UsageSessionEvaluator.Decision
import com.example.goodintentions.tracking.UsageSessionEvaluator.Rules
import com.example.goodintentions.tracking.UsageSessionEvaluator.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Functional tests for the check-in decision logic, driven tick by tick the way
 * UsageTrackingService drives it (one evaluate() call per 30 s tick).
 */
class UsageEvaluatorTest {

    private val youtube  = "com.google.android.youtube"
    private val reddit   = "com.reddit.frontpage"
    private val launcher = "com.sec.android.app.launcher"
    private val self     = "com.example.goodintentions"

    private val minute = 60_000L
    private val tick   = 30_000L

    private lateinit var evaluator: UsageSessionEvaluator
    private val fiveMinutes = Rules(
        thresholdMs         = 5 * minute,
        ignoredPackages     = setOf(launcher),
        transparentPackages = setOf(self)
    )

    @Before fun setUp() { evaluator = UsageSessionEvaluator() }

    /** Feeds the same foreground app every tick from [startMs] for [durationMs]; returns all alerts. */
    private fun run(pkg: String?, startMs: Long, durationMs: Long, rules: Rules = fiveMinutes): List<Decision.Alert> {
        val alerts = mutableListOf<Decision.Alert>()
        var t = startMs
        while (t <= startMs + durationMs) {
            (evaluator.evaluate(t, pkg, rules) as? Decision.Alert)?.let { alerts += it }
            t += tick
        }
        return alerts
    }

    @Test
    fun `usage below threshold does not alert`() {
        assertTrue(run(youtube, 0, 4 * minute).isEmpty())
    }

    @Test
    fun `continuous usage alerts once at the threshold`() {
        val alerts = run(youtube, 0, 5 * minute)
        assertEquals(1, alerts.size)
        assertEquals(Trigger.THRESHOLD, alerts[0].trigger)
        assertEquals(5 * minute, alerts[0].durationMs)
    }

    @Test
    fun `timer restarts after an alert`() {
        // 5 min -> alert, then the next alert needs another full 5 min
        val alerts = run(youtube, 0, 10 * minute + tick)
        assertEquals(2, alerts.size)
    }

    @Test
    fun `switching apps starts a new session`() {
        run(youtube, 0, 4 * minute)
        assertTrue(run(reddit, 4 * minute + tick, 4 * minute).isEmpty())
    }

    @Test
    fun `excluded apps and the launcher reset the timer`() {
        run(youtube, 0, 4 * minute)
        evaluator.evaluate(4 * minute + tick, launcher, fiveMinutes)
        // Back in YouTube: a fresh 5 minutes is needed, not 1
        assertTrue(run(youtube, 4 * minute + 2 * tick, 4 * minute).isEmpty())
    }

    @Test
    fun `this app never counts`() {
        assertTrue(run(self, 0, 30 * minute).isEmpty())
    }

    @Test
    fun `returning within the grace period continues the session`() {
        run(youtube, 0, 3 * minute)                                  // 3 min in
        evaluator.evaluate(3 * minute + tick, reddit, fiveMinutes)   // quick detour (30 s)
        val alerts = run(youtube, 3 * minute + 2 * tick, 2 * minute) // 2 more min
        assertEquals(1, alerts.size)
    }

    @Test
    fun `returning after the grace period starts over`() {
        run(youtube, 0, 3 * minute)
        run(reddit, 3 * minute + tick, 2 * minute)                   // > 90 s away
        assertTrue(run(youtube, 6 * minute, 4 * minute).isEmpty())
    }

    @Test
    fun `screen off then back within grace continues the session`() {
        run(youtube, 0, 3 * minute)
        evaluator.evaluate(3 * minute + tick, null, fiveMinutes)     // screen off 30 s
        val alerts = run(youtube, 3 * minute + 2 * tick, 2 * minute)
        assertEquals(1, alerts.size)
    }

    @Test
    fun `on-open app alerts immediately`() {
        val rules = fiveMinutes.copy(onOpenPackages = setOf(youtube))
        val decision = evaluator.evaluate(0, youtube, rules)
        assertEquals(Decision.Alert(youtube, 0L, Trigger.ON_OPEN), decision)
    }

    @Test
    fun `on-open does not repeat when resuming within the grace period`() {
        val rules = fiveMinutes.copy(onOpenPackages = setOf(youtube))
        evaluator.evaluate(0, youtube, rules)
        evaluator.evaluate(tick, reddit, rules)
        assertEquals(Decision.None, evaluator.evaluate(2 * tick, youtube, rules))
    }

    @Test
    fun `on-open fires again after the grace period`() {
        val rules = fiveMinutes.copy(onOpenPackages = setOf(youtube))
        evaluator.evaluate(0, youtube, rules)
        evaluator.evaluate(tick, launcher, rules)
        val decision = evaluator.evaluate(tick + 2 * minute, youtube, rules)
        assertTrue(decision is Decision.Alert && decision.trigger == Trigger.ON_OPEN)
    }

    @Test
    fun `on-open app still gets the threshold check`() {
        val rules = fiveMinutes.copy(onOpenPackages = setOf(youtube))
        val alerts = run(youtube, 0, 5 * minute, rules)
        assertEquals(listOf(Trigger.ON_OPEN, Trigger.THRESHOLD), alerts.map { it.trigger })
    }

    @Test
    fun `check-in screen does not reset the session it interrupted`() {
        val rules = fiveMinutes.copy(onOpenPackages = setOf(youtube))
        evaluator.evaluate(0, youtube, rules)                       // on-open alert
        evaluator.evaluate(tick, self, rules)                       // alert screen showing
        // "Keep going": back to YouTube, no second on-open prompt...
        assertEquals(Decision.None, evaluator.evaluate(2 * tick, youtube, rules))
        // ...and the threshold still counts from when YouTube was opened
        val alerts = run(youtube, 3 * tick, 5 * minute - 3 * tick, rules)
        assertEquals(listOf(Trigger.THRESHOLD), alerts.map { it.trigger })
        assertEquals(5 * minute, alerts[0].durationMs)
    }

    // ─── "I'm here on purpose" ───────────────────────────────────────────────

    /** Fires the first check-in in YouTube, then answers "on purpose" at [t]. */
    private fun checkInThenOnPurpose(): Long {
        val first = run(youtube, 0, 5 * minute)
        assertEquals(1, first.size)
        val t = 5 * minute + tick
        evaluator.evaluate(t, self, fiveMinutes)          // the check-in screen
        evaluator.quietUntilLeaving(youtube, t)
        return t + tick
    }

    @Test
    fun `on purpose stays quiet while still in the app`() {
        val back = checkInThenOnPurpose()
        assertTrue(run(youtube, back, 30 * minute).isEmpty())
    }

    @Test
    fun `on purpose ends when leaving the app`() {
        val back = checkInThenOnPurpose()
        run(youtube, back, 2 * minute)
        run(launcher, back + 2 * minute + tick, minute)
        val again = run(youtube, back + 4 * minute, 6 * minute)
        assertEquals(1, again.size)
        assertEquals(null, evaluator.quietPackage)
    }

    @Test
    fun `on purpose ends when switching to another app`() {
        val back = checkInThenOnPurpose()
        run(reddit, back, minute)
        assertEquals(null, evaluator.quietPackage)
    }

    @Test
    fun `brief screen off keeps on purpose, long screen off ends it`() {
        val back = checkInThenOnPurpose()
        run(null, back, tick)                              // 1 min off: under the 90 s grace period
        assertTrue(run(youtube, back + minute, 10 * minute).isEmpty())

        val later = back + 20 * minute
        run(null, later, 5 * minute)                       // well past the grace period
        assertEquals(1, run(youtube, later + 5 * minute + tick, 6 * minute).size)
    }

    @Test
    fun `on purpose is capped at an hour`() {
        val back = checkInThenOnPurpose()
        val alerts = run(youtube, back, UsageSessionEvaluator.MAX_QUIET_MS + minute)
        assertEquals(1, alerts.size)
        assertTrue(alerts[0].durationMs >= UsageSessionEvaluator.MAX_QUIET_MS - minute)
    }
}
