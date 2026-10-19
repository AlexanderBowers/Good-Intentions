package com.example.goodintentions.domain

import com.example.goodintentions.config.FieldType
import com.example.goodintentions.config.FormField
import com.example.goodintentions.config.Routine
import com.example.goodintentions.config.RoutineForm
import com.example.goodintentions.config.RoutineSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class RoutineTimeAutomationTest {

    private val utc = TimeZone.getTimeZone("UTC")
    private val form = RoutineForm(
        listOf(FormField(label = "Covered", type = FieldType.TEXT)), showLastOnArrive = true, askOnLeave = true
    )

    /** Class: Mondays 6–8 PM, no place. */
    private val cls = Routine(
        id = 1, name = "Class", startHour = 18, endHour = 20, alertThresholdMinutes = 5,
        schedule = RoutineSchedule.DaysOfWeek(setOf(Calendar.MONDAY)), form = form
    )

    private fun mon(hour: Int, minute: Int = 0): Long = Calendar.getInstance(utc).apply {
        clear(); set(2026, Calendar.OCTOBER, 19, hour, minute)
    }.timeInMillis

    @Test
    fun `next boundary is the start, then the end`() {
        val start = RoutineTimeAutomation.next(listOf(cls), mon(12, 30), utc)!!
        assertEquals(mon(18), start.atMs)
        assertEquals(listOf(1L), start.starts.map { it.id })
        val end = RoutineTimeAutomation.next(listOf(cls), start.atMs, utc)!!
        assertEquals(mon(20), end.atMs)
        assertEquals(listOf(1L), end.ends.map { it.id })
    }

    @Test
    fun `nothing is scheduled without automations`() {
        assertNull(RoutineTimeAutomation.next(listOf(cls.copy(form = RoutineForm(form.fields))), mon(12), utc))
        assertNull(RoutineTimeAutomation.next(listOf(cls.copy(form = null)), mon(12), utc))
    }

    @Test
    fun `a routine with a place starts by the clock only while the user is there`() {
        val gymClass = cls.copy(placeId = 3L)
        val b = RoutineTimeAutomation.next(listOf(gymClass), mon(12), utc)!!
        assertEquals(mon(18), b.atMs)
        assertEquals(listOf(1L), RoutineTimeAutomation.at(listOf(gymClass), b.atMs, setOf(3L), utc).starts.map { it.id })
        assertTrue(RoutineTimeAutomation.at(listOf(gymClass), b.atMs, setOf(1L), utc).isEmpty)
        assertTrue(RoutineTimeAutomation.at(listOf(gymClass), mon(20), emptySet(), utc).isEmpty)
        assertEquals(listOf(1L), RoutineTimeAutomation.at(listOf(gymClass), mon(20), setOf(3L), utc).ends.map { it.id })
    }

    @Test
    fun `only the switched-on half fires`() {
        val askOnly = cls.copy(form = form.copy(showLastOnArrive = false))
        val b = RoutineTimeAutomation.next(listOf(askOnly), mon(12), utc)!!
        assertEquals(mon(20), b.atMs)
        assertTrue(b.starts.isEmpty())
    }
}
