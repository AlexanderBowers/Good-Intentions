package com.example.goodintentions.ui.theme

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import androidx.annotation.AttrRes
import androidx.annotation.FontRes
import androidx.annotation.StyleRes
import androidx.appcompat.app.AppCompatDelegate
import com.example.goodintentions.R
import com.google.android.material.color.MaterialColors
import java.util.WeakHashMap

/**
 * File: app/src/main/java/com/example/goodintentions/ui/theme/Appearance.kt
 *
 * Settings > Appearance: color palette, font pairing and light/dark. The choices
 * are theme overlays (res/values/palettes.xml, fonts_appearance.xml) applied to
 * every activity as it is created, so no screen needs to know about them.
 * Changing one recreates the open screens.
 *
 * Stored in plain SharedPreferences (not DataStore) because the overlay has to be
 * applied synchronously, before an activity inflates its layout.
 */
enum class Palette(val key: String, val label: String, val short: String, @StyleRes val style: Int) {
    EUCALYPTUS("eucalyptus", "Nordic Eucalyptus", "Eucalyptus", R.style.ThemeOverlay_GoodIntentions_Palette_Eucalyptus),
    KYOTO("kyoto", "Kyoto Moss", "Kyoto", R.style.ThemeOverlay_GoodIntentions_Palette_Kyoto),
    INDIGO("indigo", "Twilight Indigo", "Indigo", R.style.ThemeOverlay_GoodIntentions_Palette_Indigo),
    SIENNA("sienna", "Desert Sienna", "Sienna", R.style.ThemeOverlay_GoodIntentions_Palette_Sienna),
    ORIGINAL("original", "Original Teal", "Original", R.style.ThemeOverlay_GoodIntentions_Palette_Original);
}

enum class FontPairing(
    val key: String,
    val label: String,
    val detail: String,
    @StyleRes val style: Int,
    @FontRes val display: Int,
    @FontRes val body: Int
) {
    EDITORIAL("editorial", "Mindful Editorial", "Fraunces + DM Sans",
        R.style.ThemeOverlay_GoodIntentions_Font_Editorial, R.font.display_fraunces, R.font.dm_sans),
    MODERN("modern", "Clean Modern", "Plus Jakarta Sans + Inter",
        R.style.ThemeOverlay_GoodIntentions_Font_Modern, R.font.display_jakarta, R.font.inter),
    WARM("warm", "Warm", "Outfit + Plus Jakarta Sans",
        R.style.ThemeOverlay_GoodIntentions_Font_Warm, R.font.display_outfit, R.font.plus_jakarta),
    TACTILE("tactile", "Tactile", "Space Grotesk + Inter",
        R.style.ThemeOverlay_GoodIntentions_Font_Tactile, R.font.display_space_grotesk, R.font.inter),
    CLASSIC("classic", "Classic Rounded", "Nunito",
        R.style.ThemeOverlay_GoodIntentions_Font_Classic, R.font.display_nunito, R.font.nunito);
}

enum class ThemeMode(val key: String, val label: String, val nightMode: Int) {
    SYSTEM("system", "System", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    LIGHT("light", "Light", AppCompatDelegate.MODE_NIGHT_NO),
    DARK("dark", "Dark", AppCompatDelegate.MODE_NIGHT_YES);
}

object Appearance {

    private const val PREFS = "appearance"
    private const val KEY_PALETTE = "palette"
    private const val KEY_FONT = "font"
    private const val KEY_MODE = "mode"

    /** Bumped on every palette/font change; screens themed with an older one recreate. */
    private var version = 0
    private val appliedVersion = WeakHashMap<Activity, Int>()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun palette(context: Context): Palette =
        prefs(context).getString(KEY_PALETTE, null).let { k -> Palette.entries.firstOrNull { it.key == k } }
            ?: Palette.EUCALYPTUS

    fun font(context: Context): FontPairing =
        prefs(context).getString(KEY_FONT, null).let { k -> FontPairing.entries.firstOrNull { it.key == k } }
            ?: FontPairing.EDITORIAL

    fun mode(context: Context): ThemeMode =
        prefs(context).getString(KEY_MODE, null).let { k -> ThemeMode.entries.firstOrNull { it.key == k } }
            ?: ThemeMode.SYSTEM

    fun setPalette(activity: Activity, palette: Palette) {
        if (palette == palette(activity)) return
        prefs(activity).edit().putString(KEY_PALETTE, palette.key).apply()
        version++
        activity.recreate()
    }

    fun setFont(activity: Activity, font: FontPairing) {
        if (font == font(activity)) return
        prefs(activity).edit().putString(KEY_FONT, font.key).apply()
        version++
        activity.recreate()
    }

    /** AppCompat recreates every open screen itself when the night mode changes. */
    fun setMode(context: Context, mode: ThemeMode) {
        if (mode == mode(context)) return
        prefs(context).edit().putString(KEY_MODE, mode.key).apply()
        AppCompatDelegate.setDefaultNightMode(mode.nightMode)
    }

    /** Call once from Application.onCreate(). */
    fun install(app: Application) {
        AppCompatDelegate.setDefaultNightMode(mode(app).nightMode)
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            // Runs inside super.onCreate(), before the activity inflates its layout
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = applyTo(activity)
            override fun onActivityResumed(activity: Activity) {
                if (appliedVersion[activity] != version) activity.recreate()
            }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) { appliedVersion.remove(activity) }
        })
    }

    private fun applyTo(activity: Activity) {
        activity.theme.applyStyle(palette(activity).style, true)
        activity.theme.applyStyle(font(activity).style, true)
        appliedVersion[activity] = version
    }

    /** A context themed with [palette] (current light/dark), for drawing its swatches. */
    fun previewContext(context: Context, palette: Palette): Context =
        androidx.appcompat.view.ContextThemeWrapper(context, R.style.Theme_GoodIntentions).apply {
            theme.applyStyle(palette.style, true)
        }
}

/** Resolves a color theme attribute (palette-aware) for this context. */
fun Context.themeColor(@AttrRes attr: Int): Int = MaterialColors.getColor(this, attr, Color.MAGENTA)
