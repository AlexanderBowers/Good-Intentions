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
import com.example.goodintentions.domain.RoutineError
import com.example.goodintentions.domain.RoutineMerger
import com.example.goodintentions.domain.RoutineResolver
import java.util.Calendar
import com.example.goodintentions.context.HomeLocation
import com.example.goodintentions.data.LegacyStorageMigration

// ─── DataStore singleton ──────────────────────────────────────────────────────
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = LegacyStorageMigration.DATASTORE_NAME)

class ConfigRepository(private val context: Context) {

    private object Keys {
        val IS_PRO                       = booleanPreferencesKey("is_pro")
        val IS_ONBOARDING_COMPLETE       = booleanPreferencesKey("is_onboarding_complete")
        val IS_RUN_IN_BACKGROUND         = booleanPreferencesKey("is_run_in_background")
        val LAST_SUMMARY_NOTIFICATION_MS = longPreferencesKey("last_summary_notification_ms")
        val ADAPTIVE_THRESHOLD_STATE     = stringPreferencesKey("adaptive_threshold_state")
        val EXCLUDED_APPS                = stringSetPreferencesKey("excluded_apps")
        val SNOOZED_UNTIL_MS             = longPreferencesKey("snoozed_until_ms")
        val ROUTINE_LIST                 = stringPreferencesKey("routine_list")
        val INTENTION_LIST               = stringPreferencesKey("intention_list")
        val HOME_LATITUDE                = doublePreferencesKey("home_latitude")
        val HOME_LONGITUDE               = doublePreferencesKey("home_longitude")
        val HOME_RADIUS_METERS           = floatPreferencesKey("home_radius_meters")
        val IS_AT_HOME                   = booleanPreferencesKey("is_at_home")
    }

    private val dataStore = context.dataStore

    // ─── Pro / Settings ───────────────────────────────────────────────────────

    fun isProVersion(): Boolean =
        runBlocking { dataStore.data.map { it[Keys.IS_PRO] ?: false }.first() }

    suspend fun setProVersion(isPro: Boolean) {
        dataStore.edit { it[Keys.IS_PRO] = isPro }
    }

    fun isOnboardingComplete(): Boolean =
        runBlocking { dataStore.data.map { it[Keys.IS_ONBOARDING_COMPLETE] ?: false }.first() }

    suspend fun setOnboardingComplete(complete: Boolean = true) {
        dataStore.edit { it[Keys.IS_ONBOARDING_COMPLETE] = complete }
    }

    fun isRunInBackground(): Boolean =
        runBlocking { dataStore.data.map { it[Keys.IS_RUN_IN_BACKGROUND] ?: false }.first() }

    suspend fun setRunInBackground(run: Boolean) {
        dataStore.edit { it[Keys.IS_RUN_IN_BACKGROUND] = run }
    }

    fun getLastSummaryNotificationMs(): Long =
        runBlocking { dataStore.data.map { it[Keys.LAST_SUMMARY_NOTIFICATION_MS] ?: 0L }.first() }

    suspend fun setLastSummaryNotificationMs(ms: Long) {
        dataStore.edit { it[Keys.LAST_SUMMARY_NOTIFICATION_MS] = ms }
    }

    suspend fun getAdaptiveThresholdStateJson(): String? =
        dataStore.data.map { it[Keys.ADAPTIVE_THRESHOLD_STATE] }.first()

    suspend fun setAdaptiveThresholdStateJson(json: String) {
        dataStore.edit { it[Keys.ADAPTIVE_THRESHOLD_STATE] = json }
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

    // ─── Home detection ───────────────────────────────────────────────────────

    suspend fun getHomeLocation(): HomeLocation? {
        val prefs = dataStore.data.first()
        val lat = prefs[Keys.HOME_LATITUDE] ?: return null
        val lng = prefs[Keys.HOME_LONGITUDE] ?: return null
        return HomeLocation(lat, lng, prefs[Keys.HOME_RADIUS_METERS] ?: 150f)
    }

    suspend fun setHomeLocation(home: HomeLocation) {
        dataStore.edit {
            it[Keys.HOME_LATITUDE]      = home.latitude
            it[Keys.HOME_LONGITUDE]     = home.longitude
            it[Keys.HOME_RADIUS_METERS] = home.radiusMeters
        }
    }

    suspend fun clearHomeLocation() {
        dataStore.edit {
            it.remove(Keys.HOME_LATITUDE)
            it.remove(Keys.HOME_LONGITUDE)
            it.remove(Keys.HOME_RADIUS_METERS)
        }
    }

    /** Defaults to true so check-ins run until the geofence reports otherwise. */
    suspend fun isAtHome(): Boolean =
        dataStore.data.map { it[Keys.IS_AT_HOME] ?: true }.first()

    suspend fun setAtHome(atHome: Boolean) {
        dataStore.edit { it[Keys.IS_AT_HOME] = atHome }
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

    /**
     * Every routine that applies right now: scheduled for today (or manually switched on)
     * and inside its active hours, fully resolved through its inheritance chain.
     * Broken routines (missing parent, incomplete root) are skipped.
     */
    suspend fun getActiveResolvedRoutines(
        dayOfWeek: Int = Calendar.getInstance().get(Calendar.DAY_OF_WEEK),
        hour: Int      = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    ): List<ResolvedRoutine> {
        val all    = routineListFlow.first()
        val errors = mutableListOf<RoutineError>()
        return RoutineResolver.resolveCurrentlyActive(all, dayOfWeek, hour)
            .mapNotNull { RoutineResolver.resolve(it, all, errors) }
            .filter { RoutineMerger.HourRange(it.startHour, it.endHour).contains(hour) }
    }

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
        val active    = getActiveResolvedRoutines()
        val strictest = active.minByOrNull { it.alertThresholdMinutes } ?: return null
        return strictest.copy(
            excludedApps         = active.flatMap { it.excludedApps }.toSet() + getExcludedApps(),
            onOpenPromptPackages = active.flatMap { it.onOpenPromptPackages }.toSet()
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

    suspend fun addIntention(text: String) {
        val updated = intentionListFlow.first().toMutableList()
            .also { it.add(IntentionItem(text = text)) }
        updateIntentionList(updated)
    }

    suspend fun removeIntention(id: String) {
        updateIntentionList(intentionListFlow.first().filter { it.id != id })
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

    // ─── Helpers ──────────────────────────────────────────────────────────────

    private inline fun <reified T> String.deserializeList(): List<T> =
        runCatching { Json.decodeFromString<List<T>>(this) }.getOrDefault(emptyList())

    private fun Flow<Preferences>.catchIOException(): Flow<Preferences> =
        catch { if (it is IOException) emit(emptyPreferences()) else throw it }
}