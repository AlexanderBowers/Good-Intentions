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
 * Records which places the user is inside. UsageTrackingService reads that on every
 * tick, so no service start/stop is needed here (starting a foreground service from
 * the background is heavily restricted).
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

        val inside = when (event.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> true
            Geofence.GEOFENCE_TRANSITION_EXIT  -> false
            else -> return
        }
        val placeIds = event.triggeringGeofences.orEmpty().mapNotNull { PlaceManager.placeIdOf(it.requestId) }
        if (placeIds.isEmpty()) return

        val config  = (context.applicationContext as GoodIntentionsApplication).configRepository
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val names = config.getPlaces().associate { it.id to it.name }
                placeIds.forEach { id ->
                    config.setInsidePlace(id, inside)
                    val msg = "${if (inside) "ENTER" else "EXIT"} ${names[id] ?: "place $id"}"
                    Log.d(TAG, msg)
                    HomeEventLog.add(context, msg)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
