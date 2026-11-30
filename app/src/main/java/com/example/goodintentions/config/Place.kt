package com.example.goodintentions.config

import kotlinx.serialization.Serializable

/**
 * File: app/src/main/java/com/example/goodintentions/config/Place.kt
 *
 * A saved location (Home, Work, Gym…). A routine with a place only runs while the
 * user is inside it; PlaceManager keeps a geofence per place and
 * GeofenceBroadcastReceiver records which places the user is in.
 * Stored only on this phone.
 */
@Serializable
data class Place(
    val id: Long = System.currentTimeMillis(),
    val name: String,
    val emoji: String = "📍",
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Float = DEFAULT_RADIUS_METERS
) {
    val label: String get() = "$emoji $name"

    /**
     * True when Play services can put a geofence here: a real coordinate and a
     * positive radius. Places drawn or saved in the app always are; a hand-edited or
     * damaged backup may not be, and one bad place would stop every geofence.
     */
    val isValid: Boolean get() =
        latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
            radiusMeters.isFinite() && radiusMeters > 0f

    companion object {
        const val DEFAULT_RADIUS_METERS = 150f
        /** Play services allows at most 100 geofences per app. */
        const val MAX_GEOFENCES = 100
        /** Same limit as the name field when adding a place. */
        const val NAME_MAX_LENGTH = 40
        /** The place created from the old single "home" setting. */
        const val HOME_ID = 1L
    }
}
