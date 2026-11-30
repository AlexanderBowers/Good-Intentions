package com.example.goodintentions.domain

import com.example.goodintentions.config.ExcludedAppOverrides
import com.example.goodintentions.config.Routine
import com.example.goodintentions.config.RoutinePresets
import com.example.goodintentions.config.RoutineSchedule
import com.example.goodintentions.config.RoutineTime
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Scheduling rules: which routine the tracking service enforces at a given day/hour. */
class ActiveRoutineSelectorTest {

    private val SUN = 1; private val MON = 2; private val THU = 5; private val SAT = 7
    private val everyDay = setOf(1, 2, 3, 4, 5, 6, 7)
    private val youtube = "com.google.android.youtube"

    /** Overnight routine like the personal "Critical Count" one: 11 PM – 2 AM. */
    private val lateNight = Routine(
        id = 200L, name = "Late night", startHour = 23, endHour = 2, alertThresholdMinutes = 2,
        schedule = RoutineSchedule.DaysOfWeek(everyDay),
        onOpenPromptOverrides = ExcludedAppOverrides.adding(youtube)
    )

    @Test
    fun `overnight routine is active after midnight`() {
        val r = ActiveRoutineSelector.enforced(listOf(lateNight), THU, 0)
        assertEquals(200L, r?.id)
        assertEquals(setOf(youtube), r?.onOpenPromptPackages)
    }

    @Test
    fun `overnight routine is active at 11 PM and inactive at 2 AM`() {
        assertNotNull(ActiveRoutineSelector.enforced(listOf(lateNight), THU, 23))
        assertNull(ActiveRoutineSelector.enforced(listOf(lateNight), THU, 2))
        assertNull(ActiveRoutineSelector.enforced(listOf(lateNight), THU, 22))
    }

    // ─── Overnight on chosen days ────────────────────────────────────────────

    private val FRI = 6
    private val fridayNight = lateNight.copy(id = 201L, name = "Friday night", schedule = RoutineSchedule.DaysOfWeek(setOf(FRI)))

    @Test
    fun `friday-only overnight routine runs past midnight into Saturday`() {
        assertNotNull(ActiveRoutineSelector.enforced(listOf(fridayNight), FRI, 23))
        assertNotNull(ActiveRoutineSelector.enforced(listOf(fridayNight), SAT, 0))
        assertNotNull(ActiveRoutineSelector.enforced(listOf(fridayNight), SAT, 1))
        assertNull(ActiveRoutineSelector.enforced(listOf(fridayNight), SAT, 2))
    }

    @Test
    fun `friday-only overnight routine does not run early Friday morning`() {
        assertNull(ActiveRoutineSelector.enforced(listOf(fridayNight), FRI, 0))
        assertNull(ActiveRoutineSelector.enforced(listOf(fridayNight), FRI, 1))
    }

    @Test
    fun `saturday-only overnight routine wraps the week into Sunday`() {
        val sat = fridayNight.copy(schedule = RoutineSchedule.DaysOfWeek(setOf(SAT)))
        assertNotNull(ActiveRoutineSelector.enforced(listOf(sat), SUN, 1))
        assertNull(ActiveRoutineSelector.enforced(listOf(sat), SAT, 1))
    }

    @Test
    fun `timed-days overnight routine keeps running after midnight`() {
        val timed = fridayNight.copy(schedule = RoutineSchedule.TimedDays(setOf(FRI), activateHour = 23))
        assertNotNull(ActiveRoutineSelector.enforced(listOf(timed), FRI, 23))
        assertNotNull(ActiveRoutineSelector.enforced(listOf(timed), SAT, 1))
        assertNull(ActiveRoutineSelector.enforced(listOf(timed), FRI, 1))
    }

    @Test
    fun `next start of a friday-only overnight routine is Friday 11 PM`() {
        val next = ActiveRoutineSelector.nextStart(listOf(fridayNight), SAT, 3)
        assertEquals(FRI, next?.dayOfWeek)
        assertEquals(23, next?.hour)
    }

    @Test
    fun `weekday routine does not run on Saturday`() {
        assertNull(ActiveRoutineSelector.enforced(listOf(RoutinePresets.WEEKDAY), SAT, 12))
        assertNotNull(ActiveRoutineSelector.enforced(listOf(RoutinePresets.WEEKDAY), MON, 12))
    }

    @Test
    fun `routine outside its hours does not run`() {
        // Weekday preset is 8–22
        assertNull(ActiveRoutineSelector.enforced(listOf(RoutinePresets.WEEKDAY), MON, 7))
        assertNull(ActiveRoutineSelector.enforced(listOf(RoutinePresets.WEEKDAY), MON, 22))
    }

    @Test
    fun `manual routine runs only when switched on`() {
        val gym = RoutinePresets.GYM // 5–9, manual
        assertNull(ActiveRoutineSelector.enforced(listOf(gym), MON, 6))
        assertNotNull(ActiveRoutineSelector.enforced(listOf(gym.copy(isManuallyActive = true)), MON, 6))
    }

    @Test
    fun `overlapping routines use the strictest threshold and combine exclusions`() {
        val everyDayRoutine = RoutinePresets.EVERYDAY.copy(   // 8–22, 5 min
            excludedAppOverrides = ExcludedAppOverrides.adding("com.spotify.music")
        )
        val work = RoutinePresets.WORK.copy(                  // Mon–Fri from 9, 9–17, 3 min
            excludedAppOverrides = ExcludedAppOverrides.adding("com.slack")
        )
        val r = ActiveRoutineSelector.enforced(listOf(everyDayRoutine, work), MON, 10, setOf("com.global"))!!
        assertEquals(3, r.alertThresholdMinutes)
        assertEquals(setOf("com.spotify.music", "com.slack", "com.global"), r.excludedApps)
    }

    @Test
    fun `child routine inherits hours and schedule from its parent`() {
        val parent = RoutinePresets.WEEKDAY                    // Mon–Fri 8–22, 5 min
        val child  = Routine(id = 300L, name = "Deep work", parentId = parent.id, alertThresholdMinutes = 1)
        val r = ActiveRoutineSelector.enforced(listOf(parent, child), MON, 10)!!
        assertEquals(300L, r.id)
        assertEquals(1, r.alertThresholdMinutes)
        assertTrue(ActiveRoutineSelector.activeRoutines(listOf(parent, child), SUN, 10).isEmpty())
    }

    @Test
    fun `no routines means nothing is enforced`() {
        assertNull(ActiveRoutineSelector.enforced(emptyList(), MON, 12))
    }

    // ─── Next start (main screen "starts at …") ──────────────────────────────

    @Test
    fun `next start after the evening gap is the late-night routine`() {
        val routines = listOf(RoutinePresets.EVERYDAY, lateNight)   // 8–22 and 23–2
        val next = ActiveRoutineSelector.nextStart(routines, THU, 22)
        assertEquals(200L, next?.routine?.id)
        assertEquals(1, next?.hoursAhead)
        assertEquals(THU, next?.dayOfWeek)
        assertEquals(23, next?.hour)
    }

    @Test
    fun `next start wraps to tomorrow morning`() {
        val next = ActiveRoutineSelector.nextStart(listOf(RoutinePresets.EVERYDAY), THU, 23)
        assertEquals(THU + 1, next?.dayOfWeek)
        assertEquals(RoutinePresets.EVERYDAY.startHour, next?.hour)
    }

    @Test
    fun `next start skips days a routine does not run and wraps the week`() {
        val next = ActiveRoutineSelector.nextStart(listOf(RoutinePresets.WEEKDAY), SAT, 12)
        assertEquals(MON, next?.dayOfWeek)
    }

    @Test
    fun `no routines means no next start`() {
        assertNull(ActiveRoutineSelector.nextStart(emptyList(), THU, 12))
    }

    // ─── Places ──────────────────────────────────────────────────────────────

    private val HOME = 1L; private val GYM = 2L
    private val atHome = RoutinePresets.EVERYDAY.copy(id = 10L, placeId = HOME)

    @Test
    fun `routine with a place runs only while there`() {
        assertNotNull(ActiveRoutineSelector.enforced(listOf(atHome), THU, 12, insidePlaces = setOf(HOME)))
        assertNull(ActiveRoutineSelector.enforced(listOf(atHome), THU, 12, insidePlaces = setOf(GYM)))
        assertNull(ActiveRoutineSelector.enforced(listOf(atHome), THU, 12, insidePlaces = emptySet()))
    }

    @Test
    fun `routine without a place runs anywhere`() {
        assertNotNull(ActiveRoutineSelector.enforced(listOf(RoutinePresets.EVERYDAY), THU, 12, insidePlaces = emptySet()))
    }

    @Test
    fun `child routine inherits its parent's place`() {
        val child = Routine(id = 11L, name = "Child", parentId = atHome.id)
        val r = ActiveRoutineSelector.activeRoutines(listOf(atHome, child), THU, 12, insidePlaces = setOf(HOME))
        assertEquals(setOf(10L, 11L), r.map { it.id }.toSet())
        assertTrue(ActiveRoutineSelector.activeRoutines(listOf(atHome, child), THU, 12, insidePlaces = emptySet()).isEmpty())
    }

    @Test
    fun `away from the place the routine is waiting for it`() {
        val waiting = ActiveRoutineSelector.waitingForPlace(listOf(atHome), THU, 12, insidePlaces = emptySet())
        assertEquals(listOf(10L), waiting.map { it.id })
        assertTrue(ActiveRoutineSelector.waitingForPlace(listOf(atHome), THU, 23, emptySet()).isEmpty()) // outside hours
    }

    // ─── Optional days and hours ────────────────────────────────────────────

    /** What the editor saves when "Only on certain days and times" is off. */
    private val anyTime = Routine(
        id = 300L, name = "Any time", alertThresholdMinutes = 5,
        startHour = RoutineTime.DAY_START, endHour = RoutineTime.DAY_END,
        schedule = RoutineSchedule.DaysOfWeek(RoutineTime.EVERY_DAY)
    )

    @Test
    fun `routine with no days or hours runs every day at every hour`() {
        for (day in 1..7) for (hour in 0..23) {
            assertNotNull("day $day hour $hour", ActiveRoutineSelector.enforced(listOf(anyTime), day, hour))
        }
        assertTrue(ActiveRoutineSelector.enforced(listOf(anyTime), MON, 0)!!.runsAnyTime)
    }

    @Test
    fun `any-time routine at a place runs only there`() {
        val atPlace = anyTime.copy(placeId = HOME)
        assertNotNull(ActiveRoutineSelector.enforced(listOf(atPlace), SAT, 3, insidePlaces = setOf(HOME)))
        assertNull(ActiveRoutineSelector.enforced(listOf(atPlace), SAT, 3, insidePlaces = emptySet()))
    }

    @Test
    fun `days without hours run all day on those days only`() {
        val weekends = anyTime.copy(schedule = RoutineSchedule.DaysOfWeek(setOf(SUN, SAT)))
        assertNotNull(ActiveRoutineSelector.enforced(listOf(weekends), SAT, 0))
        assertNotNull(ActiveRoutineSelector.enforced(listOf(weekends), SUN, 23))
        assertNull(ActiveRoutineSelector.enforced(listOf(weekends), MON, 12))
        val r = ActiveRoutineSelector.enforced(listOf(weekends), SAT, 12)!!
        assertTrue(r.isAllDay)
        assertFalse(r.runsAnyTime)
    }

    @Test
    fun `overlapping routines combine their extra check-ins`() {
        val a = anyTime.copy(id = 301L, dailyLimitMinutes = 120, pickupLimit = 10, checkInHours = setOf(9))
        val b = anyTime.copy(id = 302L, dailyLimitMinutes = 90, checkInHours = setOf(14))
        val r = ActiveRoutineSelector.enforced(listOf(a, b), MON, 12)!!
        assertEquals(90, r.dailyLimitMinutes)
        assertEquals(10, r.pickupLimit)
        assertEquals(setOf(9, 14), r.checkInHours)
    }

    @Test
    fun `same start and end hour means all day`() {
        val sameHours = anyTime.copy(startHour = 9, endHour = 9)
        assertNotNull(ActiveRoutineSelector.enforced(listOf(sameHours), THU, 8))
        assertNotNull(ActiveRoutineSelector.enforced(listOf(sameHours), THU, 20))
    }
}
