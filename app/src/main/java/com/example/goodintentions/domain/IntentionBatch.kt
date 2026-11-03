package com.example.goodintentions.domain

import com.example.goodintentions.config.IntentionItem

/**
 * File: app/src/main/java/com/example/goodintentions/domain/IntentionBatch.kt
 *
 * Adding several tasks at once: from Gemini ("add dishes, walking the dogs, and
 * returning a package to my intentions"), the Quick Settings tile, or text shared
 * from another app.
 *
 * [split] turns one spoken or typed phrase into separate tasks. Without an AI model
 * it can't tell "walk the dogs and return a package" (two tasks) from "call Mom and
 * Dad" (one), so it splits on "and" too and the quick-add screen shows one task per
 * line for the user to fix before saving. Gemini does its own splitting and calls
 * [newItems] directly through the app function.
 */
object IntentionBatch {

    /** Same limit as the task field on the home screen. */
    const val MAX_LENGTH = 120

    /** "Please add" / "add" at the start of a phrase. */
    private val LEADING_COMMAND = Regex("^(?:(?:please|can you|could you)\\s+)?(?:add|put)\\s+", RegexOption.IGNORE_CASE)

    /** "to my list of intentions", "to my intentions", "to my list" at the end. */
    private val TRAILING_TARGET = Regex(
        "\\s+(?:to|on(?:to)?)\\s+(?:my|the)\\s+(?:list\\s+of\\s+intentions|intentions?\\s+list|intentions?|tasks?|task\\s+list|to-?do\\s+list|list)\\s*[.!?]*$",
        RegexOption.IGNORE_CASE
    )

    /** Commas, semicolons, line breaks, bullets, and the words "and" / "then" between tasks. */
    private val SEPARATORS = Regex("\\s*(?:[,;\\n•]|\\band then\\b|\\bthen\\b|\\band\\b|&)\\s*", RegexOption.IGNORE_CASE)

    /** A list marker left at the start of a line: "-", "*", "1.", "2)". */
    private val LIST_MARKER = Regex("^(?:[-*–]|\\d+[.)])\\s+")

    /** The separate tasks in [phrase], cleaned up and without repeats. */
    fun split(phrase: String): List<String> {
        var text = phrase.trim()
        text = LEADING_COMMAND.replace(text, "")
        text = TRAILING_TARGET.replace(text, "")
        return text.split(SEPARATORS)
            .map { clean(it) }
            .filter { it.isNotEmpty() }
            .distinctBy { key(it) }
    }

    /** One task as it will be saved: trimmed, no list marker or end punctuation, capitalized. */
    fun clean(task: String): String {
        val t = LIST_MARKER.replace(task.trim(), "")
            .trim()
            .trimEnd('.', '!', '?', ',', ';', ':')
            .trim()
            .replace(Regex("\\s+"), " ")
            .take(MAX_LENGTH)
            .trim()
        return t.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    /**
     * The items to append to [list] for [texts]: cleaned, without blanks, without
     * repeats, and without tasks already on the list (ignoring case and spaces).
     */
    fun newItems(list: List<IntentionItem>, texts: List<String>, nowMs: Long): List<IntentionItem> {
        val present = list.map { key(it.text) }.toSet()
        return texts.map { clean(it) }
            .filter { it.isNotEmpty() && key(it) !in present }
            .distinctBy { key(it) }
            .map { IntentionItem(text = it, createdAtMs = nowMs) }
    }

    /** Texts from [texts] skipped by [newItems] because they were already on [list]. */
    fun alreadyOnList(list: List<IntentionItem>, texts: List<String>): List<String> {
        val present = list.map { key(it.text) }.toSet()
        return texts.map { clean(it) }.filter { it.isNotEmpty() && key(it) in present }.distinctBy { key(it) }
    }

    fun key(text: String) = text.trim().lowercase().replace(Regex("\\s+"), " ")
}
