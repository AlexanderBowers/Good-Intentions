package com.example.goodintentions.domain

import com.example.goodintentions.config.FieldType
import com.example.goodintentions.config.FormField
import com.example.goodintentions.config.RoutineForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormEntriesTest {

    private val exercises = FormField(id = "ex", label = "Exercises", type = FieldType.ROWS, columns = listOf("Exercise", "Sets", "Reps", "Weight"))
    private val weight = FormField(id = "bw", label = "Body weight", type = FieldType.NUMBER, unit = "lb")
    private val covered = FormField(id = "cov", label = "What we covered", type = FieldType.TEXT)
    private val warmup = FormField(id = "wu", label = "Warm-up", type = FieldType.CHECKLIST, items = listOf("Jog", "Stretch"))
    private val form = RoutineForm(listOf(exercises, weight, covered, warmup))

    private val last = FormEntryData(listOf(
        FilledField("ex", "Exercises", FieldType.ROWS, columns = exercises.columns,
            rows = listOf(listOf("Squat", "3", "5", "225"), listOf("", "", "", ""))),
        FilledField("bw", "Body weight", FieldType.NUMBER, unit = "lb", text = "180"),
        FilledField("cov", "What we covered", FieldType.TEXT, text = "Armbar from guard"),
        FilledField("wu", "Warm-up", FieldType.CHECKLIST, items = warmup.items, checked = setOf("Jog"))
    ))

    @Test
    fun `new entry carries rows and numbers over but not text or ticks`() {
        val e = FormEntries.blankEntry(form, last)
        assertEquals(listOf(listOf("Squat", "3", "5", "225")), e.fields[0].rows) // blank row dropped
        assertEquals("180", e.fields[1].text)
        assertEquals("", e.fields[2].text)
        assertTrue(e.fields[3].checked.isEmpty())
    }

    @Test
    fun `first entry starts with one empty row`() {
        val e = FormEntries.blankEntry(form, null)
        assertEquals(listOf(listOf("", "", "", "")), e.fields[0].rows)
        assertFalse(e.hasContent)
    }

    @Test
    fun `rows follow columns by name when the form changes`() {
        val changed = form.copy(fields = listOf(exercises.copy(columns = listOf("Exercise", "Weight", "Notes"))))
        val e = FormEntries.blankEntry(changed, last)
        assertEquals(listOf(listOf("Squat", "225", "")), e.fields[0].rows)
    }

    @Test
    fun `a renamed column keeps its values`() {
        assertEquals(listOf("Squat", "3", "5", "225"),
            FormEntries.remapRow(listOf("Squat", "3", "5", "225"), exercises.columns, listOf("Lift", "Sets", "Reps", "Kg")))
    }

    @Test
    fun `summary lists answered fields only`() {
        val text = FormEntries.summary(last)
        assertEquals(
            "Exercises:\n  • Squat — Sets 3 · Reps 5 · Weight 225\nBody weight: 180 lb\nWhat we covered: Armbar from guard\nWarm-up: Jog (1/2)",
            text
        )
    }

    @Test
    fun `row text names the row and labels the rest`() {
        assertEquals("Sets 3 · Weight 100", FormEntries.rowText(listOf("", "3", "", "100"), exercises.columns))
    }

    @Test
    fun `entries survive a json round trip`() {
        assertEquals(last, FormEntryData.fromJson(last.toJson()))
    }

    @Test
    fun `templates are not empty`() {
        assertFalse(RoutineForm.classNotes().isEmpty)
        assertEquals(FieldType.ROWS, RoutineForm.workout().fields.first().type)
    }
}
