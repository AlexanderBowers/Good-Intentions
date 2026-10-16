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
 * While the keyboard is open, the bottom inset is the keyboard's height instead.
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
        // With edge-to-edge, adjustResize no longer shrinks the window for the
        // keyboard, so lift the content above it ourselves (keyboard height already
        // includes the navigation bar).
        val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
        view.setPadding(
            baseLeft   + bars.left,
            baseTop    + bars.top,
            baseRight  + bars.right,
            baseBottom + maxOf(bars.bottom, ime.bottom)
        )
        insets
    }
    ViewCompat.requestApplyInsets(this)
}
