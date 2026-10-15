package com.example.goodintentions.domain

import com.example.goodintentions.config.ConfigRepository
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * File: app/src/main/java/com/example/goodintentions/domain/AdaptiveThresholdManager.kt
 *
 * "Learns your rhythm": after [CONSECUTIVE_THRESHOLD] check-ins in a row where the
 * user keeps going, offer to check in a little later for that routine. Accepting
 * raises the routine's threshold by [STEP_MINUTES]; "Not now" stays quiet for
 * [SNOOZE_DAYS] days. The streak rules live in [evaluate] (pure, unit tested).
 */
class AdaptiveThresholdManager(private val configRepository: ConfigRepository) {

    companion object {
        const val CONSECUTIVE_THRESHOLD = 5
        const val STEP_MINUTES = 2
        const val MAX_THRESHOLD_MINUTES = 30
        const val SNOOZE_DAYS = 7

        /**
         * One check-in response applied to a routine's streak.
         * Returns the new state and, when due, a suggestion to show.
         */
        fun evaluate(
            state: RoutineAdaptState,
            action: String,
            routineId: Long,
            routineName: String,
            currentThreshold: Int,
            nowMs: Long
        ): Pair<RoutineAdaptState, AdjustmentSuggestion?> {
            val continues = when (action) {
                "USEFUL", "IGNORED" -> state.consecutiveContinues + 1
                "MOVED", "SNOOZED"  -> 0
                else                -> state.consecutiveContinues
            }
            val newState = state.copy(consecutiveContinues = continues)

            val due = continues >= CONSECUTIVE_THRESHOLD &&
                      nowMs > (state.suggestionSnoozedUntilMs ?: 0L) &&
                      currentThreshold < MAX_THRESHOLD_MINUTES
            val suggestion = if (!due) null else AdjustmentSuggestion(
                routineId            = routineId,
                routineName          = routineName,
                currentMinutes       = currentThreshold,
                suggestedMinutes     = minOf(currentThreshold + STEP_MINUTES, MAX_THRESHOLD_MINUTES),
                consecutiveContinues = continues
            )
            return newState to suggestion
        }
    }

    data class AdjustmentSuggestion(
        val routineId: Long,
        val routineName: String,
        val currentMinutes: Int,
        val suggestedMinutes: Int,
        val consecutiveContinues: Int
    ) {
        fun title() = "Want to adjust your timing? 🤔"
        fun message() = "You've been continuing past your check-ins a lot lately — and that's totally okay. " +
                "Want to try checking in every $suggestedMinutes minutes instead of $currentMinutes? We can always change it back."
    }

    @Serializable
    private data class AdaptState(
        val routines: Map<Long, RoutineAdaptState> = emptyMap()
    )

    @Serializable
    data class RoutineAdaptState(
        val consecutiveContinues: Int = 0,
        val suggestionSnoozedUntilMs: Long? = null
    )

    private suspend fun loadState(): AdaptState {
        val json = configRepository.getAdaptiveThresholdStateJson()
        return if (json.isNullOrEmpty()) AdaptState()
        else runCatching { Json.decodeFromString<AdaptState>(json) }.getOrDefault(AdaptState())
    }

    private suspend fun saveState(state: AdaptState) {
        configRepository.setAdaptiveThresholdStateJson(Json.encodeToString(state))
    }

    suspend fun recordAction(action: String, routineId: Long, routineName: String, currentThreshold: Int): AdjustmentSuggestion? {
        val state = loadState()
        val (routineState, suggestion) = evaluate(
            state.routines[routineId] ?: RoutineAdaptState(),
            action, routineId, routineName, currentThreshold, System.currentTimeMillis()
        )
        saveState(state.copy(routines = state.routines + (routineId to routineState)))
        return suggestion
    }

    /** Raises the routine's threshold and resets its streak. */
    suspend fun acceptSuggestion(suggestion: AdjustmentSuggestion) {
        configRepository.routineListFlow.first()
            .firstOrNull { it.id == suggestion.routineId }
            ?.let { configRepository.saveRoutine(it.copy(alertThresholdMinutes = suggestion.suggestedMinutes)) }

        val state = loadState()
        saveState(state.copy(routines = state.routines + (suggestion.routineId to RoutineAdaptState())))
    }

    /** "Not now": no more suggestions for this routine for a week. */
    suspend fun dismissSuggestion(routineId: Long) {
        val state = loadState()
        val routineState = state.routines[routineId] ?: RoutineAdaptState()
        val snoozeUntil = System.currentTimeMillis() + (SNOOZE_DAYS * 24 * 60 * 60 * 1000L)
        saveState(state.copy(
            routines = state.routines + (routineId to routineState.copy(
                consecutiveContinues = 0, suggestionSnoozedUntilMs = snoozeUntil
            ))
        ))
    }
}
