package com.example.goodintentions.data

import android.content.Context
import android.util.Log
import java.io.File

/**
 * File: app/src/main/java/com/example/goodintentions/data/LegacyStorageMigration.kt
 *
 * One-time rename of storage files created under the old "ADHD Assistant" names,
 * so existing installs keep their routines, intentions, settings and history.
 * Must run before anything opens DataStore or Room (first thing in
 * GoodIntentionsApplication.onCreate). Each rename only happens when the old file
 * exists and the new one does not, so it is safe to call on every start.
 */
object LegacyStorageMigration {

    private const val TAG = "LegacyStorageMigration"

    const val DATASTORE_NAME = "settings"
    const val DATABASE_NAME  = "good_intentions_db"

    private const val OLD_DATASTORE_NAME = "adhd_settings_v2"
    private const val OLD_DATABASE_NAME  = "adhd_assistant_db"

    fun run(context: Context) {
        // DataStore: files/datastore/<name>.preferences_pb
        val dataStoreDir = File(context.filesDir, "datastore")
        rename(
            File(dataStoreDir, "$OLD_DATASTORE_NAME.preferences_pb"),
            File(dataStoreDir, "$DATASTORE_NAME.preferences_pb")
        )

        // Room / SQLite: the database plus its WAL and shared-memory side files
        val oldDb = context.getDatabasePath(OLD_DATABASE_NAME)
        val newDb = context.getDatabasePath(DATABASE_NAME)
        if (oldDb.exists() && !newDb.exists()) {
            listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
                rename(File(oldDb.path + suffix), File(newDb.path + suffix))
            }
        }
    }

    private fun rename(from: File, to: File) {
        if (!from.exists() || to.exists()) return
        val ok = from.renameTo(to)
        Log.i(TAG, "Renamed ${from.name} -> ${to.name}: $ok")
    }
}
