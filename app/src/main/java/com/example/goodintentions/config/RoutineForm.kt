package com.example.goodintentions.config

import kotlinx.serialization.Serializable

/**
 * File: app/src/main/java/com/example/goodintentions/config/RoutineForm.kt
 *
 * A routine's notes form, built by the user: any number of fields, each a free text
 * question, a number (with a unit), a checklist, or a table of repeating rows with
 * named columns (e.g. Exercise / Sets / Reps / Weight). Fields, checklist items and
 * columns can all be added, renamed, reordered and removed.
 *
 * The form is not inherited: each routine has its own.
 */
@Serializable
data class RoutineForm(
    val fields: List<FormField> = emptyList(),
    /** Optional add-on, off unless the user turns it on: on arriving at the routine's place, show the last entry. */
    val showLastOnArrive: Boolean = false,
    /** Optional add-on, off unless the user turns it on: on leaving the routine's place, ask to fill the form in. */
    val askOnLeave: Boolean = false
) {
    val isEmpty: Boolean get() = fields.isEmpty()

    companion object {
        fun classNotes() = RoutineForm(
            fields = listOf(
                FormField(label = "What we covered", type = FieldType.TEXT),
                FormField(label = "What to drill next time", type = FieldType.TEXT),
                FormField(label = "Questions to ask", type = FieldType.TEXT)
            )
        )

        fun workout() = RoutineForm(
            fields = listOf(
                FormField(
                    label = "Exercises", type = FieldType.ROWS,
                    columns = listOf("Exercise", "Sets", "Reps", "Weight")
                ),
                FormField(label = "How it felt", type = FieldType.TEXT)
            )
        )
    }
}

@Serializable
enum class FieldType { TEXT, NUMBER, CHECKLIST, ROWS }

@Serializable
data class FormField(
    val id: String = newId(),
    val label: String,
    val type: FieldType,
    /** NUMBER: shown after the value, e.g. "lb" or "min". */
    val unit: String = "",
    /** CHECKLIST: the items to tick off. */
    val items: List<String> = emptyList(),
    /** ROWS: the column headings. */
    val columns: List<String> = emptyList()
) {
    companion object {
        private var counter = 0
        fun newId(): String = "f${System.currentTimeMillis().toString(36)}${(counter++).toString(36)}"
    }
}
