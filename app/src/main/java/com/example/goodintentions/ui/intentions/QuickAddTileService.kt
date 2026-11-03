package com.example.goodintentions.ui.intentions

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.annotation.StringRes
import com.example.goodintentions.R

/**
 * File: app/src/main/java/com/example/goodintentions/ui/intentions/QuickAddTileService.kt
 *
 * The "Add intention" Quick Settings tile: one tap opens [QuickAddActivity] listening
 * for tasks. On a locked phone it asks to unlock first, since the list is private.
 */
class QuickAddTileService : TileService() {

    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val intent = QuickAddActivity.voiceIntent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val open = {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
        if (isLocked) unlockAndRun { open() } else open()
    }

    companion object {
        /**
         * Asks Android to add the tile (13+: a system prompt), or explains how to add it
         * by hand on older versions. [onResult] gets the message to show.
         */
        fun requestAdd(context: Context, onResult: (Int) -> Unit) {
            if (Build.VERSION.SDK_INT < 33) {
                onResult(R.string.settings_quick_add_tile_manual)
                return
            }
            val statusBar = context.getSystemService(StatusBarManager::class.java)
            if (statusBar == null) {
                onResult(R.string.settings_quick_add_tile_manual)
                return
            }
            statusBar.requestAddTileService(
                ComponentName(context, QuickAddTileService::class.java),
                context.getString(R.string.quick_add_tile_label),
                Icon.createWithResource(context, R.drawable.ic_tile_add_intention),
                context.mainExecutor
            ) { result ->
                @StringRes val message = when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> R.string.settings_quick_add_tile_added
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> R.string.settings_quick_add_tile_already
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> 0 // the user said no; say nothing
                    else -> R.string.settings_quick_add_tile_manual
                }
                if (message != 0) onResult(message)
            }
        }

        /** Shows [message] as a toast; the usual [requestAdd] callback. */
        fun toast(context: Context): (Int) -> Unit = { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
}
