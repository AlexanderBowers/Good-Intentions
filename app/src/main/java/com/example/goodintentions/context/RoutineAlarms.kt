package com.example.goodintentions.context

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.domain.RoutineTimeAutomation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * File: app/src/main/java/com/example/goodintentions/context/RoutineAlarms.kt
 *
 * Wakes the app when a routine's hours begin or end, for its notes automations. One alarm at a time: the next boundary. It is rescheduled whenever
 * routines change (see GoodIntentionsApplication) and after each alarm.
 * Uses a 5-minute window alarm, which needs no exact-alarm permission.
 */
object RoutineAlarms {

    private const val EXTRA_AT = "at_ms"
    private const val WINDOW_MS = 5 * 60_000L
    private const val STALE_MS = 2 * 60 * 60_000L

    suspend fun reschedule(context: Context, afterMs: Long = System.currentTimeMillis()) {
        val config = (context.applicationContext as GoodIntentionsApplication).configRepository
        val next = RoutineTimeAutomation.next(config.routineListFlow.first(), afterMs)
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pendingIntent(context, next?.atMs ?: 0L)
        if (next == null) am.cancel(pi)
        else am.setWindow(AlarmManager.RTC_WAKEUP, next.atMs, WINDOW_MS, pi)
    }

    private fun pendingIntent(context: Context, atMs: Long) = PendingIntent.getBroadcast(
        context, 7301,
        Intent(context, Receiver::class.java).putExtra(EXTRA_AT, atMs),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val atMs = intent.getLongExtra(EXTRA_AT, 0L)
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val config = (context.applicationContext as GoodIntentionsApplication).configRepository
                    // A long-delayed alarm (phone off) would show notes for a routine long over
                    if (atMs > 0 && System.currentTimeMillis() - atMs < STALE_MS) {
                        // Routines with a place only start/end by the clock while the user is there
                        val b = RoutineTimeAutomation.at(config.routineListFlow.first(), atMs, config.getPlacesInside())
                        b.starts.forEach { PlaceVisitHandler.showLastNotes(context, it) }
                        b.ends.forEach { PlaceVisitHandler.askForNotes(context, it) }
                    }
                    reschedule(context, maxOf(atMs, System.currentTimeMillis()))
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
