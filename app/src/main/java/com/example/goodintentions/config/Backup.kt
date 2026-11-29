package com.example.goodintentions.config

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * File: app/src/main/java/com/example/goodintentions/config/Backup.kt
 *
 * What Settings › Backup saves to a file and restores: routines, places, the task
 * list and the allowed apps. Check-in history, notes and routine pictures stay on
 * the phone (they live in the database and app files, not here).
 *
 * [format] goes up when the layout changes in a way older versions can't read;
 * unknown fields from newer versions are ignored.
 */
@Serializable
data class Backup(
    val app: String = APP,
    val format: Int = FORMAT,
    val exportedAtMs: Long = 0L,
    val routines: List<Routine> = emptyList(),
    val places: List<Place> = emptyList(),
    val intentions: List<IntentionItem> = emptyList(),
    val excludedApps: Set<String> = emptySet()
) {
    companion object {
        const val APP = "Good Intentions"
        const val FORMAT = 1

        private val json = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun encode(backup: Backup): String = json.encodeToString(serializer(), backup)

        /** Null when the text isn't a Good Intentions backup, or needs a newer version of the app. */
        fun decode(text: String): Backup? =
            runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
                ?.takeIf { it.app == APP && it.format in 1..FORMAT }
    }
}
