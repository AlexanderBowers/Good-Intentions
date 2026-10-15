package com.example.goodintentions.tracking

import com.example.goodintentions.tracking.ForegroundAppTracker.AppEvent.PAUSED
import com.example.goodintentions.tracking.ForegroundAppTracker.AppEvent.RESUMED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundAppTrackerTest {

    private val tracker = ForegroundAppTracker()

    @Test
    fun `resumed app is current`() {
        tracker.onEvent(RESUMED, "a")
        assertEquals("a", tracker.current)
    }

    @Test
    fun `app stays current with no further events (long video)`() {
        tracker.onEvent(RESUMED, "a")
        // No events for a long time: still "a" (the old lastTimeUsed approach lost it)
        assertEquals("a", tracker.current)
    }

    @Test
    fun `pausing the current app clears it`() {
        tracker.onEvent(RESUMED, "a")
        tracker.onEvent(PAUSED, "a")
        assertNull(tracker.current)
    }

    @Test
    fun `late pause from the previous app does not clear the new one`() {
        tracker.onEvent(RESUMED, "a")
        tracker.onEvent(RESUMED, "b")
        tracker.onEvent(PAUSED, "a")
        assertEquals("b", tracker.current)
    }

    @Test
    fun `normal switch pause-then-resume lands on the new app`() {
        tracker.onEvent(RESUMED, "a")
        tracker.onEvent(PAUSED, "a")
        tracker.onEvent(RESUMED, "b")
        assertEquals("b", tracker.current)
    }

    @Test
    fun `clear forgets the current app`() {
        tracker.onEvent(RESUMED, "a")
        tracker.clear()
        assertNull(tracker.current)
    }
}
