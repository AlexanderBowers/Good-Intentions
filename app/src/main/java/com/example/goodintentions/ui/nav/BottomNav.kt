package com.example.goodintentions.ui.nav

import android.app.Activity
import android.content.Intent
import androidx.annotation.IdRes
import com.example.goodintentions.R
import com.example.goodintentions.ui.main.MainActivity
import com.example.goodintentions.ui.routines.RoutineListActivity
import com.example.goodintentions.ui.settings.SettingsActivity
import com.example.goodintentions.ui.stats.StatsActivity
import com.google.android.material.bottomnavigation.BottomNavigationView

/**
 * File: app/src/main/java/com/example/goodintentions/ui/nav/BottomNav.kt
 *
 * Focus · Routines · Insights · Settings. Each tab stays its own activity; this
 * keeps the back stack at most [Focus, other tab], so Back from any tab returns
 * to Focus and Back from Focus leaves the app. Switching tabs has no animation.
 */
object BottomNav {

    fun attach(activity: Activity, nav: BottomNavigationView, @IdRes selected: Int) {
        nav.selectedItemId = selected
        nav.setOnItemReselectedListener { }
        nav.setOnItemSelectedListener { item ->
            if (item.itemId != selected) go(activity, item.itemId, selected)
            false // the screen we open shows its own selection
        }
    }

    private fun go(from: Activity, @IdRes target: Int, @IdRes current: Int) {
        val intent = when (target) {
            R.id.nav_focus    -> Intent(from, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            R.id.nav_routines -> Intent(from, RoutineListActivity::class.java)
            R.id.nav_insights -> Intent(from, StatsActivity::class.java)
            R.id.nav_settings -> Intent(from, SettingsActivity::class.java)
            else -> return
        }
        if (target != R.id.nav_focus) intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        from.startActivity(intent)
        noAnimation(from, opening = true)
        if (current != R.id.nav_focus) {
            from.finish()
            noAnimation(from, opening = false)
        }
    }

    /** Still the simplest way to switch tabs without a slide (works on every version). */
    @Suppress("DEPRECATION", "UNUSED_PARAMETER")
    private fun noAnimation(activity: Activity, opening: Boolean) = activity.overridePendingTransition(0, 0)
}
