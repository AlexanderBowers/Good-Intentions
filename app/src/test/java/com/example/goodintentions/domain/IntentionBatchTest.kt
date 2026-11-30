package com.example.goodintentions.domain

import com.example.goodintentions.config.IntentionItem
import org.junit.Assert.assertEquals
import org.junit.Test

class IntentionBatchTest {

    @Test
    fun `splits a spoken request with commas and a final and`() {
        assertEquals(
            listOf("Dishes", "Walking the dogs", "Returning a package"),
            IntentionBatch.split("please add dishes, walking the dogs, and returning a package to my list of intentions")
        )
    }

    @Test
    fun `splits speech without punctuation on and`() {
        assertEquals(
            listOf("Dishes", "Walk the dogs", "Return a package"),
            IntentionBatch.split("dishes and walk the dogs and return a package")
        )
    }

    @Test
    fun `one task stays one task`() {
        assertEquals(listOf("Wash the dishes"), IntentionBatch.split("wash the dishes."))
    }

    @Test
    fun `strips add and the list name`() {
        assertEquals(listOf("Laundry"), IntentionBatch.split("Add laundry to my intentions"))
        assertEquals(listOf("Laundry"), IntentionBatch.split("put laundry on my to-do list"))
    }

    @Test
    fun `shared lists split by line and lose their markers`() {
        assertEquals(
            listOf("Buy milk", "Call the dentist", "Water plants"),
            IntentionBatch.split("- buy milk\n2. Call the dentist\n• water plants\n\n")
        )
    }

    @Test
    fun `then separates steps and repeats are dropped`() {
        assertEquals(listOf("Vacuum", "Mop"), IntentionBatch.split("vacuum then mop, Vacuum"))
    }

    @Test
    fun `blank input gives nothing`() {
        assertEquals(emptyList<String>(), IntentionBatch.split("  , and ,  "))
    }

    @Test
    fun `words containing and or then are not split`() {
        assertEquals(listOf("Sand the handrail", "Strengthen core"), IntentionBatch.split("sand the handrail, strengthen core"))
    }

    @Test
    fun `newItems skips tasks already on the list and repeats`() {
        val list = listOf(IntentionItem(text = "Wash the dishes"))
        val added = IntentionBatch.newItems(list, listOf("wash  the dishes", "Walk the dogs", "walk the dogs", " "), 42L)
        assertEquals(listOf("Walk the dogs"), added.map { it.text })
        assertEquals(42L, added.single().createdAtMs)
        assertEquals(listOf("Wash the dishes"), IntentionBatch.alreadyOnList(list, listOf("wash  the dishes", "Walk the dogs")))
    }

    @Test
    fun `long tasks are cut to the field limit`() {
        val long = "a".repeat(200)
        assertEquals(IntentionBatch.MAX_LENGTH, IntentionBatch.clean(long).length)
    }

    // ─── Tasks that start with add / put, names with &, emoji at the limit ───

    @Test
    fun `a single task keeps its add or put`() {
        assertEquals(listOf("Add oil to the car"), IntentionBatch.split("Add oil to the car"))
        assertEquals(listOf("Put away laundry"), IntentionBatch.split("put away laundry"))
    }

    @Test
    fun `add is dropped when the phrase is a command`() {
        assertEquals(listOf("Milk"), IntentionBatch.split("please add milk"))
        assertEquals(listOf("Milk"), IntentionBatch.split("can you put milk"))
        assertEquals(listOf("Dishes", "Laundry"), IntentionBatch.split("add dishes and laundry"))
    }

    @Test
    fun `ampersand splits only between words`() {
        assertEquals(listOf("Email R&D team"), IntentionBatch.split("email R&D team"))
        assertEquals(listOf("Call AT&T"), IntentionBatch.split("call AT&T"))
        assertEquals(listOf("Dishes", "Laundry"), IntentionBatch.split("dishes & laundry"))
    }

    @Test
    fun `cutting to the limit never leaves half an emoji`() {
        val cleaned = IntentionBatch.clean("A".repeat(119) + "😀")
        assertEquals("A".repeat(119), cleaned)
        assertEquals("A".repeat(118) + "😀", IntentionBatch.clean("A".repeat(118) + "😀b"))
    }

    @Test
    fun `the first line of a shared list keeps its verb`() {
        assertEquals(
            listOf("Put the laundry in the dryer", "Wash the dishes"),
            IntentionBatch.split("Put the laundry in the dryer\nWash the dishes")
        )
        assertEquals(listOf("Add oil", "Buy wipers"), IntentionBatch.split("add oil\nbuy wipers"))
    }
}
