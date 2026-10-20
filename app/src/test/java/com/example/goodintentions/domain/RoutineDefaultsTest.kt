package com.example.goodintentions.domain

import com.example.goodintentions.config.IntentionItem
import com.example.goodintentions.config.Routine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class RoutineDefaultsTest {

    private fun routine(id: Long, vararg defaults: String) =
        Routine(id = id, name = "R$id", defaultIntentions = defaults.toList())

    @Test fun `nothing starts on the first look`() {
        assertEquals(emptySet<Long>(), RoutineDefaults.started(null, setOf(1L, 2L)))
    }

    @Test fun `only newly applying routines start`() {
        assertEquals(setOf(3L), RoutineDefaults.started(setOf(1L, 2L), setOf(2L, 3L)))
        assertEquals(emptySet<Long>(), RoutineDefaults.started(setOf(1L), setOf(1L)))
        assertEquals(emptySet<Long>(), RoutineDefaults.started(setOf(1L), emptySet()))
    }

    @Test fun `defaults come from started routines only, without repeats`() {
        val all = listOf(routine(1, "Stretch", "Log sets"), routine(2, "log sets ", "Water"), routine(3, "Other"))
        assertEquals(listOf("Stretch", "Log sets", "Water"), RoutineDefaults.defaultsFor(all, setOf(1L, 2L)))
    }

    @Test fun `blank defaults are ignored`() {
        assertEquals(listOf("A"), RoutineDefaults.defaultsFor(listOf(routine(1, " ", "A", "")), setOf(1L)))
    }

    @Test fun `defaults go to the top in order`() {
        val list = listOf(IntentionItem(id = "x", text = "Email Sam"))
        val result = RoutineDefaults.addTo(list, listOf("Stretch", "Log sets"), 42L)
        assertEquals(listOf("Stretch", "Log sets", "Email Sam"), result.map { it.text })
        assertEquals(42L, result[0].createdAtMs)
        assertEquals("x", result[2].id)
    }

    @Test fun `a default already on the list is not added again`() {
        val list = listOf(IntentionItem(id = "a", text = "Email Sam"), IntentionItem(id = "b", text = "Log  Sets"))
        val result = RoutineDefaults.addTo(list, listOf("log sets", "Stretch"), 1L)
        assertEquals(listOf("Stretch", "Email Sam", "Log  Sets"), result.map { it.text })
    }

    @Test fun `nothing to add keeps the same list`() {
        val list = listOf(IntentionItem(text = "A"))
        assertSame(list, RoutineDefaults.addTo(list, listOf("a"), 1L))
        assertSame(list, RoutineDefaults.addTo(list, emptyList(), 1L))
    }
}
