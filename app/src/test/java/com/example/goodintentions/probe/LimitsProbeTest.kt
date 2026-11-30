package com.example.goodintentions.probe

import com.example.goodintentions.config.IntentionItem
import com.example.goodintentions.config.Routine
import com.example.goodintentions.config.RoutineSchedule
import com.example.goodintentions.domain.ActiveRoutineSelector
import com.example.goodintentions.domain.IntentionBatch
import com.example.goodintentions.domain.RhythmInsight
import com.example.goodintentions.tracking.UsageSessionEvaluator
import com.example.goodintentions.tracking.UsageSessionEvaluator.Decision
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Ignore
import org.junit.Test

/**
 * Probes for the app's limits and edge cases (Nov 2026). Each test asserts the behavior
 * a user would expect. @Ignore marks a known gap that isn't fixed yet; remove it
 * when fixing that gap so the test guards the fix.
 */
class LimitsProbeTest {

    private val SUN = 1; private val THU = 5; private val FRI = 6; private val SAT = 7
    private val TICK = 30_000L
    private val yt = "com.google.android.youtube"; private val ig = "com.instagram.android"
    private val tt = "com.zhiliaoapp.musically"; private val launcher = "com.sec.android.app.launcher"

    // ─── Scheduling ──────────────────────────────────────────────────────────

    private val fridayNight = Routine(
        id = 300L, name = "Friday night", startHour = 23, endHour = 2, alertThresholdMinutes = 5,
        schedule = RoutineSchedule.DaysOfWeek(setOf(FRI))
    )

    @Test fun `friday-only 11PM-2AM routine still runs at 1 AM Saturday`() {
        assertNotNull(ActiveRoutineSelector.enforced(listOf(fridayNight), SAT, 1))
    }

    @Test fun `friday-only 11PM-2AM routine does not run at 1 AM Friday (Thursday night)`() {
        assertNull(ActiveRoutineSelector.enforced(listOf(fridayNight), FRI, 1))
    }

    @Test fun `routine with out-of-range hours from a backup is not treated as running`() {
        val bad = fridayNight.copy(startHour = 30, endHour = -4, schedule = RoutineSchedule.DaysOfWeek(setOf(1,2,3,4,5,6,7)))
        val activeHours = (0..23).count { ActiveRoutineSelector.enforced(listOf(bad), THU, it) != null }
        println("PROBE hours 30→-4 active for $activeHours of 24 hours")
        assertEquals(0, activeHours)
    }

    // ─── Session evaluator ───────────────────────────────────────────────────

    private fun rules(thresholdMin: Int, onOpen: Set<String> = emptySet()) = UsageSessionEvaluator.Rules(
        thresholdMs = thresholdMin * 60_000L, onOpenPackages = onOpen,
        ignoredPackages = setOf(launcher), transparentPackages = setOf("com.cloudydaygames.goodintentions.debug")
    )

    /** Feeds [pkg] every tick for [ms]; returns alerts and the new time. */
    private fun run(e: UsageSessionEvaluator, start: Long, ms: Long, pkg: String?, r: UsageSessionEvaluator.Rules): Pair<List<Decision.Alert>, Long> {
        val out = mutableListOf<Decision.Alert>(); var t = start
        while (t < start + ms) { (e.evaluate(t, pkg, r) as? Decision.Alert)?.let { out += it }; t += TICK }
        return out to t
    }

    @Test fun `on-open app does not check in again right after a threshold check-in`() {
        val e = UsageSessionEvaluator(); val r = rules(5, onOpen = setOf(yt)); val me = "com.cloudydaygames.goodintentions.debug"
        val log = mutableListOf<String>(); var t = 0L
        fun tick(p: String?) { (e.evaluate(t, p, r) as? Decision.Alert)?.let { log += "${t / 1000}s ${it.trigger}" }; t += 2_000L }
        tick(yt)                                   // open YouTube: on-open check-in
        repeat(3) { tick(me) }; repeat(160) { tick(yt) }   // acknowledge, watch ~5 min
        repeat(3) { tick(me) }                     // threshold check-in screen, acknowledge
        repeat(5) { tick(yt) }                     // back to YouTube
        println("PROBE on-open app, 5-min interval, 5.5 min watched: $log")
        assertEquals(2, log.size)
    }

    @Test fun `a quick trip to the home screen does not restart the session timer`() {
        val e = UsageSessionEvaluator(); val r = rules(5)
        var t = 0L
        run(e, t, 4 * 60_000L, tt, r).also { t = it.second }        // 4 min of TikTok
        e.evaluate(t, launcher, r); t += TICK                        // 30 s on the home screen
        val (alerts, _) = run(e, t, 2 * 60_000L, tt, r)             // back for 2 more min
        println("PROBE 4 min + home + 2 min => ${alerts.size} check-ins")
        assertEquals(1, alerts.size)
    }

    @Test fun `rotating between three apps for an hour still gets a check-in`() {
        val e = UsageSessionEvaluator(); val r = rules(5)
        var t = 0L; var total = 0
        repeat(20) { for (p in listOf(yt, ig, tt)) { val (a, n) = run(e, t, 60_000L, p, r); total += a.size; t = n } }
        println("PROBE 60 min rotating YT/IG/TikTok 1 min each, 5-min interval => $total check-ins")
        assertTrue(total > 0)
    }

    // ─── Rhythm insight ──────────────────────────────────────────────────────

    @Test fun `rhythm insight sees one 20-minute sitting as one sitting`() {
        val e = UsageSessionEvaluator(); val r = rules(5)
        val (alerts, _) = run(e, 1_000_000L, 20 * 60_000L + 1, yt, r)
        // the service logs each check-in with its session duration
        // logged at the alert's time with the sitting length; no breaks, so time = start + length
        val checkIns = alerts.map { a -> RhythmInsight.CheckIn(1L, 1_000_000L + a.durationMs, a.durationMs) }
        val sittings = RhythmInsight.sittings(checkIns)
        println("PROBE 20 min in one app: ${alerts.size} check-ins, durations ${alerts.map { it.durationMs / 1000 }}s, sittings=${sittings.map { it / 60_000 }} min")
        assertEquals(1, sittings.size)
    }

    // ─── Quick add / voice parsing ───────────────────────────────────────────

    @Test fun `tasks that start with add or put keep their verb`() {
        assertEquals(listOf("Add oil to the car"), IntentionBatch.split("Add oil to the car"))
        assertEquals(listOf("Put away laundry"), IntentionBatch.split("Put away laundry"))
    }

    @Test fun `ampersand inside a name is not a separator`() {
        assertEquals(listOf("Email R&D team"), IntentionBatch.split("Email R&D team"))
    }

    @Test fun `trimming to 120 characters does not split an emoji`() {
        val text = "a".repeat(119) + "😀"
        val cleaned = IntentionBatch.clean(text)
        val last = cleaned.last()
        println("PROBE clean(119 + emoji) length=${cleaned.length}, last char high surrogate=${Character.isHighSurrogate(last)}")
        assertFalse(Character.isHighSurrogate(last))
    }

    @Ignore("Open by design: 'and' always splits; quick add shows lines to fix") @Test fun `phrases people actually say`() {
        val cases = mapOf(
            "add dishes, walking the dogs, and returning a package to my intentions" to 3,
            "Call Mom and Dad" to 1,
            "Pay rent then do laundry" to 2,
            "Buy bread and butter" to 1,
            "Clean the kitchen. Then take out trash." to 2,
            "Read Then and Now" to 1
        )
        val got = cases.mapValues { IntentionBatch.split(it.key) }
        got.forEach { (k, v) -> println("PROBE split \"$k\" -> $v") }
        val wrong = cases.filter { (k, n) -> got[k]!!.size != n }.keys
        assertTrue("mis-split: $wrong", wrong.isEmpty())
    }

    // ─── Storage robustness ──────────────────────────────────────────────────

    @Test fun `task list stored by a newer version still loads after a downgrade`() {
        // A field a later version adds ("doneAtMs") must not make the list unreadable
        val stored = """[{"id":"a","text":"Dishes","createdAtMs":1,"doneAtMs":5}]"""
        val loaded = runCatching { com.example.goodintentions.config.storedJson.decodeFromString<List<IntentionItem>>(stored) }.getOrDefault(emptyList())
        println("PROBE list with one unknown field loads ${loaded.size} items")
        assertEquals(1, loaded.size)
    }

    @Test fun `parsing scale - 5000 tasks`() {
        val list = (1..5000).map { IntentionItem(text = "Task number $it with a reasonably long description") }
        val json = Json.encodeToString(list)
        val t0 = System.nanoTime()
        repeat(10) { Json.decodeFromString<List<IntentionItem>>(json) }
        val ms = (System.nanoTime() - t0) / 10 / 1_000_000.0
        val t1 = System.nanoTime()
        IntentionBatch.newItems(list, listOf("one more"), 0)
        val addMs = (System.nanoTime() - t1) / 1_000_000.0
        println("PROBE 5000 tasks: json ${json.length / 1024} KB, decode ${"%.1f".format(ms)} ms (JVM), dedupe-add ${"%.1f".format(addMs)} ms")
    }
}
