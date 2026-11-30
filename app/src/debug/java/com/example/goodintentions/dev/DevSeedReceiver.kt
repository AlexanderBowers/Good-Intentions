package com.example.goodintentions.dev

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.config.IntentionItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * File: app/src/debug/java/com/example/goodintentions/dev/DevSeedReceiver.kt
 *
 * Debug-only. Adds (or refreshes) DevRoutines and puts the Critical Count intention
 * at the top of the list. Existing routines and intentions are kept. Trigger with:
 *   adb shell am broadcast -n com.cloudydaygames.goodintentions.debug/com.example.goodintentions.dev.DevSeedReceiver
 */
class DevSeedReceiver : BroadcastReceiver() {

    companion object { private const val TAG = "DevSeed" }

    override fun onReceive(context: Context, intent: Intent) {
        val config  = (context.applicationContext as GoodIntentionsApplication).configRepository
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val seedIds  = DevRoutines.all.map { it.id }.toSet()
                val routines = config.routineListFlow.first().filterNot { it.id in seedIds } + DevRoutines.all
                config.updateRoutineList(routines)

                val intentions = config.intentionListFlow.first()
                    .filterNot { it.text == DevRoutines.CRITICAL_COUNT_INTENTION }
                config.updateIntentionList(listOf(IntentionItem(text = DevRoutines.CRITICAL_COUNT_INTENTION)) + intentions)

                Log.d(TAG, "Seeded. Routines now: ${routines.joinToString { "${it.name}(${it.id})" }}")
                Log.d(TAG, "Active right now: ${config.getActiveResolvedRoutines().joinToString { it.name }}")
            } finally {
                pending.finish()
            }
        }
    }
}
