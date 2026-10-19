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

    companion object {
        const val DEFAULT_RADIUS_METERS = 150f
        /** The place created from the old single "home" setting. */
        const val HOME_ID = 1L
    }
}
