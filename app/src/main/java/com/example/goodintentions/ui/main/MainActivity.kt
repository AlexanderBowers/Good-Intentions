package com.example.goodintentions.ui.main

import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import android.util.Log
import android.view.View
import android.widget.PopupMenu
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.goodintentions.BuildConfig
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.databinding.ActivityMainBinding
import com.example.goodintentions.domain.TrackingStatus
import com.example.goodintentions.tracking.UsageTrackingService
import com.example.goodintentions.ui.alert.AlertActivity
import com.example.goodintentions.ui.alert.AlertExplanationActivity
import com.example.goodintentions.ui.intentions.TaskListController
import com.example.goodintentions.ui.nav.BottomNav
import com.example.goodintentions.ui.onboarding.OnboardingActivity
import com.example.goodintentions.ui.routines.RoutineListActivity
import com.example.goodintentions.utils.PermissionManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Date

/**
 * The Focus tab: routine status, the task queue (TaskListController) and the
 * composer. Debug builds also get "Test check-in" and a ⋮ menu of DEV tools.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var permissionManager: PermissionManager
    private val configRepository get() = (application as GoodIntentionsApplication).configRepository

    companion object {
        private const val TAG = "GoodIntentions_Main"
        const val EXTRA_DEV_TICK = "dev_tick"
        private const val SNOOZE_MINUTES = 15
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
        applyInsets()
        BottomNav.attach(this, binding.navBar.bottomNav, R.id.nav_focus)

        permissionManager = PermissionManager(this)
        TaskListController(
            activity = this,
            views = TaskListController.Views(
                header          = binding.focusHeader,
                emptyView       = binding.tvEmpty,
                spotlightCard   = binding.cardSpotlight,
                spotlightText   = binding.tvSpotlightText,
                spotlightCount  = binding.tvSpotlightCount,
                spotlightAdded  = binding.tvSpotlightAdded,
                spotlightDone   = binding.btnSpotlightDone,
                spotlightRemove = binding.btnSpotlightRemove,
                upNextHeader    = binding.layoutUpNextHeader,
                upNextLabel     = binding.tvUpNext,
                upNextPeek      = binding.btnUpNextPeek,
                composer        = binding.layoutComposer,
                recycler        = binding.recyclerViewIntentions,
                input           = binding.etNewIntention,
                addButton       = binding.btnAddIntention
            ),
            snackbarAnchor = binding.root
        ).attach()

        binding.btnEmptyAdd.setOnClickListener {
            binding.etNewIntention.requestFocus()
            WindowInsetsControllerCompat(window, binding.etNewIntention)
                .show(WindowInsetsCompat.Type.ime())
        }

        binding.cardStatus.setOnClickListener { startActivity(Intent(this, RoutineListActivity::class.java)) }
        setupDevTools()
        com.example.goodintentions.utils.LocationState.watch(this, this) {
            lifecycleScope.launch { updateTrackingStatus() }
        }
        observeTasksForStatus()
        refreshStatusWhileVisible()
        handleDevIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleDevIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        updatePermissionBanner()
        maybeStartTrackingService()
    }

    /**
     * Status bar on top; the nav bar handles the bottom inset itself. While the
     * keyboard is open the nav bar hides so the composer sits right above it.
     */
    private fun applyInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            binding.navBar.root.visibility = if (imeVisible) View.GONE else View.VISIBLE
            view.setPadding(bars.left, bars.top, bars.right, if (imeVisible) ime.bottom else 0)
            insets
        }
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

    // ─── Routine status card ──────────────────────────────────────────────────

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

    private data class StatusView(
        val emoji: String,
        val title: String,
        val detail: String,
        val active: Boolean,
        /** null: no button; true: "Snooze 15m"; false: "Resume". */
        val snooze: Boolean?
    )

    private suspend fun updateTrackingStatus() {
        val enforced = configRepository.getActiveResolvedRoutine()
        val status = TrackingStatus.of(
            hasUsageAccess = permissionManager.hasUsageStatsPermission(),
            paused         = configRepository.areCheckInsPaused(),
            nowMs          = System.currentTimeMillis(),
            snoozedUntilMs = configRepository.getSnoozedUntilMs(),
            hasTasks       = configRepository.getTopIntention() != null,
            enforced       = enforced,
            waitingAt      = waitingForPlace()
        )
        // The setup card already says this; don't repeat it in the status card
        binding.cardStatus.visibility = if (status == TrackingStatus.NoUsageAccess) View.GONE else View.VISIBLE
        val time = DateFormat.getTimeFormat(this)
        val v = when (status) {
            TrackingStatus.NoUsageAccess -> return
            TrackingStatus.Paused -> StatusView("⏸️", getString(R.string.main_status_title_paused),
                getString(R.string.main_status_detail_paused), active = false, snooze = null)
            is TrackingStatus.Snoozed -> StatusView("🌙", getString(R.string.main_status_title_snoozed),
                getString(R.string.main_status_detail_snoozed, time.format(Date(status.untilMs))), active = false, snooze = false)
            is TrackingStatus.NotAtPlace -> StatusView("📍",
                getString(R.string.main_status_title_not_at_place, status.placeLabel),
                getString(R.string.main_status_detail_not_at_place, status.routineLabel), active = false, snooze = null)
            TrackingStatus.NoTasks -> StatusView("📝", getString(R.string.main_status_title_no_tasks),
                getString(R.string.main_status_detail_no_tasks), active = false, snooze = null)
            TrackingStatus.NoRoutineNow -> StatusView("🕊️", getString(R.string.main_status_title_no_routine),
                noRoutineStatusText(), active = false, snooze = null)
            is TrackingStatus.Active -> {
                val until = time.format(Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, status.endHour); set(Calendar.MINUTE, 0)
                }.time)
                val place = enforced?.placeId?.let { id -> configRepository.getPlaces().firstOrNull { it.id == id } }
                StatusView(
                    status.emoji,
                    getString(R.string.main_status_title_active, status.name, status.thresholdMinutes),
                    when {
                        status.anyTime && place != null -> getString(R.string.main_status_detail_anytime_at, place.label)
                        status.anyTime -> getString(R.string.main_status_detail_anytime)
                        place != null -> getString(R.string.main_status_detail_active_at, place.label, until)
                        else -> getString(R.string.main_status_detail_active, until)
                    },
                    active = true, snooze = true
                )
            }
        }
        // Location off: places can't notice arriving or leaving, so say so and offer the fix
        val locationOff = !com.example.goodintentions.utils.LocationState.isOn(this)
        val placeLabel = when (status) {
            is TrackingStatus.NotAtPlace -> status.placeLabel
            is TrackingStatus.Active -> enforced?.placeId?.let { id -> configRepository.getPlaces().firstOrNull { it.id == id }?.label }
            else -> null
        }
        val shown = if (locationOff && status is TrackingStatus.NotAtPlace) v.copy(
            emoji = "📍",
            title = getString(R.string.location_off_title),
            detail = getString(R.string.main_status_detail_location_off, status.routineLabel, status.placeLabel)
        ) else if (locationOff && status is TrackingStatus.Active && placeLabel != null) v.copy(
            detail = v.detail + "\n" + getString(R.string.location_off_leaving, placeLabel)
        ) else v
        binding.tvStatusEmoji.text = shown.emoji
        binding.tvStatusTitle.text = shown.title
        binding.tvTrackingStatus.text = shown.detail
        binding.viewStatusDot.setBackgroundResource(
            if (v.active) R.drawable.indicator_dot_active else R.drawable.indicator_dot_inactive
        )
        binding.btnSnooze.visibility = if (v.snooze == null) View.GONE else View.VISIBLE
        if (v.snooze == true) {
            binding.btnSnooze.setText(R.string.main_snooze_15)
            binding.btnSnooze.setOnClickListener { setSnooze(SNOOZE_MINUTES) }
        } else if (v.snooze == false) {
            binding.btnSnooze.setText(R.string.main_resume)
            binding.btnSnooze.setOnClickListener { setSnooze(0) }
        }
        if (locationOff && status is TrackingStatus.NotAtPlace) {
            binding.btnSnooze.visibility = View.VISIBLE
            binding.btnSnooze.setText(R.string.location_turn_on)
            binding.btnSnooze.setOnClickListener { com.example.goodintentions.utils.LocationState.openSettings(this) }
        }
    }

    private fun setSnooze(minutes: Int) {
        lifecycleScope.launch {
            configRepository.setSnoozedUntilMs(
                if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0L
            )
            if (minutes > 0) Toast.makeText(this@MainActivity, R.string.main_snoozed_toast, Toast.LENGTH_SHORT).show()
            updateTrackingStatus()
        }
    }

    /** "Not at 🏠 Home · 📅 Default runs there", when a routine is waiting for its place. */
    private suspend fun waitingForPlace(): TrackingStatus.NotAtPlace? {
        val routine = configRepository.getRoutinesWaitingForPlace().firstOrNull() ?: return null
        val place = configRepository.getPlaces().firstOrNull { it.id == routine.placeId } ?: return null
        return TrackingStatus.NotAtPlace(place.label, "${routine.emoji} ${routine.name}")
    }

    /** "🎮 Critical Count starts at 11:00 PM" (or tomorrow / a weekday). */
    private suspend fun noRoutineStatusText(): String {
        val now  = Calendar.getInstance()
        val next = com.example.goodintentions.domain.ActiveRoutineSelector.nextStart(
            configRepository.routineListFlow.first(),
            now.get(Calendar.DAY_OF_WEEK),
            now.get(Calendar.HOUR_OF_DAY)
        ) ?: return getString(R.string.main_status_detail_none)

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
            today    -> getString(R.string.main_status_detail_next_today, name, time)
            tomorrow -> getString(R.string.main_status_detail_next_tomorrow, name, time)
            else     -> getString(R.string.main_status_detail_next_day, name,
                java.text.SimpleDateFormat("EEEE", java.util.Locale.getDefault()).format(startCal.time), time)
        }
    }

    /** The status depends on whether there are tasks, so refresh it when the list changes. */
    private fun observeTasksForStatus() {
        lifecycleScope.launch {
            configRepository.intentionListFlow.collectLatest { updateTrackingStatus() }
        }
    }

    // ─── DEV tools (debug builds only) ────────────────────────────────────────

    private fun setupDevTools() {
        if (!BuildConfig.DEBUG) return
        // "Test check-in" lives in the ⋮ menu (first item) so the title has room
        binding.btnDevMenu.visibility = View.VISIBLE
        binding.btnTestCheckIn.setOnClickListener { devPreviewCheckIn() }
        binding.btnDevMenu.setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply {
                menu.add(0, 1, 0, R.string.main_dev_preview_checkin)
                menu.add(0, 2, 1, R.string.main_dev_tick)
                menu.add(0, 3, 2, R.string.main_dev_arrive)
                menu.add(0, 4, 3, R.string.main_dev_leave)
                menu.add(0, 5, 4, R.string.main_dev_reset)
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> devPreviewCheckIn()
                        2 -> devTick()
                        3 -> devSimulateVisit(inside = true)
                        4 -> devSimulateVisit(inside = false)
                        5 -> devReset()
                    }
                    true
                }
            }.show()
        }
    }

    /**
     * Debug builds: adb hooks for screenshots without tapping around.
     *   --es dev_open routines|insights|settings|checkin|pause|edit_routine|notes|form|places|apps|onboarding
     *   --es dev_kind first|repeat|many|on_open   with dev_open checkin: which kind of check-in
     *   --es dev_demo on|off   adds / removes three "Demo:" tasks at the top of the list
     */
    private fun handleDevIntent(intent: Intent?) {
        if (!BuildConfig.DEBUG || intent == null) return
        intent.getStringExtra("dev_demo")?.let { mode ->
            intent.removeExtra("dev_demo")
            lifecycleScope.launch {
                val now = System.currentTimeMillis()
                val kept = configRepository.intentionListFlow.first().filterNot { it.text.startsWith("Demo: ") }
                val demo = if (mode == "on") listOf(
                    "Demo: Finish reading chapter 4 of Designing Data-Intensive Applications",
                    "Demo: Reply to Maya's message about Saturday climbing",
                    "Demo: Prep 15-minute mobility warm-up"
                ).map { com.example.goodintentions.config.IntentionItem(text = it, createdAtMs = now) } else emptyList()
                configRepository.updateIntentionList(demo + kept)
            }
        }
        val target = intent.getStringExtra("dev_open") ?: return
        intent.removeExtra("dev_open")
        lifecycleScope.launch {
            val routine = configRepository.routineListFlow.first().firstOrNull()
            val place = configRepository.getPlaces().firstOrNull()
            val open: Intent? = when (target) {
                "routines" -> Intent(this@MainActivity, RoutineListActivity::class.java)
                "insights" -> Intent(this@MainActivity, com.example.goodintentions.ui.stats.StatsActivity::class.java)
                "settings" -> Intent(this@MainActivity, com.example.goodintentions.ui.settings.SettingsActivity::class.java)
                "pause" -> AlertExplanationActivity.newIntent(this@MainActivity, "com.google.android.youtube")
                "edit_routine" -> Intent(this@MainActivity, com.example.goodintentions.ui.routines.EditRoutineActivity::class.java)
                    .putExtra(com.example.goodintentions.ui.routines.EditRoutineActivity.EXTRA_ROUTINE_ID, routine?.id ?: -1L)
                "notes" -> routine?.let { com.example.goodintentions.ui.notes.NotesActivity.viewIntent(this@MainActivity, it.id) }
                "places" -> if (place != null) com.example.goodintentions.ui.places.PlaceMapActivity.editIntent(this@MainActivity, place.id)
                            else com.example.goodintentions.ui.places.PlaceMapActivity.newIntent(this@MainActivity)
                "form" -> routine?.let { com.example.goodintentions.ui.notes.FormBuilderActivity.intent(this@MainActivity, it.form, it.name, it.placeId != null) }
                "apps" -> Intent(this@MainActivity, com.example.goodintentions.ui.excluded.ExcludedAppsActivity::class.java)
                "onboarding" -> Intent(this@MainActivity, OnboardingActivity::class.java).putExtra("dev_preview", true)
                    .putExtra("dev_page", intent.getIntExtra("dev_page", 0))
                "checkin" -> { devPreviewCheckIn(intent.getStringExtra("dev_kind")); null }
                else -> null
            }
            open?.let { startActivity(it) }
        }
    }

    /**
     * Shows the real check-in screen with sample data (no tracking involved).
     * [kind] (adb: --es dev_kind): first (default), repeat, many, on_open.
     */
    private fun devPreviewCheckIn(kind: String? = null) {
        lifecycleScope.launch {
            val routine = configRepository.getActiveResolvedRoutine()
            val (trigger, level, minutes) = when (kind) {
                "on_open" -> Triple(AlertActivity.TRIGGER_TYPE_ON_OPEN, "FIRST", 0L)
                "repeat"  -> Triple(AlertActivity.TRIGGER_TYPE_THRESHOLD, "REPEAT", 15L)
                "many"    -> Triple(AlertActivity.TRIGGER_TYPE_THRESHOLD, "MANY", 47L)
                else      -> Triple(AlertActivity.TRIGGER_TYPE_THRESHOLD, "FIRST", 5L)
            }
            startActivity(
                Intent(this@MainActivity, AlertActivity::class.java)
                    .putExtra(AlertActivity.EXTRA_TRIGGER_TYPE, trigger)
                    .putExtra(AlertActivity.EXTRA_ALERT_LEVEL, level)
                    .putExtra(AlertActivity.EXTRA_DURATION_MS, minutes * 60_000L)
                    .putExtra(AlertActivity.EXTRA_APP_PACKAGE, "com.google.android.youtube")
                    .putExtra(AlertActivity.EXTRA_INTENTION_TEXT, configRepository.getTopIntention()?.text)
                    .putExtra(AlertActivity.EXTRA_ROUTINE_ID, routine?.id ?: -1L)
                    .putExtra(AlertActivity.EXTRA_THRESHOLD_MINUTES, routine?.alertThresholdMinutes ?: 5)
                    .putExtra(AlertActivity.EXTRA_ROUTINE_LABEL, routine?.let { "${it.emoji} ${it.name}" })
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
                    (application as GoodIntentionsApplication).appScope.launch {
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
