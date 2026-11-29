package com.example.goodintentions.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The optional check-ins a routine adds: daily limit, many opens, set times. */
class ExtraCheckInsTest {

    private val min = 60_000L
    private val day1 = 2026_322
    private val day2 = 2026_323

    @Test fun `nothing set means no extra check-ins`() {
        val x = ExtraCheckIns()
        x.onAppsOpened(0L, 50)
        assertEquals(ExtraCheckIns.Decision.None, x.evaluate(0L, day1, 9, 10 * 60 * min, true, ExtraCheckIns.Rules()))
    }

    @Test fun `daily limit checks in at the limit and at each multiple, once each`() {
        val x = ExtraCheckIns()
        val rules = ExtraCheckIns.Rules(dailyLimitMinutes = 60)
        assertEquals(ExtraCheckIns.Decision.None, x.evaluate(0L, day1, 10, 59 * min, true, rules))
        assertEquals(ExtraCheckIns.Decision.DailyLimit(60, 61), x.evaluate(0L, day1, 10, 61 * min, true, rules))
        assertEquals(ExtraCheckIns.Decision.None, x.evaluate(0L, day1, 11, 90 * min, true, rules))
        assertEquals(ExtraCheckIns.Decision.DailyLimit(60, 120), x.evaluate(0L, day1, 12, 120 * min, true, rules))
    }

    @Test fun `daily limit starts over the next day`() {
        val x = ExtraCheckIns()
        val rules = ExtraCheckIns.Rules(dailyLimitMinutes = 30)
        assertTrue(x.evaluate(0L, day1, 20, 45 * min, true, rules) is ExtraCheckIns.Decision.DailyLimit)
        assertTrue(x.evaluate(0L, day2, 9, 31 * min, true, rules) is ExtraCheckIns.Decision.DailyLimit)
    }

    @Test fun `many opens within the window check in, then the count starts over`() {
        val x = ExtraCheckIns()
        val rules = ExtraCheckIns.Rules(pickupLimit = 5)
        x.onAppsOpened(0L, 4)
        assertEquals(ExtraCheckIns.Decision.None, x.evaluate(0L, day1, 10, null, true, rules))
        x.onAppsOpened(min, 1)
        assertEquals(ExtraCheckIns.Decision.Opens(5, ExtraCheckInRules.PICKUP_WINDOW_MINUTES),
            x.evaluate(min, day1, 10, null, true, rules))
        assertEquals(ExtraCheckIns.Decision.None, x.evaluate(2 * min, day1, 10, null, true, rules))
    }

    @Test fun `opens older than the window are forgotten`() {
        val x = ExtraCheckIns()
        val rules = ExtraCheckIns.Rules(pickupLimit = 3)
        x.onAppsOpened(0L, 2)
        x.onAppsOpened(31 * min, 1)
        assertEquals(ExtraCheckIns.Decision.None, x.evaluate(31 * min, day1, 10, null, true, rules))
    }

    @Test fun `set time checks in once in that hour, only while in use`() {
        val x = ExtraCheckIns()
        val rules = ExtraCheckIns.Rules(checkInHours = setOf(9, 14))
        assertEquals(ExtraCheckIns.Decision.None, x.evaluate(0L, day1, 9, null, inUse = false, rules = rules))
        assertEquals(ExtraCheckIns.Decision.SetTime(9), x.evaluate(0L, day1, 9, null, true, rules))
        assertEquals(ExtraCheckIns.Decision.None, x.evaluate(0L, day1, 9, null, true, rules))
        assertEquals(ExtraCheckIns.Decision.None, x.evaluate(0L, day1, 10, null, true, rules))
        assertEquals(ExtraCheckIns.Decision.SetTime(9), x.evaluate(0L, day2, 9, null, true, rules))
    }

    @Test fun `daily usage counts each app while in front, once for several activities`() {
        val c = DailyUsageCounter(notCounted = setOf("launcher"))
        c.onResumed("a", 0L); c.onResumed("a", 1_000L)   // second activity of the same app
        c.onPaused("a", 2_000L); c.onPaused("a", 10_000L)
        c.onResumed("launcher", 10_000L); c.onPaused("launcher", 50_000L)
        c.onResumed("b", 50_000L)
        assertEquals(10_000L + 5_000L, c.totalAt(55_000L))
    }

    @Test fun `opens count app changes and pickups, not the home screen`() {
        val o = OpenCounter()
        val ignored = setOf("launcher")
        assertEquals(1, o.onResumed("a", ignored))
        assertEquals(0, o.onResumed("a", ignored))          // same app, another screen
        assertEquals(0, o.onResumed("launcher", ignored))
        assertEquals(1, o.onResumed("a", ignored))          // back to it from home
        assertEquals(1, o.onResumed("b", ignored))
        o.screenOff()
        assertEquals(1, o.onResumed("b", ignored))          // picked up the phone
    }
}
