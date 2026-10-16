package com.example.goodintentions.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskStatsTest {
    @Test fun `no finished tasks has no average`() {
        assertNull(TaskStats.averageCheckIns(emptyList()))
    }

    @Test fun `average of check-ins per finished task`() {
        assertEquals(2.5, TaskStats.averageCheckIns(listOf(1, 4, 0, 5))!!, 1e-9)
    }

    @Test fun `whole numbers drop the decimal`() {
        assertEquals("3", TaskStats.format(3.0))
        assertEquals("2.5", TaskStats.format(2.5))
    }
}
