package com.example.goodintentions.tracking

import android.content.Context
import android.util.Log
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.utils.PermissionManager

/**
 * File: app/src/main/java/com/example/goodintentions/tracking/TrackingStarter.kt
 *
 * The one place that decides whether tracking should be running and starts it.
 * Called on every process start (GoodIntentionsApplication), after boot/update
 * (BootReceiver) and when the main screen opens, so a missed broadcast can't leave
 * check-ins off. Starting an already-running service is harmless.
 */
object TrackingStarter {
    private const val TAG = "TrackingStarter"

    /** Starts tracking when setup is complete and check-ins aren't paused. Returns true if started. */
    suspend fun startIfReady(context: Context, reason: String): Boolean {
        val app = context.applicationContext as GoodIntentionsApplication
        val ready = app.configRepository.isOnboardingComplete() &&
                    !app.configRepository.areCheckInsPaused() &&
                    PermissionManager(context).hasUsageStatsPermission()
        if (!ready) {
            Log.d(TAG, "Not starting tracking ($reason): setup incomplete or paused")
            return false
        }
        return try {
            UsageTrackingService.start(context)
            Log.d(TAG, "Tracking started ($reason)")
            true
        } catch (e: Exception) {
            // Android refuses background starts in some states (e.g. a process woken
            // for an unrelated reason); the next app open or boot starts it instead.
            Log.w(TAG, "Couldn't start tracking ($reason): ${e.javaClass.simpleName}")
            false
        }
    }

    /** Starts tracking from a screen only if it isn't already running (avoids restarting the loop on every screen). */
    suspend fun ensureRunning(context: Context) {
        if (UsageTrackingService.isRunning) return
        startIfReady(context, "screen opened")
    }
}
