package com.example.goodintentions.ui.alert

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.addCallback
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.data.AppDatabase
import com.example.goodintentions.databinding.ActivityAlertBinding
import com.example.goodintentions.domain.AdaptiveThresholdManager
import com.example.goodintentions.tracking.ReAlertTracker
import com.example.goodintentions.tracking.UsageTrackingService
import com.google.android.material.chip.Chip
import com.google.android.material.shape.CornerFamily
import kotlinx.coroutines.flow.first
import com.example.goodintentions.domain.RoutineResolver
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/**
 * The check-in alert screen.
 *
 * Neutral wording that only reflects how long the session has run:
 *   FIRST  -- "Time check"        (first check-in)
 *   REPEAT -- "Session update"    (after 1-3 "continue" answers)
 *   MANY   -- "Extended session"  (after 4+)
 *   ON_OPEN -- "Quick intention check" when a watched app opens
 *
 * Three outcomes, each labeled with exactly what happens:
 *   -> "I'm done — take me home"     -> grounding moment -> home screen   (MOVED)
 *   -> "Give me 15 more minutes"     -> quiet for 15 min, back to the app (USEFUL)
 *   -> "Keep going · check in again in N min" -> back to the app, normal timer (IGNORED)
 * Plus one optional "What brought you here?" question, saved with the answer.
 *
 * Back button disabled -- user must make an active choice.
 * The moment of choosing is the intervention.
 */
class AlertActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_DURATION_MS    = "duration_ms"
        const val EXTRA_APP_PACKAGE    = "app_package"
        const val EXTRA_INTENTION_TEXT = "intention_text"
        const val EXTRA_ALERT_LEVEL    = "alert_level"
        const val EXTRA_TRIGGER_TYPE   = "trigger_type"
        const val EXTRA_ROUTINE_ID     = "routine_id"
        const val EXTRA_ROUTINE_LABEL  = "routine_label"
        /** The routine's timer, shown on "Remind me in N min". */
        const val EXTRA_THRESHOLD_MINUTES = "threshold_minutes"

        /** Alert fired by the time-based continuous-usage threshold. */
        const val TRIGGER_TYPE_THRESHOLD = "threshold"
        /** Alert fired immediately when a watched app opens. */
        const val TRIGGER_TYPE_ON_OPEN   = "on_open"
    }

    private lateinit var binding: ActivityAlertBinding
    private val configRepository get() = (application as GoodIntentionsApplication).configRepository
    private lateinit var database: AppDatabase

    private var durationMs    = 0L
    private var appPackage    = ""
    private var intentionText: String? = null
    private var alertLevel    = ReAlertTracker.AlertLevel.FIRST
    private var triggerType   = TRIGGER_TYPE_THRESHOLD
    private var selectedChip: String? = null
    private var routineId: Long?   = null
    private var routineLabel: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // The mist gradient has light and dark variants, so this screen follows the system theme.
        super.onCreate(savedInstanceState)

        // Show on lock screen -- shoulder tap, not alarm
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Warm sunrise gradient -- not dark, not alarming
        window.decorView.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                ContextCompat.getColor(this, R.color.alert_gradient_top),
                ContextCompat.getColor(this, R.color.alert_gradient_mid),
                ContextCompat.getColor(this, R.color.alert_gradient_bot)
            )
        )

        binding = ActivityAlertBinding.inflate(layoutInflater)
        setContentView(binding.root)

        database = AppDatabase.getDatabase(applicationContext)

        onBackPressedDispatcher.addCallback(this) {
            // No back -- user must choose
        }

        durationMs    = intent.getLongExtra(EXTRA_DURATION_MS, 0L)
        appPackage    = intent.getStringExtra(EXTRA_APP_PACKAGE) ?: ""
        intentionText = intent.getStringExtra(EXTRA_INTENTION_TEXT)
        alertLevel    = intent.getStringExtra(EXTRA_ALERT_LEVEL)
            ?.let { runCatching { ReAlertTracker.AlertLevel.valueOf(it) }.getOrNull() }
            ?: ReAlertTracker.AlertLevel.FIRST
        triggerType   = intent.getStringExtra(EXTRA_TRIGGER_TYPE) ?: TRIGGER_TYPE_THRESHOLD
        routineId     = intent.getLongExtra(EXTRA_ROUTINE_ID, -1L).takeIf { it != -1L }
        routineLabel  = intent.getStringExtra(EXTRA_ROUTINE_LABEL)

        if (!routineLabel.isNullOrBlank()) {
            binding.tvRoutineLabel.text       = routineLabel
            binding.tvRoutineLabel.visibility = View.VISIBLE
        }

        applyWindowInsets()
        setupGreeting()
        setupIntentionCard()
        setupGroundingChips()
        setupButtons()
    }

    /**
     * Home or the app switcher. Leaving without picking an outcome counts as
     * "Remind me in N min"; either way the check-in closes so it doesn't linger in
     * recents. (Not called for screen-off or calls, only user-initiated leaving.)
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!answered) {
            answered = true
            startService(UsageTrackingService.alertResponseIntent(this, "IGNORED"))
            // lifecycleScope dies with this activity; the app scope lets the write finish.
            // Any timing suggestion waits for the next explicit answer.
            (application as GoodIntentionsApplication).appScope.launch { logAction("IGNORED") }
        }
        if (!isFinishing) finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    private fun applyWindowInsets() {
        // The alert screen has two ScrollViews (alert content + grounding).
        // Give each one extra bottom padding matching the system navigation bar,
        // so the action buttons are never hidden behind permanent nav buttons.
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            // Extend the existing paddingBottom in each ScrollView's inner LinearLayout
            listOf(binding.layoutAlert, binding.layoutGrounding).forEach { scrollView ->
                val inner = scrollView.getChildAt(0)
                inner?.setPadding(
                    inner.paddingLeft,
                    inner.paddingTop,
                    inner.paddingRight,
                    bars.bottom + resources.getDimensionPixelOffset(R.dimen.alert_bottom_extra)
                )
            }
            insets
        }
    }

    private fun setupGreeting() {
        data class Greeting(val emoji: String, val title: String, val message: String)

        val g = if (triggerType == TRIGGER_TYPE_ON_OPEN) {
            // On-open: prompt for intention before the user gets absorbed
            val appLabel = runCatching {
                packageManager.getApplicationLabel(
                    packageManager.getApplicationInfo(appPackage, 0)
                ).toString()
            }.getOrElse { appPackage }
            Greeting(
                getString(R.string.alert_emoji_on_open),
                getString(R.string.alert_greeting_on_open),
                getString(R.string.alert_message_on_open, appLabel)
            )
        } else {
            val minutes = (durationMs / 60_000).coerceAtLeast(1)
            when (alertLevel) {
                ReAlertTracker.AlertLevel.FIRST -> Greeting(
                    getString(R.string.alert_emoji_first),
                    getString(R.string.alert_greeting_first),
                    getString(R.string.alert_message_first, minutes.toString())
                )
                ReAlertTracker.AlertLevel.REPEAT -> Greeting(
                    getString(R.string.alert_emoji_repeat),
                    getString(R.string.alert_greeting_repeat),
                    getString(R.string.alert_message_repeat, minutes.toString())
                )
                ReAlertTracker.AlertLevel.MANY -> Greeting(
                    getString(R.string.alert_emoji_many),
                    getString(R.string.alert_greeting_many),
                    getString(R.string.alert_message_many)
                )
            }
        }

        binding.tvEmoji.text  = g.emoji
        binding.tvTitle.text  = g.title
        binding.tvMessage.text = android.text.Html.fromHtml(
            g.message, android.text.Html.FROM_HTML_MODE_COMPACT
        )
    }

    private fun setupIntentionCard() {
        if (intentionText.isNullOrEmpty()) return
        binding.cardIntention.visibility = View.VISIBLE
        binding.tvIntentionText.text     = intentionText
        binding.btnIntentionDone.setOnClickListener { checkOffIntention() }
    }

    /**
     * "Already done": removes the shown item from the list, then shows whatever is
     * next (or that the list is clear). The check-in itself stays open so the user
     * still picks what happens with the current app. Undo restores the old list.
     */
    private fun checkOffIntention() {
        val doneText = intentionText ?: return
        binding.btnIntentionDone.isEnabled = false
        lifecycleScope.launch {
            val before = configRepository.intentionListFlow.first()
            val item = before.firstOrNull { it.text == doneText } ?: before.firstOrNull()
            item?.let { configRepository.removeIntention(it.id) }
            intentionText = configRepository.getTopIntention()?.text
            showIntention(intentionText)

            com.google.android.material.snackbar.Snackbar
                .make(binding.root, getString(R.string.alert_intention_checked_off, doneText),
                    com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
                .setAction(R.string.alert_intention_undo) {
                    lifecycleScope.launch {
                        configRepository.updateIntentionList(before)
                        intentionText = doneText
                        showIntention(doneText)
                    }
                }
                .show()
        }
    }

    /** Cross-fades the intention card to [text], or to "list clear" when null. */
    private fun showIntention(text: String?) {
        val content = binding.layoutIntentionContent
        content.animate().alpha(0f).setDuration(120).withEndAction {
            if (text != null) {
                binding.tvIntentionLabel.setText(R.string.intentions_on_alert)
                binding.tvIntentionText.text = text
                binding.btnIntentionDone.visibility = View.VISIBLE
                binding.btnIntentionDone.isEnabled = true
            } else {
                binding.tvIntentionLabel.setText(R.string.alert_intention_list_clear_label)
                binding.tvIntentionText.setText(R.string.alert_intention_list_clear)
                binding.btnIntentionDone.visibility = View.GONE
            }
            content.animate().alpha(1f).setDuration(160).start()
        }.start()
    }

    private fun setupGroundingChips() {
        val labels = listOf(
            getString(R.string.alert_chip_browsing),
            getString(R.string.alert_chip_lookup),
            getString(R.string.alert_chip_fun),
            getString(R.string.alert_chip_work),
            getString(R.string.alert_chip_music),
            getString(R.string.alert_chip_messaging),
            getString(R.string.alert_chip_navigation),
            getString(R.string.alert_chip_social),
        )

        labels.forEach { label ->
            val chip = Chip(this).apply {
                text           = label
                isCheckable    = true
                shapeAppearanceModel = shapeAppearanceModel.toBuilder()
                    .setAllCorners(CornerFamily.ROUNDED, resources.getDimension(R.dimen.chip_corner_radius))
                    .build()
                chipStrokeWidth = resources.getDimension(R.dimen.chip_stroke_width)
                setTextAppearanceResource(R.style.TextAppearance_GoodIntentions_Chip)
                setChipBackgroundColorResource(R.color.chip_bg_selector)
                setChipStrokeColorResource(R.color.chip_stroke_selector)
                setTextColor(ContextCompat.getColorStateList(context, R.color.chip_text_selector))
            }
            chip.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) {
                    selectedChip = label
                    // Deselect others
                    for (i in 0 until binding.chipGroupGrounding.childCount) {
                        val c = binding.chipGroupGrounding.getChildAt(i) as? Chip
                        if (c != chip) c?.isChecked = false
                    }
                } else if (selectedChip == label) {
                    selectedChip = null
                }
            }
            binding.chipGroupGrounding.addView(chip)
        }
    }

    private fun setupButtons() {
        val minutes = intent.getIntExtra(EXTRA_THRESHOLD_MINUTES, 5).coerceAtLeast(1)
        binding.btnContinue.text = getString(R.string.alert_btn_continue, minutes)
        binding.btnDone.setOnClickListener     { handleDone() }
        binding.btnUseful.setOnClickListener   { handleUseful() }
        binding.btnContinue.setOnClickListener { handleContinue() }
    }

    /** Set once the user has picked an outcome (buttons) or left the screen. */
    private var answered = false

    private fun handleDone() {
        answered = true
        startService(UsageTrackingService.alertResponseIntent(this, "MOVED"))
        lifecycleScope.launch { logAction("MOVED") }   // grounding screen stays open meanwhile
        showGroundingMoment()
    }

    /** "I'm here on purpose": no check-ins in this app until the user leaves it. */
    private fun handleUseful() {
        answered = true
        startService(UsageTrackingService.alertResponseIntent(this, "USEFUL"))
        if (appPackage.isNotEmpty()) startService(UsageTrackingService.quietIntent(this, appPackage))
        lifecycleScope.launch {
            // Save before leaving: finishing first would cancel this coroutine
            offerTimingSuggestionThen(logAction("USEFUL")) { finish() }
        }
    }

    private fun handleContinue() {
        answered = true
        startService(UsageTrackingService.alertResponseIntent(this, "IGNORED"))
        lifecycleScope.launch {
            offerTimingSuggestionThen(logAction("IGNORED")) { finish() }
        }
    }

    /**
     * After several "keep going" answers in a row, offer to check in a bit later
     * for this routine. Runs [then] once the user has answered (or right away).
     */
    private fun offerTimingSuggestionThen(
        suggestion: AdaptiveThresholdManager.AdjustmentSuggestion?,
        then: () -> Unit
    ) {
        if (suggestion == null) { then(); return }
        val manager = AdaptiveThresholdManager(configRepository)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.adaptive_title)
            .setMessage(getString(R.string.adaptive_message, suggestion.suggestedMinutes, suggestion.currentMinutes))
            .setCancelable(false)
            .setPositiveButton(getString(R.string.adaptive_accept, suggestion.suggestedMinutes)) { _, _ ->
                lifecycleScope.launch {
                    manager.acceptSuggestion(suggestion)
                    Toast.makeText(
                        this@AlertActivity,
                        getString(R.string.adaptive_accepted, suggestion.routineName, suggestion.suggestedMinutes),
                        Toast.LENGTH_SHORT
                    ).show()
                    then()
                }
            }
            .setNegativeButton(R.string.adaptive_not_now) { _, _ ->
                lifecycleScope.launch {
                    manager.dismissSuggestion(suggestion.routineId)
                    then()
                }
            }
            .show()
    }

    private fun showGroundingMoment() {
        // Fade out the alert content
        binding.layoutAlert.animate()
            .alpha(0f).translationY(-32f).setDuration(220)
            .withEndAction {
                binding.layoutAlert.visibility    = View.GONE
                binding.layoutGrounding.visibility = View.VISIBLE
                binding.layoutGrounding.alpha      = 0f
                binding.layoutGrounding.translationY = 48f

                // Slide up with a gentle overshoot
                binding.layoutGrounding.animate()
                    .alpha(1f).translationY(0f).setDuration(380)
                    .setInterpolator(android.view.animation.OvershootInterpolator(1.1f))
                    .start()
            }
            .start()

        // Choose grounding message
        binding.tvGroundingMessage.text = if (!selectedChip.isNullOrEmpty()) {
            getString(R.string.grounding_message_with_chip, selectedChip!!.lowercase())
        } else {
            getString(R.string.grounding_message_generic)
        }

        // Show intention as next-up prompt
        if (!intentionText.isNullOrEmpty()) {
            binding.cardGroundingIntention.visibility = View.VISIBLE
            binding.tvGroundingIntention.text         = intentionText
        }

        binding.btnGroundingDone.setOnClickListener {
            // "Wrapping up" means leaving the app that triggered the check-in.
            startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            finish()
        }
    }

    /**
     * Records the user's answer against the check-in event (stats) and the adaptive
     * timing streak. Returns a timing suggestion when one is due. Callers must await
     * this before finish(), or the coroutine is cancelled and nothing is saved.
     */
    private suspend fun logAction(action: String): AdaptiveThresholdManager.AdjustmentSuggestion? {
        // The routine that fired this check-in (falls back to whatever is active now)
        val routines = configRepository.routineListFlow.first()
        val routine = routines.firstOrNull { it.id == routineId }
            ?: configRepository.getActiveRoutine()
            ?: com.example.goodintentions.config.ConfigRepository.buildDefaultRoutine()
        // Inherited thresholds (null on a child routine) resolve through the parent chain
        val currentThreshold = RoutineResolver.resolve(routine, routines)?.alertThresholdMinutes
            ?: routine.alertThresholdMinutes ?: 5

        database.activityEventDao().resolveLastEvent(routine.id, action)
        selectedChip?.let { choice ->
            database.activityEventDao().updateLastEventGroundingChoice(routine.id, choice)
        }

        return AdaptiveThresholdManager(configRepository).recordAction(
            action           = action,
            routineId        = routine.id,
            routineName      = routine.name,
            currentThreshold = currentThreshold
        )
    }
}
