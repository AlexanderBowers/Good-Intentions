package com.example.goodintentions.context

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * File: app/src/main/java/com/example/goodintentions/context/GeofenceBroadcastReceiver.kt
 *
 * Hands arrivals and departures to [PlaceVisitHandler], which records which places the
 * user is inside (UsageTrackingService reads that every tick, so no service start/stop
 * is needed here) and brings up routine notes.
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

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                placeIds.forEach { id ->
                    Log.d(TAG, "${if (inside) "ENTER" else "EXIT"} place $id")
                    PlaceVisitHandler.onTransition(context, id, inside)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
