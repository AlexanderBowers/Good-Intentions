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
 * UsageTrackingService drives it (one evaluate() call per 30 s tick). The interval
 * counts a sitting: time in any counted apps until a break longer than 90 s.
 */
class UsageEvaluatorTest {

    private val youtube   = "com.google.android.youtube"
    private val reddit    = "com.reddit.frontpage"
    private val instagram = "com.instagram.android"
    private val maps      = "com.google.android.apps.maps"
    private val launcher  = "com.sec.android.app.launcher"
    private val self      = "com.example.goodintentions"

    private val minute = 60_000L
    private val tick   = 30_000L

    private lateinit var evaluator: UsageSessionEvaluator
    private val fiveMinutes = Rules(
        thresholdMs         = 5 * minute,
        ignoredPackages     = setOf(launcher, maps),   // maps: an allowed app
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

    // ─── One app ─────────────────────────────────────────────────────────────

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
    fun `check-ins keep a steady interval and report the whole sitting`() {
        val alerts = run(youtube, 0, 20 * minute)
        assertEquals(listOf(5, 10, 15, 20).map { it * minute }, alerts.map { it.durationMs })
    }

    @Test
    fun `this app never counts`() {
        assertTrue(run(self, 0, 30 * minute).isEmpty())
    }

    // ─── Switching apps ──────────────────────────────────────────────────────

    @Test
    fun `switching apps keeps counting the sitting`() {
        run(youtube, 0, 3 * minute)
        val alerts = run(reddit, 3 * minute + tick, 3 * minute)
        assertEquals(1, alerts.size)
        assertEquals(reddit, alerts[0].packageName)
        assertEquals(5 * minute, alerts[0].durationMs)
    }

    @Test
    fun `hopping between apps every minute still checks in`() {
        var t = 0L; val alerts = mutableListOf<Decision.Alert>()
        repeat(20) { for (p in listOf(youtube, instagram, reddit)) { alerts += run(p, t, minute - tick); t += minute } }
        assertEquals(11, alerts.size)   // at 5, 10 … 55 minutes (the last tick is 59:30)
    }

    @Test
    fun `switching apps every tick still checks in`() {
        var t = 0L; var alerts = 0
        repeat(12) { for (p in listOf(youtube, reddit)) {
            if (evaluator.evaluate(t, p, fiveMinutes) is Decision.Alert) alerts++; t += tick
        } }
        assertEquals(2, alerts)   // 12 minutes
    }

    // ─── Breaks ──────────────────────────────────────────────────────────────

    @Test
    fun `a quick trip to the home screen keeps the count`() {
        run(youtube, 0, 4 * minute)
        evaluator.evaluate(4 * minute + tick, launcher, fiveMinutes)     // 30 s on the home screen
        val alerts = run(youtube, 4 * minute + 2 * tick, 2 * minute)
        assertEquals(1, alerts.size)
        assertEquals(5 * minute, alerts[0].durationMs)                    // the break isn't counted
    }

    @Test
    fun `a long break starts a new sitting`() {
        run(youtube, 0, 4 * minute)
        run(launcher, 4 * minute + tick, 2 * minute)                      // > 90 s away
        assertTrue(run(youtube, 7 * minute, 4 * minute).isEmpty())
    }

    @Test
    fun `an allowed app is a break, not usage`() {
        run(youtube, 0, 4 * minute)
        run(maps, 4 * minute + tick, 10 * minute)                         // navigating
        assertTrue(run(youtube, 15 * minute, 4 * minute).isEmpty())
    }

    @Test
    fun `screen off then back within grace continues the sitting`() {
        run(youtube, 0, 3 * minute)
        evaluator.evaluate(3 * minute + tick, null, fiveMinutes)         // screen off 30 s
        val alerts = run(youtube, 3 * minute + 2 * tick, 2 * minute + tick)
        assertEquals(1, alerts.size)
    }

    @Test
    fun `reset forgets the sitting`() {
        run(youtube, 0, 4 * minute)
        evaluator.reset()
        assertTrue(run(youtube, 4 * minute + tick, 4 * minute).isEmpty())
    }

    // ─── On open ─────────────────────────────────────────────────────────────

    @Test
    fun `on-open app alerts immediately`() {
        val rules = fiveMinutes.copy(onOpenPackages = setOf(youtube))
        val decision = evaluator.evaluate(0, youtube, rules)
        assertEquals(Decision.Alert(youtube, 0L, Trigger.ON_OPEN), decision)
    }

    @Test
    fun `on-open alerts when switched to mid-sitting`() {
        val rules = fiveMinutes.copy(onOpenPackages = setOf(youtube))
        run(reddit, 0, 2 * minute, rules)
        val decision = evaluator.evaluate(2 * minute + tick, youtube, rules)
        assertTrue(decision is Decision.Alert && decision.trigger == Trigger.ON_OPEN)
    }

    @Test
    fun `on-open does not repeat when coming straight back`() {
        val rules = fiveMinutes.copy(onOpenPackages = setOf(youtube))
        evaluator.evaluate(0, youtube, rules)
        evaluator.evaluate(tick, reddit, rules)
        assertEquals(Decision.None, evaluator.evaluate(2 * tick, youtube, rules))
        evaluator.evaluate(3 * tick, launcher, rules)
        assertEquals(Decision.None, evaluator.evaluate(4 * tick, youtube, rules))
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
    fun `on-open app does not get a second check-in after the threshold one`() {
        val rules = fiveMinutes.copy(onOpenPackages = setOf(youtube))
        val alerts = run(youtube, 0, 5 * minute, rules)                // on-open, then threshold
        assertEquals(listOf(Trigger.ON_OPEN, Trigger.THRESHOLD), alerts.map { it.trigger })
        assertEquals(Decision.None, evaluator.evaluate(5 * minute + tick, youtube, rules))
        evaluator.evaluate(5 * minute + 2 * tick, self, rules)
        assertEquals(Decision.None, evaluator.evaluate(5 * minute + 3 * tick, youtube, rules))
    }

    // ─── The check-in screen ─────────────────────────────────────────────────

    @Test
    fun `check-in screen does not reset the sitting it interrupted`() {
        val rules = fiveMinutes.copy(onOpenPackages = setOf(youtube))
        evaluator.evaluate(0, youtube, rules)                       // on-open alert
        evaluator.evaluate(tick, self, rules)                       // alert screen showing
        // "Got it": back to YouTube, no second on-open prompt...
        assertEquals(Decision.None, evaluator.evaluate(2 * tick, youtube, rules))
        // ...and the threshold counts from when YouTube was opened, minus the 30 s
        // spent reading the check-in
        val alerts = run(youtube, 3 * tick, 5 * minute - 2 * tick, rules)
        assertEquals(listOf(Trigger.THRESHOLD), alerts.map { it.trigger })
        assertEquals(5 * minute, alerts[0].durationMs)
    }

    @Test
    fun `time on the check-in screen does not count toward the next check-in`() {
        run(youtube, 0, 4 * minute)                                    // 4 min in
        run(self, 4 * minute + tick, 3 * minute)                       // 3 min on a check-in screen
        assertEquals(Decision.None, evaluator.evaluate(7 * minute + 2 * tick, youtube, fiveMinutes))
        val alerts = run(youtube, 7 * minute + 3 * tick, 2 * minute)
        assertEquals(1, alerts.size)
        assertEquals(5 * minute, alerts[0].durationMs)
    }
}
