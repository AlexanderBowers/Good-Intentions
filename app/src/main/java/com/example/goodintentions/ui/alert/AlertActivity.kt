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
 * Each kind of check-in looks different at a glance (see [Look]): on open is the
 * opened app's icon in the secondary color, the interval check-in shows the minutes
 * so far in the primary color, and an extended session (MANY) is the tertiary color
 * and leads with the 30s stretch. The extra check-ins (daily limit, lots of opens,
 * set time) each get a color and emoji too.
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
        val routineLabel = intent.getStringExtra(EXTRA_ROUTINE_LABEL)?.takeIf { it.isNotBlank() }
        routineLabel?.let {
            binding.tvRoutineLabel.text       = getString(R.string.alert_routine_pill, it, minutes)
            binding.tvRoutineLabel.visibility = View.VISIBLE
        }

        applyWindowInsets()
        // Colors, halo, wording, buttons and motion for this kind of check-in
        setupGreeting(minutes, routineLabel)
        setupTaskCard(intent.getStringExtra(EXTRA_INTENTION_TEXT))

        binding.btnAcknowledge.setOnClickListener { acknowledge() }
        binding.btnStretch.setOnClickListener { stretchAndReset() }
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
    private fun startBreathing(halfBreathMs: Long) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        fun breathe(target: View, vararg holders: PropertyValuesHolder) {
            breathing += ObjectAnimator.ofPropertyValuesHolder(target, *holders).apply {
                duration = halfBreathMs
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

    // ─── Kinds of check-in ────────────────────────────────────────────────────

    /** Palette role a check-in kind is drawn in, so kinds look different in every palette. */
    private enum class Accent { PRIMARY, SECONDARY, TERTIARY }

    /** What sits in the middle of the halo. */
    private sealed class Center {
        data class Emoji(val text: String) : Center()
        object AppIcon : Center()
        data class Minutes(val minutes: Long) : Center()
    }

    /**
     * Everything that differs between kinds. Kept distinct on purpose (user feedback:
     * on-open, the interval check-in and an extended session looked alike):
     *   - On open: secondary color, the app's own icon, "Opening Instagram", a still halo
     *     (it's a quick moment) and "Continue to Instagram"; no stretch button.
     *   - Interval (first / repeat): primary color, the minutes so far in the halo, breathing.
     *   - Extended session: tertiary color, 🌿, a slower breath, and the 30s stretch
     *     promoted above "Got it".
     */
    private data class Look(
        val accent: Accent,
        val kind: String,
        val title: String,
        val message: String,
        val center: Center,
        val breathMs: Long? = 2500L,
        val stretchFirst: Boolean = false,
        val showStretch: Boolean = true,
        val ackLabel: String? = null,
        val hint: String? = null,
        val pill: String? = null
    )

    /** The hint under the buttons while there's a task (see [showTask]). */
    private var hintText = ""

    private fun appLabel(): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(appPackage, 0)).toString()
    }.getOrElse { appPackage.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() } }

    private fun formatDuration(totalMinutes: Long): String {
        val h = totalMinutes / 60; val m = totalMinutes % 60
        return if (h > 0) getString(R.string.alert_duration_hours, h.toInt(), m.toInt())
               else getString(R.string.alert_duration_minutes, m.toInt())
    }

    private fun lookFor(intervalMinutes: Int, routineLabel: String?): Look {
        val minutes = (durationMs / 60_000).coerceAtLeast(1)
        return when (triggerType) {
            TRIGGER_TYPE_ON_OPEN -> {
                val label = appLabel()
                Look(
                    accent = Accent.SECONDARY,
                    kind = getString(R.string.alert_greeting_on_open),
                    title = getString(R.string.alert_title_on_open, label),
                    message = getString(R.string.alert_message_on_open_v2),
                    center = Center.AppIcon,
                    breathMs = null,
                    showStretch = false,
                    ackLabel = getString(R.string.alert_btn_continue_to, label),
                    hint = getString(R.string.alert_acknowledge_hint_on_open, label),
                    pill = routineLabel?.let { getString(R.string.alert_routine_pill_on_open, it) }
                )
            }
            TRIGGER_TYPE_DAILY_LIMIT -> Look(
                accent = Accent.TERTIARY,
                kind = getString(R.string.alert_kind_daily_limit),
                title = getString(R.string.alert_greeting_daily_limit),
                message = getString(R.string.alert_message_daily_limit, formatDuration(triggerCount.toLong())),
                center = Center.Emoji(getString(R.string.alert_emoji_daily_limit))
            )
            TRIGGER_TYPE_OPENS -> Look(
                accent = Accent.SECONDARY,
                kind = getString(R.string.alert_kind_opens),
                title = getString(R.string.alert_greeting_opens),
                message = getString(R.string.alert_message_opens, triggerCount,
                    com.example.goodintentions.tracking.ExtraCheckInRules.PICKUP_WINDOW_MINUTES),
                center = Center.Emoji(getString(R.string.alert_emoji_opens))
            )
            TRIGGER_TYPE_SET_TIME -> Look(
                accent = Accent.PRIMARY,
                kind = getString(R.string.alert_kind_set_time),
                title = getString(R.string.alert_greeting_set_time),
                message = getString(R.string.alert_message_set_time),
                center = Center.Emoji(getString(R.string.alert_emoji_set_time))
            )
            else -> when (alertLevel) {
                ReAlertTracker.AlertLevel.FIRST -> Look(
                    accent = Accent.PRIMARY,
                    kind = getString(R.string.alert_kind_time_check, intervalMinutes),
                    title = getString(R.string.alert_title_first),
                    message = getString(R.string.alert_message_first, minutes.toString()),
                    center = Center.Minutes(minutes)
                )
                ReAlertTracker.AlertLevel.REPEAT -> Look(
                    accent = Accent.PRIMARY,
                    kind = getString(R.string.alert_greeting_repeat),
                    title = getString(R.string.alert_title_repeat),
                    message = getString(R.string.alert_message_repeat, minutes.toString()),
                    center = Center.Minutes(minutes)
                )
                ReAlertTracker.AlertLevel.MANY -> Look(
                    accent = Accent.TERTIARY,
                    kind = getString(R.string.alert_greeting_many),
                    title = getString(R.string.alert_title_many),
                    message = getString(R.string.alert_message_many_v2, formatDuration(minutes)),
                    center = Center.Emoji(getString(R.string.alert_emoji_extended)),
                    breathMs = 4000L,
                    stretchFirst = true
                )
            }
        }
    }

    private fun setupGreeting(intervalMinutes: Int, routineLabel: String?) {
        val look = lookFor(intervalMinutes, routineLabel)

        // Colors: ring, halo core, eyebrow and background wash all follow the accent
        val (ringAttr, containerAttr) = when (look.accent) {
            Accent.PRIMARY   -> androidx.appcompat.R.attr.colorPrimary to com.google.android.material.R.attr.colorPrimaryContainer
            Accent.SECONDARY -> com.google.android.material.R.attr.colorSecondary to com.google.android.material.R.attr.colorSecondaryContainer
            Accent.TERTIARY  -> com.google.android.material.R.attr.colorTertiary to com.google.android.material.R.attr.colorTertiaryContainer
        }
        val ring = themeColor(ringAttr)
        val container = themeColor(containerAttr)
        binding.viewHaloRing.ringColor = ring
        binding.layoutHaloCore.backgroundTintList = android.content.res.ColorStateList.valueOf(container)
        binding.tvKind.setTextColor(ring)
        if (look.accent != Accent.PRIMARY) {
            val surface = themeColor(com.google.android.material.R.attr.colorSurface)
            window.decorView.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    androidx.core.graphics.ColorUtils.blendARGB(container, surface, 0.25f),
                    androidx.core.graphics.ColorUtils.blendARGB(container, surface, 0.6f),
                    surface
                )
            )
        }

        // Halo center
        binding.tvEmoji.visibility = View.GONE
        when (val c = look.center) {
            is Center.Emoji -> {
                binding.tvEmoji.text = c.text
                binding.tvEmoji.visibility = View.VISIBLE
            }
            Center.AppIcon -> {
                val icon = runCatching { packageManager.getApplicationIcon(appPackage) }.getOrNull()
                if (icon != null) {
                    binding.ivHaloIcon.setImageDrawable(icon)
                    binding.layoutHaloIcon.visibility = View.VISIBLE
                } else {
                    binding.tvEmoji.text = getString(R.string.alert_emoji_on_open)
                    binding.tvEmoji.visibility = View.VISIBLE
                }
            }
            is Center.Minutes -> {
                val (number, unit) = if (c.minutes < 100) c.minutes.toString() to getString(R.string.alert_halo_unit_min)
                                     else (c.minutes / 60).toString() to getString(R.string.alert_halo_unit_hr)
                binding.tvHaloNumber.text = number
                binding.tvHaloUnit.text = unit
                binding.layoutHaloMinutes.visibility = View.VISIBLE
            }
        }

        // Text
        binding.tvKind.text = look.kind
        binding.tvTitle.text = look.title
        binding.tvMessage.text = android.text.Html.fromHtml(look.message, android.text.Html.FROM_HTML_MODE_COMPACT)
        look.pill?.let { binding.tvRoutineLabel.text = it }
        look.ackLabel?.let { binding.btnAcknowledge.text = it }
        hintText = look.hint ?: getString(R.string.alert_acknowledge_hint, intervalMinutes)
        binding.tvAcknowledgeHint.text = hintText

        // Buttons: on open has no stretch; an extended session leads with it
        binding.btnStretch.visibility = if (look.showStretch) View.VISIBLE else View.GONE
        if (look.stretchFirst) promoteStretch()

        look.breathMs?.let { startBreathing(it) }
    }

    /** Extended session: the 30s stretch becomes the main button, "Got it" the quieter one. */
    private fun promoteStretch() {
        val parent = binding.layoutAlertContent
        val stretch = binding.btnStretch
        val ack = binding.btnAcknowledge
        parent.removeView(stretch)
        parent.addView(stretch, parent.indexOfChild(ack))
        (stretch.layoutParams as android.widget.LinearLayout.LayoutParams).apply { topMargin = 0; bottomMargin = 8.dp }
        stretch.minHeight = 56.dp
        stretch.textSize = 16f
        stretch.backgroundTintList = android.content.res.ColorStateList.valueOf(
            themeColor(com.google.android.material.R.attr.colorTertiaryContainer))
        stretch.setTextColor(themeColor(com.google.android.material.R.attr.colorOnTertiaryContainer))
        ack.backgroundTintList = android.content.res.ColorStateList.valueOf(
            themeColor(com.google.android.material.R.attr.colorSecondaryContainer))
        ack.setTextColor(themeColor(com.google.android.material.R.attr.colorOnSecondaryContainer))
        ack.minHeight = 48.dp
    }

    private val Int.dp get() = (this * resources.displayMetrics.density).toInt()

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
        binding.tvAcknowledgeHint.text = if (item != null) hintText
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
