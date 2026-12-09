package com.example.goodintentions.ui.onboarding

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.config.ConfigRepository
import com.example.goodintentions.config.RoutinePresets
import com.example.goodintentions.context.PlaceManager
import com.example.goodintentions.databinding.ActivityOnboardingBinding
import com.example.goodintentions.ui.main.MainActivity
import com.example.goodintentions.utils.PermissionManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.example.goodintentions.utils.applySystemBarPadding

class OnboardingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOnboardingBinding
    private lateinit var configRepository: ConfigRepository
    private lateinit var permissionManager: PermissionManager

    private val pageCount = 4
    var selectedRoutineId: Long? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configRepository  = ConfigRepository(applicationContext)
        permissionManager = PermissionManager(this)

        lifecycleScope.launch {
            // Debug builds: "dev_preview" shows the pages even after setup (screenshots)
            val preview = com.example.goodintentions.BuildConfig.DEBUG && intent.getBooleanExtra("dev_preview", false)
            if (configRepository.isOnboardingComplete() && !preview) {
                goToMain()
                return@launch
            }
            initOnboarding()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::binding.isInitialized) return
        val page = binding.viewPager.currentItem
        if (page == 1 && overlayStep) {
            // Back from "Display over other apps": move on only if it was turned on
            if (permissionManager.hasOverlayPermission()) { showOverlayGrantedStatus(); advanceTo(2) }
        } else if (page == 1 && permissionManager.hasUsageStatsPermission()) {
            showUsageGrantedStatus()
            askNotificationsThenAdvance()
        }
        if (page == 2) refreshLocationPage()
    }

    private fun initOnboarding() {
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()
        setupViewPager()
        setupButtons()
        // System Back steps back through the pages instead of leaving setup half done
        // (after step 2 the app counts as set up, so leaving there skips the routine page for good).
        onBackPressedDispatcher.addCallback(this) {
            val page = binding.viewPager.currentItem
            if (page > 0) advanceTo(page - 1) else finish()
        }
        setupIndicators()
        updateButtonLabel(0)
        // Debug preview only: open on a given page (0-3) for screenshots
        if (com.example.goodintentions.BuildConfig.DEBUG && intent.getBooleanExtra("dev_preview", false)) {
            intent.getIntExtra("dev_page", 0).takeIf { it in 1 until pageCount }?.let { advanceTo(it) }
        }
    }

    private fun setupViewPager() {
        binding.viewPager.adapter = OnboardingAdapter(this)
        binding.viewPager.isUserInputEnabled = false
        binding.viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updateButtonLabel(position)
                updateIndicators(position)
                if (position == 2) refreshLocationPage()
            }
        })
    }

    private fun setupButtons() {
        binding.btnNext.setOnClickListener {
            when (binding.viewPager.currentItem) {
                0 -> advanceTo(1)
                1 -> if (overlayStep) handleOverlayStep() else handleUsageAccessPage()
                2 -> advanceTo(3)
                3 -> finishOnboarding()
            }
        }
        binding.btnSkip.setOnClickListener {
            when (binding.viewPager.currentItem) {
                1 -> if (overlayStep) advanceTo(2) // Main screen's banner keeps asking
                2 -> advanceTo(3)
                3 -> { selectedRoutineId = null; finishOnboarding() }
                else -> { }
            }
        }
    }

    private fun updateButtonLabel(page: Int) {
        binding.btnNext.text = when (page) {
            0    -> getString(R.string.onboarding_btn_next)
            1    -> getString(if (overlayStep) R.string.permission_overlay_button else R.string.onboarding_btn_grant_usage)
            2    -> getString(R.string.onboarding_btn_continue)
            else -> getString(R.string.onboarding_btn_finish)
        }
        // Skip NOT shown for usage access (required). Shown for the overlay in case a
        // phone's settings screen misbehaves; the main screen's banner asks again.
        binding.btnSkip.visibility = if (page >= 2 || (page == 1 && overlayStep)) View.VISIBLE else View.GONE
        binding.btnSkip.text = getString(R.string.onboarding_btn_skip)
    }

    // ─── Usage Access ─────────────────────────────────────────────────────────

    private fun handleUsageAccessPage() {
        if (permissionManager.hasUsageStatsPermission()) {
            showUsageGrantedStatus()
            askNotificationsThenAdvance(fromButton = true)
        } else {
            // Order matters: set the debug flag first, then open the real system
            // settings screen. When the user comes back, onResume() runs the real
            // AppOps check and auto-advances only if access was actually granted.
            PermissionManager.devUsageGranted = true
            permissionManager.requestUsageStatsPermission(this)
        }
    }

    // ─── Notifications (same step, right after Usage Access) ──────────────────

    /** True once the notification prompt has been shown (or wasn't needed), so onResume doesn't ask twice. */
    private var notificationsAsked = false

    private val notificationPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { markCompleteAndAdvance() } // allowed or not, onboarding goes on; Settings can grant it later

    /**
     * Android 13+: ask to post notifications (the quiet routine status and note
     * reminders), then advance. Older versions, or already granted: just advance.
     */
    private fun askNotificationsThenAdvance(fromButton: Boolean = false) {
        // Already asked: onResume stays put, but the button (e.g. after Back) moves on.
        if (notificationsAsked) { if (fromButton) markCompleteAndAdvance(); return }
        notificationsAsked = true
        if (android.os.Build.VERSION.SDK_INT >= 33 && !permissionManager.hasNotificationPermission()) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            markCompleteAndAdvance()
        }
    }

    private fun showUsageGrantedStatus() {
        supportFragmentManager.fragments.forEach { frag ->
            frag.view?.findViewById<TextView>(R.id.tvUsageStatus)?.visibility = View.VISIBLE
        }
    }

    /** After usage access and notifications: the app counts as set up; then the overlay, if needed. */
    private fun markCompleteAndAdvance() {
        lifecycleScope.launch { configRepository.setOnboardingComplete() }
        if (permissionManager.hasOverlayPermission()) {
            advanceTo(2)
        } else {
            overlayStep = true
            updateButtonLabel(1)
            supportFragmentManager.fragments.filterIsInstance<UsageAccessFragment>().forEach { it.showOverlayStep() }
        }
    }

    // ─── Display over other apps (same step, last) ────────────────────────────

    /**
     * True once usage access and notifications are done and the page is asking for
     * "Display over other apps". Without it Android blocks the check-in screen from
     * opening over the app in use, so check-ins never show.
     */
    var overlayStep = false
        private set

    private fun handleOverlayStep() {
        if (permissionManager.hasOverlayPermission()) {
            showOverlayGrantedStatus()
            advanceTo(2)
        } else {
            permissionManager.requestOverlayPermission(this) // onResume advances once it's on
        }
    }

    private fun showOverlayGrantedStatus() {
        supportFragmentManager.fragments.forEach { frag ->
            frag.view?.findViewById<TextView>(R.id.tvOverlayStatus)?.visibility = View.VISIBLE
        }
    }

    private fun refreshLocationPage() {
        supportFragmentManager.fragments
            .filterIsInstance<LocationFragment>()
            .forEach { it.refreshState() }
    }

    // ─── Finish ───────────────────────────────────────────────────────────────

    fun finishOnboarding() {
        // First task from the last page (check-ins only run while there is one)
        val firstTask = supportFragmentManager.fragments
            .firstNotNullOfOrNull { it.view?.findViewById<TextView>(R.id.etFirstTask) }
            ?.text?.toString()?.trim().orEmpty()
        lifecycleScope.launch {
            configRepository.setOnboardingComplete()
            if (firstTask.isNotEmpty()) configRepository.addIntention(firstTask)
            selectedRoutineId?.let { id ->
                RoutinePresets.all.firstOrNull { it.id == id }?.let { preset ->
                    // The chosen preset replaces the implicit "Default" routine; keeping both
                    // would leave Default (every day, 8–22) firing alongside the user's choice.
                    val defaultId = ConfigRepository.buildDefaultRoutine().id
                    val existing  = configRepository.routineListFlow.first()
                        .filterNot { it.id == defaultId || it.id == preset.id }
                    configRepository.updateRoutineList(existing + preset)
                }
            }
            // Home saved on the location page: the starting routine runs there. Not the Gym
            // preset, which pinned to Home would never run at the gym.
            configRepository.getPlaces().firstOrNull()?.let { home ->
                configRepository.updateRoutineList(configRepository.routineListFlow.first().map {
                    if (it.isRoot && it.placeId == null && it.id != RoutinePresets.GYM.id) it.copy(placeId = home.id) else it
                })
            }
            goToMain()
        }
    }

    private fun goToMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun advanceTo(page: Int) {
        binding.viewPager.currentItem = page
    }

    private fun setupIndicators() {
        repeat(pageCount) {
            val dot = View(this).apply {
                val size   = resources.getDimensionPixelSize(R.dimen.indicator_dot_size)
                val margin = resources.getDimensionPixelSize(R.dimen.indicator_dot_margin)
                layoutParams = ViewGroup.MarginLayoutParams(size, size).apply {
                    leftMargin = margin; rightMargin = margin
                }
                setBackgroundResource(R.drawable.indicator_dot_inactive)
            }
            binding.layoutIndicators.addView(dot)
        }
        updateIndicators(0)
    }

    private fun updateIndicators(active: Int) {
        for (i in 0 until binding.layoutIndicators.childCount) {
            binding.layoutIndicators.getChildAt(i).setBackgroundResource(
                if (i == active) R.drawable.indicator_dot_active
                else R.drawable.indicator_dot_inactive
            )
        }
    }

    private inner class OnboardingAdapter(activity: AppCompatActivity) :
        FragmentStateAdapter(activity) {
        override fun getItemCount() = pageCount
        override fun createFragment(position: Int): Fragment = when (position) {
            0    -> WelcomeFragment()
            1    -> UsageAccessFragment()
            2    -> LocationFragment()
            else -> PickRoutineFragment()
        }
    }

    class WelcomeFragment : Fragment(R.layout.fragment_onboarding_welcome)

    class UsageAccessFragment : Fragment(R.layout.fragment_onboarding_usage) {
        override fun onResume() {
            super.onResume()
            if (PermissionManager.devUsageGranted) {
                view?.findViewById<TextView>(R.id.tvUsageStatus)?.visibility = View.VISIBLE
            }
            if ((activity as? OnboardingActivity)?.overlayStep == true) showOverlayStep()
        }

        /**
         * Usage access and notifications are done: the page becomes about "Display over
         * other apps", so its title and steps match the button.
         */
        fun showOverlayStep() {
            val v = view ?: return
            v.findViewById<TextView>(R.id.tvUsageTitle)?.setText(R.string.onboarding_overlay_title)
            v.findViewById<TextView>(R.id.tvUsageBody)?.setText(R.string.onboarding_overlay_page_body)
            v.findViewById<TextView>(R.id.tvUsageSteps)?.setText(R.string.onboarding_overlay_steps)
            v.findViewById<View>(R.id.cardNotificationsNext)?.visibility = View.GONE
            v.findViewById<View>(R.id.cardOverlayNext)?.visibility = View.GONE
            v.findViewById<TextView>(R.id.tvUsageStatus)?.visibility = View.VISIBLE
        }
    }

    /**
     * Home detection page. Three states:
     *   no location permission -> button requests it
     *   permission, no home    -> button saves the current location as home
     *   home saved             -> confirmation text
     * After saving, "Allow all the time" is requested so the geofence can run.
     */
    class LocationFragment : Fragment(R.layout.fragment_onboarding_location) {

        private var geofenceRegistered = false
        private var askedForLocation = false

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            view.findViewById<MaterialButton>(R.id.btnEnableLocation)?.setOnClickListener { onButtonClicked() }
            refreshState()
        }

        private fun onButtonClicked() {
            val activity = requireActivity()
            val pm = PermissionManager(activity)
            if (!pm.hasLocationPermission()) {
                // Denied twice: Android stops showing the prompt and the request returns at once,
                // so the button would do nothing. Send them to the app's settings instead.
                val blocked = askedForLocation && !shouldShowRequestPermissionRationale(android.Manifest.permission.ACCESS_FINE_LOCATION)
                if (blocked) {
                    Toast.makeText(activity, R.string.onboarding_location_blocked, Toast.LENGTH_LONG).show()
                    runCatching {
                        startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.fromParts("package", activity.packageName, null)))
                    }
                } else {
                    askedForLocation = true
                    pm.requestLocationPermission(activity)
                }
                return
            }
            val btn = view?.findViewById<MaterialButton>(R.id.btnEnableLocation) ?: return
            btn.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                val result = PlaceManager(activity).addPlaceHere(getString(R.string.places_home_name), "🏠")
                btn.isEnabled = true
                when (result) {
                    is PlaceManager.SaveResult.Saved -> {
                        // Explain, then ask for "Allow all the time" so arrivals and departures are detected.
                        if (!result.geofenceActive) {
                            MaterialAlertDialogBuilder(activity)
                                .setTitle(R.string.home_background_rationale_title)
                                .setMessage(R.string.home_background_rationale_body)
                                .setPositiveButton(R.string.home_background_rationale_continue) { _, _ ->
                                    pm.requestLocationPermission(activity)
                                }
                                .setNegativeButton(android.R.string.cancel, null)
                                .show()
                        }
                    }
                    PlaceManager.SaveResult.NoLocationPermission ->
                        pm.requestLocationPermission(activity)
                    PlaceManager.SaveResult.LocationUnavailable ->
                        Toast.makeText(activity, R.string.home_location_unavailable_toast, Toast.LENGTH_LONG).show()
                }
                refreshState()
            }
        }

        fun refreshState() {
            val view = view ?: return
            val btn  = view.findViewById<MaterialButton>(R.id.btnEnableLocation) ?: return
            val done = view.findViewById<TextView>(R.id.tvLocationGranted) ?: return
            val pm   = PermissionManager(requireActivity())
            val config = (requireActivity().application as GoodIntentionsApplication).configRepository

            viewLifecycleOwner.lifecycleScope.launch {
                val homeSaved = config.getPlaces().isNotEmpty()
                // Back from granting "Allow all the time": register the geofence now rather
                // than waiting for the next app start.
                if (homeSaved && pm.hasBackgroundLocationPermission() && !geofenceRegistered) {
                    geofenceRegistered = PlaceManager(requireActivity()).registerGeofences()
                }
                when {
                    !pm.hasLocationPermission() -> {
                        btn.setText(R.string.onboarding_btn_enable_location)
                        btn.visibility  = View.VISIBLE
                        done.visibility = View.GONE
                    }
                    !homeSaved -> {
                        btn.setText(R.string.onboarding_btn_set_home)
                        btn.visibility  = View.VISIBLE
                        done.visibility = View.GONE
                    }
                    else -> {
                        btn.visibility  = View.GONE
                        done.setText(R.string.onboarding_home_saved)
                        done.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    /** Preset picker. Talks to the activity directly so it survives being recreated. */
    class PickRoutineFragment : Fragment(R.layout.fragment_onboarding_routine) {
        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            val chipGroup = view.findViewById<ChipGroup>(R.id.chipGroupPresets) ?: return
            RoutinePresets.rootRoutines.forEach { routine ->
                val chip = Chip(requireContext()).apply {
                    text = getString(R.string.onboarding_preset_chip,
                        routine.emoji, routine.name, routine.alertThresholdMinutes ?: 5)
                    isCheckable = true
                    isCheckedIconVisible = false
                    chipCornerRadius = 12f * resources.displayMetrics.density
                    chipBackgroundColor = androidx.core.content.ContextCompat
                        .getColorStateList(requireContext(), R.color.chip_preset_bg)
                    chipStrokeColor = androidx.core.content.ContextCompat
                        .getColorStateList(requireContext(), R.color.chip_preset_stroke)
                    chipStrokeWidth = resources.displayMetrics.density
                    setTextColor(androidx.core.content.ContextCompat
                        .getColorStateList(requireContext(), R.color.chip_preset_text))
                }
                chipGroup.addView(chip)
                chip.setOnCheckedChangeListener { _, isChecked ->
                    val host = activity as? OnboardingActivity ?: return@setOnCheckedChangeListener
                    if (isChecked) host.selectedRoutineId = routine.id
                    else if (host.selectedRoutineId == routine.id) host.selectedRoutineId = null
                }
                if ((activity as? OnboardingActivity)?.selectedRoutineId == routine.id) chip.isChecked = true
            }
        }
    }
}