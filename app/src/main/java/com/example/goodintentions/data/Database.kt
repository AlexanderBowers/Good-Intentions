package com.example.goodintentions.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json

// ─── Entity ───────────────────────────────────────────────────────────────────

@Entity(tableName = "activity_events")
data class ActivityEvent(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val activeRoutineIds: String,
    val activeRoutineNames: String,

    val triggeringRoutineId: Long,
    val triggeringRoutineName: String,

    val triggerClause: String,

    val timestamp: Long,
    val appPackage: String,
    val durationMs: Long,
    val actionTaken: String,
    val groundingChoice: String? = null,
    /** The task shown on this check-in (top of the list), if any. */
    val intentionId: String? = null,
    val intentionText: String? = null
) {
    fun parsedClause() =
        com.example.goodintentions.domain.TriggerClause.fromJson(triggerClause)

    fun triggerSummary(): String =
        parsedClause()?.describe() ?: triggerClause

    fun activeRoutineNameList(): List<String> = runCatching {
        Json.decodeFromString<List<String>>(activeRoutineNames)
    }.getOrDefault(listOf(triggeringRoutineName))
}

/**
 * A task the user finished, with how many check-ins it took. The count is the
 * number of check-ins that showed this task, i.e. how many reminders were needed
 * before it got done. That, not how a check-in was answered, is the behavior
 * the app tracks.
 */
@Entity(tableName = "intention_completions")
data class IntentionCompletion(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val intentionId: String,
    val text: String,
    val createdAtMs: Long,
    val completedAtMs: Long,
    val checkInCount: Int
)

/** One filled-in notes form for a routine. [valuesJson] is a FormEntryData. */
@Entity(tableName = "form_entries", indices = [Index("routineId")])
data class FormEntry(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val routineId: Long,
    val createdAtMs: Long,
    val valuesJson: String
) {
    fun data() = com.example.goodintentions.domain.FormEntryData.fromJson(valuesJson)
}

// ─── Query result types ───────────────────────────────────────────────────────

data class ActionCount(val action: String, val count: Int)
data class AppUsageStat(val appPackage: String, val totalAlerts: Int, val totalDurationMs: Long)
data class RoutineTriggerStat(val triggeringRoutineName: String, val triggerCount: Int)

// ─── DAO ──────────────────────────────────────────────────────────────────────

@Dao
interface ActivityEventDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvent(event: ActivityEvent): Long

    @Query("""
        UPDATE activity_events 
        SET actionTaken = :action 
        WHERE id = (
            SELECT MAX(id) FROM activity_events 
            WHERE triggeringRoutineId = :triggeringRoutineId 
            AND actionTaken = 'TRIGGERED'
        )
    """)
    suspend fun resolveLastEvent(triggeringRoutineId: Long, action: String)

    @Query("""
        UPDATE activity_events 
        SET groundingChoice = :choice 
        WHERE id = (
            SELECT MAX(id) FROM activity_events 
            WHERE triggeringRoutineId = :triggeringRoutineId 
        )
    """)
    suspend fun updateLastEventGroundingChoice(triggeringRoutineId: Long, choice: String)

    @Query("""
        SELECT * FROM activity_events 
        WHERE triggeringRoutineId = :routineId 
        AND timestamp BETWEEN :startMs AND :endMs 
        ORDER BY timestamp ASC
    """)
    fun getEventsForPeriod(routineId: Long, startMs: Long, endMs: Long): Flow<List<ActivityEvent>>

    @Query("SELECT * FROM activity_events WHERE timestamp >= :weekStartMs ORDER BY timestamp DESC")
    fun getAllEventsForWeek(weekStartMs: Long): Flow<List<ActivityEvent>>

    @Query("""
        SELECT actionTaken as `action`, COUNT(*) as count 
        FROM activity_events 
        WHERE triggeringRoutineId = :routineId 
        AND timestamp BETWEEN :startMs AND :endMs
        AND actionTaken != 'TRIGGERED'
        GROUP BY actionTaken
    """)
    suspend fun getActionCounts(routineId: Long, startMs: Long, endMs: Long): List<ActionCount>

    @Query("""
        SELECT appPackage, COUNT(*) as totalAlerts, SUM(durationMs) as totalDurationMs
        FROM activity_events
        WHERE triggeringRoutineId = :routineId
        AND timestamp BETWEEN :startMs AND :endMs
        GROUP BY appPackage
        ORDER BY totalAlerts DESC
        LIMIT 10
    """)
    suspend fun getTopApps(routineId: Long, startMs: Long, endMs: Long): List<AppUsageStat>

    @Query("""
        SELECT triggeringRoutineName, COUNT(*) as triggerCount
        FROM activity_events
        WHERE timestamp BETWEEN :startMs AND :endMs
        AND actionTaken != 'TRIGGERED'
        GROUP BY triggeringRoutineName
        ORDER BY triggerCount DESC
    """)
    suspend fun getAlertsByRoutine(startMs: Long, endMs: Long): List<RoutineTriggerStat>

    @Query("""
        SELECT * FROM activity_events
        WHERE triggeringRoutineId = :routineId
        AND timestamp BETWEEN :startMs AND :endMs
        ORDER BY timestamp DESC
    """)
    fun getEventsByTriggeringRoutine(
        routineId: Long, startMs: Long, endMs: Long
    ): Flow<List<ActivityEvent>>

    @Query("DELETE FROM activity_events WHERE timestamp < :beforeMs")
    suspend fun pruneOldEvents(beforeMs: Long)

    @Query("SELECT COUNT(*) FROM activity_events WHERE timestamp BETWEEN :startMs AND :endMs")
    suspend fun getTotalCount(startMs: Long, endMs: Long): Int

    /** Check-ins that have shown this task so far. */
    @Query("SELECT COUNT(*) FROM activity_events WHERE intentionId = :intentionId")
    suspend fun countCheckInsForIntention(intentionId: String): Int

    @Query("SELECT intentionId, COUNT(*) as count FROM activity_events WHERE intentionId IS NOT NULL GROUP BY intentionId")
    fun checkInCountsByIntention(): Flow<List<IntentionCheckInCount>>
}

data class IntentionCheckInCount(val intentionId: String, val count: Int)

@Dao
interface IntentionCompletionDao {
    @Insert
    suspend fun insert(completion: IntentionCompletion): Long

    @Query("DELETE FROM intention_completions WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM intention_completions WHERE completedAtMs >= :sinceMs ORDER BY completedAtMs DESC")
    fun completedSince(sinceMs: Long): Flow<List<IntentionCompletion>>
}

@Dao
interface FormEntryDao {
    @Insert
    suspend fun insert(entry: FormEntry): Long

    @Update
    suspend fun update(entry: FormEntry)

    @Query("DELETE FROM form_entries WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM form_entries WHERE id = :id")
    suspend fun get(id: Long): FormEntry?

    @Query("SELECT * FROM form_entries WHERE routineId = :routineId ORDER BY createdAtMs DESC LIMIT 1")
    suspend fun latest(routineId: Long): FormEntry?

    @Query("SELECT * FROM form_entries WHERE routineId = :routineId ORDER BY createdAtMs DESC")
    fun entriesFor(routineId: Long): Flow<List<FormEntry>>
}

// ─── Database ─────────────────────────────────────────────────────────────────

@Database(entities = [ActivityEvent::class, IntentionCompletion::class, FormEntry::class], version = 7, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {

    abstract fun activityEventDao(): ActivityEventDao
    abstract fun intentionCompletionDao(): IntentionCompletionDao
    abstract fun formEntryDao(): FormEntryDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null

        /** 5 → 6: per-task check-in tracking. Keeps existing history (no destructive fallback). */
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE activity_events ADD COLUMN intentionId TEXT")
                db.execSQL("ALTER TABLE activity_events ADD COLUMN intentionText TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS intention_completions (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "intentionId TEXT NOT NULL, text TEXT NOT NULL, " +
                        "createdAtMs INTEGER NOT NULL, completedAtMs INTEGER NOT NULL, " +
                        "checkInCount INTEGER NOT NULL)"
                )
            }
        }

        /** 6 → 7: routine notes. */
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS form_entries (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "routineId INTEGER NOT NULL, createdAtMs INTEGER NOT NULL, " +
                        "valuesJson TEXT NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_form_entries_routineId ON form_entries (routineId)")
            }
        }

        fun getDatabase(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    LegacyStorageMigration.DATABASE_NAME
                )
                    .addMigrations(MIGRATION_5_6, MIGRATION_6_7)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}