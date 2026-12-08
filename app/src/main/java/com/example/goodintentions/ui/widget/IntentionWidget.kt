package com.example.goodintentions.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.config.ConfigRepository
import com.example.goodintentions.config.IntentionItem
import com.example.goodintentions.domain.HydrationSchedule
import com.example.goodintentions.hydration.HydrationReminder
import com.example.goodintentions.data.AppDatabase
import com.example.goodintentions.data.IntentionCompleter
import com.example.goodintentions.ui.intentions.QuickAddActivity
import com.example.goodintentions.ui.main.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * File: app/src/main/java/com/example/goodintentions/ui/widget/IntentionWidget.kt
 *
 * Home screen widget: the top intention (what check-ins show), the next couple
 * after it, "✓ Done" to check off the top one (counted like the app does, through
 * [IntentionCompleter]) and "+ Add" for quick add. Tapping the text opens the app.
 *
 * Refreshed by [GoodIntentionsApplication] whenever the task list changes, so the
 * widget needs no periodic updates.
 */
class IntentionWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        runAsync(context) { update(it) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_DONE) {
            val id = intent.getStringExtra(EXTRA_INTENTION_ID) ?: return
            runAsync(context) { app ->
                val config = app.configRepository
                config.intentionListFlow.first().firstOrNull { it.id == id }?.let { item ->
                    IntentionCompleter(config, AppDatabase.getDatabase(app)).complete(item)
                }
                update(app) // the list flow refreshes it too; this covers a process that just started
            }
            return
        }
        super.onReceive(context, intent)
    }

    /** Keeps the broadcast alive until the work on the app scope finishes. */
    private fun runAsync(context: Context, work: suspend (GoodIntentionsApplication) -> Unit) {
        val app = context.applicationContext as GoodIntentionsApplication
        val pending = goAsync()
        app.appScope.launch {
            try { work(app) } finally { pending.finish() }
        }
    }

    companion object {
        private const val ACTION_DONE = "com.example.goodintentions.action.WIDGET_DONE"
        private const val EXTRA_INTENTION_ID = "intention_id"
        private const val NEXT_SHOWN = 2

        /** Redraws every placed widget from the current task list. */
        suspend fun update(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, IntentionWidget::class.java))
            if (ids.isEmpty()) return
            val app = context.applicationContext as GoodIntentionsApplication
            val items = app.configRepository.intentionListFlow.first()
            val water = app.configRepository.hydrationFlow.first()
            manager.updateAppWidget(ids, render(context, items, water))
        }

        private fun render(context: Context, items: List<IntentionItem>, water: ConfigRepository.HydrationState): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_intentions)
            val top = items.firstOrNull()

            // 💧 + today's count, while water reminders are on. Tapping logs a drink.
            if (water.settings.enabled) {
                val today = water.countOn(HydrationSchedule.dayKey(System.currentTimeMillis()))
                views.setTextViewText(R.id.widgetWater, context.getString(R.string.widget_water, today))
                views.setContentDescription(R.id.widgetWater,
                    context.resources.getQuantityString(R.plurals.widget_water_cd, today, today))
                views.setOnClickPendingIntent(R.id.widgetWater, HydrationReminder.drankIntent(context, 3))
                views.setViewVisibility(R.id.widgetWater, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widgetWater, View.GONE)
            }

            views.setTextViewText(R.id.widgetTop, top?.text ?: context.getString(R.string.widget_empty))

            val next = items.drop(1)
            if (next.isEmpty()) {
                views.setViewVisibility(R.id.widgetNext, View.GONE)
            } else {
                val shown = next.take(NEXT_SHOWN).joinToString("\n") { "· ${it.text}" }
                val more = next.size - NEXT_SHOWN
                val text = if (more > 0)
                    shown + "\n" + context.resources.getQuantityString(R.plurals.widget_more, more, more)
                else shown
                views.setTextViewText(R.id.widgetNext, text)
                views.setViewVisibility(R.id.widgetNext, View.VISIBLE)
            }

            val openApp = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widgetBody, openApp)

            // Typing, not voice: a widget tap usually means "let me jot this down"
            val add = PendingIntent.getActivity(
                context, 1,
                Intent(context, QuickAddActivity::class.java)
                    .setAction(QuickAddActivity.ACTION_QUICK_ADD)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widgetAdd, add)

            if (top == null) {
                views.setViewVisibility(R.id.widgetDone, View.GONE)
            } else {
                val done = PendingIntent.getBroadcast(
                    context, 2,
                    Intent(context, IntentionWidget::class.java)
                        .setAction(ACTION_DONE)
                        .putExtra(EXTRA_INTENTION_ID, top.id),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widgetDone, done)
                views.setViewVisibility(R.id.widgetDone, View.VISIBLE)
            }
            return views
        }
    }
}
