package com.example.goodintentions.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class HydrationScheduleTest {

    private val tz = TimeZone.getTimeZone("America/Denver")
    private val on = HydrationSchedule.Settings(enabled = true, intervalMinutes = 60, startHour = 8, endHour = 22)

    private fun at(day: Int, hour: Int, minute: Int = 0): Long = Calendar.getInstance(tz).apply {
        clear(); set(2026, Calendar.DECEMBER, day, hour, minute)
    }.timeInMillis

    private fun next(s: HydrationSchedule.Settings, last: Long?, now: Long, snooze: Long = 0L) =
        HydrationSchedule.next(s, last, now, snooze, tz)

    @Test fun `off means no reminder`() {
        assertNull(next(on.copy(enabled = false), null, at(8, 10)))
    }

    @Test fun `first reminder comes one interval after turning on`() {
        assertEquals(at(8, 11), next(on, null, at(8, 10)))
    }

    @Test fun `a drink pushes the next reminder back`() {
        assertEquals(at(8, 11, 30), next(on, at(8, 10, 30), at(8, 10, 45)))
    }

    @Test fun `an overdue reminder is due now, not in the past`() {
        val now = at(8, 15)
        assertEquals(now + HydrationSchedule.MIN_GAP_MS, next(on, at(8, 10), now))
    }

    @Test fun `outside active hours waits for the next start`() {
        assertEquals(at(9, 8), next(on, at(8, 21, 30), at(8, 21, 40)))
        assertEquals(at(9, 8), next(on, null, at(9, 2)))
    }

    @Test fun `snooze wins while in the future`() {
        assertEquals(at(8, 10, 15), next(on, at(8, 9, 50), at(8, 10), snooze = at(8, 10, 15)))
        assertEquals(at(8, 10, 50), next(on, at(8, 9, 50), at(8, 10, 20), snooze = at(8, 10, 15)))
    }

    @Test fun `active hours handle all day and overnight`() {
        val allDay = on.copy(startHour = 0, endHour = 0)
        assertTrue((0..23).all { HydrationSchedule.isActiveHour(it, allDay) })
        val overnight = on.copy(startHour = 10, endHour = 0)
        assertTrue(HydrationSchedule.isActiveHour(23, overnight))
        assertFalse(HydrationSchedule.isActiveHour(0, overnight))
        assertFalse(HydrationSchedule.isActiveHour(9, overnight))
        assertTrue(HydrationSchedule.isActiveHour(10, overnight))
    }

    @Test fun `day key changes at midnight`() {
        assertEquals(HydrationSchedule.dayKey(at(8, 0), tz), HydrationSchedule.dayKey(at(8, 23, 59), tz))
        assertTrue(HydrationSchedule.dayKey(at(9, 0), tz) != HydrationSchedule.dayKey(at(8, 23, 59), tz))
    }
}
