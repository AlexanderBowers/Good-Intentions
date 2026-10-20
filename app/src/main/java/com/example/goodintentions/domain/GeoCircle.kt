package com.example.goodintentions.domain

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * File: app/src/main/java/com/example/goodintentions/domain/GeoCircle.kt
 *
 * Points on a circle of [radiusMeters] around a center, for drawing a place's
 * perimeter on the map (the same circle its geofence uses).
 */
object GeoCircle {

    private const val EARTH_RADIUS_M = 6_371_008.8

    data class LatLng(val lat: Double, val lng: Double)

    /** [steps] points, closed (the first point repeated at the end). */
    fun points(center: LatLng, radiusMeters: Double, steps: Int = 72): List<LatLng> {
        val lat1 = Math.toRadians(center.lat)
        val lng1 = Math.toRadians(center.lng)
        val d = radiusMeters / EARTH_RADIUS_M
        val pts = (0 until steps).map { i ->
            val bearing = 2 * Math.PI * i / steps
            val lat2 = asin(sin(lat1) * cos(d) + cos(lat1) * sin(d) * cos(bearing))
            val lng2 = lng1 + atan2(sin(bearing) * sin(d) * cos(lat1), cos(d) - sin(lat1) * sin(lat2))
            LatLng(Math.toDegrees(lat2), Math.toDegrees(lng2))
        }
        return pts + pts.first()
    }

    /** Great-circle distance in meters. */
    fun distanceMeters(a: LatLng, b: LatLng): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val h = sin(dLat / 2).let { it * it } +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLng / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(kotlin.math.sqrt(h))
    }
}
