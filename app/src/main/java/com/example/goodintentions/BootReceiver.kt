package com.example.goodintentions

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.example.goodintentions.tracking.UsageTrackingService
import com.example.goodintentions.utils.PermissionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * File: app/src/main/java/com/example/goodintentions/BootReceiver.kt
 *
 * After a reboot or an app update, nothing is running: restart tracking (if set up).
 * The home geofence is re-registered by GoodIntentionsApplication.onCreate, which
 * always runs first when this receiver starts the process.
 *
 * Known gap: on Samsung, the update broadcast very occasionally loses a race with
 * the package manager ("start not valid") and tracking stays off until the app is
 * opened. Seen once in five updates during testing.
 *
 * Starting a specialUse foreground service from BOOT_COMPLETED is allowed on
 * Android 15+ (unlike dataSync, which is blocked there).
 */
class BootReceiver : BroadcastReceiver() {

    companion object { private const val TAG = "BootReceiver" }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        val app     = context.applicationContext as GoodIntentionsApplication
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val ready = app.configRepository.isOnboardingComplete() &&
                            !app.configRepository.areCheckInsPaused() &&
                            PermissionManager(context).hasUsageStatsPermission()
                if (ready) {
                    val service = Intent(context, UsageTrackingService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(service)
                    else context.startService(service)
                    Log.d(TAG, "Tracking restarted after ${intent.action}")
                } else {
                    Log.d(TAG, "Not restarting tracking: onboarding or usage access missing")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Restart after ${intent.action} failed", e)
            } finally {
                pending.finish()
            }
        }
    }
}
