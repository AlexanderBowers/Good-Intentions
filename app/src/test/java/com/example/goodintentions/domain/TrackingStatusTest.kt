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
        homeSet: Boolean = false, atHome: Boolean = true, hasTasks: Boolean = true,
        enforced: ResolvedRoutine? = routine
    ) = TrackingStatus.of(usage, paused, 1_000L, snoozedUntil, homeSet, atHome, hasTasks, enforced)

    @Test fun `active routine is described`() {
        assertEquals(TrackingStatus.Active("🎮", "Critical Count", 2, 2, 1), status())
    }

    @Test fun `missing usage access wins over everything`() {
        assertEquals(TrackingStatus.NoUsageAccess, status(usage = false, paused = true))
    }

    @Test fun `paused beats snooze and home`() {
        assertEquals(TrackingStatus.Paused, status(paused = true, snoozedUntil = 5_000L, homeSet = true, atHome = false))
    }

    @Test fun `snoozed until a future time`() {
        assertEquals(TrackingStatus.Snoozed(5_000L), status(snoozedUntil = 5_000L))
    }

    @Test fun `expired snooze is ignored`() {
        assertTrue(status(snoozedUntil = 500L) is TrackingStatus.Active)
    }

    @Test fun `away from home pauses check-ins only when a home is set`() {
        assertEquals(TrackingStatus.AwayFromHome, status(homeSet = true, atHome = false))
        assertTrue(status(homeSet = false, atHome = false) is TrackingStatus.Active)
    }

    @Test fun `no tasks means no check-ins, even with a routine active`() {
        assertEquals(TrackingStatus.NoTasks, status(hasTasks = false))
        assertEquals(TrackingStatus.NoTasks, status(hasTasks = false, enforced = null))
    }

    @Test fun `no routine right now`() {
        assertEquals(TrackingStatus.NoRoutineNow, status(enforced = null))
    }
}
