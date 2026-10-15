package com.example.goodintentions.context

/**
 * File: app/src/main/java/com/example/goodintentions/context/HomeLocation.kt
 *
 * The user's saved home point. Stored only in local DataStore.
 */
data class HomeLocation(
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Float
)
