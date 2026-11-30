package com.example.goodintentions.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {

    private val backup = Backup(
        exportedAtMs = 1_700_000_000_000L,
        routines = listOf(
            Routine(id = 1L, name = "Work", startHour = 9, endHour = 17, alertThresholdMinutes = 10,
                schedule = RoutineSchedule.DaysOfWeek(setOf(2, 3, 4, 5, 6)), placeId = 7L,
                dailyLimitMinutes = 120, pickupLimit = 12, checkInHours = setOf(11, 15)),
            Routine(id = 2L, name = "Gym", parentId = 1L, schedule = RoutineSchedule.Manual)
        ),
        places = listOf(Place(id = 7L, name = "Office", latitude = 40.5, longitude = -111.9)),
        intentions = listOf(IntentionItem(id = "a", text = "Call the dentist", createdAtMs = 5L)),
        excludedApps = setOf("com.spotify.music")
    )

    @Test fun `round trip keeps everything`() {
        assertEquals(backup, Backup.decode(Backup.encode(backup)))
    }

    @Test fun `fields from a newer version are ignored`() {
        val text = Backup.encode(backup).replaceFirst("{", "{\"somethingNew\": true,")
        assertEquals(backup, Backup.decode(text))
    }

    @Test fun `other files and newer formats are refused`() {
        assertNull(Backup.decode("not json"))
        assertNull(Backup.decode("{\"routines\": []}".replace("{", "{\"app\": \"Other\",")))
        assertNull(Backup.decode(Backup.encode(backup.copy(format = Backup.FORMAT + 1))))
    }

    // ─── Damaged or hand-edited files ────────────────────────────────────────

    @Test
    fun `a good backup is unchanged by decoding`() {
        assertEquals(backup, Backup.decode(Backup.encode(backup)))
    }

    @Test
    fun `places that can't have a geofence are dropped and their routines run anywhere`() {
        val bad = backup.copy(places = listOf(
            Place(id = 7L, name = "Office", latitude = 999.0, longitude = -111.9),
            Place(id = 8L, name = "Zero", latitude = 40.0, longitude = -111.0, radiusMeters = 0f),
            Place(id = 9L, name = "Home", latitude = 40.4, longitude = -111.8)
        ))
        val decoded = Backup.decode(Backup.encode(bad))!!
        assertEquals(listOf(9L), decoded.places.map { it.id })
        assertNull(decoded.routines.first { it.id == 1L }.placeId)
    }

    @Test
    fun `out-of-range routine values are brought into range`() {
        val r = Routine(id = 3L, name = "x".repeat(500), startHour = -3, endHour = 99, alertThresholdMinutes = 0,
            schedule = RoutineSchedule.DaysOfWeek(setOf(0, 2, 9)), dailyLimitMinutes = 1, pickupLimit = 999,
            checkInHours = setOf(-1, 8, 24), defaultIntentions = listOf("  ", "y".repeat(300)))
        val d = Backup.decode(Backup.encode(backup.copy(routines = listOf(r))))!!.routines.single()
        assertEquals(40, d.name.length)
        assertEquals(0, d.startHour); assertEquals(24, d.endHour)
        assertEquals(1, d.alertThresholdMinutes)
        assertEquals(RoutineSchedule.DaysOfWeek(setOf(2)), d.schedule)
        assertEquals(com.example.goodintentions.tracking.ExtraCheckInRules.DAILY_LIMIT_MIN, d.dailyLimitMinutes)
        assertEquals(com.example.goodintentions.tracking.ExtraCheckInRules.PICKUP_MAX, d.pickupLimit)
        assertEquals(setOf(8), d.checkInHours)
        assertEquals(listOf(120), d.defaultIntentions.map { it.length })
    }

    @Test
    fun `blank tasks are dropped and long ones trimmed`() {
        val d = Backup.decode(Backup.encode(backup.copy(intentions = listOf(
            IntentionItem(id = "a", text = "   "), IntentionItem(id = "b", text = "z".repeat(500))
        ))))!!
        assertEquals(listOf("b"), d.intentions.map { it.id })
        assertEquals(120, d.intentions.single().text.length)
    }

    @Test
    fun `place validity`() {
        fun p(lat: Double, lng: Double, r: Float = 150f) = Place(name = "p", latitude = lat, longitude = lng, radiusMeters = r)
        assertTrue(p(40.5, -111.9).isValid)
        assertTrue(p(-90.0, 180.0).isValid)
        assertFalse(p(90.1, 0.0).isValid)
        assertFalse(p(0.0, -180.5).isValid)
        assertFalse(p(Double.NaN, 0.0).isValid)
        assertFalse(p(0.0, 0.0, 0f).isValid)
        assertFalse(p(0.0, 0.0, Float.POSITIVE_INFINITY).isValid)
    }
}
