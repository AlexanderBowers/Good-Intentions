package com.example.goodintentions.context

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * File: app/src/main/java/com/example/goodintentions/context/HomeEventLog.kt
 *
 * Small rolling log of home-detection events (geofence enter/exit, registration,
 * check-ins pausing/resuming) in the app's private storage, so a real-world test
 * like leaving the house can be checked afterwards. Never contains coordinates.
 *
 * Read on a debug build with:
 *   adb shell run-as com.cloudydaygames.goodintentions.debug cat files/home_events.log
 */
object HomeEventLog {

    private const val FILE_NAME = "home_events.log"
    private const val MAX_LINES = 300
    private val lock = Any()

    fun add(context: Context, message: String) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        synchronized(lock) {
            runCatching {
                val file  = File(context.applicationContext.filesDir, FILE_NAME)
                val lines = if (file.exists()) file.readLines() else emptyList()
                file.writeText((lines + "$stamp  $message").takeLast(MAX_LINES).joinToString("\n") + "\n")
            }
        }
    }

    fun read(context: Context): List<String> = synchronized(lock) {
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        if (file.exists()) file.readLines() else emptyList()
    }
}
