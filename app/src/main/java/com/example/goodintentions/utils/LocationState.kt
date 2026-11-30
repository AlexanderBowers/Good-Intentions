package com.example.goodintentions.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * File: app/src/main/java/com/example/goodintentions/utils/LocationState.kt
 *
 * Whether the phone's location is switched on. With it off, geofences can't report
 * arriving or leaving, so places keep their last known state; screens that talk about
 * places say so and offer [openSettings].
 */
object LocationState {

    fun isOn(context: Context): Boolean =
        context.getSystemService(LocationManager::class.java)
            ?.let { LocationManagerCompat.isLocationEnabled(it) } ?: false

    /** Android's location settings, where the user can switch location on. */
    fun openSettings(context: Context) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
    }

    /**
     * Calls [onChange] whenever location is switched on or off while [owner] is
     * started (e.g. from the quick settings panel, which doesn't pause the screen).
     */
    fun watch(context: Context, owner: LifecycleOwner, onChange: () -> Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = onChange()
        }
        owner.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(o: LifecycleOwner) {
                ContextCompat.registerReceiver(
                    context, receiver, IntentFilter(LocationManager.MODE_CHANGED_ACTION),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
            }
            override fun onStop(o: LifecycleOwner) {
                runCatching { context.unregisterReceiver(receiver) }
            }
        })
    }
}
