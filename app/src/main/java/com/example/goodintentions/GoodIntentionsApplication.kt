// ══════════════════════════════════════════════════════════════════════════════
// FILE: app/src/main/java/com/example/goodintentions/GoodIntentionsApplication.kt
// ══════════════════════════════════════════════════════════════════════════════

package com.example.goodintentions

import android.app.Application
import com.example.goodintentions.config.ConfigRepository
import com.example.goodintentions.context.PlaceManager
import com.example.goodintentions.data.AppDatabase
import com.example.goodintentions.data.LegacyStorageMigration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Application class. Handles one-time startup tasks:
 *   - Prune event log entries older than 90 days (keeps the DB lean)
 *   - Re-register the home geofence, if a home is set
 *
 * Everything else uses lazy initialisation — no heavy work in onCreate().
 *
 * [configRepository] is the process-wide singleton for DataStore access.
 * Activities and services must use this instance rather than constructing
 * ConfigRepository themselves, to avoid the "multiple DataStore instances"
 * IllegalStateException.
 */
class GoodIntentionsApplication : Application() {

    /** Single DataStore-backed repository for the lifetime of the process. */
    val configRepository: ConfigRepository by lazy { ConfigRepository(this) }

    /** Outlives activities: for work that must finish after a screen closes. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Palette, fonts and light/dark from Settings > Appearance, on every screen
        com.example.goodintentions.ui.theme.Appearance.install(this)
        // Before anything opens DataStore or Room: carry data over from the old file names.
        LegacyStorageMigration.run(this)
        pruneOldEvents()
        // Long-press the app icon → "Add intentions" (quick add by voice)
        appScope.launch { com.example.goodintentions.ui.intentions.QuickAddShortcut.publish(this@GoodIntentionsApplication) }
        // Geofences are cleared by reboots, Play services updates and location toggles;
        // re-registering on every process start is cheap and keeps place detection alive.
        // runCatching: an exception here would crash every launch.
        appScope.launch {
            runCatching { PlaceManager(this@GoodIntentionsApplication).registerGeofences() }
                .onFailure { android.util.Log.e("GoodIntentionsApp", "Geofence registration failed", it) }
        }
        // Notes automations for routines without a place run on their start/end times.
        // Rescheduled whenever routines change (and on every process start, e.g. after boot).
        appScope.launch {
            configRepository.routineListFlow.distinctUntilChanged().collect {
                runCatching { com.example.goodintentions.context.RoutineAlarms.reschedule(this@GoodIntentionsApplication) }
            }
        }
        // Home screen widget mirrors the task list, wherever it was changed from.
        appScope.launch {
            configRepository.intentionListFlow.distinctUntilChanged().collect {
                runCatching { com.example.goodintentions.ui.widget.IntentionWidget.update(this@GoodIntentionsApplication) }
            }
        }
        // Water reminders: reschedule when the settings or log change (and on every process
        // start, e.g. after boot, which clears alarms). The widget shows today's count.
        appScope.launch {
            configRepository.hydrationFlow.distinctUntilChanged().collect {
                runCatching { com.example.goodintentions.hydration.HydrationReminder.reschedule(this@GoodIntentionsApplication) }
                runCatching { com.example.goodintentions.ui.widget.IntentionWidget.update(this@GoodIntentionsApplication) }
            }
        }
        // Whatever woke the process (update, boot, reopening a screen), make sure tracking
        // is running. Update/boot broadcasts alone proved unreliable on Samsung.
        appScope.launch {
            com.example.goodintentions.tracking.TrackingStarter.startIfReady(this@GoodIntentionsApplication, "process start")
        }
        // Any screen coming to the front is a moment Android always allows the start,
        // so make sure tracking is on then too (covers a refused start above).
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: android.app.Activity) {
                appScope.launch {
                    com.example.goodintentions.tracking.TrackingStarter.ensureRunning(this@GoodIntentionsApplication)
                }
            }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) = Unit
            override fun onActivityStarted(a: android.app.Activity) = Unit
            override fun onActivityPaused(a: android.app.Activity) = Unit
            override fun onActivityStopped(a: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) = Unit
            override fun onActivityDestroyed(a: android.app.Activity) = Unit
        })
    }

    private fun pruneOldEvents() {
        appScope.launch {
            val ninetyDaysAgo = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(90)
            AppDatabase.getDatabase(this@GoodIntentionsApplication)
                .activityEventDao()
                .pruneOldEvents(ninetyDaysAgo)
        }
    }
}


// ══════════════════════════════════════════════════════════════════════════════
// FILE: app/proguard-rules.pro
// ══════════════════════════════════════════════════════════════════════════════

/*

# ── Kotlin serialization ─────────────────────────────────────────────────────
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.example.goodintentions.**$$serializer { *; }
-keepclassmembers class com.example.goodintentions.** {
    *** Companion;
}
-keepclasseswithmembers class com.example.goodintentions.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ── Room ─────────────────────────────────────────────────────────────────────
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# ── Billing ──────────────────────────────────────────────────────────────────
-keep class com.android.billingclient.** { *; }

# ── Data models (keep for Room + serialization) ───────────────────────────────
-keep class com.example.goodintentions.data.** { *; }
-keep class com.example.goodintentions.config.** { *; }
-keep class com.example.goodintentions.domain.TriggerClause { *; }
-keep class com.example.goodintentions.domain.TriggerClause$* { *; }

# ── General Android ───────────────────────────────────────────────────────────
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

*/