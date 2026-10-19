package com.example.goodintentions.ui.main

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.BuildConfig
import com.example.goodintentions.R
import com.example.goodintentions.databinding.ActivityMainBinding
import com.example.goodintentions.tracking.UsageTrackingService
import com.example.goodintentions.ui.intentions.TaskListController
import com.example.goodintentions.utils.applySystemBarPadding
import com.example.goodintentions.ui.onboarding.OnboardingActivity
import com.example.goodintentions.ui.routines.RoutineListActivity
import com.example.goodintentions.ui.settings.SettingsActivity
import com.example.goodintentions.ui.stats.StatsActivity
import com.example.goodintentions.utils.PermissionManager
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import android.text.format.DateFormat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.goodintentions.domain.TrackingStatus
import kotlinx.coroutines.delay
import java.util.Calendar
import java.util.Date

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
        binding.root.applySystemBarPadding()   // includes the keyboard, for the add box
        setSupportActionBar(binding.toolbar)

        permissionManager = PermissionManager(this)
        TaskListController(
            activity       = this,
            recycler       = binding.recyclerViewIntentions,
            input          = binding.etNewIntention,
            addButton      = binding.btnAddIntention,
            emptyView      = binding.tvEmpty,
            snackbarAnchor = binding.root
        ).attach()
        binding.layoutStatus.setOnClickListener { startActivity(Intent(this, RoutineListActivity::class.java)) }
        observeTasksForStatus()
        refreshStatusWhileVisible()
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

    // ─── Status line ──────────────────────────────────────────────────────────

    /** Re-evaluates the status every 30 s while the screen is visible (routines change by the hour). */
    private fun refreshStatusWhileVisible() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    updateTrackingStatus()
                    delay(30_000L)
                }
            }
        }
    }

    private suspend fun updateTrackingStatus() {
        val status = TrackingStatus.of(
            hasUsageAccess = permissionManager.hasUsageStatsPermission(),
            paused         = configRepository.areCheckInsPaused(),
            nowMs          = System.currentTimeMillis(),
            snoozedUntilMs = configRepository.getSnoozedUntilMs(),
            hasTasks       = configRepository.getTopIntention() != null,
            enforced       = configRepository.getActiveResolvedRoutine(),
            waitingAt      = waitingForPlace()
        )
        binding.viewStatusDot.setBackgroundResource(
            if (status is TrackingStatus.Active) R.drawable.indicator_dot_active else R.drawable.indicator_dot_inactive
        )
        // The setup card already says this; don't repeat it on the status line
        binding.layoutStatus.visibility =
            if (status == TrackingStatus.NoUsageAccess) android.view.View.GONE else android.view.View.VISIBLE
        binding.tvTrackingStatus.text = when (status) {
            TrackingStatus.NoUsageAccess -> getString(R.string.main_status_no_usage)
            TrackingStatus.Paused        -> getString(R.string.main_status_paused)
            is TrackingStatus.NotAtPlace -> getString(R.string.main_status_not_at_place, status.placeLabel, status.routineLabel)
            TrackingStatus.NoTasks       -> getString(R.string.main_status_no_tasks)
            TrackingStatus.NoRoutineNow  -> noRoutineStatusText()
            is TrackingStatus.Snoozed    -> getString(
                R.string.main_status_snoozed,
                DateFormat.getTimeFormat(this).format(Date(status.untilMs))
            )
            is TrackingStatus.Active -> {
                val until = DateFormat.getTimeFormat(this).format(
                    Calendar.getInstance().apply {
                        set(Calendar.HOUR_OF_DAY, status.endHour); set(Calendar.MINUTE, 0)
                    }.time
                )
                getString(R.string.main_status_active, status.emoji, status.name, until, status.thresholdMinutes)
            }
        }
    }

    /** "Not at 🏠 Home · 📅 Default runs there", when a routine is waiting for its place. */
    private suspend fun waitingForPlace(): TrackingStatus.NotAtPlace? {
        val routine = configRepository.getRoutinesWaitingForPlace().firstOrNull() ?: return null
        val place = configRepository.getPlaces().firstOrNull { it.id == routine.placeId } ?: return null
        return TrackingStatus.NotAtPlace(place.label, "${routine.emoji} ${routine.name}")
    }

    /** "No routine right now · 🎮 Critical Count starts at 11:00 PM" (or tomorrow / a weekday). */
    private suspend fun noRoutineStatusText(): String {
        val now  = Calendar.getInstance()
        val next = com.example.goodintentions.domain.ActiveRoutineSelector.nextStart(
            configRepository.routineListFlow.first(),
            now.get(Calendar.DAY_OF_WEEK),
            now.get(Calendar.HOUR_OF_DAY)
        ) ?: return getString(R.string.main_status_no_routine_none)

        val startCal = (now.clone() as Calendar).apply {
            set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.HOUR_OF_DAY, next.hoursAhead)
        }
        val time = DateFormat.getTimeFormat(this).format(startCal.time)
        val today    = now.get(Calendar.DAY_OF_YEAR)
        val startDay = startCal.get(Calendar.DAY_OF_YEAR)
        val tomorrow = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }.get(Calendar.DAY_OF_YEAR)
        val name = "${next.routine.emoji} ${next.routine.name}"
        return when (startDay) {
            today    -> getString(R.string.main_status_next_today, name, time)
            tomorrow -> getString(R.string.main_status_next_tomorrow, name, time)
            else     -> getString(R.string.main_status_next_day, name,
                java.text.SimpleDateFormat("EEEE", java.util.Locale.getDefault()).format(startCal.time), time)
        }
    }

    // ─── Tasks ────────────────────────────────────────────────────────────────

    /** The status line depends on whether there are tasks, so refresh it when the list changes. */
    private fun observeTasksForStatus() {
        lifecycleScope.launch {
            configRepository.intentionListFlow.collectLatest { updateTrackingStatus() }
        }
    }

    // ─── Menu ─────────────────────────────────────────────────────────────────

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        menu.setGroupVisible(R.id.menu_group_dev, BuildConfig.DEBUG)
        return true
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_routines   -> startActivity(Intent(this, RoutineListActivity::class.java))
            R.id.menu_overview   -> startActivity(Intent(this, StatsActivity::class.java))
            R.id.menu_settings   -> startActivity(Intent(this, SettingsActivity::class.java))
            R.id.menu_dev_preview -> devPreviewCheckIn()
            R.id.menu_dev_tick   -> devTick()
            R.id.menu_dev_reset  -> devReset()
            R.id.menu_dev_arrive -> devSimulateVisit(inside = true)
            R.id.menu_dev_leave  -> devSimulateVisit(inside = false)
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    // ─── DEV tools (debug builds, in the menu) ────────────────────────────────

    /** Shows the real check-in screen with sample data (no tracking involved). */
    private fun devPreviewCheckIn() {
        lifecycleScope.launch {
            val routine = configRepository.getActiveResolvedRoutine()
            startActivity(
                Intent(this@MainActivity, com.example.goodintentions.ui.alert.AlertActivity::class.java)
                    .putExtra(com.example.goodintentions.ui.alert.AlertActivity.EXTRA_TRIGGER_TYPE,
                        com.example.goodintentions.ui.alert.AlertActivity.TRIGGER_TYPE_THRESHOLD)
                    .putExtra(com.example.goodintentions.ui.alert.AlertActivity.EXTRA_DURATION_MS, 5 * 60_000L)
                    .putExtra(com.example.goodintentions.ui.alert.AlertActivity.EXTRA_APP_PACKAGE, "com.google.android.youtube")
                    .putExtra(com.example.goodintentions.ui.alert.AlertActivity.EXTRA_INTENTION_TEXT,
                        configRepository.getTopIntention()?.text)
                    .putExtra(com.example.goodintentions.ui.alert.AlertActivity.EXTRA_ROUTINE_ID, routine?.id ?: -1L)
                    .putExtra(com.example.goodintentions.ui.alert.AlertActivity.EXTRA_THRESHOLD_MINUTES,
                        routine?.alertThresholdMinutes ?: 5)
                    .putExtra(com.example.goodintentions.ui.alert.AlertActivity.EXTRA_ROUTINE_LABEL,
                        routine?.let { "${it.emoji} ${it.name}" })
            )
        }
    }

    private fun devTick() {
        Log.d(TAG, "DEV: Sending immediate tick to service")
        startService(Intent(this, UsageTrackingService::class.java).putExtra(EXTRA_DEV_TICK, true))
    }

    /** Runs the arrive/leave automations for a chosen place without going anywhere. */
    private fun devSimulateVisit(inside: Boolean) {
        lifecycleScope.launch {
            val places = configRepository.getPlaces()
            if (places.isEmpty()) return@launch
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle(if (inside) R.string.main_dev_arrive else R.string.main_dev_leave)
                .setItems(places.map { it.label }.toTypedArray()) { _, which ->
                    (application as com.example.goodintentions.GoodIntentionsApplication).appScope.launch {
                        com.example.goodintentions.context.PlaceVisitHandler.onTransition(
                            this@MainActivity, places[which].id, inside, simulated = true
                        )
                    }
                }
                .show()
        }
    }

    /** Wipe state and the simulated permission, then replay onboarding. */
    private fun devReset() {
        PermissionManager.devUsageGranted = false
        lifecycleScope.launch {
            configRepository.setOnboardingComplete(false)
            configRepository.setSnoozedUntilMs(0L)
            Log.d(TAG, "DEV: Full reset, onboarding restarted")
            startActivity(
                Intent(this@MainActivity, OnboardingActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
        }
    }

    // ─── Service ──────────────────────────────────────────────────────────────

    private fun maybeStartTrackingService() {
        lifecycleScope.launch {
            com.example.goodintentions.tracking.TrackingStarter.startIfReady(this@MainActivity, "main screen")
        }
    }
}