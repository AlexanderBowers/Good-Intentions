package com.example.goodintentions.context

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.utils.PermissionManager
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * File: app/src/main/java/com/example/goodintentions/context/HomeLocationManager.kt
 *
 * Home detection:
 *   1. setHomeToCurrentLocation() saves the current GPS fix as "home".
 *   2. registerGeofence() puts a circular geofence around it.
 *   3. GeofenceBroadcastReceiver flips ConfigRepository.isAtHome on ENTER / EXIT.
 *   4. UsageTrackingService skips check-ins while a home is set and the user is away.
 *
 * Geofences need ACCESS_BACKGROUND_LOCATION ("Allow all the time") on Android 10+.
 * Without it the home point is still saved; registerGeofence() returns false and
 * the UI asks for the permission. Geofences are wiped on reboot, so BootReceiver
 * and GoodIntentionsApplication call registerGeofence() again.
 */
class HomeLocationManager(context: Context) {

    companion object {
        private const val TAG = "HomeLocationManager"
        const val GEOFENCE_ID = "home"
        const val DEFAULT_RADIUS_METERS = 150f
    }

    sealed class SetHomeResult {
        /** Home saved. [geofenceActive] is false when "Allow all the time" is still missing. */
        data class Saved(val geofenceActive: Boolean) : SetHomeResult()
        object NoLocationPermission : SetHomeResult()
        object LocationUnavailable : SetHomeResult()
    }

    private val appContext     = context.applicationContext
    private val config get()   = (appContext as GoodIntentionsApplication).configRepository
    private val permissions    = PermissionManager(appContext)
    private val fusedClient    = LocationServices.getFusedLocationProviderClient(appContext)
    private val geofenceClient = LocationServices.getGeofencingClient(appContext)

    // Geofence PendingIntents must be MUTABLE so Play services can attach the event.
    private val geofencePendingIntent: PendingIntent by lazy {
        PendingIntent.getBroadcast(
            appContext,
            0,
            Intent(appContext, GeofenceBroadcastReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }

    fun hasBackgroundPermission(): Boolean = permissions.hasBackgroundLocationPermission()

    @SuppressLint("MissingPermission")
    suspend fun setHomeToCurrentLocation(): SetHomeResult {
        if (!permissions.hasLocationPermission()) return SetHomeResult.NoLocationPermission

        val location = try {
            val cts = CancellationTokenSource()
            fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token).awaitTask()
                ?: fusedClient.lastLocation.awaitTask()
        } catch (e: Exception) {
            Log.e(TAG, "Could not get current location", e)
            null
        } ?: return SetHomeResult.LocationUnavailable

        val home = HomeLocation(location.latitude, location.longitude, DEFAULT_RADIUS_METERS)
        config.setHomeLocation(home)
        config.setAtHome(true) // the user is standing at home right now
        Log.d(TAG, "Home saved (accuracy ${location.accuracy}m)")
        HomeEventLog.add(appContext, "Home saved (GPS accuracy ${location.accuracy.toInt()} m, radius ${home.radiusMeters.toInt()} m)")

        return SetHomeResult.Saved(geofenceActive = registerGeofence(home))
    }

    /** Registers (or re-registers) the home geofence. Returns true if it is active. */
    @SuppressLint("MissingPermission")
    suspend fun registerGeofence(home: HomeLocation? = null): Boolean {
        val target = home ?: config.getHomeLocation() ?: return false
        if (!permissions.hasBackgroundLocationPermission()) {
            Log.w(TAG, "Background location not granted; home geofence not registered")
            HomeEventLog.add(appContext, "Geofence NOT registered: 'Allow all the time' location missing")
            return false
        }

        val geofence = Geofence.Builder()
            .setRequestId(GEOFENCE_ID)
            .setCircularRegion(target.latitude, target.longitude, target.radiusMeters)
            .setExpirationDuration(Geofence.NEVER_EXPIRE)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
            .build()

        // INITIAL_TRIGGER_ENTER | EXIT: fire immediately with whichever side we are on,
        // so isAtHome is correct right after registering (e.g. after a reboot away from home).
        val request = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER or GeofencingRequest.INITIAL_TRIGGER_EXIT)
            .addGeofence(geofence)
            .build()

        return try {
            geofenceClient.removeGeofences(listOf(GEOFENCE_ID)).awaitTask()
            geofenceClient.addGeofences(request, geofencePendingIntent).awaitTask()
            Log.d(TAG, "Home geofence registered (${target.radiusMeters}m)")
            HomeEventLog.add(appContext, "Geofence registered")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register home geofence", e)
            HomeEventLog.add(appContext, "Geofence registration FAILED: ${e.message}")
            false
        }
    }

    suspend fun clearHome() {
        try {
            geofenceClient.removeGeofences(listOf(GEOFENCE_ID)).awaitTask()
        } catch (e: Exception) {
            Log.w(TAG, "removeGeofences failed", e)
        }
        config.clearHomeLocation()
        config.setAtHome(true)
        HomeEventLog.add(appContext, "Home cleared")
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { cont.resume(it) }
        addOnFailureListener { cont.resumeWithException(it) }
        addOnCanceledListener { cont.cancel() }
    }
}
