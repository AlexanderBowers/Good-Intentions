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
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.billing.BillingManager
import com.example.goodintentions.context.HomeLocationManager
import com.example.goodintentions.databinding.ActivitySettingsBinding
import com.example.goodintentions.tracking.UsageTrackingService
import com.example.goodintentions.ui.excluded.ExcludedAppsActivity
import com.example.goodintentions.utils.PermissionManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val configRepository get() = (application as GoodIntentionsApplication).configRepository
    private lateinit var billingManager: BillingManager
    private val homeLocationManager by lazy { HomeLocationManager(this) }
    private val permissionManager by lazy { PermissionManager(this) }
    private var backgroundRequestStartedAt = 0L

    private val foregroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.any { it }) setHomeHere()
        else Toast.makeText(this, R.string.home_need_location_toast, Toast.LENGTH_LONG).show()
    }

    private val backgroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        // If Android answered instantly, it refused without showing anything (the user
        // denied before), so send them to the app's permission page instead.
        val answeredInstantly = SystemClock.elapsedRealtime() - backgroundRequestStartedAt < 500
        if (!granted && answeredInstantly) openAppPermissionSettings()
        else if (!granted) Toast.makeText(this, R.string.home_background_still_missing_toast, Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            homeLocationManager.registerGeofence()
            refreshHomeStatus()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            enableBackgroundService()
        } else {
            binding.switchBackground.isChecked = false
            Toast.makeText(this, "Notification permission required for background tracking", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.settings_title)

        billingManager = BillingManager(applicationContext, lifecycleScope, configRepository)

        applyWindowInsets()
        setupUI()
        setupHomeDetection()
        observeProStatus()
        observeBillingState()
    }

    override fun onResume() {
        super.onResume()
        val overlay = permissionManager.hasOverlayPermission()
        binding.btnOverlayPermission.setText(if (overlay) R.string.settings_overlay_granted else R.string.settings_overlay)
        binding.btnOverlayPermission.isEnabled = !overlay
        val usage = permissionManager.hasUsageStatsPermission()
        binding.btnGrantUsageAccess.setText(if (usage) R.string.settings_usage_granted else R.string.settings_grant)
        binding.btnGrantUsageAccess.isEnabled = !usage
        // The user may have changed location access in system settings.
        lifecycleScope.launch {
            if (configRepository.getHomeLocation() != null) homeLocationManager.registerGeofence()
            refreshHomeStatus()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        billingManager.destroy()
    }

    private fun setupUI() {
        lifecycleScope.launch {
            val isPro = configRepository.isProVersion()
            val runInBg = configRepository.isRunInBackground()

            binding.switchBackground.isChecked = runInBg
            binding.switchBackground.isEnabled = isPro
            binding.btnManageExclusions.isEnabled = isPro
            updateProButton(isPro)
        }

        binding.switchBackground.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) requestNotificationPermissionIfNeeded() else disableBackgroundService()
        }

        binding.btnManageExclusions.setOnClickListener {
            startActivity(Intent(this, ExcludedAppsActivity::class.java))
        }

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
                Toast.makeText(this@SettingsActivity, "Checking for previous purchase…", Toast.LENGTH_SHORT).show()
            }
        }

        binding.tvPrivacyPolicy.setOnClickListener { showPrivacyPolicyDialog() }
    }

    // ─── Home detection ───────────────────────────────────────────────────────

    private fun setupHomeDetection() {
        binding.btnSetHome.setOnClickListener {
            if (permissionManager.hasLocationPermission()) {
                setHomeHere()
            } else {
                foregroundLocationLauncher.launch(arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ))
            }
        }
        binding.btnAllowAllTheTime.setOnClickListener { showBackgroundLocationRationale() }
        binding.btnClearHome.setOnClickListener {
            lifecycleScope.launch {
                homeLocationManager.clearHome()
                refreshHomeStatus()
            }
        }
    }

    private fun setHomeHere() {
        binding.btnSetHome.isEnabled = false
        binding.tvHomeStatus.setText(R.string.home_status_locating)
        lifecycleScope.launch {
            val result = homeLocationManager.setHomeToCurrentLocation()
            binding.btnSetHome.isEnabled = true
            when (result) {
                is HomeLocationManager.SetHomeResult.Saved -> {
                    Toast.makeText(this@SettingsActivity, R.string.home_saved_toast, Toast.LENGTH_SHORT).show()
                    if (!result.geofenceActive) showBackgroundLocationRationale()
                }
                HomeLocationManager.SetHomeResult.NoLocationPermission ->
                    Toast.makeText(this@SettingsActivity, R.string.home_need_location_toast, Toast.LENGTH_LONG).show()
                HomeLocationManager.SetHomeResult.LocationUnavailable ->
                    Toast.makeText(this@SettingsActivity, R.string.home_location_unavailable_toast, Toast.LENGTH_LONG).show()
            }
            refreshHomeStatus()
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

    private suspend fun refreshHomeStatus() {
        val home       = configRepository.getHomeLocation()
        val background = homeLocationManager.hasBackgroundPermission()
        val atHome     = configRepository.isAtHome()

        binding.tvHomeStatus.setText(when {
            home == null -> R.string.home_status_not_set
            !background  -> R.string.home_status_needs_background
            atHome       -> R.string.home_status_at_home
            else         -> R.string.home_status_away
        })
        binding.btnSetHome.setText(if (home == null) R.string.settings_home_set else R.string.settings_home_reset)
        binding.btnClearHome.visibility       = if (home != null) View.VISIBLE else View.GONE
        binding.btnAllowAllTheTime.visibility = if (home != null && !background) View.VISIBLE else View.GONE
    }

    private fun observeProStatus() {
        lifecycleScope.launch {
            billingManager.proStatus.collectLatest { isPro ->
                updateProButton(isPro)
                binding.switchBackground.isEnabled = isPro
                binding.btnManageExclusions.isEnabled = isPro
                if (!isPro) {
                    binding.switchBackground.isChecked = false
                    disableBackgroundService()
                }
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

    private fun updateProButton(isPro: Boolean) {
        if (isPro) {
            binding.btnUpgradePro.text = getString(R.string.settings_pro_active)
            binding.btnUpgradePro.isEnabled = false
            binding.btnRestorePurchase.isEnabled = false
        } else {
            val price = billingManager.getFormattedPrice()
            binding.btnUpgradePro.text = if (price != null) "Upgrade to Pro — $price"
                                         else getString(R.string.settings_upgrade_default)
            binding.btnUpgradePro.isEnabled = true
            binding.btnRestorePurchase.isEnabled = true
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            when {
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                        == PackageManager.PERMISSION_GRANTED -> enableBackgroundService()
                else -> notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            enableBackgroundService()
        }
    }

    private fun enableBackgroundService() {
        lifecycleScope.launch { configRepository.setRunInBackground(true) }
        startForegroundService(Intent(this, UsageTrackingService::class.java))
        Toast.makeText(this, "Background tracking enabled", Toast.LENGTH_SHORT).show()
    }

    private fun disableBackgroundService() {
        lifecycleScope.launch { configRepository.setRunInBackground(false) }
        stopService(Intent(this, UsageTrackingService::class.java))
    }

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.root.setPadding(0, bars.top, 0, 0)
            binding.scrollViewSettings.setPadding(0, 0, 0, bars.bottom)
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
