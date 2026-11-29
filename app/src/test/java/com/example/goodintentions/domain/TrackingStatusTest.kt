package com.example.goodintentions.domain

import com.example.goodintentions.config.RoutineSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingStatusTest {

    private val routine = ResolvedRoutine(
        id = 200L, name = "Critical Count", emoji = "🎮", startHour = 23, endHour = 2,
        alertThresholdMinutes = 2, excludedApps = emptySet(),
        onOpenPromptPackages = setOf("com.google.android.youtube"),
        schedule = RoutineSchedule.DaysOfWeek(setOf(1, 2, 3, 4, 5, 6, 7)),
        isManuallyActive = false, inheritanceChain = listOf("Critical Count")
    )

    private fun status(
        usage: Boolean = true, paused: Boolean = false, snoozedUntil: Long = 0L,
        hasTasks: Boolean = true, enforced: ResolvedRoutine? = routine,
        waitingAt: TrackingStatus.NotAtPlace? = null
    ) = TrackingStatus.of(usage, paused, 1_000L, snoozedUntil, hasTasks, enforced, waitingAt)

    @Test fun `active routine is described`() {
        assertEquals(TrackingStatus.Active("🎮", "Critical Count", 2, 2, 1), status())
    }

    @Test fun `any-time routine has no end time`() {
        val anyTime = routine.copy(startHour = 0, endHour = 24)
        assertTrue((status(enforced = anyTime) as TrackingStatus.Active).anyTime)
        assertTrue(!(status() as TrackingStatus.Active).anyTime)
    }

    @Test fun `missing usage access wins over everything`() {
        assertEquals(TrackingStatus.NoUsageAccess, status(usage = false, paused = true))
    }

    @Test fun `paused beats snooze`() {
        assertEquals(TrackingStatus.Paused, status(paused = true, snoozedUntil = 5_000L))
    }

    @Test fun `snoozed until a future time`() {
        assertEquals(TrackingStatus.Snoozed(5_000L), status(snoozedUntil = 5_000L))
    }

    @Test fun `expired snooze is ignored`() {
        assertTrue(status(snoozedUntil = 500L) is TrackingStatus.Active)
    }

    @Test fun `waiting for a place only when no routine applies`() {
        val waiting = TrackingStatus.NotAtPlace("🏠 Home", "📅 Default")
        assertEquals(waiting, status(enforced = null, waitingAt = waiting))
        assertTrue(status(waitingAt = waiting) is TrackingStatus.Active)   // another routine applies
    }

    @Test fun `no tasks means no check-ins, even with a routine active`() {
        assertEquals(TrackingStatus.NoTasks, status(hasTasks = false))
        assertEquals(TrackingStatus.NoTasks, status(hasTasks = false, enforced = null))
    }

    @Test fun `no routine right now`() {
        assertEquals(TrackingStatus.NoRoutineNow, status(enforced = null))
    }
}
