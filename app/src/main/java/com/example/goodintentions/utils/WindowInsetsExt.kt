package com.example.goodintentions.utils

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * File: app/src/main/java/com/example/goodintentions/utils/WindowInsetsExt.kt
 *
 * targetSdk 35+ forces edge-to-edge, so content draws under the status bar and
 * the navigation bar unless the layout pads itself. Call this on an activity's
 * root view right after setContentView(). The view's original XML padding is
 * kept, and the system bar / display cutout insets are added on top of it.
 */
fun View.applySystemBarPadding() {
    val baseLeft   = paddingLeft
    val baseTop    = paddingTop
    val baseRight  = paddingRight
    val baseBottom = paddingBottom

    ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        view.setPadding(
            baseLeft   + bars.left,
            baseTop    + bars.top,
            baseRight  + bars.right,
            baseBottom + bars.bottom
        )
        insets
    }
    ViewCompat.requestApplyInsets(this)
}
