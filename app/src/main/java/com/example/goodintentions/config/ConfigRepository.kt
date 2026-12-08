package com.example.goodintentions.config

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import com.example.goodintentions.domain.ResolvedRoutine
import com.example.goodintentions.domain.ActiveRoutineSelector
import com.example.goodintentions.domain.RoutineDefaults
import com.example.goodintentions.domain.IntentionBatch
import com.example.goodintentions.domain.HydrationSchedule
import java.util.Calendar
import com.example.goodintentions.data.LegacyStorageMigration

// ─── DataStore singleton ──────────────────────────────────────────────────────
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = LegacyStorageMigration.DATASTORE_NAME)

/**
 * Reads stored lists. Ignores fields this version doesn't know, so data saved by a
 * newer version (then a downgrade, e.g. an older debug build) still loads instead of
 * reading as an empty list that the next save would write over.
 */
internal val storedJson = Json { ignoreUnknownKeys = true }

class ConfigRepository(private val context: Context) {

    private object Keys {
        val IS_PRO                       = booleanPreferencesKey("is_pro")
        val IS_ONBOARDING_COMPLETE       = booleanPreferencesKey("is_onboarding_complete")
        val CHECK_INS_PAUSED             = booleanPreferencesKey("check_ins_paused")
        val LAST_SUMMARY_NOTIFICATION_MS = longPreferencesKey("last_summary_notification_ms")
        val EXCLUDED_APPS                = stringSetPreferencesKey("excluded_apps")
        val SNOOZED_UNTIL_MS             = longPreferencesKey("snoozed_until_ms")
        val ROUTINE_LIST                 = stringPreferencesKey("routine_list")
        val INTENTION_LIST               = stringPreferencesKey("intention_list")
        val HOME_LATITUDE                = doublePreferencesKey("home_latitude")
        val HOME_LONGITUDE               = doublePreferencesKey("home_longitude")
        val HOME_RADIUS_METERS           = floatPreferencesKey("home_radius_meters")
        val IS_AT_HOME                   = booleanPreferencesKey("is_at_home")
        val PLACES                       = stringPreferencesKey("places")
        val PLACES_INSIDE                = stringSetPreferencesKey("places_inside")
        val PLACES_MIGRATED              = booleanPreferencesKey("places_migrated")
        val ROUTINES_APPLYING            = stringSetPreferencesKey("routines_applying")
        val HYDRATION_ENABLED            = booleanPreferencesKey("hydration_enabled")
        val HYDRATION_INTERVAL_MIN       = intPreferencesKey("hydration_interval_min")
        val HYDRATION_START_HOUR         = intPreferencesKey("hydration_start_hour")
        val HYDRATION_END_HOUR           = intPreferencesKey("hydration_end_hour")
        val HYDRATION_LAST_MS            = longPreferencesKey("hydration_last_ms")
        val HYDRATION_SNOOZED_UNTIL_MS   = longPreferencesKey("hydration_snoozed_until_ms")
        val HYDRATION_DAY_KEY            = intPreferencesKey("hydration_day_key")
        val HYDRATION_COUNT              = intPreferencesKey("hydration_count")
    }

    private val dataStore = context.dataStore

    // ─── Pro / Settings ───────────────────────────────────────────────────────

    /** True when Pro is bought, or for everyone while Pro isn't for sale ([BuildConfig.PRO_FOR_SALE]). */
    fun isProVersion(): Boolean =
        !com.example.goodintentions.BuildConfig.PRO_FOR_SALE ||
            runBlocking { dataStore.data.map { it[Keys.IS_PRO] ?: false }.first() }

    suspend fun setProVersion(isPro: Boolean) {
        dataStore.edit { it[Keys.IS_PRO] = isPro }
    }

    fun isOnboardingComplete(): Boolean =
        runBlocking { dataStore.data.map { it[Keys.IS_ONBOARDING_COMPLETE] ?: false }.first() }

    suspend fun setOnboardingComplete(complete: Boolean = true) {
        dataStore.edit { it[Keys.IS_ONBOARDING_COMPLETE] = complete }
    }

    /** Master switch in Settings. When paused nothing is tracked and the service is stopped. */
    suspend fun areCheckInsPaused(): Boolean =
        dataStore.data.map { it[Keys.CHECK_INS_PAUSED] ?: false }.first()

    suspend fun setCheckInsPaused(paused: Boolean) {
        dataStore.edit { it[Keys.CHECK_INS_PAUSED] = paused }
    }

    fun getLastSummaryNotificationMs(): Long =
        runBlocking { dataStore.data.map { it[Keys.LAST_SUMMARY_NOTIFICATION_MS] ?: 0L }.first() }

    suspend fun setLastSummaryNotificationMs(ms: Long) {
        dataStore.edit { it[Keys.LAST_SUMMARY_NOTIFICATION_MS] = ms }
    }

    suspend fun getExcludedApps(): Set<String> =
        dataStore.data.map { it[Keys.EXCLUDED_APPS] ?: emptySet() }.first()

    suspend fun setExcludedApps(apps: Set<String>) {
        dataStore.edit { it[Keys.EXCLUDED_APPS] = apps }
    }

    // ─── Snooze (persisted so it survives service restarts) ───────────────────

    suspend fun getSnoozedUntilMs(): Long =
        dataStore.data.map { it[Keys.SNOOZED_UNTIL_MS] ?: 0L }.first()

    suspend fun setSnoozedUntilMs(untilMs: Long) {
        dataStore.edit { it[Keys.SNOOZED_UNTIL_MS] = untilMs }
    }

    // ─── Hydration reminders ──────────────────────────────────────────────────

    /**
     * Water reminder settings plus today's count. [lastMs] is the later of the last
     * drink and the last reminder shown; see [HydrationSchedule.next].
     */
    data class HydrationState(
        val settings: HydrationSchedule.Settings,
        val lastMs: Long?,
        val snoozedUntilMs: Long,
        val dayKey: Int,
        val count: Int
    ) {
        /** Drinks logged on the day [todayKey] (0 once the stored day is over). */
        fun countOn(todayKey: Int) = if (todayKey == dayKey) count else 0
    }

    val hydrationFlow: Flow<HydrationState> = dataStore.data
        .catchIOException()
        .map { p ->
            HydrationState(
                settings = HydrationSchedule.Settings(
                    enabled         = p[Keys.HYDRATION_ENABLED] ?: false,
                    intervalMinutes = p[Keys.HYDRATION_INTERVAL_MIN] ?: HydrationSchedule.DEFAULT_INTERVAL_MINUTES,
                    startHour       = p[Keys.HYDRATION_START_HOUR] ?: HydrationSchedule.DEFAULT_START_HOUR,
                    endHour         = p[Keys.HYDRATION_END_HOUR] ?: HydrationSchedule.DEFAULT_END_HOUR
                ),
                lastMs         = p[Keys.HYDRATION_LAST_MS],
                snoozedUntilMs = p[Keys.HYDRATION_SNOOZED_UNTIL_MS] ?: 0L,
                dayKey         = p[Keys.HYDRATION_DAY_KEY] ?: 0,
                count          = p[Keys.HYDRATION_COUNT] ?: 0
            )
        }

    /** Saves the settings. Turning reminders on starts the interval over from now. */
    suspend fun setHydrationSettings(settings: HydrationSchedule.Settings, nowMs: Long = System.currentTimeMillis()) {
        dataStore.edit {
            val wasEnabled = it[Keys.HYDRATION_ENABLED] ?: false
            it[Keys.HYDRATION_ENABLED]      = settings.enabled
            it[Keys.HYDRATION_INTERVAL_MIN] = settings.intervalMinutes
            it[Keys.HYDRATION_START_HOUR]   = settings.startHour
            it[Keys.HYDRATION_END_HOUR]     = settings.endHour
            if (settings.enabled && !wasEnabled) {
                it[Keys.HYDRATION_LAST_MS] = nowMs
                it.remove(Keys.HYDRATION_SNOOZED_UNTIL_MS)
            }
        }
    }

    /** Logs a drink: counts it for today and restarts the interval. Returns today's count. */
    suspend fun recordDrink(nowMs: Long = System.currentTimeMillis()): Int {
        val today = HydrationSchedule.dayKey(nowMs)
        var count = 0
        dataStore.edit {
            count = (if (it[Keys.HYDRATION_DAY_KEY] == today) it[Keys.HYDRATION_COUNT] ?: 0 else 0) + 1
            it[Keys.HYDRATION_DAY_KEY] = today
            it[Keys.HYDRATION_COUNT]   = count
            it[Keys.HYDRATION_LAST_MS] = nowMs
            it.remove(Keys.HYDRATION_SNOOZED_UNTIL_MS)
        }
        return count
    }

    /** A reminder was shown: the next one is an interval from now. */
    suspend fun recordHydrationReminder(nowMs: Long = System.currentTimeMillis()) {
        dataStore.edit {
            it[Keys.HYDRATION_LAST_MS] = nowMs
            it.remove(Keys.HYDRATION_SNOOZED_UNTIL_MS)
        }
    }

    suspend fun snoozeHydration(untilMs: Long) {
        dataStore.edit { it[Keys.HYDRATION_SNOOZED_UNTIL_MS] = untilMs }
    }

    // ─── Places ───────────────────────────────────────────────────────────────

    val placesFlow: Flow<List<Place>> = dataStore.data
        .catchIOException()
        .map { prefs -> prefs[Keys.PLACES]?.deserializeList<Place>() ?: emptyList() }

    suspend fun getPlaces(): List<Place> { ensurePlacesMigrated(); return placesFlow.first() }

    suspend fun savePlace(place: Place) {
        val current = getPlaces().toMutableList()
        val index = current.indexOfFirst { it.id == place.id }
        if (index >= 0) current[index] = place else current.add(place)
        dataStore.edit { it[Keys.PLACES] = Json.encodeToString(current) }
    }

    /** Deletes a place; routines that used it go back to "anywhere" (children to their parent's). */
    suspend fun deletePlace(id: Long) {
        val remaining = getPlaces().filterNot { it.id == id }
        dataStore.edit {
            it[Keys.PLACES] = Json.encodeToString(remaining)
            it[Keys.PLACES_INSIDE] = (it[Keys.PLACES_INSIDE] ?: emptySet()) - id.toString()
        }
        updateRoutineList(routineListFlow.first().map { if (it.placeId == id) it.copy(placeId = null) else it })
    }

    /** Places the user is currently inside, as reported by the geofences. */
    suspend fun getPlacesInside(): Set<Long> {
        ensurePlacesMigrated()
        return dataStore.data.first()[Keys.PLACES_INSIDE].orEmpty().mapNotNull { it.toLongOrNull() }.toSet()
    }

    suspend fun setInsidePlace(id: Long, inside: Boolean) {
        dataStore.edit {
            val current = it[Keys.PLACES_INSIDE] ?: emptySet()
            it[Keys.PLACES_INSIDE] = if (inside) current + id.toString() else current - id.toString()
        }
    }

    /**
     * Records arriving at or leaving a place. [Transition.changed] is false when the user
     * was already inside (or outside): geofences re-fire ENTER when they are re-registered,
     * which must not count as a new arrival. [Transition.enteredAtMs] is when this visit
     * started (null if unknown, e.g. inside since before the app recorded arrivals).
     */
    data class Transition(val changed: Boolean, val enteredAtMs: Long?)

    suspend fun recordPlaceTransition(id: Long, inside: Boolean, nowMs: Long): Transition {
        ensurePlacesMigrated()
        val enteredKey = longPreferencesKey("place_entered_$id")
        var result = Transition(false, null)
        dataStore.edit {
            val current = it[Keys.PLACES_INSIDE] ?: emptySet()
            val wasInside = id.toString() in current
            it[Keys.PLACES_INSIDE] = if (inside) current + id.toString() else current - id.toString()
            result = if (inside) {
                if (!wasInside) it[enteredKey] = nowMs
                Transition(!wasInside, it[enteredKey])
            } else {
                Transition(wasInside, it[enteredKey]).also { _ -> it.remove(enteredKey) }
            }
        }
        return result
    }

    /** Gives every top-level routine without a place this one (children inherit it). */
    suspend fun assignPlaceToRoutinesWithoutOne(placeId: Long) {
        updateRoutineList(routineListFlow.first().map {
            if (it.isRoot && it.placeId == null) it.copy(placeId = placeId) else it
        })
    }

    /**
     * One-time move from the single "home" setting (which paused every check-in away
     * from home) to places: home becomes the place "Home" and the existing top-level
     * routines are set to it, so behavior doesn't change.
     */
    private suspend fun ensurePlacesMigrated() {
        val prefs = dataStore.data.first()
        if (prefs[Keys.PLACES_MIGRATED] == true) return
        val lat = prefs[Keys.HOME_LATITUDE]
        val lng = prefs[Keys.HOME_LONGITUDE]
        if (lat != null && lng != null && prefs[Keys.PLACES] == null) {
            val home = Place(Place.HOME_ID, "Home", "🏠", lat, lng, prefs[Keys.HOME_RADIUS_METERS] ?: Place.DEFAULT_RADIUS_METERS)
            dataStore.edit {
                it[Keys.PLACES] = Json.encodeToString(listOf(home))
                if (prefs[Keys.IS_AT_HOME] != false) it[Keys.PLACES_INSIDE] = setOf(home.id.toString())
            }
            assignPlaceToRoutinesWithoutOne(home.id)
        }
        dataStore.edit {
            it[Keys.PLACES_MIGRATED] = true
            it.remove(Keys.HOME_LATITUDE); it.remove(Keys.HOME_LONGITUDE)
            it.remove(Keys.HOME_RADIUS_METERS); it.remove(Keys.IS_AT_HOME)
        }
    }

    // ─── Routine flows ────────────────────────────────────────────────────────

    val routineListFlow: Flow<List<Routine>> = dataStore.data
        .catchIOException()
        .map { prefs ->
            val json = prefs[Keys.ROUTINE_LIST]
            if (json.isNullOrBlank()) listOf(buildDefaultRoutine())
            else json.deserializeList()
        }

    /** Alias so callers using either name compile. */
    val routinesFlow get() = routineListFlow

    /** Every routine that applies right now. See [ActiveRoutineSelector]. */
    suspend fun getActiveResolvedRoutines(
        dayOfWeek: Int = Calendar.getInstance().get(Calendar.DAY_OF_WEEK),
        hour: Int      = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    ): List<ResolvedRoutine> =
        ActiveRoutineSelector.activeRoutines(routineListFlow.first(), dayOfWeek, hour, getPlacesInside())

    /** The stored routine behind [getActiveResolvedRoutine], or null if none is active. */
    suspend fun getActiveRoutine(): Routine? {
        val activeId = getActiveResolvedRoutine()?.id ?: return null
        return routineListFlow.first().firstOrNull { it.id == activeId }
    }

    /**
     * What the tracking service enforces right now. When routines overlap, the strictest
     * (lowest) threshold wins, and excluded apps / on-open prompts are combined, plus the
     * global excluded-apps list from Settings. Null when nothing is active.
     */
    suspend fun getActiveResolvedRoutine(): ResolvedRoutine? {
        val now = Calendar.getInstance()
        return ActiveRoutineSelector.enforced(
            all                = routineListFlow.first(),
            dayOfWeek          = now.get(Calendar.DAY_OF_WEEK),
            hour               = now.get(Calendar.HOUR_OF_DAY),
            globalExcludedApps = getExcludedApps(),
            insidePlaces       = getPlacesInside()
        )
    }

    /** Routines whose time window is now but that are waiting for the user to reach their place. */
    suspend fun getRoutinesWaitingForPlace(): List<ResolvedRoutine> {
        val now = Calendar.getInstance()
        return ActiveRoutineSelector.waitingForPlace(
            routineListFlow.first(), now.get(Calendar.DAY_OF_WEEK), now.get(Calendar.HOUR_OF_DAY), getPlacesInside()
        )
    }

    suspend fun saveRoutine(routine: Routine) {
        val current = routineListFlow.first().toMutableList()
        val index = current.indexOfFirst { it.id == routine.id }
        if (index >= 0) current[index] = routine else current.add(routine)
        updateRoutineList(current)
    }

    suspend fun deleteRoutine(routine: Routine) {
        val current = routineListFlow.first().toMutableList()
        current.removeAll { it.id == routine.id }
        updateRoutineList(current)
    }

    suspend fun updateRoutineList(routines: List<Routine>) {
        dataStore.edit { it[Keys.ROUTINE_LIST] = Json.encodeToString(routines) }
    }

    // ─── Intention flows ──────────────────────────────────────────────────────

    val intentionListFlow: Flow<List<IntentionItem>> = dataStore.data
        .catchIOException()
        .map { prefs ->
            prefs[Keys.INTENTION_LIST]?.deserializeList() ?: emptyList()
        }

    suspend fun getTopIntention(): IntentionItem? =
        intentionListFlow.first().firstOrNull()

    suspend fun updateIntentionList(intentions: List<IntentionItem>) {
        dataStore.edit { it[Keys.INTENTION_LIST] = Json.encodeToString(intentions) }
    }

    /** Adds [text] to the end of the task list. See [addIntentions]. */
    suspend fun addIntention(text: String) {
        addIntentions(listOf(text))
    }

    /**
     * Adds [texts] to the end of the task list in one write, so several tasks from one
     * voice command or shared note are saved together or not at all. Blank entries,
     * repeats, and tasks already on the list (ignoring case and spaces) are skipped.
     * Returns the tasks added, in order. See [IntentionBatch].
     */
    suspend fun addIntentions(texts: List<String>, nowMs: Long = System.currentTimeMillis()): List<IntentionItem> {
        var added = emptyList<IntentionItem>()
        dataStore.edit { prefs ->
            val current = prefs[Keys.INTENTION_LIST]?.deserializeList<IntentionItem>() ?: emptyList()
            added = IntentionBatch.newItems(current, texts, nowMs)
            if (added.isNotEmpty()) prefs[Keys.INTENTION_LIST] = Json.encodeToString(current + added)
        }
        return added
    }

    suspend fun removeIntention(id: String) {
        updateIntentionList(intentionListFlow.first().filter { it.id != id })
    }

    // ─── Default intentions ───────────────────────────────────────────────────

    /**
     * Records which routines apply now ([applyingIds]) and puts the default intentions
     * of any that just started at the top of the task list. Returns the tasks added.
     * See [RoutineDefaults].
     */
    suspend fun applyRoutineStarts(applyingIds: Set<Long>, nowMs: Long = System.currentTimeMillis()): List<String> {
        val previous = dataStore.data.first()[Keys.ROUTINES_APPLYING]?.mapNotNull { it.toLongOrNull() }?.toSet()
        if (previous == applyingIds) return emptyList()
        dataStore.edit { it[Keys.ROUTINES_APPLYING] = applyingIds.map { id -> id.toString() }.toSet() }
        val started = RoutineDefaults.started(previous, applyingIds)
        if (started.isEmpty()) return emptyList()
        return addDefaultIntentions(RoutineDefaults.defaultsFor(routineListFlow.first(), started), nowMs)
    }

    /** Puts [defaults] that aren't on the task list yet at its top. Returns the tasks added. */
    suspend fun addDefaultIntentions(defaults: List<String>, nowMs: Long = System.currentTimeMillis()): List<String> {
        if (defaults.isEmpty()) return emptyList()
        var added = emptyList<String>()
        dataStore.edit { prefs ->
            val current = prefs[Keys.INTENTION_LIST]?.deserializeList<IntentionItem>() ?: emptyList()
            val updated = RoutineDefaults.addTo(current, defaults, nowMs)
            if (updated !== current) {
                prefs[Keys.INTENTION_LIST] = Json.encodeToString(updated)
                added = updated.take(updated.size - current.size).map { it.text }
            }
        }
        return added
    }

    // ─── Defaults ─────────────────────────────────────────────────────────────

    companion object {
        fun buildDefaultRoutine() = Routine(
            id                   = 1L,
            name                 = "Default",
            emoji                = "🧠",
            parentId             = null,
            startHour            = 8,
            endHour              = 22,
            alertThresholdMinutes = 5,
            schedule             = RoutineSchedule.DaysOfWeek(setOf(1, 2, 3, 4, 5, 6, 7)),
            excludedAppOverrides = null,
            isManuallyActive     = false
        )
    }

    // ─── Backup ───────────────────────────────────────────────────────────────

    suspend fun exportBackup(nowMs: Long = System.currentTimeMillis()): Backup = Backup(
        exportedAtMs = nowMs,
        routines     = routineListFlow.first(),
        places       = getPlaces(),
        intentions   = intentionListFlow.first(),
        excludedApps = getExcludedApps()
    )

    /** Replaces routines, places, the task list and allowed apps with [backup]'s, in one write. */
    suspend fun restoreBackup(backup: Backup) {
        dataStore.edit {
            it[Keys.ROUTINE_LIST]    = Json.encodeToString(backup.routines)
            it[Keys.PLACES]          = Json.encodeToString(backup.places)
            it[Keys.PLACES_MIGRATED] = true
            it[Keys.INTENTION_LIST]  = Json.encodeToString(backup.intentions)
            it[Keys.EXCLUDED_APPS]   = backup.excludedApps
            // Keep "inside" only for places that still exist; geofences re-report the rest
            val ids = backup.places.map { p -> p.id.toString() }.toSet()
            it[Keys.PLACES_INSIDE]   = (it[Keys.PLACES_INSIDE] ?: emptySet()).intersect(ids)
        }
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    private inline fun <reified T> String.deserializeList(): List<T> =
        runCatching { storedJson.decodeFromString<List<T>>(this) }
            .onFailure { android.util.Log.e("ConfigRepository", "Stored list could not be read", it) }
            .getOrDefault(emptyList())

    private fun Flow<Preferences>.catchIOException(): Flow<Preferences> =
        catch { if (it is IOException) emit(emptyPreferences()) else throw it }
}