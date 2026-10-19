package com.example.goodintentions.ui.places

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.goodintentions.R
import com.example.goodintentions.config.Place
import com.example.goodintentions.context.PlaceManager
import com.example.goodintentions.databinding.DialogAddPlaceBinding
import com.example.goodintentions.utils.PermissionManager
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/**
 * File: app/src/main/java/com/example/goodintentions/ui/places/PlaceDialogs.kt
 *
 * The dialogs for saving where you are as a place, used by Settings and the
 * routine editor so both behave the same.
 */
object PlaceDialogs {

    private val EMOJIS = listOf("🏠", "🏢", "🥋", "🏋️", "📚", "☕", "🌳", "📍")

    /** Asks for a name and icon, then saves the current location. [onSaved] gets the new place. */
    fun addPlaceHere(activity: AppCompatActivity, suggestedName: String = "", onSaved: (Place) -> Unit) {
        val permissions = PermissionManager(activity)
        if (!permissions.hasLocationPermission()) {
            permissions.requestLocationPermission(activity)
            Toast.makeText(activity, R.string.places_need_location, Toast.LENGTH_LONG).show()
            return
        }
        val view = DialogAddPlaceBinding.inflate(activity.layoutInflater)
        view.etPlaceName.setText(suggestedName)
        var emoji = EMOJIS.last()
        EMOJIS.forEach { e ->
            view.chipGroupPlaceEmoji.addView(Chip(activity).apply {
                text = e; isCheckable = true; isChecked = e == emoji
                setOnCheckedChangeListener { _, checked -> if (checked) emoji = e }
            })
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.places_add_title)
            .setView(view.root)
            .setPositiveButton(R.string.places_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = view.etPlaceName.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) { view.tilPlaceName.error = activity.getString(R.string.places_name_required); return@setOnClickListener }
                dialog.dismiss()
                activity.lifecycleScope.launch {
                    when (val r = PlaceManager(activity).addPlaceHere(name, emoji)) {
                        is PlaceManager.SaveResult.Saved -> {
                            Toast.makeText(activity, activity.getString(R.string.places_saved, r.place.label), Toast.LENGTH_SHORT).show()
                            onSaved(r.place)
                            if (!r.geofenceActive) explainBackgroundLocation(activity)
                        }
                        PlaceManager.SaveResult.NoLocationPermission ->
                            Toast.makeText(activity, R.string.places_need_location, Toast.LENGTH_LONG).show()
                        PlaceManager.SaveResult.LocationUnavailable ->
                            Toast.makeText(activity, R.string.home_location_unavailable_toast, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        dialog.show()
    }

    /**
     * Places only notice arrivals and departures with location "Allow all the time".
     * Android only grants that from the app's permission page, so explain and go there.
     */
    fun explainBackgroundLocation(activity: AppCompatActivity) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.home_background_rationale_title)
            .setMessage(R.string.home_background_rationale_body)
            .setPositiveButton(R.string.home_background_rationale_continue) { _, _ ->
                activity.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null))
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
