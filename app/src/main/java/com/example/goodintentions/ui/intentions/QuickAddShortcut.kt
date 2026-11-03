package com.example.goodintentions.ui.intentions

import android.content.Context
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import com.example.goodintentions.R

/**
 * File: app/src/main/java/com/example/goodintentions/ui/intentions/QuickAddShortcut.kt
 *
 * "Add intentions" when the app icon is long-pressed: opens [QuickAddActivity]
 * listening for tasks. Published from code rather than res/xml/shortcuts.xml because
 * static shortcuts must name the package, and debug builds use a ".debug" one.
 */
object QuickAddShortcut {

    private const val ID = "quick_add"

    fun publish(context: Context) {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        val shortcut = ShortcutInfo.Builder(context, ID)
            .setShortLabel(context.getString(R.string.quick_add_shortcut_short))
            .setLongLabel(context.getString(R.string.quick_add_shortcut_long))
            .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_add_intention))
            .setIntent(QuickAddActivity.voiceIntent(context))
            .build()
        runCatching { manager.dynamicShortcuts = listOf(shortcut) }
    }
}
