package com.example.goodintentions.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.goodintentions.BuildConfig
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.ui.theme.themeColor
import com.example.goodintentions.billing.BillingManager
import com.example.goodintentions.context.PlaceManager
import com.example.goodintentions.ui.places.PlaceDialogs
import androidx.core.net.toUri
import com.example.goodintentions.databinding.ActivitySettingsBinding
import com.example.goodintentions.tracking.UsageTrackingService
import com.example.goodintentions.ui.excluded.ExcludedAppsActivity
import com.example.goodintentions.utils.PermissionManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.example.goodintentions.config.Backup
import com.example.goodintentions.ui.routines.RoutineIcons
import com.example.goodintentions.domain.HydrationSchedule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val configRepository get() = (application as GoodIntentionsApplication).configRepository
    private lateinit var billingManager: BillingManager
    private val placeManager by lazy { PlaceManager(this) }

    private val exportBackup = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> if (uri != null) lifecycleScope.launch { writeBackup(uri) } }

    private val importBackup = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) lifecycleScope.launch { readBackup(uri) } }
    private val permissionManager by lazy { PermissionManager(this) }
    private var backgroundRequestStartedAt = 0L
    private var lastKnownBackgroundPermission: Boolean? = null

    private val backgroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        // If Android answered instantly, it refused without showing anything (the user
        // denied before), so send them to the app's permission page instead.
        val answeredInstantly = SystemClock.elapsedRealtime() - backgroundRequestStartedAt < 500
        if (!granted && answeredInstantly) openAppPermissionSettings()
        else if (!granted) Toast.makeText(this, R.string.home_background_still_missing_toast, Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            placeManager.registerGeofences()
            refreshPlaces()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        com.example.goodintentions.ui.nav.BottomNav.attach(this, binding.navBar.bottomNav, R.id.nav_settings)
        AppearancePicker(this, binding.toggleMode, binding.layoutPalettes, binding.layoutFonts).bind()

        billingManager = BillingManager(applicationContext, lifecycleScope, configRepository)

        applyWindowInsets()
        setupUI()
        setupPlaces()
        setupWater()
        setupBackup()
        observeProStatus()
        observeBillingState()
    }

    private var watchingLocation = false

    override fun onResume() {
        if (!watchingLocation) {
            watchingLocation = true
            com.example.goodintentions.utils.LocationState.watch(this, this) { lifecycleScope.launch { refreshPlaces() } }
        }
        super.onResume()
        showPermission(binding.btnOverlayPermission, permissionManager.hasOverlayPermission())
        showPermission(binding.btnGrantUsageAccess, permissionManager.hasUsageStatsPermission())
        showPermission(binding.btnNotifications, permissionManager.hasNotificationPermission())
        lifecycleScope.launch {
            // Only re-register when coming back from system settings could have changed
            // something (background access just granted); otherwise just refresh the status.
            val background = placeManager.hasBackgroundPermission()
            if (background && lastKnownBackgroundPermission == false && configRepository.getPlaces().isNotEmpty()) {
                placeManager.registerGeofences()
            }
            lastKnownBackgroundPermission = background
            refreshPlaces()
        }
    }

    /**
     * Android 13+: ask; if Android won't show the prompt any more (denied before),
     * open the app's notification settings instead.
     */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < 33) return
        notificationRequestStartedAt = SystemClock.elapsedRealtime()
        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    private var notificationRequestStartedAt = 0L
    private val notificationLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val answeredInstantly = SystemClock.elapsedRealtime() - notificationRequestStartedAt < 500
        if (!granted && answeredInstantly) {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        showPermission(binding.btnNotifications, permissionManager.hasNotificationPermission())
    }

    /** "Granted ✓" as a quiet confirmation, or "Grant" as the action. */
    private fun showPermission(button: com.google.android.material.button.MaterialButton, granted: Boolean) {
        button.setText(if (granted) R.string.settings_perm_granted else R.string.settings_perm_grant)
        styleAsStatus(button, granted)
        button.alpha = 1f
    }

    /** Each permission button's own colors, to restore when it turns back into an action. */
    private val actionLooks = HashMap<com.google.android.material.button.MaterialButton,
        Pair<android.content.res.ColorStateList?, android.content.res.ColorStateList?>>()

    /**
     * A status ("Granted ✓", "Not needed") reads as plain text, not a button, so only
     * the things that still need doing ("Grant") look tappable.
     */
    private fun styleAsStatus(button: com.google.android.material.button.MaterialButton, isStatus: Boolean) {
        val look = actionLooks.getOrPut(button) { button.backgroundTintList to button.textColors }
        if (isStatus) {
            button.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
            button.setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            button.rippleColor = null
        } else {
            button.backgroundTintList = look.first
            look.second?.let { button.setTextColor(it) }
            button.rippleColor = android.content.res.ColorStateList.valueOf(
                themeColor(android.R.attr.colorControlHighlight))
        }
        button.isClickable = !isStatus
        button.isFocusable = !isStatus
    }

    override fun onDestroy() {
        super.onDestroy()
        billingManager.destroy()
    }

    private fun setupUI() {
        lifecycleScope.launch {
            val isPro = configRepository.isProVersion()
            binding.switchCheckIns.isChecked = !configRepository.areCheckInsPaused()
            binding.btnManageExclusions.isEnabled = isPro
            updateProButton(isPro)
            refreshAppsDetail(isPro)
        }

        binding.switchCheckIns.setOnCheckedChangeListener { button, isChecked ->
            if (!button.isPressed) return@setOnCheckedChangeListener // ignore programmatic changes
            lifecycleScope.launch {
                configRepository.setCheckInsPaused(!isChecked)
                if (isChecked) {
                    UsageTrackingService.start(this@SettingsActivity)
                } else {
                    stopService(Intent(this@SettingsActivity, UsageTrackingService::class.java))
                }
            }
        }

        binding.btnManageExclusions.setOnClickListener {
            startActivity(Intent(this, ExcludedAppsActivity::class.java))
        }
        binding.cardApps.setOnClickListener { if (binding.btnManageExclusions.isEnabled) binding.btnManageExclusions.performClick() }
        binding.btnBackgroundLocation.setOnClickListener { showBackgroundLocationRationale() }
        binding.btnNotifications.setOnClickListener { askForNotifications() }
        binding.btnAddQuickAddTile.setOnClickListener {
            com.example.goodintentions.ui.intentions.QuickAddTileService.requestAdd(
                this, com.example.goodintentions.ui.intentions.QuickAddTileService.toast(this)
            )
        }
        binding.cardQuickAdd.setOnClickListener { binding.btnAddQuickAddTile.performClick() }

        binding.btnOverlayPermission.setOnClickListener {
            permissionManager.requestOverlayPermission(this)
        }

        binding.btnGrantUsageAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }

        binding.btnUpgradePro.setOnClickListener {
            lifecycleScope.launch { billingManager.launchProPurchase(this@SettingsActivity) }
        }

        binding.btnRestorePurchase.setOnClickListener {
            lifecycleScope.launch {
                billingManager.restorePurchases()
                Toast.makeText(this@SettingsActivity, R.string.settings_restore_checking, Toast.LENGTH_SHORT).show()
            }
        }

        binding.tvPrivacyPolicy.setOnClickListener { showPrivacyPolicyDialog() }
    }

    // ─── Places ───────────────────────────────────────────────────────────────

    // ─── Water reminders ──────────────────────────────────────────────────────

    private var waterSettings = HydrationSchedule.Settings()

    private fun setupWater() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                configRepository.hydrationFlow.collect { state ->
                    waterSettings = state.settings
                    val s = state.settings
                    binding.switchWater.isChecked = s.enabled
                    binding.layoutWaterOptions.visibility = if (s.enabled) View.VISIBLE else View.GONE
                    binding.btnWaterInterval.text = getString(R.string.settings_water_every, s.intervalMinutes)
                    binding.btnWaterHours.text = hoursLabel(s.startHour, s.endHour)
                    val today = state.countOn(HydrationSchedule.dayKey(System.currentTimeMillis()))
                    binding.tvWaterDetail.text = if (!s.enabled) getString(R.string.settings_water_desc)
                        else resources.getQuantityString(R.plurals.settings_water_today, today, today)
                }
            }
        }

        binding.switchWater.setOnCheckedChangeListener { button, isChecked ->
            if (!button.isPressed) return@setOnCheckedChangeListener // ignore programmatic changes
            lifecycleScope.launch { configRepository.setHydrationSettings(waterSettings.copy(enabled = isChecked)) }
            // A reminder is a notification: ask now, while the reason is obvious
            if (isChecked && !permissionManager.hasNotificationPermission()) askForNotifications()
        }

        binding.btnWaterInterval.setOnClickListener {
            val options = HydrationSchedule.INTERVAL_OPTIONS
            val labels = options.map { getString(R.string.settings_water_every, it) }.toTypedArray()
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.settings_water_interval_title)
                .setSingleChoiceItems(labels, options.indexOf(waterSettings.intervalMinutes)) { dialog, which ->
                    lifecycleScope.launch {
                        configRepository.setHydrationSettings(waterSettings.copy(intervalMinutes = options[which]))
                    }
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        binding.btnWaterHours.setOnClickListener {
            val options = HydrationSchedule.HOURS_OPTIONS
            val labels = options.map { (start, end) -> hoursLabel(start, end) }.toTypedArray()
            val current = options.indexOf(waterSettings.startHour to waterSettings.endHour)
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.settings_water_hours_title)
                .setSingleChoiceItems(labels, current) { dialog, which ->
                    val (start, end) = options[which]
                    lifecycleScope.launch {
                        configRepository.setHydrationSettings(waterSettings.copy(startHour = start, endHour = end))
                    }
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    /**
     * "8 AM – 10 PM" (or "08 – 22" with 24-hour time), or "All day". Hours only, so it
     * fits on one line in the half-width button.
     */
    private fun hoursLabel(start: Int, end: Int): String {
        if (start == end) return getString(R.string.settings_water_all_day)
        val locale = resources.configuration.locales[0]
        val skeleton = if (android.text.format.DateFormat.is24HourFormat(this)) "HH" else "ha"
        val format = java.text.SimpleDateFormat(
            android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale)
        fun at(hour: Int) = format.format(java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, hour); set(java.util.Calendar.MINUTE, 0)
        }.time)
        return getString(R.string.settings_water_hours, at(start), at(end))
    }

    // ─── Backup ───────────────────────────────────────────────────────────────

    private fun setupBackup() {
        binding.btnBackupExport.setOnClickListener {
            val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
            exportBackup.launch("good-intentions-backup-$date.json")
        }
        // Some file pickers label .json as text or octet-stream
        binding.btnBackupImport.setOnClickListener {
            importBackup.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        }
    }

    private suspend fun writeBackup(uri: android.net.Uri) {
        val ok = runCatching {
            val text = Backup.encode(configRepository.exportBackup())
            withContext(Dispatchers.IO) {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            }
        }.isSuccess
        Toast.makeText(this, if (ok) R.string.backup_saved else R.string.backup_failed, Toast.LENGTH_SHORT).show()
    }

    private suspend fun readBackup(uri: android.net.Uri) {
        val text = runCatching {
            withContext(Dispatchers.IO) {
                contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
            }
        }.getOrNull()
        val backup = text?.let { Backup.decode(it) }
        if (backup == null) {
            Toast.makeText(this, R.string.backup_invalid, Toast.LENGTH_LONG).show()
            return
        }
        val date = android.text.format.DateFormat.getMediumDateFormat(this).format(java.util.Date(backup.exportedAtMs))
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.backup_confirm_title)
            .setMessage(getString(R.string.backup_confirm_body,
                backup.routines.size, backup.places.size, backup.intentions.size, date))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.backup_confirm_ok) { _, _ -> lifecycleScope.launch { restore(backup) } }
            .show()
    }

    private suspend fun restore(backup: Backup) {
        // Routine pictures are files on the old phone: fall back to the emoji when missing
        val routines = withContext(Dispatchers.IO) {
            backup.routines.map { r ->
                if (r.iconImage != null && RoutineIcons.load(applicationContext, r.iconImage) == null) r.copy(iconImage = null) else r
            }
        }
        configRepository.restoreBackup(backup.copy(routines = routines))
        placeManager.registerGeofences()
        refreshPlaces()
        Toast.makeText(this, R.string.backup_restored, Toast.LENGTH_SHORT).show()
    }

    private fun setupPlaces() {
        binding.btnAddPlace.setOnClickListener {
            PlaceDialogs.addPlaceHere(this) { lifecycleScope.launch { refreshPlaces() } }
        }
        binding.btnAddPlaceMap.setOnClickListener {
            drawPlace.launch(com.example.goodintentions.ui.places.PlaceMapActivity.newIntent(this))
        }
        binding.btnAllowAllTheTime.setOnClickListener { showBackgroundLocationRationale() }
    }

    /** Back from drawing or editing a place on the map. */
    private val drawPlace = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val map = com.example.goodintentions.ui.places.PlaceMapActivity
        if (map.placeIdFrom(result.resultCode, result.data) == null) return@registerForActivityResult
        lifecycleScope.launch { refreshPlaces() }
        if (map.needsBackground(result.data)) PlaceDialogs.explainBackgroundLocation(this)
    }

    /** One row per place ("You're here" / "Away", used by N routines) plus a ⋮ menu. */
    private suspend fun refreshPlaces() {
        val places  = configRepository.getPlaces()
        val inside  = configRepository.getPlacesInside()
        val routines = configRepository.routineListFlow.first()
        val background = placeManager.hasBackgroundPermission()

        binding.layoutPlaces.removeAllViews()
        places.forEach { place ->
            val row = com.example.goodintentions.databinding.ItemPlaceBinding.inflate(layoutInflater, binding.layoutPlaces, false)
            row.tvPlaceName.text = place.label
            val used = routines.count { it.placeId == place.id }
            row.tvPlaceDetail.text = listOf(
                getString(if (place.id in inside) R.string.places_here else R.string.places_away),
                getString(R.string.places_radius, place.radiusMeters.toInt()),
                resources.getQuantityString(R.plurals.places_used_by, used, used)
            ).joinToString(" · ")
            row.btnPlaceMenu.setOnClickListener { v -> showPlaceMenu(v, place) }
            binding.layoutPlaces.addView(row.root)
        }

        val locationOff = !com.example.goodintentions.utils.LocationState.isOn(this)
        binding.tvPlacesStatus.visibility = when {
            places.isEmpty() -> { binding.tvPlacesStatus.setText(R.string.places_none); View.VISIBLE }
            locationOff      -> { binding.tvPlacesStatus.setText(R.string.places_location_off); View.VISIBLE }
            !background      -> { binding.tvPlacesStatus.setText(R.string.places_need_background); View.VISIBLE }
            else             -> View.GONE
        }
        // One button for whichever fix comes first: location on, then "Allow all the time"
        if (places.isNotEmpty() && locationOff) {
            binding.btnAllowAllTheTime.setText(R.string.location_turn_on)
            binding.btnAllowAllTheTime.setOnClickListener { com.example.goodintentions.utils.LocationState.openSettings(this) }
        } else {
            binding.btnAllowAllTheTime.setText(R.string.settings_home_allow_always)
            binding.btnAllowAllTheTime.setOnClickListener { showBackgroundLocationRationale() }
        }
        binding.btnAllowAllTheTime.visibility = if (places.isNotEmpty() && (locationOff || !background)) View.VISIBLE else View.GONE
        // Permission health row: only needed once there are places
        binding.btnBackgroundLocation.setText(when {
            background        -> R.string.settings_perm_granted
            places.isEmpty()  -> R.string.settings_perm_not_needed
            else              -> R.string.settings_perm_allow_always
        })
        styleAsStatus(binding.btnBackgroundLocation, background || places.isEmpty())
    }

    private fun showPlaceMenu(anchor: View, place: com.example.goodintentions.config.Place) {
        val menu = android.widget.PopupMenu(this, anchor)
        menu.menu.add(0, 3, 0, R.string.places_edit_map)
        menu.menu.add(0, 4, 1, R.string.places_open_in_maps)
        menu.menu.add(0, 1, 2, R.string.places_move_here)
        menu.menu.add(0, 2, 3, R.string.places_delete)
        menu.setOnMenuItemClickListener { item ->
            if (item.itemId == 3) {
                drawPlace.launch(com.example.goodintentions.ui.places.PlaceMapActivity.editIntent(this, place.id))
                return@setOnMenuItemClickListener true
            }
            if (item.itemId == 4) {
                openInMaps(place)
                return@setOnMenuItemClickListener true
            }
            lifecycleScope.launch {
                when (item.itemId) {
                    1 -> when (val r = placeManager.moveToHere(place)) {
                        is PlaceManager.SaveResult.Saved ->
                            Toast.makeText(this@SettingsActivity, getString(R.string.places_saved, place.label), Toast.LENGTH_SHORT).show()
                        PlaceManager.SaveResult.NoLocationPermission ->
                            permissionManager.requestLocationPermission(this@SettingsActivity)
                        PlaceManager.SaveResult.LocationUnavailable ->
                            Toast.makeText(this@SettingsActivity, R.string.home_location_unavailable_toast, Toast.LENGTH_LONG).show()
                    }
                    2 -> MaterialAlertDialogBuilder(this@SettingsActivity)
                        .setTitle(getString(R.string.places_delete_title, place.label))
                        .setMessage(R.string.places_delete_body)
                        .setPositiveButton(R.string.places_delete) { _, _ ->
                            lifecycleScope.launch { placeManager.deletePlace(place); refreshPlaces() }
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                refreshPlaces()
            }
            true
        }
        menu.show()
    }

    /** Shows the place in the user's own map app (whichever handles geo: links). */
    private fun openInMaps(place: com.example.goodintentions.config.Place) {
        val uri = "geo:${place.latitude},${place.longitude}?q=${place.latitude},${place.longitude}(${android.net.Uri.encode(place.name)})"
            .toUri()
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, R.string.places_no_map_app, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showBackgroundLocationRationale() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.home_background_rationale_title)
            .setMessage(R.string.home_background_rationale_body)
            .setPositiveButton(R.string.home_background_rationale_continue) { _, _ -> requestBackgroundLocation() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun requestBackgroundLocation() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        backgroundRequestStartedAt = SystemClock.elapsedRealtime()
        backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    }

    private fun openAppPermissionSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)))
    }

    private fun observeProStatus() {
        lifecycleScope.launch {
            billingManager.proStatus.collectLatest { isPro ->
                updateProButton(isPro)
                binding.btnManageExclusions.isEnabled = isPro
                refreshAppsDetail(isPro)
            }
        }
    }

    private fun observeBillingState() {
        lifecycleScope.launch {
            billingManager.billingState.collectLatest { state ->
                when (state) {
                    is BillingManager.BillingState.PurchaseSuccess ->
                        Toast.makeText(this@SettingsActivity, getString(R.string.pro_success), Toast.LENGTH_LONG).show()
                    is BillingManager.BillingState.PurchaseError ->
                        Toast.makeText(this@SettingsActivity, getString(R.string.pro_failed), Toast.LENGTH_SHORT).show()
                    is BillingManager.BillingState.AlreadyOwned ->
                        Toast.makeText(this@SettingsActivity, getString(R.string.pro_restored), Toast.LENGTH_SHORT).show()
                    is BillingManager.BillingState.PurchaseCancelled -> Unit
                    else -> Unit
                }
            }
        }
    }

    /** "5 allowed everywhere · Pro" style summary under Allowed & on-open apps. */
    private fun refreshAppsDetail(isPro: Boolean) {
        lifecycleScope.launch {
            binding.tvAppsDetail.text = if (!isPro) getString(R.string.settings_apps_pro)
            else resources.getQuantityString(R.plurals.settings_apps_allowed, configRepository.getExcludedApps().size,
                configRepository.getExcludedApps().size)
        }
    }

    private fun updateProButton(isPro: Boolean) {
        // Pro isn't for sale yet: no upgrade card at all
        binding.cardPro.visibility = if (BuildConfig.PRO_FOR_SALE) View.VISIBLE else View.GONE
        binding.tvProBadge.text = if (isPro) getString(R.string.settings_pro_unlocked_badge) else "$0.99"

        if (isPro) {
            binding.btnUpgradePro.text = getString(R.string.settings_pro_active)
            // Shown as a confirmation rather than a greyed-out button.
            binding.btnUpgradePro.isEnabled = true
            binding.btnUpgradePro.isClickable = false
            binding.btnRestorePurchase.visibility = View.GONE
        } else {
            val price = billingManager.getFormattedPrice()
            binding.btnUpgradePro.text = if (price != null) getString(R.string.settings_upgrade, price)
                                         else getString(R.string.settings_upgrade_default)
            binding.btnUpgradePro.isEnabled = true
            binding.btnUpgradePro.isClickable = true
            binding.btnRestorePurchase.visibility = View.VISIBLE
        }
    }

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.root.setPadding(bars.left, bars.top, bars.right, 0)
            insets
        }
    }

    private fun showPrivacyPolicyDialog() {
        val text = """
            Good Intentions Privacy Policy

            Your data never leaves your device.

            - We collect nothing. There is no server, no analytics, no tracking.
            - App usage data (which apps you open) is read locally by this app only and never transmitted.
            - Your intentions and settings are stored only in your phone's local storage.
            - We do not use ads. We do not sell data. We never will.
            - Location data (if you set up home detection) is only used to detect when you're home. Your home point is stored only on this phone and is never sent anywhere.

            If you have questions, email the developer directly.

            Last updated: 2024
        """.trimIndent()

        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.settings_privacy))
            .setMessage(text)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }
}
