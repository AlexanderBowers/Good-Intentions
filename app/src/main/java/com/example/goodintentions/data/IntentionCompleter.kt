package com.example.goodintentions.data

import com.example.goodintentions.config.ConfigRepository
import com.example.goodintentions.config.IntentionItem
import kotlinx.coroutines.flow.first

/**
 * Marks a task done: records how many check-ins showed it (the behavior the app
 * tracks), then removes it from the list. Used by the check-in screen and the
 * task list so both count the same way. [undo] reverses both steps.
 */
class IntentionCompleter(
    private val config: ConfigRepository,
    private val db: AppDatabase
) {
    data class Undo(val previousList: List<IntentionItem>, val completionId: Long)

    suspend fun complete(item: IntentionItem, nowMs: Long = System.currentTimeMillis()): Undo {
        val before = config.intentionListFlow.first()
        val count  = db.activityEventDao().countCheckInsForIntention(item.id)
        val id = db.intentionCompletionDao().insert(
            IntentionCompletion(
                intentionId   = item.id,
                text          = item.text,
                createdAtMs   = item.createdAtMs,
                completedAtMs = nowMs,
                checkInCount  = count
            )
        )
        config.removeIntention(item.id)
        return Undo(before, id)
    }

    suspend fun undo(undo: Undo) {
        db.intentionCompletionDao().delete(undo.completionId)
        config.updateIntentionList(undo.previousList)
    }
}
