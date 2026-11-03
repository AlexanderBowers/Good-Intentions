package com.example.goodintentions.appfunctions

import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionSerializable
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.domain.IntentionBatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * File: app/src/main/java/com/example/goodintentions/appfunctions/BaseIntentionAppFunctionService.kt
 *
 * What Gemini (or any assistant using Android app functions) can do in Good Intentions:
 * add tasks to the user's list. "Hey Google, add dishes, walking the dogs, and returning
 * a package to my intentions" arrives as one [addIntentions] call with three titles.
 *
 * KSP generates the concrete IntentionAppFunctionService and
 * assets/intention_app_function_service.xml from this class; both are declared in
 * AndroidManifest.xml. The KDoc below is what the assistant reads, so it's written for it.
 * Android 16+ only; older phones never bind the service.
 */
@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "IntentionAppFunctionService",
    appFunctionXmlFileName = "intention_app_function_service",
)
abstract class BaseIntentionAppFunctionService : AppFunctionService() {

    private val configRepository by lazy {
        (applicationContext as GoodIntentionsApplication).configRepository
    }

    /**
     * Adds one or more tasks to the end of the user's intentions list (their to-do list in
     * Good Intentions). Use this when the user asks to add something to their intentions,
     * tasks, or list. When the user names several tasks in one request, pass each one as a
     * separate title in a single call. Tasks already on the list are not added again.
     *
     * @param titles The tasks to add, one per item. Write each as a short action the user
     *   means to do, keeping their words, for example "Wash the dishes", "Walk the dogs",
     *   "Return the package". Don't combine several tasks into one title.
     * @return Which tasks were added and which were already on the list.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun addIntentions(titles: List<String>): AddedIntentions = withContext(Dispatchers.IO) {
        if (titles.none { IntentionBatch.clean(it).isNotEmpty() }) {
            throw AppFunctionInvalidArgumentException("Give at least one task to add.")
        }
        val before = configRepository.intentionListFlow.first()
        val added = configRepository.addIntentions(titles)
        AddedIntentions(
            added = added.map { it.text },
            alreadyOnList = IntentionBatch.alreadyOnList(before, titles),
        )
    }
}

/** The result of adding tasks to the intentions list. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class AddedIntentions(
    /** The tasks that were added, in order, as saved. */
    val added: List<String>,
    /** Tasks that were skipped because they were already on the list. */
    val alreadyOnList: List<String>,
)
