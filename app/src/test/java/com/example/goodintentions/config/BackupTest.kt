package com.example.goodintentions.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
