package com.example.goodintentions.tracking

/**
 * File: app/src/main/java/com/example/goodintentions/tracking/ForegroundAppTracker.kt
 *
 * Works out which app is in the foreground from a stream of usage events.
 *
 * UsageStats.lastTimeUsed only changes when an app moves to or from the foreground,
 * so an app used continuously (a long video) looks idle after a few seconds. Folding
 * RESUMED / PAUSED events instead gives the true current app no matter how long it
 * has been open. Pure Kotlin so it can be unit tested; the service maps
 * UsageEvents.Event types onto [AppEvent].
 */
class ForegroundAppTracker {

    enum class AppEvent { RESUMED, PAUSED }

    /** Package currently in the foreground, or null if none is known. */
    var current: String? = null
        private set

    fun onEvent(event: AppEvent, packageName: String) {
        when (event) {
            AppEvent.RESUMED -> current = packageName
            // Only clear when the app that left is the one we think is in front;
            // a late PAUSED from the previous app must not wipe the new one.
            AppEvent.PAUSED  -> if (packageName == current) current = null
        }
    }

    /** Screen went off or the device locked: nothing is being used. */
    fun clear() { current = null }
}
