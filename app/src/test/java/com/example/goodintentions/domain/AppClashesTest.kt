package com.example.goodintentions.domain

import com.example.goodintentions.config.RoutineSchedule
import com.example.goodintentions.domain.AppClashes.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppClashesTest {

    private fun other(name: String, allowed: Set<String> = emptySet(), onOpen: Set<String> = emptySet()) = ResolvedRoutine(
        id = name.hashCode().toLong(), name = name, emoji = "x", startHour = 0, endHour = 24,
        alertThresholdMinutes = 5, excludedApps = allowed, onOpenPromptPackages = onOpen,
        schedule = RoutineSchedule.Manual, isManuallyActive = false, inheritanceChain = listOf(name)
    )

    @Test
    fun noOverlapNoWarning() {
        val clashes = AppClashes.find(setOf("yt"), setOf("chrome"), emptySet(), listOf(other("Loose", allowed = setOf("maps"), onOpen = setOf("news"))))
        assertTrue(clashes.isEmpty())
    }

    @Test
    fun onOpenHereAllowedInAnotherRoutine() {
        val clashes = AppClashes.find(setOf("yt", "maps"), emptySet(), emptySet(), listOf(other("Loose", allowed = setOf("yt"))))
        assertEquals(listOf(AppClashes.Clash(Kind.ON_OPEN_HERE_ALLOWED_THERE, setOf("yt"), "Loose", "x")), clashes)
    }

    @Test
    fun allowedHereOnOpenInAnotherRoutine() {
        val clashes = AppClashes.find(emptySet(), setOf("yt"), emptySet(), listOf(other("Strict", onOpen = setOf("yt", "maps"))))
        assertEquals(listOf(AppClashes.Clash(Kind.ALLOWED_HERE_ON_OPEN_THERE, setOf("yt"), "Strict", "x")), clashes)
    }

    @Test
    fun allowedEverywhereAndSameRoutineAreReportedOnce() {
        val clashes = AppClashes.find(
            onOpenHere = setOf("a", "b", "c"), allowedHere = setOf("a"), globalAllowed = setOf("a", "b"),
            others = listOf(other("Loose", allowed = setOf("a", "b", "c")))
        )
        assertEquals(
            listOf(
                AppClashes.Clash(Kind.BOTH_HERE, setOf("a")),
                AppClashes.Clash(Kind.ON_OPEN_HERE_ALLOWED_EVERYWHERE, setOf("b")),
                AppClashes.Clash(Kind.ON_OPEN_HERE_ALLOWED_THERE, setOf("c"), "Loose", "x")
            ),
            clashes
        )
    }
}
