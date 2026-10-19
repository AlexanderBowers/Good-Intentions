package com.example.goodintentions.context

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.config.Routine
import com.example.goodintentions.data.AppDatabase
import com.example.goodintentions.domain.FormEntries
import com.example.goodintentions.domain.PlaceAutomation
import com.example.goodintentions.domain.RoutineTimeAutomation
import com.example.goodintentions.ui.notes.NotesActivity
import kotlinx.coroutines.flow.first

/**
 * File: app/src/main/java/com/example/goodintentions/context/PlaceVisitHandler.kt
 *
 * Notes notifications. For routines with a place, on arriving and leaving:
 *   - Records it (which places they're in, when the visit started).
 *   - Arriving: for each routine there with notes, shows last time's notes.
 *   - Leaving: asks to fill in this time's notes.
 *
 * Called by the geofence receiver, the debug menu (simulated visits), and
 * [RoutineAlarms] for routines without a place (their start and end times).
 */
object PlaceVisitHandler {

    private const val CHANNEL_ID = "routine_notes"

    suspend fun onTransition(context: Context, placeId: Long, inside: Boolean, simulated: Boolean = false) {
        val app    = context.applicationContext as GoodIntentionsApplication
        val config = app.configRepository
        val now    = System.currentTimeMillis()
        val place  = config.getPlaces().firstOrNull { it.id == placeId }
        val name   = place?.name ?: "place $placeId"

        val transition = config.recordPlaceTransition(placeId, inside, now)
        HomeEventLog.add(context, "${if (inside) "ENTER" else "EXIT"} $name${if (transition.changed) "" else " (no change)"}")
        if (!transition.changed && !simulated) return

        val routines = config.routineListFlow.first()
        if (inside) {
            PlaceAutomation.onArrive(routines, placeId, now).forEach { showLastNotes(context, it) }
        } else {
            PlaceAutomation.onLeave(routines, placeId, transition.enteredAtMs, now, ignoreMinStay = simulated)
                .forEach { askForNotes(context, it) }
        }
    }

    /** A manual routine switched on or off starts or ends it, if the user is at its place (or it has none). */
    suspend fun onManualToggle(context: Context, routineId: Long, on: Boolean) {
        val config = (context.applicationContext as GoodIntentionsApplication).configRepository
        val all = config.routineListFlow.first()
        val r = RoutineTimeAutomation.candidates(all).firstOrNull { it.id == routineId } ?: return
        val place = RoutineTimeAutomation.placeOf(r, all)
        if (place != null && place !in config.getPlacesInside()) return
        if (on && r.form?.showLastOnArrive == true) showLastNotes(context, r)
        if (!on && r.form?.askOnLeave == true) askForNotes(context, r)
    }

    /** Last time's notes as a notification (nothing if there are none yet). */
    suspend fun showLastNotes(context: Context, routine: Routine) {
        val last = AppDatabase.getDatabase(context).formEntryDao().latest(routine.id) ?: return
        val text = FormEntries.summary(last.data())
        if (text.isBlank()) return
        notifyArrive(context, routine, text)
        HomeEventLog.add(context, "Showed last notes for ${routine.name}")
    }

    /** A notification asking to fill in this time's notes. */
    fun askForNotes(context: Context, routine: Routine) {
        notifyLeave(context, routine)
        HomeEventLog.add(context, "Asked for notes for ${routine.name}")
    }

    private fun notifyArrive(context: Context, routine: Routine, summary: String) {
        val intent = NotesActivity.viewIntent(context, routine.id)
        post(
            context, notificationId(routine.id, arrive = true),
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.notes_arrive_title, routine.emoji, routine.name))
                .setContentText(summary.lineSequence().map { it.trim().removePrefix("• ") }.firstOrNull { !it.endsWith(":") } ?: summary)
                .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
                .setContentIntent(pending(context, intent, routine.id, 0))
                .addAction(0, context.getString(R.string.notes_action_open), pending(context, intent, routine.id, 0))
        )
    }

    private fun notifyLeave(context: Context, routine: Routine) {
        val intent = NotesActivity.logIntent(context, routine.id)
        // Last time's arrival card is no longer useful
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .cancel(notificationId(routine.id, arrive = true))
        post(
            context, notificationId(routine.id, arrive = false),
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.notes_leave_title, routine.emoji, routine.name))
                .setContentText(context.getString(R.string.notes_leave_text))
                .setContentIntent(pending(context, intent, routine.id, 1))
                .addAction(0, context.getString(R.string.notes_action_log), pending(context, intent, routine.id, 1))
        )
    }

    fun cancelLeaveNotification(context: Context, routineId: Long) {
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .cancel(notificationId(routineId, arrive = false))
    }

    private fun post(context: Context, id: Int, builder: NotificationCompat.Builder) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            HomeEventLog.add(context, "Notes notification skipped: notifications not allowed")
            return
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.notes_channel_name), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = context.getString(R.string.notes_channel_desc) }
            )
        }
        nm.notify(id, builder.setSmallIcon(R.drawable.ic_notification).setAutoCancel(true).build())
    }

    private fun pending(context: Context, intent: android.content.Intent, routineId: Long, kind: Int) =
        PendingIntent.getActivity(
            context, notificationId(routineId, kind == 0), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun notificationId(routineId: Long, arrive: Boolean): Int =
        20_000 + ((routineId xor (routineId ushr 32)).toInt() and 0x3FFFFFF) * 2 + if (arrive) 0 else 1
}
