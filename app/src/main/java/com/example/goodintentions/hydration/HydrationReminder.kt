package com.example.goodintentions.hydration

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.domain.HydrationSchedule
import com.example.goodintentions.ui.main.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * File: app/src/main/java/com/example/goodintentions/hydration/HydrationReminder.kt
 *
 * "Time for some water" reminders, separate from check-ins: they run during their own
 * active hours whether or not a routine is active or the phone is in use, and they are
 * a plain notification, never the full-screen check-in.
 *
 * One alarm at a time (the next reminder, see [HydrationSchedule]). It is rescheduled
 * whenever the hydration settings or log change (GoodIntentionsApplication collects
 * the flow, which also covers boot) and after each reminder. Uses a 5-minute window
 * alarm like RoutineAlarms, which needs no exact-alarm permission.
 *
 * The notification's "Drank some" and the widget's 💧 button both log a drink, which
 * pushes the next reminder back a full interval.
 */
object HydrationReminder {

    private const val TAG = "HydrationReminder"
    private const val CHANNEL_ID = "hydration"
    private const val NOTIFICATION_ID = 7402
    private const val ALARM_REQUEST = 7401
    private const val WINDOW_MS = 5 * 60_000L

    const val ACTION_DRANK  = "com.example.goodintentions.action.HYDRATION_DRANK"
    const val ACTION_SNOOZE = "com.example.goodintentions.action.HYDRATION_SNOOZE"

    private fun app(context: Context) = context.applicationContext as GoodIntentionsApplication

    suspend fun reschedule(context: Context, nowMs: Long = System.currentTimeMillis()) {
        val state = app(context).configRepository.hydrationFlow.first()
        val next = HydrationSchedule.next(state.settings, state.lastMs, nowMs, state.snoozedUntilMs)
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = alarmIntent(context)
        if (next == null) {
            am.cancel(pi)
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        } else {
            am.setWindow(AlarmManager.RTC_WAKEUP, next, WINDOW_MS, pi)
        }
    }

    /** Logs a drink (notification or widget) and clears the reminder. Returns today's count. */
    suspend fun drank(context: Context): Int {
        val count = app(context).configRepository.recordDrink()
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        return count
    }

    /** PendingIntent that logs a drink; used by the notification and the widget. */
    fun drankIntent(context: Context, requestCode: Int): PendingIntent = PendingIntent.getBroadcast(
        context, requestCode,
        Intent(context, ActionReceiver::class.java).setAction(ACTION_DRANK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun alarmIntent(context: Context) = PendingIntent.getBroadcast(
        context, ALARM_REQUEST,
        Intent(context, AlarmReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun show(context: Context, countToday: Int) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.hydration_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.hydration_channel_desc)
            }
        )
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return

        val open = PendingIntent.getActivity(
            context, 7403,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val snooze = PendingIntent.getBroadcast(
            context, 7404,
            Intent(context, ActionReceiver::class.java).setAction(ACTION_SNOOZE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val body = if (countToday == 0) context.getString(R.string.hydration_notif_body_none)
                   else context.resources.getQuantityString(R.plurals.hydration_notif_body, countToday, countToday)

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.hydration_notif_title))
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(0, context.getString(R.string.hydration_action_drank), drankIntent(context, 7405))
            .addAction(0, context.getString(R.string.hydration_action_snooze, HydrationSchedule.SNOOZE_MINUTES), snooze)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
            .onFailure { Log.w(TAG, "Couldn't show the water reminder", it) }
    }

    /** The reminder is due: show it (if still on and inside the active hours), then plan the next. */
    class AlarmReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val app = app(context)
            val pending = goAsync()
            app.appScope.launch {
                try {
                    val now = System.currentTimeMillis()
                    val config = app.configRepository
                    val state = config.hydrationFlow.first()
                    if (state.settings.enabled && HydrationSchedule.isActive(now, state.settings)) {
                        config.recordHydrationReminder(now)
                        show(context, state.countOn(HydrationSchedule.dayKey(now)))
                    }
                    reschedule(context, now)
                } finally {
                    pending.finish()
                }
            }
        }
    }

    /** "Drank some" (notification or widget) and "In 15 min". */
    class ActionReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val app = app(context)
            val pending = goAsync()
            app.appScope.launch {
                try {
                    when (intent.action) {
                        ACTION_DRANK -> drank(context)
                        ACTION_SNOOZE -> {
                            app.configRepository.snoozeHydration(
                                System.currentTimeMillis() + HydrationSchedule.SNOOZE_MINUTES * 60_000L)
                            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
                        }
                    }
                    // The app's hydration collector reschedules too; this covers a process that just started.
                    reschedule(context)
                    com.example.goodintentions.ui.widget.IntentionWidget.update(context)
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
