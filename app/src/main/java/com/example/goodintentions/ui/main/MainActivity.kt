package com.example.goodintentions.ui.main

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.BuildConfig
import com.example.goodintentions.R
import com.example.goodintentions.databinding.ActivityMainBinding
import com.example.goodintentions.tracking.UsageTrackingService
import com.example.goodintentions.ui.intentions.IntentionListActivity
import com.example.goodintentions.ui.onboarding.OnboardingActivity
import com.example.goodintentions.ui.routines.RoutineListActivity
import com.example.goodintentions.ui.settings.SettingsActivity
import com.example.goodintentions.ui.stats.StatsActivity
import com.example.goodintentions.utils.PermissionManager
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var permissionManager: PermissionManager
    private val configRepository get() = (application as GoodIntentionsApplication).configRepository

    companion object {
        private const val TAG = "GoodIntentions_Main"
        const val EXTRA_DEV_TICK = "dev_tick"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!configRepository.isOnboardingComplete()) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.root.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }

        permissionManager = PermissionManager(this)
        setupNavButtons()
        setupDevTools()
        observeIntentions()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionBanner()
        maybeStartTrackingService()
    }

    // ─── Permission banner ────────────────────────────────────────────────────

    /**
     * Shows what is stopping check-ins, most important first:
     *   1. Usage Access: without it nothing is tracked.
     *   2. Display over other apps: without it Android blocks the check-in screen.
     */
    private fun updatePermissionBanner() {
        val usageGranted   = permissionManager.hasUsageStatsPermission()
        val overlayGranted = permissionManager.hasOverlayPermission()
        Log.d(TAG, "Permissions: usage=$usageGranted overlay=$overlayGranted")

        when {
            !usageGranted -> {
                binding.cardPermissionNeeded.visibility = View.VISIBLE
                binding.tvPermissionTitle.setText(R.string.permission_usage_title)
                binding.tvPermissionBody.setText(R.string.permission_usage_body)
                binding.btnGrantPermission.setText(R.string.permission_usage_button)
                binding.btnGrantPermission.setOnClickListener {
                    if (BuildConfig.DEBUG && PermissionManager.isEmulator) {
                        // Emulator: simulate the grant (it pre-grants usage access anyway)
                        PermissionManager.devUsageGranted = true
                        updatePermissionBanner()
                        maybeStartTrackingService()
                    } else {
                        permissionManager.requestUsageStatsPermission(this)
                    }
                }
            }
            !overlayGranted -> {
                binding.cardPermissionNeeded.visibility = View.VISIBLE
                binding.tvPermissionTitle.setText(R.string.permission_overlay_title)
                binding.tvPermissionBody.setText(R.string.permission_overlay_body)
                binding.btnGrantPermission.setText(R.string.permission_overlay_button)
                binding.btnGrantPermission.setOnClickListener {
                    permissionManager.requestOverlayPermission(this)
                }
            }
            else -> binding.cardPermissionNeeded.visibility = View.GONE
        }
    }

    // ─── Intentions card ─────────────────────────────────────────────────────

    private fun observeIntentions() {
        lifecycleScope.launch {
            configRepository.intentionListFlow.collectLatest { intentions ->
                val top = intentions.firstOrNull()
                if (top != null) {
                    binding.cardIntention.visibility = View.VISIBLE
                    binding.tvTopIntention.text = top.text
                    binding.tvIntentionMore.text =
                        if (intentions.size > 1) "+ ${intentions.size - 1} more" else ""
                } else {
                    binding.cardIntention.visibility = View.GONE
                }
            }
        }
    }

    // ─── Navigation ───────────────────────────────────────────────────────────

    private fun setupNavButtons() {
        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.btnIntentions.setOnClickListener {
            startActivity(Intent(this, IntentionListActivity::class.java))
        }
        binding.btnStats.setOnClickListener {
            startActivity(Intent(this, StatsActivity::class.java))
        }
        binding.btnRoutines.setOnClickListener {
            startActivity(Intent(this, RoutineListActivity::class.java))
        }
    }

    // ─── DEV tools ────────────────────────────────────────────────────────────

    private fun setupDevTools() {
        if (!BuildConfig.DEBUG) {
            binding.layoutDevTools.visibility = View.GONE
            return
        }
        binding.layoutDevTools.visibility = View.VISIBLE

        binding.btnTestInterrupt.setOnClickListener {
            val fakeBundle = com.example.goodintentions.tracking.AlertTriggerBundle(
                routineId = 0L,
                routineName = "DEV Routine",
                locationName = "",
                accumulatedTimeMs = 5 * 60 * 1000L,
                thresholdMs = 5 * 60 * 1000L,
                distractingApp = "com.google.android.youtube",
                requiresMovement = false,
                userWasStill = false,
                allowedAppWasOpen = false
            )
            startActivity(
                Intent(this, com.example.goodintentions.ui.alert.AlertExplanationActivity::class.java)
                    .putExtra(
                        com.example.goodintentions.ui.alert.AlertExplanationActivity.EXTRA_BUNDLE,
                        fakeBundle
                    )
            )
        }

        // Wipe state AND reset simulated permission — true factory fresh
        binding.btnDevReset.setOnClickListener {
            PermissionManager.devUsageGranted = false   // ← wipe simulated permission
            lifecycleScope.launch {
                configRepository.setOnboardingComplete(false)
                configRepository.setSnoozedUntilMs(0L)
                Log.d(TAG, "DEV: Full reset — permission flag cleared, onboarding restarted")
                startActivity(
                    Intent(this@MainActivity, OnboardingActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                )
            }
        }

        binding.btnDevTick.setOnClickListener {
            Log.d(TAG, "DEV: Sending immediate tick to service")
            startService(
                Intent(this, UsageTrackingService::class.java)
                    .putExtra(EXTRA_DEV_TICK, true)
            )
        }
    }

    // ─── Service ──────────────────────────────────────────────────────────────

    private fun maybeStartTrackingService() {
        val hasPermission = permissionManager.hasUsageStatsPermission()
        Log.d(TAG, "maybeStartTrackingService: hasUsageStats=$hasPermission")

        if (hasPermission) {
            val intent = Intent(this, UsageTrackingService::class.java)
            try {
                // Debug: use startService to avoid Android 14 foreground-type crash.
                // The service may still call startForeground() internally, which is fine.
                // Release: use startForegroundService so the OS keeps it alive.
                if (BuildConfig.DEBUG) {
                    startService(intent)
                } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }
                Log.d(TAG, "UsageTrackingService start command sent")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start service: ${e.message}", e)
            }
        } else {
            Log.w(TAG, "Skipping service start — usage access not granted")
        }
    }
}