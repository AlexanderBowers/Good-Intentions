package com.example.goodintentions

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.goodintentions.context.HomeLocationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * File: app/src/main/java/com/example/goodintentions/BootReceiver.kt
 *
 * Geofences do not survive a reboot, so the home geofence is re-registered here.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                HomeLocationManager(context).registerGeofence()
            } finally {
                pending.finish()
            }
        }
    }
}
