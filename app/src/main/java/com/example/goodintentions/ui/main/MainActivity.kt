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

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.root.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }

        permissionManager = PermissionManager(this)
        setupNavButtons()
        setupDevTools()
        observeIntentions()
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
            homeSet        = configRepository.getHomeLocation() != null,
            atHome         = configRepository.isAtHome(),
            hasTasks       = configRepository.getTopIntention() != null,
            enforced       = configRepository.getActiveResolvedRoutine()
        )
        binding.viewStatusDot.setBackgroundResource(
            if (status is TrackingStatus.Active) R.drawable.indicator_dot_active else R.drawable.indicator_dot_inactive
        )
        binding.tvTrackingStatus.text = when (status) {
            TrackingStatus.NoUsageAccess -> getString(R.string.main_status_no_usage)
            TrackingStatus.Paused        -> getString(R.string.main_status_paused)
            TrackingStatus.AwayFromHome  -> getString(R.string.main_status_away)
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
                getString(R.string.main_status_active, status.emoji, status.name, until, status.thresholdMinutes) +
                    if (status.onOpenAppCount > 0) {
                        resources.getQuantityString(R.plurals.main_status_on_open_apps, status.onOpenAppCount, status.onOpenAppCount)
                    } else ""
            }
        }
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

    // ─── Intentions card ─────────────────────────────────────────────────────

    private fun observeIntentions() {
        lifecycleScope.launch {
            val counts = com.example.goodintentions.data.AppDatabase.getDatabase(applicationContext)
                .activityEventDao().checkInCountsByIntention()
            kotlinx.coroutines.flow.combine(configRepository.intentionListFlow, counts) { list, c ->
                list to c.associate { it.intentionId to it.count }
            }.collectLatest { (intentions, countsById) ->
                val top = intentions.firstOrNull()
                if (top != null) {
                    binding.cardIntention.visibility = View.VISIBLE
                    binding.tvUpNextLabel.setText(R.string.main_up_next_label)
                    binding.tvTopIntention.text = top.text
                    // "2 check-ins for this task so far · + 1 more on your list"
                    val checkIns = countsById[top.id] ?: 0
                    val parts = listOfNotNull(
                        checkIns.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.alert_task_checkins, it, it) },
                        (intentions.size - 1).takeIf { it > 0 }?.let { getString(R.string.main_more_on_list, it) }
                    )
                    binding.tvIntentionMore.text = parts.joinToString(" · ")
                    binding.tvIntentionMore.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
                } else {
                    // Empty list: check-ins are off, so say how to turn them on
                    binding.cardIntention.visibility = View.VISIBLE
                    binding.tvUpNextLabel.setText(R.string.main_list_empty_label)
                    binding.tvTopIntention.setText(R.string.main_no_tasks_title)
                    binding.tvIntentionMore.setText(R.string.main_no_tasks_body)
                    binding.tvIntentionMore.visibility = View.VISIBLE
                }
                updateTrackingStatus()
            }
        }
    }

    // ─── Navigation ───────────────────────────────────────────────────────────

    private fun setupNavButtons() {
        binding.cardIntention.setOnClickListener {
            startActivity(Intent(this, IntentionListActivity::class.java))
        }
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

        // Shows the real check-in screen with sample data (no tracking involved)
        binding.btnTestInterrupt.setOnClickListener {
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
        lifecycleScope.launch {
            com.example.goodintentions.tracking.TrackingStarter.startIfReady(this@MainActivity, "main screen")
        }
    }
}