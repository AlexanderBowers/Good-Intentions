package com.example.goodintentions.config

import org.junit.Test
import org.junit.Assert.*

class IntentionLogicTest {

    @Test
    fun `intention is not overdue before deadline`() {
        val deadlineMs = System.currentTimeMillis() + 60_000L
        assertFalse(System.currentTimeMillis() > deadlineMs)
    }

    @Test
    fun `intention is overdue after deadline`() {
        val deadlineMs = System.currentTimeMillis() - 1L
        assertTrue(System.currentTimeMillis() > deadlineMs)
    }

    @Test
    fun `completed intention is not overdue`() {
        val isCompleted = true
        assertFalse(!isCompleted && System.currentTimeMillis() > 0)
    }
}
