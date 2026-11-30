package com.example.goodintentions.context

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.config.Place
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
 * File: app/src/main/java/com/example/goodintentions/context/PlaceManager.kt
 *
 * Places for routines (Home, Work, Gym…):
 *   1. addPlaceHere() / moveToHere() save the current GPS fix as a place.
 *   2. registerGeofences() puts a circular geofence around every place.
 *   3. GeofenceBroadcastReceiver records which places the user is inside.
 *   4. A routine with a place only runs while the user is inside it.
 *
 * Geofences need ACCESS_BACKGROUND_LOCATION ("Allow all the time") on Android 10+.
 * Without it places are still saved; registerGeofences() returns false and the UI
 * asks for the permission. Geofences are wiped on reboot and some Play services
 * updates, so GoodIntentionsApplication re-registers them on every process start.
 */
class PlaceManager(context: Context) {

    companion object {
        private const val TAG = "PlaceManager"
        private const val ID_PREFIX = "place_"
        private const val LEGACY_HOME_ID = "home"

        fun geofenceId(placeId: Long) = "$ID_PREFIX$placeId"
        fun placeIdOf(geofenceId: String): Long? = geofenceId.removePrefix(ID_PREFIX).toLongOrNull()
            ?: if (geofenceId == LEGACY_HOME_ID) Place.HOME_ID else null
    }

    sealed class SaveResult {
        /** Saved. [geofenceActive] is false when "Allow all the time" is still missing. */
        data class Saved(val place: Place, val geofenceActive: Boolean) : SaveResult()
        object NoLocationPermission : SaveResult()
        object LocationUnavailable : SaveResult()
    }

    private val appContext     = context.applicationContext
    private val config get()   = (appContext as GoodIntentionsApplication).configRepository
    private val permissions    = PermissionManager(appContext)
    private val fusedClient    = LocationServices.getFusedLocationProviderClient(appContext)
    private val geofenceClient = LocationServices.getGeofencingClient(appContext)

    // Geofence PendingIntents must be MUTABLE so Play services can attach the event.
    private val geofencePendingIntent: PendingIntent by lazy {
        PendingIntent.getBroadcast(
            appContext, 0,
            Intent(appContext, GeofenceBroadcastReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }

    fun hasBackgroundPermission(): Boolean = permissions.hasBackgroundLocationPermission()

    /** Saves the current location as a new place called [name]. */
    suspend fun addPlaceHere(name: String, emoji: String): SaveResult =
        saveHere { lat, lng -> Place(name = name, emoji = emoji, latitude = lat, longitude = lng) }

    /** Moves an existing place to the current location (e.g. it was saved slightly off). */
    suspend fun moveToHere(place: Place): SaveResult =
        saveHere { lat, lng -> place.copy(latitude = lat, longitude = lng) }

    /**
     * Saves a place drawn on the map (new or edited) and re-registers geofences.
     * Whether the user is inside comes from the geofence's initial trigger.
     * Returns true if geofences are active.
     */
    suspend fun savePlace(place: Place): Boolean {
        config.savePlace(place)
        HomeEventLog.add(appContext, "Place drawn on map: ${place.name} (${place.radiusMeters.toInt()} m)")
        return registerGeofences()
    }

    suspend fun deletePlace(place: Place) {
        runCatching { geofenceClient.removeGeofences(listOf(geofenceId(place.id))).awaitTask() }
        config.deletePlace(place.id)
        HomeEventLog.add(appContext, "Place removed: ${place.name}")
    }

    @SuppressLint("MissingPermission")
    private suspend fun saveHere(build: (Double, Double) -> Place): SaveResult {
        if (!permissions.hasLocationPermission()) return SaveResult.NoLocationPermission

        val location = try {
            val cts = CancellationTokenSource()
            fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token).awaitTask()
                ?: fusedClient.lastLocation.awaitTask()
        } catch (e: Exception) {
            Log.e(TAG, "Could not get current location", e)
            null
        } ?: return SaveResult.LocationUnavailable

        val place = build(location.latitude, location.longitude)
        config.savePlace(place)
        config.recordPlaceTransition(place.id, true, System.currentTimeMillis()) // the user is standing there right now
        HomeEventLog.add(appContext, "Place saved: ${place.name} (GPS accuracy ${location.accuracy.toInt()} m)")
        return SaveResult.Saved(place, geofenceActive = registerGeofences())
    }

    /**
     * Registers (or re-registers) a geofence for every place. Returns true if they are active.
     * Never throws: this runs on every process start, so an exception here would crash
     * the app each time it opens. Places Play services can't use are skipped (see
     * [Place.isValid]), and only the first [Place.MAX_GEOFENCES] are registered.
     */
    @SuppressLint("MissingPermission")
    suspend fun registerGeofences(): Boolean {
        val places = config.getPlaces()
        val usable = places.filter { it.isValid }.take(Place.MAX_GEOFENCES)
        if (usable.size < places.size) {
            Log.w(TAG, "Skipping ${places.size - usable.size} place(s) that can't have a geofence")
            HomeEventLog.add(appContext, "Geofences: skipped ${places.size - usable.size} unusable place(s)")
        }
        if (usable.isEmpty()) {
            runCatching { geofenceClient.removeGeofences(geofencePendingIntent).awaitTask() }
            return false
        }
        if (!permissions.hasBackgroundLocationPermission()) {
            Log.w(TAG, "Background location not granted; geofences not registered")
            HomeEventLog.add(appContext, "Geofences NOT registered: 'Allow all the time' location missing")
            return false
        }

        return try {
            val fences = usable.map { place ->
                Geofence.Builder()
                    .setRequestId(geofenceId(place.id))
                    .setCircularRegion(place.latitude, place.longitude, place.radiusMeters)
                    .setExpirationDuration(Geofence.NEVER_EXPIRE)
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                    .build()
            }
            // INITIAL_TRIGGER_ENTER | EXIT: report the current side right away, so "inside"
            // is correct immediately (e.g. after a reboot somewhere else).
            val request = GeofencingRequest.Builder()
                .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER or GeofencingRequest.INITIAL_TRIGGER_EXIT)
                .addGeofences(fences)
                .build()
            geofenceClient.removeGeofences(geofencePendingIntent).awaitTask() // incl. the old "home" fence
            geofenceClient.addGeofences(request, geofencePendingIntent).awaitTask()
            HomeEventLog.add(appContext, "Geofences registered (${usable.size})")
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register geofences", e)
            HomeEventLog.add(appContext, "Geofence registration FAILED: ${e.message}")
            false
        }
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { cont.resume(it) }
        addOnFailureListener { cont.resumeWithException(it) }
        addOnCanceledListener { cont.cancel() }
    }
}
