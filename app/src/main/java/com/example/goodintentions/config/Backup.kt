package com.example.goodintentions.config

import com.example.goodintentions.domain.IntentionBatch
import com.example.goodintentions.tracking.ExtraCheckInRules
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
 * unknown fields from newer versions are ignored. A file can be edited by hand or
 * damaged, so [decode] also drops places that can't have a geofence and brings
 * routine and task values into the ranges the app's own screens allow.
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

        /**
         * Null when the text isn't a Good Intentions backup, or needs a newer version of
         * the app. Otherwise the backup, [sanitized].
         */
        fun decode(text: String): Backup? =
            runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
                ?.takeIf { it.app == APP && it.format in 1..FORMAT }
                ?.sanitized()
    }

    /** This backup without anything the app can't use, and with values in range. */
    fun sanitized(): Backup {
        val keptPlaces = places.filter { it.isValid }.map { it.copy(name = it.name.take(Place.NAME_MAX_LENGTH)) }
        val placeIds = keptPlaces.map { it.id }.toSet()
        return copy(
            // A routine whose place was dropped runs anywhere, as when a place is deleted
            routines   = routines.map { r -> r.sanitized().let { if (it.placeId != null && it.placeId !in placeIds) it.copy(placeId = null) else it } },
            places     = keptPlaces,
            intentions = intentions
                .map { it.copy(text = IntentionBatch.truncate(it.text.trim()).trim()) }
                .filter { it.text.isNotEmpty() }
        )
    }
}

/** Same limits as the routine editor. Hours stay 0–24 (24 = end of day). */
private fun Routine.sanitized(): Routine {
    fun hour(h: Int?) = h?.coerceIn(0, 24)
    fun days(d: Set<Int>) = d.filter { it in 1..7 }.toSet()
    return copy(
        name                  = name.take(ROUTINE_NAME_MAX_LENGTH),
        startHour             = hour(startHour),
        endHour               = hour(endHour),
        alertThresholdMinutes = alertThresholdMinutes?.coerceIn(1, 24 * 60),
        schedule              = when (val s = schedule) {
            is RoutineSchedule.DaysOfWeek -> s.copy(days = days(s.days))
            is RoutineSchedule.TimedDays  -> s.copy(days = days(s.days), activateHour = s.activateHour.coerceIn(0, 23))
            else -> s
        },
        dailyLimitMinutes     = dailyLimitMinutes?.coerceIn(ExtraCheckInRules.DAILY_LIMIT_MIN, ExtraCheckInRules.DAILY_LIMIT_MAX),
        pickupLimit           = pickupLimit?.coerceIn(ExtraCheckInRules.PICKUP_MIN, ExtraCheckInRules.PICKUP_MAX),
        checkInHours          = checkInHours.filter { it in 0..23 }.toSet(),
        defaultIntentions     = defaultIntentions.map { IntentionBatch.truncate(it.trim()).trim() }.filter { it.isNotEmpty() }
    )
}

/** Same limit as the name field in the routine editor. */
private const val ROUTINE_NAME_MAX_LENGTH = 40
