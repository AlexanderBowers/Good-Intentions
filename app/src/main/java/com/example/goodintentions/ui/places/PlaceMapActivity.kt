package com.example.goodintentions.ui.places

import com.example.goodintentions.ui.theme.themeColor

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.example.goodintentions.BuildConfig
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.config.Place
import com.example.goodintentions.context.PlaceManager
import com.example.goodintentions.databinding.ActivityPlaceMapBinding
import com.example.goodintentions.domain.GeoCircle
import com.example.goodintentions.utils.PermissionManager
import com.example.goodintentions.utils.applySystemBarPadding
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.Circle
import com.google.android.gms.maps.model.CircleOptions
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.material.chip.Chip
import kotlinx.coroutines.launch

/**
 * File: app/src/main/java/com/example/goodintentions/ui/places/PlaceMapActivity.kt
 *
 * Draw a place's perimeter on a Google map. The circle is always centered under the
 * pin, so dragging the map moves it; the slider sets its radius. Geofences are
 * circles, and Android can't reliably detect anything smaller than ~100 m, so that's
 * the minimum.
 *
 * Needs a Maps key (MAPS_API_KEY in local.properties, see README). Without one the
 * map is replaced by a "not set up" message and nothing can be saved here.
 *
 * Returns RESULT_OK with [EXTRA_PLACE_ID], and [EXTRA_NEEDS_BACKGROUND] when the
 * geofence couldn't be registered because "Allow all the time" location is missing.
 */
class PlaceMapActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PLACE_ID         = "place_id"
        const val EXTRA_NEEDS_BACKGROUND = "needs_background"
        private const val EXTRA_NAME     = "name"
        private const val MAP_STATE      = "map_state"

        const val MIN_RADIUS = 100f
        const val MAX_RADIUS = 1000f

        /** False when this build has no Google Maps key. */
        val isMapAvailable: Boolean get() = BuildConfig.MAPS_API_KEY.isNotBlank()

        fun newIntent(context: Context, suggestedName: String = "") =
            Intent(context, PlaceMapActivity::class.java).putExtra(EXTRA_NAME, suggestedName)

        fun editIntent(context: Context, placeId: Long) =
            Intent(context, PlaceMapActivity::class.java).putExtra(EXTRA_PLACE_ID, placeId)

        /** Place id from a result, or null if cancelled. */
        fun placeIdFrom(resultCode: Int, data: Intent?): Long? =
            if (resultCode == Activity.RESULT_OK) data?.getLongExtra(EXTRA_PLACE_ID, -1L)?.takeIf { it != -1L } else null

        fun needsBackground(data: Intent?) = data?.getBooleanExtra(EXTRA_NEEDS_BACKGROUND, false) == true
    }

    private lateinit var binding: ActivityPlaceMapBinding
    private val config get() = (application as GoodIntentionsApplication).configRepository

    private var existing: Place? = null
    private var emoji = PlaceDialogs.EMOJIS.last()
    private var radius = Place.DEFAULT_RADIUS_METERS

    private var map: GoogleMap? = null
    private var circle: Circle? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlaceMapBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        val placeId = intent.getLongExtra(EXTRA_PLACE_ID, -1L).takeIf { it != -1L }
        supportActionBar?.setTitle(if (placeId != null) R.string.place_map_title_edit else R.string.place_map_title_new)

        setupRadius()
        binding.fabMyLocation.setOnClickListener { goToMyLocation(animate = true) }
        binding.btnSavePlace.setOnClickListener { save() }
        binding.btnSavePlace.isEnabled = false   // until the map is ready

        if (!isMapAvailable) {
            binding.mapView.visibility = View.GONE
            binding.fabMyLocation.visibility = View.GONE
            binding.ivPin.visibility = View.GONE
            binding.tvMapUnavailable.visibility = View.VISIBLE
            lifecycleScope.launch { loadPlace(placeId) }
            return
        }

        binding.mapView.onCreate(savedInstanceState?.getBundle(MAP_STATE))
        binding.mapView.getMapAsync { m ->
            map = m
            m.uiSettings.apply {
                isRotateGesturesEnabled   = false
                isTiltGesturesEnabled     = false
                isMapToolbarEnabled       = false
                isMyLocationButtonEnabled = false   // our own button sits in the same corner
            }
            if (isNight()) m.setMapStyle(MapStyleOptions.loadRawResourceStyle(this, R.raw.map_style_night))
            showMyLocationDot(m)
            addCircle(m)
            m.setOnCameraMoveListener { updateCircle() }
            m.setOnCameraIdleListener { updateCircle() }
            lifecycleScope.launch { loadPlace(placeId) }
        }
    }

    private suspend fun loadPlace(placeId: Long?) {
        existing = placeId?.let { id -> config.getPlaces().firstOrNull { it.id == id } }
        val place = existing
        if (place != null) {
            binding.etPlaceName.setText(place.name)
            emoji  = place.emoji
            radius = snap(place.radiusMeters)
            binding.sliderRadius.value = radius
            showAt(LatLng(place.latitude, place.longitude), animate = false)
        } else {
            binding.etPlaceName.setText(intent.getStringExtra(EXTRA_NAME).orEmpty())
            binding.sliderRadius.value = snap(radius)
            map?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(39.5, -98.35), 3f)) // until we know where the user is
            goToMyLocation(animate = false)
        }
        setupEmojiChips()
        updateCircle()
        binding.btnSavePlace.isEnabled = map != null
    }

    // ─── Map ──────────────────────────────────────────────────────────────────

    private fun isNight() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    @SuppressLint("MissingPermission")
    private fun showMyLocationDot(m: GoogleMap) {
        if (PermissionManager(this).hasLocationPermission()) m.isMyLocationEnabled = true
    }

    private fun addCircle(m: GoogleMap) {
        val primary = this.themeColor(androidx.appcompat.R.attr.colorPrimary)
        val outline = if (isNight()) this.themeColor(com.google.android.material.R.attr.colorPrimaryContainer) else primary
        circle = m.addCircle(
            CircleOptions()
                .center(m.cameraPosition.target)
                .radius(radius.toDouble())
                .fillColor(ColorUtils.setAlphaComponent(primary, 56))
                .strokeColor(outline)
                .strokeWidth(3f * resources.displayMetrics.density)
        )
    }

    private fun center(): LatLng? = map?.cameraPosition?.target

    private fun updateCircle() {
        val c = center() ?: return
        circle?.center = c
        circle?.radius = radius.toDouble()
    }

    /** Centers on [point], zoomed so the circle fills about half the map. */
    private fun showAt(point: LatLng, animate: Boolean) {
        val m = map ?: return
        val ring = GeoCircle.points(GeoCircle.LatLng(point.latitude, point.longitude), radius * 2.0)
        val bounds = LatLngBounds.builder().apply { ring.forEach { include(LatLng(it.lat, it.lng)) } }.build()
        val w = binding.mapView.width
        val h = binding.mapView.height
        val update = if (w > 0 && h > 0) CameraUpdateFactory.newLatLngBounds(bounds, w, h, 0)
                     else CameraUpdateFactory.newLatLngZoom(point, 16f)
        if (animate) m.animateCamera(update, 600, null) else m.moveCamera(update)
        updateCircle()
    }

    @SuppressLint("MissingPermission")
    private fun goToMyLocation(animate: Boolean) {
        val permissions = PermissionManager(this)
        if (!permissions.hasLocationPermission()) {
            if (animate) {
                permissions.requestLocationPermission(this)
                Toast.makeText(this, R.string.places_need_location, Toast.LENGTH_LONG).show()
            }
            return
        }
        if (animate) Toast.makeText(this, R.string.place_map_locating, Toast.LENGTH_SHORT).show()
        val client = LocationServices.getFusedLocationProviderClient(this)
        client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, CancellationTokenSource().token)
            .addOnSuccessListener { loc ->
                if (loc != null) showAt(LatLng(loc.latitude, loc.longitude), animate)
                else client.lastLocation.addOnSuccessListener { last ->
                    last?.let { showAt(LatLng(it.latitude, it.longitude), animate) }
                }
            }
    }

    // ─── Size, name, icon ─────────────────────────────────────────────────────

    private fun snap(r: Float) = (Math.round(r / 10f) * 10f).coerceIn(MIN_RADIUS, MAX_RADIUS)

    private fun setupRadius() {
        binding.sliderRadius.valueFrom = MIN_RADIUS
        binding.sliderRadius.valueTo   = MAX_RADIUS
        binding.sliderRadius.value     = snap(radius)
        binding.sliderRadius.addOnChangeListener { _, value, _ ->
            radius = value
            binding.tvRadius.text = getString(R.string.place_map_radius, value.toInt())
            updateCircle()
        }
        binding.tvRadius.text = getString(R.string.place_map_radius, radius.toInt())
    }

    private fun setupEmojiChips() {
        val group = binding.chipGroupPlaceEmoji
        group.removeAllViews()
        (listOf(emoji) + PlaceDialogs.EMOJIS).distinct().forEach { e ->
            group.addView(Chip(this).apply {
                text = e; isCheckable = true; isChecked = e == emoji
                setOnCheckedChangeListener { _, checked -> if (checked) emoji = e }
            })
        }
    }

    // ─── Save ─────────────────────────────────────────────────────────────────

    private fun save() {
        val name = binding.etPlaceName.text?.toString()?.trim().orEmpty()
        if (name.isEmpty()) { binding.tilPlaceName.error = getString(R.string.places_name_required); return }
        binding.tilPlaceName.error = null
        val c = center() ?: return

        val place = (existing ?: Place(name = name, latitude = c.latitude, longitude = c.longitude)).copy(
            name = name, emoji = emoji, latitude = c.latitude, longitude = c.longitude, radiusMeters = radius
        )
        binding.btnSavePlace.isEnabled = false
        lifecycleScope.launch {
            val active = PlaceManager(this@PlaceMapActivity).savePlace(place)
            Toast.makeText(this@PlaceMapActivity, getString(R.string.places_saved, place.label), Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK, Intent()
                .putExtra(EXTRA_PLACE_ID, place.id)
                .putExtra(EXTRA_NEEDS_BACKGROUND, !active))
            finish()
        }
    }

    // ─── MapView lifecycle (only once it was created) ─────────────────────────

    override fun onStart()   { super.onStart(); if (isMapAvailable) binding.mapView.onStart() }
    override fun onResume()  { super.onResume(); if (isMapAvailable) binding.mapView.onResume() }
    override fun onPause()   { if (isMapAvailable) binding.mapView.onPause(); super.onPause() }
    override fun onStop()    { if (isMapAvailable) binding.mapView.onStop(); super.onStop() }
    override fun onDestroy() { if (isMapAvailable) binding.mapView.onDestroy(); super.onDestroy() }
    override fun onLowMemory() { super.onLowMemory(); if (isMapAvailable) binding.mapView.onLowMemory() }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (isMapAvailable) outState.putBundle(MAP_STATE, Bundle().also { binding.mapView.onSaveInstanceState(it) })
    }
    override fun onSupportNavigateUp(): Boolean { onBackPressedDispatcher.onBackPressed(); return true }
}
