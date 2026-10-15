package com.example.goodintentions.context

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.goodintentions.GoodIntentionsApplication
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * File: app/src/main/java/com/example/goodintentions/context/GeofenceBroadcastReceiver.kt
 *
 * Records whether the user is inside the home geofence. UsageTrackingService
 * reads the flag on every tick, so no service start/stop is needed here
 * (starting a foreground service from the background is heavily restricted).
 */
class GeofenceBroadcastReceiver : BroadcastReceiver() {

    companion object { private const val TAG = "GeofenceReceiver" }

    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) {
            val error = GeofenceStatusCodes.getStatusCodeString(event.errorCode)
            Log.e(TAG, "Geofence error: $error")
            HomeEventLog.add(context, "Geofence error: $error")
            return
        }

        val atHome = when (event.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> true
            Geofence.GEOFENCE_TRANSITION_EXIT  -> false
            else -> return
        }

        val config  = (context.applicationContext as GoodIntentionsApplication).configRepository
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                config.setAtHome(atHome)
                val msg = if (atHome) "ENTER home: check-ins resume" else "EXIT home: check-ins paused"
                Log.d(TAG, msg)
                HomeEventLog.add(context, msg)
            } finally {
                pending.finish()
            }
        }
    }
}
