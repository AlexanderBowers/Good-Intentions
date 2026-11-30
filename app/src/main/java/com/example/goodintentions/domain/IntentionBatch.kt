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
 *
 * A leading "add" / "put" is only taken as the command (and dropped) when the phrase
 * reads like one: "please add…", "…to my list", or several tasks said in one line.
 * On its own, "Add oil to the car" or "Put away laundry" is the task itself, and so
 * is the first line of a shared list ("Put the laundry in the dryer\nWash the dishes").
 */
object IntentionBatch {

    /** Same limit as the task field on the home screen. */
    const val MAX_LENGTH = 120

    /** "Please add" / "add" at the start of a phrase. */
    private val LEADING_COMMAND = Regex("^(?:(?:please|can you|could you)\\s+)?(?:add|put)\\s+", RegexOption.IGNORE_CASE)

    /** "Please add" / "can you put": a command even for a single task. */
    private val POLITE_COMMAND = Regex("^(?:please|can you|could you)\\s+(?:add|put)\\s+", RegexOption.IGNORE_CASE)

    /** "to my list of intentions", "to my intentions", "to my list" at the end. */
    private val TRAILING_TARGET = Regex(
        "\\s+(?:to|on(?:to)?)\\s+(?:my|the)\\s+(?:list\\s+of\\s+intentions|intentions?\\s+list|intentions?|tasks?|task\\s+list|to-?do\\s+list|list)\\s*[.!?]*$",
        RegexOption.IGNORE_CASE
    )

    /**
     * Commas, semicolons, line breaks, bullets, and the words "and" / "then" between
     * tasks. "&" only with spaces around it, so "R&D" and "AT&T" stay whole.
     */
    private val SEPARATORS = Regex("\\s*(?:[,;\\n•]|\\band then\\b|\\bthen\\b|\\band\\b|(?<=\\s)&(?=\\s))\\s*", RegexOption.IGNORE_CASE)

    /** A list marker left at the start of a line: "-", "*", "1.", "2)". */
    private val LIST_MARKER = Regex("^(?:[-*–]|\\d+[.)])\\s+")

    /** The separate tasks in [phrase], cleaned up and without repeats. */
    fun split(phrase: String): List<String> {
        val trimmed = phrase.trim()
        val withoutTarget = TRAILING_TARGET.replace(trimmed, "")
        val isCommand = withoutTarget != trimmed ||
            POLITE_COMMAND.containsMatchIn(trimmed) ||
            ('\n' !in withoutTarget && tasksIn(withoutTarget).size > 1)
        return tasksIn(if (isCommand) LEADING_COMMAND.replace(withoutTarget, "") else withoutTarget)
    }

    private fun tasksIn(text: String): List<String> =
        text.split(SEPARATORS)
            .map { clean(it) }
            .filter { it.isNotEmpty() }
            .distinctBy { key(it) }

    /** One task as it will be saved: trimmed, no list marker or end punctuation, capitalized. */
    fun clean(task: String): String {
        val t = truncate(
            LIST_MARKER.replace(task.trim(), "")
                .trim()
                .trimEnd('.', '!', '?', ',', ';', ':')
                .trim()
                .replace(Regex("\\s+"), " ")
        ).trim()
        return t.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    /** [text] cut to [max] characters without leaving half an emoji (a lone surrogate) at the end. */
    fun truncate(text: String, max: Int = MAX_LENGTH): String {
        if (text.length <= max) return text
        val cut = text.take(max)
        return if (cut.last().isHighSurrogate()) cut.dropLast(1) else cut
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
