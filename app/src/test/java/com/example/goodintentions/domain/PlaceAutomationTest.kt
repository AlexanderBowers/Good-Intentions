package com.example.goodintentions.domain

import com.example.goodintentions.config.FieldType
import com.example.goodintentions.config.FormField
import com.example.goodintentions.config.Routine
import com.example.goodintentions.config.RoutineForm
import com.example.goodintentions.config.RoutineSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class PlaceAutomationTest {

    private val utc = TimeZone.getTimeZone("UTC")
    private val gym = 7L
    private val form = RoutineForm(
        listOf(FormField(label = "What we covered", type = FieldType.TEXT)),
        showLastOnArrive = true, askOnLeave = true
    )

    /** Jiu jitsu: Mondays 6–8 PM at the gym. */
    private val jiuJitsu = Routine(
        id = 1, name = "Jiu jitsu", startHour = 18, endHour = 20, alertThresholdMinutes = 5,
        schedule = RoutineSchedule.DaysOfWeek(setOf(Calendar.MONDAY)), placeId = gym, form = form
    )

    /** Monday 2026-10-19 at [hour]:[minute] UTC. */
    private fun mon(hour: Int, minute: Int = 0): Long = Calendar.getInstance(utc).apply {
        clear(); set(2026, Calendar.OCTOBER, 19, hour, minute)
    }.timeInMillis

    @Test
    fun `arriving during class shows last notes`() {
        assertEquals(listOf(1L), PlaceAutomation.onArrive(listOf(jiuJitsu), gym, mon(18, 20), utc).map { it.id })
    }

    @Test
    fun `arriving early waits for the clock`() {
        // Starts at 6:00 by RoutineTimeAutomation instead
        assertTrue(PlaceAutomation.onArrive(listOf(jiuJitsu), gym, mon(17, 45), utc).isEmpty())
    }

    @Test
    fun `arriving outside the schedule or at another place does nothing`() {
        assertTrue(PlaceAutomation.onArrive(listOf(jiuJitsu), gym, mon(12), utc).isEmpty())
        assertTrue(PlaceAutomation.onArrive(listOf(jiuJitsu), 99L, mon(18, 5), utc).isEmpty())
    }

    @Test
    fun `leaving during class asks for notes`() {
        assertEquals(listOf(1L), PlaceAutomation.onLeave(listOf(jiuJitsu), gym, mon(17, 50), mon(19, 30), utc).map { it.id })
    }

    @Test
    fun `leaving after class has already ended does not ask twice`() {
        // It ended at 8:00 by the clock while the user was still there
        assertTrue(PlaceAutomation.onLeave(listOf(jiuJitsu), gym, mon(17, 50), mon(20, 15), utc).isEmpty())
    }

    @Test
    fun `a short stop or an unknown arrival does not ask`() {
        assertTrue(PlaceAutomation.onLeave(listOf(jiuJitsu), gym, mon(18, 0), mon(18, 5), utc).isEmpty())
        assertTrue(PlaceAutomation.onLeave(listOf(jiuJitsu), gym, null, mon(19), utc).isEmpty())
    }

    @Test
    fun `switches and missing forms are respected`() {
        val noAsk = jiuJitsu.copy(form = form.copy(askOnLeave = false, showLastOnArrive = false))
        assertTrue(PlaceAutomation.onArrive(listOf(noAsk), gym, mon(18), utc).isEmpty())
        assertTrue(PlaceAutomation.onLeave(listOf(noAsk), gym, mon(18), mon(19), utc).isEmpty())
        assertTrue(PlaceAutomation.onArrive(listOf(jiuJitsu.copy(form = null)), gym, mon(18), utc).isEmpty())
    }

    @Test
    fun `automations are off unless turned on`() {
        val plain = jiuJitsu.copy(form = RoutineForm(form.fields))
        assertTrue(PlaceAutomation.onArrive(listOf(plain), gym, mon(18), utc).isEmpty())
        assertTrue(PlaceAutomation.onLeave(listOf(plain), gym, mon(18), mon(19), utc).isEmpty())
    }

    @Test
    fun `a child routine uses its parent's place`() {
        val parent = Routine(id = 10, name = "Gym", startHour = 6, endHour = 22, alertThresholdMinutes = 5,
            schedule = RoutineSchedule.DaysOfWeek((1..7).toSet()), placeId = gym)
        val child = Routine(id = 11, name = "Lifting", parentId = 10, form = form)
        assertEquals(listOf(11L), PlaceAutomation.onArrive(listOf(parent, child), gym, mon(9), utc).map { it.id })
    }
}
