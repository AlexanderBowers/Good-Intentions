package com.example.goodintentions.domain

import com.example.goodintentions.config.FieldType
import com.example.goodintentions.config.FormField
import com.example.goodintentions.config.RoutineForm
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * File: app/src/main/java/com/example/goodintentions/domain/FormEntries.kt
 *
 * One filled-in notes form. Each field keeps a copy of its question, so old entries
 * still read correctly after the user changes the form.
 */
@Serializable
data class FilledField(
    val fieldId: String,
    val label: String,
    val type: FieldType,
    val unit: String = "",
    /** TEXT and NUMBER answers. */
    val text: String = "",
    /** CHECKLIST: every item, and which were ticked. */
    val items: List<String> = emptyList(),
    val checked: Set<String> = emptySet(),
    /** ROWS: column headings and one list of cells per row. */
    val columns: List<String> = emptyList(),
    val rows: List<List<String>> = emptyList()
) {
    val hasContent: Boolean get() = when (type) {
        FieldType.TEXT, FieldType.NUMBER -> text.isNotBlank()
        FieldType.CHECKLIST -> checked.isNotEmpty()
        FieldType.ROWS -> rows.any { row -> row.any { it.isNotBlank() } }
    }
}

@Serializable
data class FormEntryData(val fields: List<FilledField> = emptyList()) {
    val hasContent: Boolean get() = fields.any { it.hasContent }

    fun toJson(): String = json.encodeToString(this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        fun fromJson(s: String): FormEntryData =
            runCatching { json.decodeFromString<FormEntryData>(s) }.getOrDefault(FormEntryData())
    }
}

object FormEntries {

    /**
     * A new entry for [form]. Numbers and table rows start from [last] (same field),
     * so a lifter sees last session's exercises and weights and only changes what moved.
     * Text answers and checklists start empty.
     */
    fun blankEntry(form: RoutineForm, last: FormEntryData?): FormEntryData =
        FormEntryData(form.fields.map { field -> blankField(field, last?.fields?.firstOrNull { it.fieldId == field.id }) })

    private fun blankField(field: FormField, last: FilledField?): FilledField {
        val base = FilledField(
            fieldId = field.id, label = field.label, type = field.type, unit = field.unit,
            items = field.items, columns = field.columns
        )
        return when (field.type) {
            FieldType.TEXT, FieldType.CHECKLIST -> base.copy(rows = emptyList())
            FieldType.NUMBER -> base.copy(text = last?.takeIf { it.type == FieldType.NUMBER }?.text.orEmpty())
            FieldType.ROWS -> {
                val previous = last?.takeIf { it.type == FieldType.ROWS }
                    ?.rows?.map { remapRow(it, last.columns, field.columns) }
                    ?.filter { row -> row.any { it.isNotBlank() } }
                base.copy(rows = previous?.takeIf { it.isNotEmpty() } ?: listOf(List(field.columns.size) { "" }))
            }
        }
    }

    /** Carries cells over by column name, so renamed or reordered columns don't scramble values. */
    internal fun remapRow(row: List<String>, from: List<String>, to: List<String>): List<String> =
        to.mapIndexed { i, col ->
            val j = from.indexOf(col)
            when {
                j >= 0 -> row.getOrElse(j) { "" }
                from.size == to.size -> row.getOrElse(i) { "" }   // renamed in place
                else -> ""
            }
        }

    /** Readable text for a notification or a list: one line per answered field. */
    fun summary(entry: FormEntryData, maxRows: Int = 8): String =
        entry.fields.filter { it.hasContent }.joinToString("\n") { f ->
            when (f.type) {
                FieldType.TEXT -> "${f.label}: ${f.text.trim()}"
                FieldType.NUMBER -> "${f.label}: ${f.text.trim()}${if (f.unit.isBlank()) "" else " " + f.unit.trim()}"
                FieldType.CHECKLIST -> {
                    val done = f.items.filter { it in f.checked }
                    "${f.label}: ${done.joinToString(", ")} (${done.size}/${f.items.size})"
                }
                FieldType.ROWS -> {
                    val rows = f.rows.filter { r -> r.any { it.isNotBlank() } }
                    val lines = rows.take(maxRows).map { "  • " + rowText(it, f.columns) }
                    val more = if (rows.size > maxRows) listOf("  … ${rows.size - maxRows} more") else emptyList()
                    (listOf("${f.label}:") + lines + more).joinToString("\n")
                }
            }
        }

    /**
     * "Squat — Sets 3 · Reps 5 · Weight 225": the first column reads as the row's name,
     * the others are labelled with their column. Blank cells are skipped.
     */
    fun rowText(row: List<String>, columns: List<String>): String {
        val cells = columns.mapIndexed { i, col -> col to row.getOrElse(i) { "" }.trim() }
        val name = cells.firstOrNull()?.second?.takeIf { it.isNotEmpty() }
        val rest = cells.drop(1).filter { it.second.isNotEmpty() }.joinToString(" · ") { "${it.first} ${it.second}" }
        return listOfNotNull(name, rest.ifEmpty { null }).joinToString(" — ")
    }
}
