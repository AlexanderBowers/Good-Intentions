package com.example.goodintentions.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class GeoCircleTest {

    private val center = GeoCircle.LatLng(37.422, -122.084)

    @Test fun `every point is the radius away from the center`() {
        GeoCircle.points(center, 250.0).forEach {
            assertEquals(250.0, GeoCircle.distanceMeters(center, it), 0.5)
        }
    }

    @Test fun `the ring is closed`() {
        val pts = GeoCircle.points(center, 100.0, steps = 12)
        assertEquals(13, pts.size)
        assertEquals(pts.first(), pts.last())
    }

    @Test fun `first point is due north`() {
        val north = GeoCircle.points(center, 1000.0).first()
        assertEquals(center.lng, north.lng, 1e-9)
        assertEquals(1000.0, GeoCircle.distanceMeters(center, north), 0.5)
    }
}
