package com.example.goodintentions.ui.stats

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.data.ActivityEvent
import com.example.goodintentions.data.AppDatabase
import com.example.goodintentions.databinding.ActivityStatsBinding
import com.example.goodintentions.databinding.ViewStatTileBinding
import com.example.goodintentions.domain.RhythmInsight
import com.example.goodintentions.domain.RoutineResolver
import com.example.goodintentions.domain.TaskStats
import com.example.goodintentions.ui.nav.BottomNav
import com.example.goodintentions.ui.theme.themeColor
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Insights tab, over the past 7 days (today included): check-ins, tasks done and
 * check-ins per finished task; a rhythm insight ([RhythmInsight]); check-ins by
 * day; finished and open tasks with their check-in counts. What's tracked is how
 * many check-ins a task needs, never how a check-in was answered.
 */
class StatsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStatsBinding
    private lateinit var database: AppDatabase
    private val configRepository get() = (application as GoodIntentionsApplication).configRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStatsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        BottomNav.attach(this, binding.navBar.bottomNav, R.id.nav_insights)
        database = AppDatabase.getDatabase(applicationContext)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            binding.root.setPadding(bars.left, bars.top, bars.right, 0)
            insets
        }
        tile(binding.statCheckins, R.string.stats_tile_checkins, R.string.stats_tile_checkins_detail)
        tile(binding.statDone, R.string.stats_tile_done, R.string.stats_tile_done_detail)
        tile(binding.statAverage, R.string.stats_tile_average, R.string.stats_tile_average_detail)
    }

    override fun onResume() {
        super.onResume()
        loadStats()
    }

    private fun tile(t: ViewStatTileBinding, label: Int, detail: Int) {
        t.tvStatLabel.setText(label)
        t.tvStatDetail.setText(detail)
        t.tvStatValue.text = "0"
    }

    private fun loadStats() {
        lifecycleScope.launch {
            val since       = periodStartMs()
            val events      = database.activityEventDao().getAllEventsForWeek(since).first()
            val completions = database.intentionCompletionDao().completedSince(since).first()
            val openTasks   = configRepository.intentionListFlow.first()
            val countsById  = database.activityEventDao().checkInCountsByIntention().first()
                .associate { it.intentionId to it.count }

            showOpenTasks(openTasks.map { it.text to (countsById[it.id] ?: 0) })

            if (events.isEmpty() && completions.isEmpty()) {
                binding.tvNoData.visibility = View.VISIBLE
                listOf(binding.layoutSummary, binding.cardFinished, binding.cardDailyBreakdown, binding.cardInsight)
                    .forEach { it.visibility = View.GONE }
                return@launch
            }
            binding.tvNoData.visibility = View.GONE
            binding.layoutSummary.visibility = View.VISIBLE

            binding.statCheckins.tvStatValue.text = events.size.toString()
            binding.statDone.tvStatValue.text = completions.size.toString()
            binding.statAverage.tvStatValue.text =
                TaskStats.averageCheckIns(completions.map { it.checkInCount })?.let { TaskStats.format(it) } ?: "—"
            // "Average of 2 finished": says what the number is based on (0 is a real answer)
            binding.statAverage.tvStatDetail.text = if (completions.isEmpty()) getString(R.string.stats_tile_average_none)
                else resources.getQuantityString(R.plurals.stats_tile_average_detail_n, completions.size, completions.size)

            binding.cardFinished.visibility = if (completions.isEmpty()) View.GONE else View.VISIBLE
            fillTaskRows(binding.layoutFinished, completions.take(10).map { it.text to it.checkInCount }, finished = true)

            if (events.isNotEmpty()) {
                buildDayBars(events)
                showTopApp(events)
            } else binding.cardDailyBreakdown.visibility = View.GONE

            showInsight(events)
        }
    }

    // ─── Rhythm insight ──────────────────────────────────────────────────────

    private suspend fun showInsight(events: List<ActivityEvent>) {
        val routines = configRepository.routineListFlow.first()
        val intervals = routines.mapNotNull { r ->
            RoutineResolver.resolve(r, routines)?.let { r.id to it.alertThresholdMinutes }
        }.toMap()
        val suggestion = RhythmInsight.suggest(
            events.map { RhythmInsight.CheckIn(it.triggeringRoutineId, it.timestamp, it.durationMs) },
            intervals
        )
        val routine = suggestion?.let { s -> routines.firstOrNull { it.id == s.routineId } }
        if (suggestion == null || routine == null) {
            binding.cardInsight.visibility = View.GONE
            return
        }
        val name = "${routine.emoji} ${routine.name}"
        binding.cardInsight.visibility = View.VISIBLE
        binding.tvInsightTitle.text = getString(R.string.stats_insight_title, name, suggestion.typicalMinutes)
        binding.tvInsightBody.text = getString(
            R.string.stats_insight_body,
            TaskStats.format(kotlin.math.round(suggestion.checkInsPerSitting * 10) / 10.0),
            suggestion.currentMinutes,
            suggestion.suggestedMinutes
        )
        binding.btnTryInsight.text = getString(R.string.stats_insight_try, suggestion.suggestedMinutes)
        binding.btnTryInsight.setOnClickListener {
            lifecycleScope.launch {
                configRepository.saveRoutine(routine.copy(alertThresholdMinutes = suggestion.suggestedMinutes))
                binding.cardInsight.visibility = View.GONE
                Snackbar.make(binding.root,
                    getString(R.string.stats_insight_applied, name, suggestion.suggestedMinutes), Snackbar.LENGTH_LONG)
                    .setAnchorView(binding.navBar.root)
                    .setAction(R.string.intentions_undo_remove) {
                        lifecycleScope.launch { configRepository.saveRoutine(routine); loadStats() }
                    }.show()
            }
        }
    }

    // ─── Tasks ───────────────────────────────────────────────────────────────

    private fun showOpenTasks(rows: List<Pair<String, Int>>) {
        binding.cardOpenTasks.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        fillTaskRows(binding.layoutOpenTasks, rows, finished = false)
    }

    /** One row per task: ✓ (finished only), its text and an "N check-ins" pill. */
    private fun fillTaskRows(container: LinearLayout, rows: List<Pair<String, Int>>, finished: Boolean) {
        container.removeAllViews()
        rows.forEachIndexed { i, (text, count) ->
            val row = layoutInflater.inflate(R.layout.item_task_stat, container, false)
            row.findViewById<TextView>(R.id.tvTaskMark).visibility = if (finished) View.VISIBLE else View.GONE
            row.findViewById<TextView>(R.id.tvTaskText).text = text
            row.findViewById<TextView>(R.id.tvTaskCount).text =
                resources.getQuantityString(R.plurals.stats_task_checkins, count, count)
            if (i > 0) container.addView(View(this).apply {
                setBackgroundColor(themeColor(com.google.android.material.R.attr.colorOutlineVariant))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            })
            container.addView(row)
        }
    }

    private fun showTopApp(events: List<ActivityEvent>) {
        val top = events.filter { it.appPackage.isNotBlank() }.groupingBy { it.appPackage }.eachCount().maxByOrNull { it.value }
        if (top == null) { binding.tvTopApp.visibility = View.GONE; return }
        val label = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(top.key, 0)).toString()
        }.getOrElse { top.key.substringAfterLast(".").replaceFirstChar { it.uppercaseChar() } }
        binding.tvTopApp.text = getString(R.string.stats_top_app_line, label, top.value)
        binding.tvTopApp.visibility = View.VISIBLE
    }

    // ─── Check-ins by day ────────────────────────────────────────────────────

    /** Seven columns, oldest to today, scaled to the busiest day. Tap a column to read it. */
    private fun buildDayBars(events: List<ActivityEvent>) {
        val days = (0..6).map { i -> midnight(periodStartMs(), plusDays = i) }
        val counts = IntArray(7)
        events.forEach { e ->
            val idx = days.indexOfLast { e.timestamp >= it }
            if (idx >= 0) counts[idx]++
        }
        val dayFormat = java.text.SimpleDateFormat("EEE", java.util.Locale.getDefault())
        val labels = days.map { dayFormat.format(java.util.Date(it)) }
        val maxCount = counts.max().coerceAtLeast(1)
        val density = resources.displayMetrics.density
        val maxBarPx = (96 * density).toInt()
        val minBarPx = (10 * density).toInt()
        val container = binding.layoutDayBars
        // Each day remains a full touch target on compact screens. The chart's
        // horizontal scroll container accommodates the extra width when needed.
        val dayWidth = (48 * density).toInt()
        container.minimumWidth = dayWidth * 7
        container.removeAllViews()
        val bars = mutableListOf<View>()

        fun select(i: Int) {
            binding.tvSelectedDay.text = resources.getQuantityString(R.plurals.stats_day_checkins, counts[i], labels[i], counts[i])
            bars.forEachIndexed { j, bar ->
                container.getChildAt(j).isSelected = j == i
                (bar.background as GradientDrawable).setColor(themeColor(
                    if (j == i) androidx.appcompat.R.attr.colorPrimary
                    else com.google.android.material.R.attr.colorPrimaryContainer))
            }
        }

        for (i in 0..6) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(dayWidth, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                minimumHeight = dayWidth
                val pad = (3 * density).toInt()
                setPadding(pad, 0, pad, 0)
                isClickable = true
                isFocusable = true
                contentDescription = resources.getQuantityString(
                    R.plurals.stats_day_checkins, counts[i], labels[i], counts[i]
                )
                setOnClickListener { select(i) }
            }
            col.addView(TextView(this).apply {
                text = if (counts[i] > 0) counts[i].toString() else ""
                textSize = 14f
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                gravity = Gravity.CENTER
                setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            })
            val barH = if (counts[i] == 0) minBarPx else (maxBarPx * counts[i] / maxCount).coerceAtLeast(minBarPx)
            val bar = View(this).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, barH)
                    .apply { topMargin = (4 * density).toInt() }
                background = GradientDrawable().apply { cornerRadius = 12 * density }
            }
            bars += bar
            col.addView(bar)
            col.addView(TextView(this).apply {
                text = labels[i]
                textSize = 14f
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (6 * density).toInt() }
                setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
                if (i == 6) setTypeface(typeface, Typeface.BOLD)
            })
            container.addView(col)
        }
        select(6)
        binding.cardDailyBreakdown.visibility = View.VISIBLE
    }

    /** Midnight [plusDays] after the day containing [ms] (calendar days, so DST-safe). */
    private fun midnight(ms: Long, plusDays: Int): Long = Calendar.getInstance().apply {
        timeInMillis = ms
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, plusDays)
    }.timeInMillis

    /** Midnight six days ago: the past 7 days including today. */
    private fun periodStartMs(): Long = midnight(System.currentTimeMillis(), plusDays = -6)
}
