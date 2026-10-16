package com.example.goodintentions

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.goodintentions.tracking.TrackingStarter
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
 * On Samsung the update broadcast is sometimes not delivered (e.g. when the app is
 * restarted to reopen its screen), so GoodIntentionsApplication also starts tracking
 * on every process start; see TrackingStarter.
 *
 * Starting a specialUse foreground service from BOOT_COMPLETED is allowed on
 * Android 15+ (unlike dataSync, which is blocked there).
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                TrackingStarter.startIfReady(context, intent.action ?: "broadcast")
            } finally {
                pending.finish()
            }
        }
    }
}
