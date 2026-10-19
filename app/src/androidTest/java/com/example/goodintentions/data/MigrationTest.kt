package com.example.goodintentions.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Versions 5 → 6 → 7 keep existing check-in history (the app would otherwise wipe it). */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @Test
    fun migrate5To6KeepsHistory() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-test.db"
        context.deleteDatabase(name)

        // A version-5 database exactly as Room created it, with one check-in
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name), null).use { db ->
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `activity_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`activeRoutineIds` TEXT NOT NULL, `activeRoutineNames` TEXT NOT NULL, " +
                    "`triggeringRoutineId` INTEGER NOT NULL, `triggeringRoutineName` TEXT NOT NULL, " +
                    "`triggerClause` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `appPackage` TEXT NOT NULL, " +
                    "`durationMs` INTEGER NOT NULL, `actionTaken` TEXT NOT NULL, `groundingChoice` TEXT)"
            )
            db.execSQL(
                "INSERT INTO activity_events (activeRoutineIds, activeRoutineNames, triggeringRoutineId, " +
                    "triggeringRoutineName, triggerClause, timestamp, appPackage, durationMs, actionTaken) " +
                    "VALUES ('[1]', '[\"Default\"]', 1, 'Default', '{}', 5000, 'com.google.android.youtube', 300000, 'MOVED')"
            )
            db.version = 5
        }

        val room = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7)
            .build()
        try {
            val events = room.activityEventDao().getAllEventsForWeek(0L).first()
            assertEquals(1, events.size)
            assertEquals("com.google.android.youtube", events[0].appPackage)
            assertNull(events[0].intentionId)
            assertEquals(0, room.intentionCompletionDao().completedSince(0L).first().size)
            // 6 → 7 adds routine notes
            val id = room.formEntryDao().insert(FormEntry(routineId = 1, createdAtMs = 1, valuesJson = "{}"))
            assertEquals(id, room.formEntryDao().latest(1)?.id)
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
