package com.example.goodintentions.ui.alert

import com.example.goodintentions.ui.theme.themeColor

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Intent
import android.view.animation.AccelerateDecelerateInterpolator
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.config.IntentionItem
import com.example.goodintentions.data.AppDatabase
import com.example.goodintentions.data.IntentionCompleter
import com.example.goodintentions.databinding.ActivityAlertBinding
import com.example.goodintentions.tracking.ReAlertTracker
import com.example.goodintentions.tracking.UsageTrackingService
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The check-in screen: a neutral time check and the task the user meant to get to.
 *
 * It is only an acknowledgement. Whether to stop or keep going is the user's own
 * decision whatever they tap, so there is one "Got it" button, and Back, Home and
 * the app switcher count the same. What the app tracks is how many check-ins a
 * task needs before it's done ([IntentionCompleter]), not how a check-in was
 * answered.
 *
 * Wording only reflects how long the sitting has run:
 *   FIRST "Time check", REPEAT "Session update", MANY "Extended session",
 *   ON_OPEN "Quick intention check" when a watched app opens.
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
        /** The routine's interval, shown as "Next check-in in N min if you're still here". */
        const val EXTRA_THRESHOLD_MINUTES = "threshold_minutes"

        /** Alert fired by the time-based continuous-usage threshold. */
        const val TRIGGER_TYPE_THRESHOLD = "threshold"
        /** Alert fired immediately when a watched app opens. */
        const val TRIGGER_TYPE_ON_OPEN   = "on_open"
        /** Extra check-ins ([com.example.goodintentions.tracking.ExtraCheckIns]). */
        const val TRIGGER_TYPE_DAILY_LIMIT = "daily_limit"
        const val TRIGGER_TYPE_OPENS       = "opens"
        const val TRIGGER_TYPE_SET_TIME    = "set_time"
        /** Minutes used today, app opens, or the hour (0–23), depending on the trigger type. */
        const val EXTRA_TRIGGER_COUNT = "trigger_count"
    }

    private lateinit var binding: ActivityAlertBinding
    private val app get() = application as GoodIntentionsApplication
    private val configRepository get() = app.configRepository
    private lateinit var database: AppDatabase
    private val completer by lazy { IntentionCompleter(configRepository, database) }

    private var durationMs    = 0L
    private var appPackage    = ""
    private var alertLevel    = ReAlertTracker.AlertLevel.FIRST
    private var triggerType   = TRIGGER_TYPE_THRESHOLD
    private var routineId: Long? = null
    private var triggerCount  = 0

    /** The task currently shown on the card (top of the list). */
    private var task: IntentionItem? = null
    private var hintMinutes = 5
    private var acknowledged = false

    override fun onCreate(savedInstanceState: Bundle?) {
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

        // Mist gradient (light and dark variants) -- calm, not alarming
        window.decorView.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                this.themeColor(R.attr.giAlertTop),
                this.themeColor(R.attr.giAlertMid),
                this.themeColor(R.attr.giAlertBot)
            )
        )

        binding = ActivityAlertBinding.inflate(layoutInflater)
        setContentView(binding.root)
        database = AppDatabase.getDatabase(applicationContext)

        // Back is just another way of saying "got it"
        onBackPressedDispatcher.addCallback(this) { acknowledge() }

        durationMs  = intent.getLongExtra(EXTRA_DURATION_MS, 0L)
        appPackage  = intent.getStringExtra(EXTRA_APP_PACKAGE) ?: ""
        alertLevel  = intent.getStringExtra(EXTRA_ALERT_LEVEL)
            ?.let { runCatching { ReAlertTracker.AlertLevel.valueOf(it) }.getOrNull() }
            ?: ReAlertTracker.AlertLevel.FIRST
        triggerType = intent.getStringExtra(EXTRA_TRIGGER_TYPE) ?: TRIGGER_TYPE_THRESHOLD
        routineId   = intent.getLongExtra(EXTRA_ROUTINE_ID, -1L).takeIf { it != -1L }
        triggerCount = intent.getIntExtra(EXTRA_TRIGGER_COUNT, 0)

        val minutes = intent.getIntExtra(EXTRA_THRESHOLD_MINUTES, 5).coerceAtLeast(1)
        intent.getStringExtra(EXTRA_ROUTINE_LABEL)?.takeIf { it.isNotBlank() }?.let {
            binding.tvRoutineLabel.text       = getString(R.string.alert_routine_pill, it, minutes)
            binding.tvRoutineLabel.visibility = View.VISIBLE
        }

        applyWindowInsets()
        setupGreeting()
        setupTaskCard(intent.getStringExtra(EXTRA_INTENTION_TEXT))

        hintMinutes = minutes
        binding.tvAcknowledgeHint.text = getString(R.string.alert_acknowledge_hint, minutes)
        binding.btnAcknowledge.setOnClickListener { acknowledge() }
        binding.btnStretch.setOnClickListener { stretchAndReset() }
        startBreathing()
    }

    override fun onDestroy() {
        breathing.forEach { it.cancel() }
        super.onDestroy()
    }

    // ─── Breathing halo ───────────────────────────────────────────────────────

    private val breathing = mutableListOf<Animator>()

    /**
     * A slow 5-second in/out: the ring swells and fades, the core breathes with it.
     * Skipped when animations are off in Android's settings ("Remove animations"):
     * the screen stays still, which is what those users asked for and what UI test
     * tools need to read it.
     */
    private fun startBreathing() {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        fun breathe(target: View, vararg holders: PropertyValuesHolder) {
            breathing += ObjectAnimator.ofPropertyValuesHolder(target, *holders).apply {
                duration = 2500L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
        }
        breathe(binding.viewHaloRing,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.18f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.18f),
            PropertyValuesHolder.ofFloat(View.ALPHA, 0.38f, 0.14f))
        breathe(binding.layoutHaloCore,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.04f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.04f))
    }

    /** Counts as "Got it", then opens the 30-second Pause & Reset. */
    private fun stretchAndReset() {
        recordAcknowledgement()
        startActivity(AlertExplanationActivity.newIntent(this, appPackage, onOpen = triggerType == TRIGGER_TYPE_ON_OPEN))
        finish()
    }

    /** Home or the app switcher: same as "Got it". (Not called for screen-off or calls.) */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        acknowledge()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    /** Records the acknowledgement and closes. Safe to call more than once. */
    private fun acknowledge() {
        recordAcknowledgement()
        if (!isFinishing) finish()
    }

    private fun recordAcknowledgement() {
        if (!acknowledged) {
            acknowledged = true
            startService(UsageTrackingService.acknowledgedIntent(this))
            val routine = routineId
            // lifecycleScope dies with this activity; the app scope lets the write finish.
            if (routine != null) app.appScope.launch {
                database.activityEventDao().resolveLastEvent(routine, UsageTrackingService.ACK)
            }
        }
    }

    private fun applyWindowInsets() {
        val content = binding.layoutAlertContent
        val baseBottom = content.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            content.setPadding(content.paddingLeft, content.paddingTop, content.paddingRight, baseBottom + bars.bottom)
            insets
        }
    }

    private fun setupGreeting() {
        data class Greeting(val emoji: String, val title: String, val message: String)

        val g = if (triggerType == TRIGGER_TYPE_DAILY_LIMIT) {
            val h = triggerCount / 60; val m = triggerCount % 60
            val used = if (h > 0) getString(R.string.alert_duration_hours, h, m) else getString(R.string.alert_duration_minutes, m)
            Greeting(getString(R.string.alert_emoji_daily_limit), getString(R.string.alert_greeting_daily_limit),
                getString(R.string.alert_message_daily_limit, used))
        } else if (triggerType == TRIGGER_TYPE_OPENS) {
            Greeting(getString(R.string.alert_emoji_opens), getString(R.string.alert_greeting_opens),
                getString(R.string.alert_message_opens, triggerCount,
                    com.example.goodintentions.tracking.ExtraCheckInRules.PICKUP_WINDOW_MINUTES))
        } else if (triggerType == TRIGGER_TYPE_SET_TIME) {
            Greeting(getString(R.string.alert_emoji_set_time), getString(R.string.alert_greeting_set_time),
                getString(R.string.alert_message_set_time))
        } else if (triggerType == TRIGGER_TYPE_ON_OPEN) {
            val appLabel = runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(appPackage, 0)).toString()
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
        binding.tvEmoji.text = g.emoji
        binding.tvTitle.text = g.title
        binding.tvMessage.text = android.text.Html.fromHtml(g.message, android.text.Html.FROM_HTML_MODE_COMPACT)
    }

    // ─── Task card ────────────────────────────────────────────────────────────

    private fun setupTaskCard(shownText: String?) {
        binding.btnIntentionDone.setOnClickListener { checkOffTask() }
        if (shownText.isNullOrEmpty()) return
        lifecycleScope.launch {
            // The service passes the text it showed; match it to the stored task
            val item = configRepository.intentionListFlow.first().firstOrNull { it.text == shownText }
            showTask(item ?: IntentionItem(text = shownText), animate = false)
        }
    }

    /** "Done": records how many check-ins the task took, removes it, shows the next one. */
    private fun checkOffTask() {
        val done = task ?: return
        binding.btnIntentionDone.isEnabled = false
        lifecycleScope.launch {
            val undo = completer.complete(done)
            showTask(configRepository.getTopIntention(), animate = true)
            Snackbar.make(binding.root, getString(R.string.alert_intention_checked_off, done.text), Snackbar.LENGTH_LONG)
                .setAction(R.string.alert_intention_undo) {
                    lifecycleScope.launch {
                        completer.undo(undo)
                        showTask(done, animate = true)
                    }
                }
                .show()
        }
    }

    /** Shows [item] on the card (with its check-in count), or "list clear" when null. */
    private suspend fun showTask(item: IntentionItem?, animate: Boolean) {
        task = item
        // Check-ins only run while there's a task, so "next check-in in N min" is wrong once the list is clear.
        binding.tvAcknowledgeHint.text = if (item != null) getString(R.string.alert_acknowledge_hint, hintMinutes)
                                         else getString(R.string.alert_acknowledge_hint_list_clear)
        val count = item?.let { database.activityEventDao().countCheckInsForIntention(it.id) } ?: 0
        val apply = {
            binding.cardIntention.visibility = View.VISIBLE
            if (item != null) {
                binding.tvIntentionLabel.setText(R.string.intentions_on_alert)
                binding.tvIntentionText.text = item.text
                binding.tvIntentionCount.visibility = if (count > 0) View.VISIBLE else View.GONE
                binding.tvIntentionCount.text = resources.getQuantityString(R.plurals.main_checkins_so_far, count, count)
                binding.btnIntentionDone.visibility = View.VISIBLE
                binding.btnIntentionDone.isEnabled = true
            } else {
                binding.tvIntentionLabel.setText(R.string.alert_intention_list_clear_label)
                binding.tvIntentionText.setText(R.string.alert_intention_list_clear)
                binding.tvIntentionCount.visibility = View.GONE
                binding.btnIntentionDone.visibility = View.GONE
            }
        }
        if (!animate) { apply(); return }
        val content = binding.layoutIntentionContent
        content.animate().alpha(0f).setDuration(120).withEndAction {
            apply()
            content.animate().alpha(1f).setDuration(160).start()
        }.start()
    }
}
